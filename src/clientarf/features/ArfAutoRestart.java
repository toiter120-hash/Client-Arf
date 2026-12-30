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
import java.io.FileOutputStream;
import java.io.OutputStreamWriter;
import java.lang.reflect.Method;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Автоматический перезапуск Mindustry после изменения модификаций (включение, отключение,
 * установка, обновление или удаление модов в окне «Моды»).
 *
 * Кроссплатформенный отложенный перезапуск (~1 сек, чтобы старый процесс успел полностью закрыться):
 * 1) ProcessHandle через публичный интерфейс ProcessHandle$Info (работает на Java 17+ без IllegalAccessException)
 * 2) Поиск нативного Mindustry.exe / Mindustry рядом с desktop.jar (packr / itch.io / Steam)
 * 3) Запуск JAR Mindustry через javaw/java с аргументами из публичного RuntimeMXBean
 * 4) Запасной перезапуск Steam через steam://rungameid/1127400
 * 5) Android: Intent.makeRestartActivityTask по рефлексии
 */
public final class ArfAutoRestart {
    private static final AtomicBoolean restarted = new AtomicBoolean(false);
    private static boolean initialized = false;
    private static volatile boolean reloadTriggeredByModsDialog = false;

    private ArfAutoRestart() {}

    public static void init() {
        if (initialized || Vars.headless) return;
        initialized = true;

        if (Vars.ui != null && Vars.ui.mods != null) {
            Vars.ui.mods.buttons.button("Перезапустить", Icon.refresh, () -> restartNow(true))
                .size(210f, 64f);

            Vars.ui.mods.hidden(() -> {
                if (Vars.mods == null || !Vars.mods.requiresReload()) return;
                reloadTriggeredByModsDialog = true;
                if (!ArfSettings.autoRestartOnModChange) return;

                // Если открылось окно проверки зависимостей — не обрываем его;
                // перезапуск сработает в dispose() сразу после подтверждения выхода.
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

        // Страховочный перехватчик при завершении приложения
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

    /** Сохраняет настройки, запускает отложенный перезапуск нового экземпляра и закрывает текущий. */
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
            ArfUtils.toast("[scarlet]Не удалось автоматически перезапустить игру — перезапустите вручную");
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

        List<String> cmd = resolveCommandViaProcessHandle();
        if (cmd == null) cmd = resolveNativeExecutableCommand();
        if (cmd == null) cmd = resolveJavaJarCommand();

        if (cmd != null && !cmd.isEmpty()) {
            if (launchDelayed(cmd)) {
                return true;
            }
        }

        if (Vars.steam) {
            return launchSteamFallback();
        }
        return false;
    }

    /**
     * Стратегия 1: точная команда запуска текущего процесса через публичный интерфейс ProcessHandle$Info.
     */
    @SuppressWarnings("unchecked")
    private static List<String> resolveCommandViaProcessHandle() {
        try {
            Class<?> phClass = Class.forName("java.lang.ProcessHandle");
            Class<?> infoIf = Class.forName("java.lang.ProcessHandle$Info");
            Object current = phClass.getMethod("current").invoke(null);
            Object info = phClass.getMethod("info").invoke(current);

            Optional<String> cmdOpt = (Optional<String>) infoIf.getMethod("command").invoke(info);
            Optional<String[]> argsOpt = (Optional<String[]>) infoIf.getMethod("arguments").invoke(info);

            if (cmdOpt == null || cmdOpt.isEmpty()) return null;
            String command = cmdOpt.get();
            if (command == null || command.isBlank()) return null;

            String[] rawArgs = (argsOpt != null && argsOpt.isPresent()) ? argsOpt.get() : new String[0];
            String lowerCmd = new File(command).getName().toLowerCase();
            boolean isJavaBinary = lowerCmd.equals("java") || lowerCmd.equals("java.exe")
                || lowerCmd.equals("javaw") || lowerCmd.equals("javaw.exe");

            // Если это java/javaw, но ОС не отдала аргументы — идём дальше к JAR/нативному фоллбэку
            if (isJavaBinary && rawArgs.length == 0) {
                return null;
            }

            List<String> cmd = new ArrayList<>();
            cmd.add(command);
            for (String a : rawArgs) {
                if (a != null) cmd.add(a);
            }
            return cmd;
        } catch (Throwable t) {
            Log.warn("[Client-Arf] ProcessHandle недоступен: " + t.getMessage());
            return null;
        }
    }

    /**
     * Стратегия 2: ищет нативный исполняемый файл Mindustry.exe / Mindustry (packr / itch.io / Steam).
     */
    private static List<String> resolveNativeExecutableCommand() {
        try {
            String[] names = OS.isWindows
                ? new String[]{"Mindustry.exe", "mindustry.exe"}
                : new String[]{"Mindustry", "mindustry"};

            List<File> dirs = new ArrayList<>();
            String userDir = System.getProperty("user.dir");
            if (userDir != null && !userDir.isEmpty()) dirs.add(new File(userDir));

            File jarFile = findMindustryJar();
            if (jarFile != null && jarFile.getParentFile() != null) {
                dirs.add(jarFile.getParentFile());
                if (jarFile.getParentFile().getParentFile() != null) {
                    dirs.add(jarFile.getParentFile().getParentFile());
                }
            }

            for (File dir : dirs) {
                for (String name : names) {
                    File exe = new File(dir, name);
                    if (exe.isFile()) {
                        List<String> cmd = new ArrayList<>();
                        cmd.add(exe.getAbsolutePath());
                        return cmd;
                    }
                }
            }
        } catch (Throwable ignored) {}
        return null;
    }

    /**
     * Стратегия 3: запускает JAR Mindustry через найденную javaw/java + аргументы из публичного RuntimeMXBean.
     */
    @SuppressWarnings("unchecked")
    private static List<String> resolveJavaJarCommand() {
        try {
            File jarFile = findMindustryJar();
            if (jarFile == null || !jarFile.isFile()) return null;

            String javaBin = resolveJavaPath();
            if (javaBin == null) return null;

            List<String> cmd = new ArrayList<>();
            cmd.add(javaBin);

            try {
                Class<?> mf = Class.forName("java.lang.management.ManagementFactory");
                Class<?> rmx = Class.forName("java.lang.management.RuntimeMXBean");
                Object bean = mf.getMethod("getRuntimeMXBean").invoke(null);
                List<String> jvmArgs = (List<String>) rmx.getMethod("getInputArguments").invoke(bean);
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

            return cmd;
        } catch (Throwable t) {
            Log.warn("[Client-Arf] Не удалось собрать команду JAR: " + t.getMessage());
            return null;
        }
    }

    private static File findMindustryJar() {
        try {
            URI jarUri = Vars.class.getProtectionDomain().getCodeSource().getLocation().toURI();
            File f = new File(jarUri);
            if (f.isFile()) return f;
        } catch (Throwable ignored) {}
        return null;
    }

    private static String resolveJavaPath() {
        String javaHome = OS.prop("java.home");
        if (javaHome != null && !javaHome.isEmpty()) {
            if (OS.isWindows) {
                Fi javaw = new Fi(javaHome).child("bin/javaw.exe");
                if (javaw.exists()) return javaw.absolutePath();
                Fi java = new Fi(javaHome).child("bin/java.exe");
                if (java.exists()) return java.absolutePath();
            } else {
                Fi unix = new Fi(javaHome).child("bin/java");
                if (unix.exists()) return unix.absolutePath();
            }
        }
        if (Core.files != null) {
            if (OS.isWindows) {
                Fi localW = Core.files.local("jre/bin/javaw.exe");
                if (localW.exists()) return localW.absolutePath();
                Fi local = Core.files.local("jre/bin/java.exe");
                if (local.exists()) return local.absolutePath();
            } else {
                Fi localUnix = Core.files.local("jre/bin/java");
                if (localUnix.exists()) return localUnix.absolutePath();
            }
        }
        return OS.isWindows ? "javaw" : "java";
    }

    /**
     * Запускает команду через отложенный системный лаунчер (~1–2 сек), чтобы текущий процесс
     * успел полностью завершить работу и освободить Steam / OpenGL / аудио.
     */
    private static boolean launchDelayed(List<String> cmd) {
        try {
            String workDir = System.getProperty("user.dir");
            if (workDir == null || workDir.isEmpty()) {
                File exeParent = new File(cmd.get(0)).getParentFile();
                workDir = exeParent != null ? exeParent.getAbsolutePath() : ".";
            }

            Log.info("[Client-Arf] Автоперезапуск: " + cmd);

            if (OS.isWindows) {
                File bat = File.createTempFile("client-arf-restart-", ".bat");
                StringBuilder line = new StringBuilder();
                line.append("@echo off\r\n");
                line.append("chcp 65001 >nul\r\n");
                line.append("ping 127.0.0.1 -n 3 >nul\r\n");
                line.append("cd /d \"").append(escapeBat(workDir)).append("\"\r\n");
                line.append("start \"\" ");
                for (int i = 0; i < cmd.size(); i++) {
                    if (i > 0) line.append(' ');
                    line.append('"').append(escapeBat(cmd.get(i))).append('"');
                }
                line.append("\r\n");
                line.append("del \"%~f0\" >nul 2>&1\r\n");

                try (OutputStreamWriter out = new OutputStreamWriter(new FileOutputStream(bat), StandardCharsets.UTF_8)) {
                    out.write(line.toString());
                }

                new ProcessBuilder("cmd.exe", "/c", bat.getAbsolutePath())
                    .directory(new File(workDir))
                    .start();
                return true;
            } else {
                List<String> sh = new ArrayList<>();
                sh.add("/bin/sh");
                sh.add("-c");
                sh.add("sleep 1; cd \"$1\" && shift; exec \"$@\" >/dev/null 2>&1 &");
                sh.add("arf-restart");
                sh.add(workDir);
                sh.addAll(cmd);
                new ProcessBuilder(sh)
                    .directory(new File(workDir))
                    .start();
                return true;
            }
        } catch (Throwable t) {
            Log.warn("[Client-Arf] Отложенный запуск не удался, пробую прямой ProcessBuilder: " + t.getMessage());
            try {
                new ProcessBuilder(cmd).start();
                return true;
            } catch (Throwable t2) {
                Log.err("[Client-Arf] Автоперезапуск не удался", t2);
                return false;
            }
        }
    }

    private static String escapeBat(String s) {
        return s.replace("\"", "").replace("%", "%%");
    }

    private static boolean launchSteamFallback() {
        try {
            if (OS.isWindows) {
                File bat = File.createTempFile("client-arf-steam-", ".bat");
                String script = "@echo off\r\n"
                    + "ping 127.0.0.1 -n 3 >nul\r\n"
                    + "start \"\" \"steam://rungameid/1127400\"\r\n"
                    + "del \"%~f0\" >nul 2>&1\r\n";
                try (OutputStreamWriter out = new OutputStreamWriter(new FileOutputStream(bat), StandardCharsets.UTF_8)) {
                    out.write(script);
                }
                new ProcessBuilder("cmd.exe", "/c", bat.getAbsolutePath()).start();
                return true;
            } else {
                new ProcessBuilder("/bin/sh", "-c", "sleep 2; xdg-open steam://rungameid/1127400 >/dev/null 2>&1 &").start();
                return true;
            }
        } catch (Throwable t) {
            Log.err("[Client-Arf] Steam фоллбэк автоперезапуска не удался", t);
            return false;
        }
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
