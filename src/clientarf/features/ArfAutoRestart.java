package clientarf.features;

import arc.ApplicationListener;
import arc.Core;
import arc.files.Fi;
import arc.struct.Seq;
import arc.util.Log;
import arc.util.OS;
import arc.util.Reflect;
import clientarf.core.ArfSettings;
import clientarf.core.ArfUtils;
import mindustry.Vars;
import mindustry.gen.Icon;

import java.io.File;
import java.lang.reflect.Method;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Автоматический перезапуск Mindustry после изменения модификаций (включение, отключение,
 * установка, обновление или удаление модов в окне «Моды»).
 *
 * Работает кроссплатформенно:
 * - ПК (Windows .exe / Steam / itch.io, Linux, macOS, java -jar): через ProcessHandle с фоллбэком на запуск JAR Mindustry.
 * - Android: через Intent.makeRestartActivityTask по рефлексии (безопасно для DEX).
 */
public final class ArfAutoRestart {
    private static final AtomicBoolean restarted = new AtomicBoolean(false);
    private static boolean initialized = false;
    private static volatile boolean reloadTriggeredByModsDialog = false;

    private ArfAutoRestart() {}

    public static void init() {
        if (initialized || Vars.headless) return;
        initialized = true;

        // 1. Добавляем кнопку ручного перезапуска в окно «Моды» и перехватываем закрытие окна
        if (Vars.ui != null && Vars.ui.mods != null) {
            Vars.ui.mods.buttons.button("Перезапустить", Icon.refresh, () -> restartNow(true))
                .size(210f, 64f);

            Vars.ui.mods.hidden(() -> {
                if (Vars.mods == null || !Vars.mods.requiresReload()) return;
                reloadTriggeredByModsDialog = true;
                if (!ArfSettings.autoRestartOnModChange) return;

                // Если в newImports есть моды с незакрытым окном проверки зависимостей — не обрываем его;
                // автоперезапуск сработает в dispose() сразу после того, как игрок подтвердит выход.
                if (hasPendingDependencyCheck()) {
                    return;
                }

                Core.app.post(() -> {
                    if (!restarted.get() && Vars.mods.requiresReload() && ArfSettings.autoRestartOnModChange) {
                        restartNow(false);
                    }
                });
            });
        }

        // 2. Страховочный перехватчик при завершении приложения (например, после диалога зависимостей)
        Core.app.addListener(new ApplicationListener() {
            @Override
            public void dispose() {
                if (reloadTriggeredByModsDialog
                    && ArfSettings.autoRestartOnModChange
                    && Vars.mods != null
                    && Vars.mods.requiresReload()
                    && !restarted.get()) {
                    spawnReplacementProcess();
                }
            }
        });
    }

    /** Немедленно сохраняет настройки, запускает новый экземпляр игры и закрывает текущий. */
    public static void restartNow(boolean manual) {
        if (restarted.get()) return;
        try {
            Core.settings.forceSave();
        } catch (Throwable ignored) {}

        if (spawnReplacementProcess()) {
            if (!Vars.mobile) {
                Core.app.exit();
            }
        } else {
            restarted.set(false);
            if (manual) {
                ArfUtils.toast("[scarlet]Не удалось автоматически перезапустить игру — перезапустите вручную");
            }
        }
    }

