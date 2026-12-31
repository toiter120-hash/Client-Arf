package clientarf.features;

import arc.Core;
import arc.input.KeyCode;
import arc.math.geom.Point2;
import arc.struct.IntSet;
import arc.struct.Seq;
import arc.util.Time;
import clientarf.core.ArfSettings;
import mindustry.Vars;
import mindustry.entities.units.BuildPlan;
import mindustry.gen.BlockUnitUnit;
import mindustry.gen.Unit;
import mindustry.input.Binding;
import mindustry.world.Tile;

/**
 * Сохраняет поставленные схемы / очередь постройки (unit.plans) и выбранную схему в руке (selectPlans)
 * при возрождении через ядро, смерти или смене юнита — включая защиту от сброса серверным снапшотом.
 */
public final class ArfPlanKeeper {
    private static final Seq<BuildPlan> savedPlans = new Seq<>();
    private static final Seq<BuildPlan> savedSelectPlans = new Seq<>();
    private static final IntSet existingKeys = new IntSet();

    private static int lastAliveUnitId = -1;
    private static boolean wasDead = false;
    private static long emptySinceMs = 0L;
    private static long selectSavedMs = 0L;
    private static long pendingRestoreUntilMs = 0L;
    private static int pendingRestoreUnitId = -1;

    private ArfPlanKeeper() {}

    public static void reset() {
        savedPlans.clear();
        savedSelectPlans.clear();
        existingKeys.clear();
        lastAliveUnitId = -1;
        wasDead = false;
        emptySinceMs = 0L;
        selectSavedMs = 0L;
        pendingRestoreUntilMs = 0L;
        pendingRestoreUnitId = -1;
    }

    public static void update() {
        if (!Vars.state.isGame() || Vars.player == null) return;
        if (!ArfSettings.keepPlansOnRespawn) {
            savedPlans.clear();
            savedSelectPlans.clear();
            pendingRestoreUntilMs = 0L;
            return;
        }

        long now = Time.millis();
        boolean manualCancel = !Core.scene.hasKeyboard() && (
            Core.input.keyDown(KeyCode.mouseRight)
            || Core.input.keyTap(Binding.deselect)
            || Core.input.keyTap(Binding.clearBuilding)
        );

        // 1. Отслеживаем схему, которую игрок держит в руке (selectPlans)
        if (Vars.control != null && Vars.control.input != null && Vars.control.input.selectPlans != null) {
            Seq<BuildPlan> sel = Vars.control.input.selectPlans;
            if (!sel.isEmpty()) {
                if (savedSelectPlans.size != sel.size || savedSelectPlans.isEmpty() || savedSelectPlans.first() != sel.first()) {
                    savedSelectPlans.clear();
                    for (int i = 0; i < sel.size; i++) {
                        BuildPlan p = sel.get(i);
                        if (p != null) savedSelectPlans.add(p.copy());
                    }
                }
                selectSavedMs = now;
            } else if (manualCancel) {
                savedSelectPlans.clear();
                selectSavedMs = 0L;
            }
        }

        Unit unit = Vars.player.unit();
        boolean deadNow = Vars.player.dead() || unit == null || unit.dead() || unit instanceof BlockUnitUnit;
        if (deadNow) {
            wasDead = true;
            return;
        }

        // 2. Детектируем возрождение через ядро или смену юнита
        boolean respawnedOrSwitched = wasDead || (lastAliveUnitId != -1 && unit.id != lastAliveUnitId);
        wasDead = false;

        if (respawnedOrSwitched) {
            lastAliveUnitId = unit.id;

            // Восстанавливаем очередь поставленных схем/блоков на нового строителя
            if (unit.canBuild() && !savedPlans.isEmpty()) {
                restorePlansTo(unit);
                // На мультиплеерных серверах первый снапшот после спавна может кратко обнулить plans —
                // держим защитное окно 800 мс, чтобы повторно вернуть очередь при сбросе сервером
                pendingRestoreUntilMs = now + 800L;
                pendingRestoreUnitId = unit.id;
            }

            // Восстанавливаем схему в руке, если она пропала прямо в момент клика по ядру / возрождения
            if (Vars.control != null && Vars.control.input != null && Vars.control.input.selectPlans != null) {
                if (Vars.control.input.selectPlans.isEmpty() && !savedSelectPlans.isEmpty() && now - selectSavedMs < 2000L) {
                    for (int i = 0; i < savedSelectPlans.size; i++) {
                        Vars.control.input.selectPlans.add(savedSelectPlans.get(i).copy());
                    }
                }
            }
            return;
        }

        lastAliveUnitId = unit.id;

        // 3. Если в течение 800 мс после возрождения сервер сбросил unit.plans — восстанавливаем ещё раз
        if (pendingRestoreUntilMs > 0L) {
            if (manualCancel) {
                pendingRestoreUntilMs = 0L;
                savedPlans.clear();
            } else if (now <= pendingRestoreUntilMs && unit.id == pendingRestoreUnitId) {
                if (unit.canBuild() && (unit.plans == null || unit.plans.isEmpty()) && !savedPlans.isEmpty()) {
                    restorePlansTo(unit);
                    return;
                }
            } else {
                pendingRestoreUntilMs = 0L;
            }
        }

        // 4. Актуализируем резервную копию очереди постройки живого строителя
        if (!unit.canBuild() || unit.plans == null) return;

        if (!unit.plans.isEmpty()) {
            emptySinceMs = 0L;
            if (savedPlans.size != unit.plans.size
                || savedPlans.isEmpty()
                || !samePlanPos(savedPlans.first(), unit.plans.first())) {
                savedPlans.clear();
                for (BuildPlan p : unit.plans) {
                    if (p != null) savedPlans.add(p.copy());
                }
            }
        } else {
            // Если игрок сам отменил очередь или все блоки достроились (и он не возрождался >2.5с) — очищаем бэкап
            if (manualCancel) {
                savedPlans.clear();
                emptySinceMs = 0L;
            } else if (!savedPlans.isEmpty()) {
                if (emptySinceMs == 0L) {
                    emptySinceMs = now;
                } else if (now - emptySinceMs > 2500L) {
                    savedPlans.clear();
                    emptySinceMs = 0L;
                }
            }
        }
    }