    private static boolean hasPendingDependencyCheck() {
        try {
            Seq<?> newImports = Reflect.get(Vars.mods, "newImports");
            return newImports != null && newImports.any();
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean spawnReplacementProcess() {
        if (!restarted.compareAndSet(false, true)) return true;

        try {
            Core.settings.forceSave();
        } catch (Throwable ignored) {}

        if (Vars.mobile) {
            return restartAndroid();
        }

        if (restartViaProcessHandle()) {
            return true;
        }
        return restartViaJavaJar();
    }

    /**
     * Стратегия 1 (ПК): повторяет точную команду запуска текущего процесса через java.lang.ProcessHandle.
     * Работает и для нативных обёрток (Mindustry.exe, Steam, itch.io, Linux/macOS), и для java -jar.
     */
    @SuppressWarnings("unchecked")
    private static boolean restartViaProcessHandle() {
        try {
            Class<?> phClass = Class.forName("java.lang.ProcessHandle");
            Object current = phClass.getMethod("current").invoke(null);
            Object info = phClass.getMethod("info").invoke(current);

            Optional<String> cmdOpt = (Optional<String>) info.getClass().getMethod("command").invoke(info);
            Optional<String[]> argsOpt = (Optional<String[]>) info.getClass().getMethod("arguments").invoke(info);

            if (cmdOpt == null || cmdOpt.isEmpty()) return false;
            String command = cmdOpt.get();
            if (command == null || command.isBlank()) return false;

            String[] rawArgs = (argsOpt != null && argsOpt.isPresent()) ? argsOpt.get() : new String[0];
            String lowerCmd = new File(command).getName().toLowerCase();
            boolean isJavaBinary = lowerCmd.equals("java") || lowerCmd.equals("java.exe")
                || lowerCmd.equals("javaw") || lowerCmd.equals("javaw.exe");

            // Если это java/javaw, но аргументы пустые (редкое ограничение Windows), лучше пойти через фоллбэк JAR
            if (isJavaBinary && rawArgs.length == 0) {
                return false;
            }

            List<String> cmd = new ArrayList<>();
            cmd.add(command);
            for (String a : rawArgs) {
                if (a != null) cmd.add(a);
            }

            Log.info("[Client-Arf] Автоперезапуск (ProcessHandle): " + cmd.get(0));
            new ProcessBuilder(cmd).start();
            return true;
        } catch (Throwable t) {
            Log.warn("[Client-Arf] ProcessHandle автоперезапуск недоступен: " + t.getMessage());
            return false;
        }
    }

    /**
     * Стратегия 2 (ПК, фоллбэк в стиле Foo's Client): запускает найденный java с JAR-файлом Mindustry и исходными аргументами.
     */
    @SuppressWarnings("unchecked")
    private static boolean restartViaJavaJar() {
        try {
            URI jarUri = Vars.class.getProtectionDomain().getCodeSource().getLocation().toURI();
            File jarFile = new File(jarUri);
            if (!jarFile.exists() || jarFile.isDirectory()) return false;

            String javaBin = resolveJavaPath();
            List<String> cmd = new ArrayList<>();
            cmd.add(javaBin);

            // Переносим исходные JVM-аргументы (-Xmx и т.п.)
            try {
                Class<?> mf = Class.forName("java.lang.management.ManagementFactory");
                Object runtimeMx = mf.getMethod("getRuntimeMXBean").invoke(null);
                List<String> jvmArgs = (List<String>) runtimeMx.getClass().getMethod("getInputArguments").invoke(runtimeMx);
                if (jvmArgs != null) {
                    for (String a : jvmArgs) {
                        if (a != null && !a.isBlank()) cmd.add(a);
                    }
                }
            } catch (Throwable ignored) {}

            if (OS.isMac && !cmd.contains("-XstartOnFirstThread")) {
                cmd.add("-XstartOnFirstThread");
            }

            cmd.add("-jar");
            cmd.add(jarFile.getAbsolutePath());

            // Переносим аргументы DesktopLauncher, если доступны
            try {
                if (Core.app != null && Core.app.getListeners() != null && Core.app.getListeners().size > 0) {
                    String[] launchArgs = Reflect.get(Core.app.getListeners().first(), "args");
                    if (launchArgs != null) {
                        for (String a : launchArgs) {
                            if (a != null) cmd.add(a);
                        }
                    }
                }
            } catch (Throwable ignored) {}

            Log.info("[Client-Arf] Автоперезапуск (JAR): " + javaBin + " -jar " + jarFile.getAbsolutePath());
            new ProcessBuilder(cmd).start();
            return true;
        } catch (Throwable t) {
            Log.warn("[Client-Arf] JAR автоперезапуск не удался: " + t.getMessage());
            return false;
        }
    }

    private static String resolveJavaPath() {
        String javaHome = OS.prop("java.home");
        if (javaHome != null && !javaHome.isEmpty()) {
            Fi unix = new Fi(javaHome).child("bin/java");
            if (unix.exists()) return unix.absolutePath();
            Fi win = new Fi(javaHome).child("bin/java.exe");
            if (win.exists()) return win.absolutePath();
        }
        if (Core.files != null) {
            Fi localUnix = Core.files.local("jre/bin/java");
            if (localUnix.exists()) return localUnix.absolutePath();
            Fi localWin = Core.files.local("jre/bin/java.exe");
            if (localWin.exists()) return localWin.absolutePath();
        }
        return "java";
    }

    /** Перезапуск приложения на Android через Intent.makeRestartActivityTask (без compile-зависимости от Android SDK). */
    private static boolean restartAndroid() {
        try {
            Object activity = Core.app;
            if (activity == null) return false;

            Object pm = activity.getClass().getMethod("getPackageManager").invoke(activity);
            String pkg = (String) activity.getClass().getMethod("getPackageName").invoke(activity);
            Object launchIntent = pm.getClass().getMethod("getLaunchIntentForPackage", String.class).invoke(pm, pkg);
            if (launchIntent == null) return false;

            Object component = launchIntent.getClass().getMethod("getComponent").invoke(launchIntent);
            Class<?> intentCls = Class.forName("android.content.Intent");
            Class<?> compCls = Class.forName("android.content.ComponentName");
            Method makeRestart = intentCls.getMethod("makeRestartActivityTask", compCls);
            Object mainIntent = makeRestart.invoke(null, component);

            activity.getClass().getMethod("startActivity", intentCls).invoke(activity, mainIntent);
            Runtime.getRuntime().exit(0);
            return true;
        } catch (Throwable t) {
            Log.warn("[Client-Arf] Android автоперезапуск недоступен: " + t.getMessage());
            return false;
        }
    }
}