    private static void restorePlansTo(Unit unit) {
        if (unit == null || unit.plans == null || savedPlans.isEmpty()) return;

        existingKeys.clear();
        for (BuildPlan p : unit.plans) {
            if (p != null) existingKeys.add(Point2.pack(p.x, p.y));
        }

        int restored = 0;
        for (int i = 0; i < savedPlans.size; i++) {
            BuildPlan p = savedPlans.get(i);
            if (p == null) continue;
            if (isAlreadyDone(p)) continue;

            int key = Point2.pack(p.x, p.y);
            if (!existingKeys.add(key)) continue;

            unit.plans.addLast(p.copy());
            restored++;
        }

        // Синхронизируем InputHandler.lastPlans, чтобы ванильный InputHandler.update() не затёр очередь
        if (restored > 0 && Vars.control != null && Vars.control.input != null && Vars.control.input.lastPlans != null) {
            Vars.control.input.lastPlans.clear();
            for (BuildPlan p : unit.plans) {
                if (p != null) Vars.control.input.lastPlans.addLast(p);
            }
        }
    }

    private static boolean isAlreadyDone(BuildPlan p) {
        if (Vars.world == null) return false;
        Tile t = Vars.world.tile(p.x, p.y);
        if (t == null) return true;
        if (p.breaking) {
            return t.block() == mindustry.content.Blocks.air;
        }
        return p.block != null && t.block() == p.block && t.build != null && Vars.player != null && t.build.team == Vars.player.team();
    }

    private static boolean samePlanPos(BuildPlan a, BuildPlan b) {
        if (a == null || b == null) return false;
        return a.x == b.x && a.y == b.y && a.breaking == b.breaking && a.block == b.block;
    }
}
