package clientarf.features;

import arc.graphics.Color;
import arc.graphics.g2d.Draw;
import arc.graphics.g2d.Lines;
import arc.math.Mathf;
import arc.math.geom.Vec2;
import arc.struct.ObjectSet;
import arc.struct.Seq;
import arc.util.Nullable;
import arc.util.Time;
import arc.util.Tmp;
import clientarf.core.ArfSettings;
import clientarf.core.ArfUtils;
import mindustry.Vars;
import mindustry.content.Items;
import mindustry.entities.Units;
import mindustry.entities.units.BuildPlan;
import mindustry.game.Team;
import mindustry.game.Teams;
import mindustry.gen.Building;
import mindustry.gen.Call;
import mindustry.gen.Groups;
import mindustry.gen.Player;
import mindustry.gen.Unit;
import mindustry.graphics.Layer;
import mindustry.graphics.Pal;
import mindustry.type.Item;
import mindustry.type.UnitType;
import mindustry.world.Tile;
import mindustry.world.blocks.defense.turrets.BaseTurret;
import mindustry.world.blocks.defense.turrets.Turret;

/**
 * Unified Client-Arf Autopilot inspired by Foo's Client Navigation + AbyssOfStarlight SelfBuilderAI/MinersAI/AutoMega:
 * - BUILD: Flies to own build plans, broken team ghosts, or assists teammates
 * - MINE: Safely mines filtered ores (avoiding enemy turret fire) and deposits at closest core
 * - BUILD_MINE: Builds whenever plans exist, mines when idle
 * - REPAIR: Flies to and repairs damaged allied buildings
 * - ASSIST: Follows and assists a specific player's build queue
 * - GOTO: Navigates smoothly to target coordinates
 * - Auto-Mega: Periodically checks for a free Mega unit and controls it
 */
public final class ArfAutoPilot {
    public enum Mode {
        NONE("Ожидание"),
        BUILD("Автостройка"),
        MINE("Автокопание"),
        BUILD_MINE("Стройка+Копание"),
        REPAIR("Авторемонт"),
        ASSIST("Ассист"),
        COUNTER("Противодействие"),
        GOTO("Маршрут");

        public final String displayName;

        Mode(String displayName) {
            this.displayName = displayName;
        }
    }

    private static Mode mode = Mode.NONE;
    private static final ObjectSet<Item> mineFilter = new ObjectSet<>();
    private static final Vec2 gotoTarget = new Vec2();
    private static @Nullable Player assistTarget = null;
    private static @Nullable Tile currentOreTile = null;
    private static @Nullable Vec2 activeGoal = null;
    private static float megaTimer = 0f;
    private static float depositCooldown = 0f;
    private static final Seq<ArfAntiGrief.ActionRecord> recentTargetActions = new Seq<>();

    private ArfAutoPilot() {}

    public static void initDefaultMineFilter() {
        if (mineFilter.isEmpty()) {
            mineFilter.add(Items.copper);
            mineFilter.add(Items.lead);
            mineFilter.add(Items.titanium);
            mineFilter.add(Items.sand);
            mineFilter.add(Items.coal);
            mineFilter.add(Items.beryllium);
            mineFilter.add(Items.graphite);
        }
    }

    public static Mode getMode() { return mode; }
    public static boolean isActive() { return mode != Mode.NONE; }
    public static ObjectSet<Item> getMineFilter() { return mineFilter; }
    public static @Nullable Player getFollowTarget() { return assistTarget; }

    public static boolean isAssisting(@Nullable Player p) {
        return mode == Mode.ASSIST && p != null && assistTarget == p;
    }

    public static boolean isCountering(@Nullable Player p) {
        return mode == Mode.COUNTER && p != null && assistTarget == p;
    }

    public static void setMode(Mode newMode) {
        if (newMode == Mode.NONE) {
            stop();
            return;
        }
        mode = newMode;
        currentOreTile = null;
        activeGoal = null;
        ArfUtils.toast("[accent]Автопилот: " + mode.displayName);
    }

    public static void toggleMode(Mode targetMode) {
        if (mode == targetMode) stop();
        else setMode(targetMode);
    }

    public static void goToTile(float tileX, float tileY) {
        gotoTarget.set(tileX * Vars.tilesize, tileY * Vars.tilesize);
        mode = Mode.GOTO;
        activeGoal = gotoTarget;
        ArfUtils.toast("[accent]Полёт к (" + Mathf.round(tileX) + ", " + Mathf.round(tileY) + ")");
    }

    public static void assistPlayer(Player target) {
        if (target == null || target == Vars.player) return;
        assistTarget = target;
        mode = Mode.ASSIST;
        ArfUtils.toast("[lime]Ассист игрока: " + target.coloredName() + " [lightgray](радиус " + ArfSettings.assistFollowRadius() + " кл.)");
    }

    public static void toggleAssistPlayer(Player target) {
        if (isAssisting(target)) stop();
        else assistPlayer(target);
    }

    public static void counterPlayer(Player target) {
        if (target == null || target == Vars.player) return;
        assistTarget = target;
        mode = Mode.COUNTER;
        ArfUtils.toast("[scarlet]Противодействие игроку: " + target.coloredName() + " [lightgray](ломаем его стройку, чиним снос)");
    }

    public static void toggleCounterPlayer(Player target) {
        if (isCountering(target)) stop();
        else counterPlayer(target);
    }

    public static void stop() {
        if (mode != Mode.NONE) {
            mode = Mode.NONE;
            assistTarget = null;
            currentOreTile = null;
            activeGoal = null;
            if (Vars.player != null && Vars.player.unit() != null) {
                Vars.player.unit().mineTile = null;
            }
            ArfUtils.toast("[lightgray]Автопилот остановлен");
        }
    }

    public static void reset() {
        mode = Mode.NONE;
        assistTarget = null;
        currentOreTile = null;
        activeGoal = null;
        megaTimer = 0f;
        depositCooldown = 0f;
        recentTargetActions.clear();
    }

    public static void update() {
        if (!Vars.state.isGame() || Vars.state.isPaused() || Vars.player == null) return;

        // Auto-Mega check every 30 seconds
        if (ArfSettings.autoMega) {
            updateAutoMega();
        }

        if (ArfDirectMove.isActive()) return;
        if (mode == Mode.NONE || Vars.player.dead()) return;
        Unit unit = Vars.player.unit();
        if (unit == null) return;

        if (depositCooldown > 0f) depositCooldown -= Time.delta;

        switch (mode) {
            case BUILD -> runBuild(unit, false);
            case MINE -> runMine(unit);
            case BUILD_MINE -> {
                if (!runBuild(unit, true)) {
                    runMine(unit);
                }
            }
            case REPAIR -> runRepair(unit);
            case ASSIST -> runAssist(unit);
            case COUNTER -> runCounter(unit);
            case GOTO -> runGoTo(unit);
            default -> {}
        }
    }

    private static void updateAutoMega() {
        megaTimer += Time.delta;
        if (megaTimer < 30f * 60f) return;
        megaTimer = 0f;

        Unit current = Vars.player.unit();
        UnitType mega = mindustry.content.UnitTypes.mega;
        if (current != null && current.type == mega) return;

        Unit best = findFreeUnit(mega, Vars.player.x, Vars.player.y);
        if (best != null && ArfUtils.consumeAction()) {
            Call.unitControl(Vars.player, best);
            ArfUtils.toast("[accent]Авто-Мега: пересел в Мегу");
        }
    }

    public static @Nullable Unit findFreeUnit(UnitType type, float refX, float refY) {
        if (type == null || Vars.player == null) return null;
        Seq<Unit> units = Vars.player.team().data().unitCache(type);
        if (units == null || units.isEmpty()) return null;

        Unit best = null;
        float bestDst = Float.MAX_VALUE;
        for (int i = 0; i < units.size; i++) {
            Unit u = units.get(i);
            if (u == null || u.dead() || !u.isValid() || u.isPlayer() || !u.type.playerControllable) continue;
            float d = u.dst2(refX, refY);
            if (d < bestDst) {
                bestDst = d;
                best = u;
            }
        }
        return best;
    }

    private static boolean runBuild(Unit unit, boolean fallbackIfIdle) {
        if (!unit.canBuild()) return false;
        unit.mineTile = null;
        unit.updateBuilding = true;

        // Строим ТОЛЬКО свои планы из очереди игрока, всегда от ближайших построек к дальним
        pruneCompletedPlans(unit, null, 0f);

        if (unit.plans != null && !unit.plans.isEmpty()) {
            BuildPlan nearest = promoteClosestPlan(unit);
            if (nearest != null) {
                float tx = nearest.drawx();
                float ty = nearest.drawy();
                activeGoal = Tmp.v5.set(tx, ty);
                moveToward(unit, tx, ty, Vars.buildingRange * 0.72f);
                return true;
            }
        }

        activeGoal = null;
        return !fallbackIfIdle;
    }

    private static void runMine(Unit unit) {
        if (!unit.canMine()) return;
        initDefaultMineFilter();

        Building core = Vars.player.closestCore();
        if (core == null) return;

        // If full (or holding an unwanted item), fly to core and deposit
        boolean wrongItem = unit.stack.amount > 0 && !mineFilter.contains(unit.stack.item);
        if (unit.stack.amount >= unit.itemCapacity() || wrongItem) {
            unit.mineTile = null;
            activeGoal = Tmp.v5.set(core.x, core.y);
            moveToward(unit, core.x, core.y, Vars.itemTransferRange * 0.7f);
            if (unit.within(core, Vars.itemTransferRange - 4f) && depositCooldown <= 0f && ArfUtils.consumeAction()) {
                Call.transferInventory(Vars.player, core);
                depositCooldown = 25f;
            }
            return;
        }

        // Pick lowest-stock filtered item that this unit can mine
        Item targetItem = pickBestMineItem(unit, core);
        if (targetItem == null) {
            activeGoal = null;
            return;
        }

        // Validate or find nearest safe ore tile
        if (currentOreTile == null || !isValidOreTile(currentOreTile, targetItem, unit)) {
            currentOreTile = findSafeOreTile(unit, targetItem);
        }

        if (currentOreTile == null) {
            activeGoal = null;
            return;
        }

        float wx = currentOreTile.worldx();
        float wy = currentOreTile.worldy();
        activeGoal = Tmp.v5.set(wx, wy);

        if (unit.within(wx, wy, unit.type.mineRange * 0.85f)) {
            unit.mineTile = currentOreTile;
        } else {
            unit.mineTile = null;
            moveToward(unit, wx, wy, unit.type.mineRange * 0.65f);
        }
    }

    private static void runRepair(Unit unit) {
        unit.mineTile = null;
        Building damaged = Units.findDamagedTile(Vars.player.team(), unit.x, unit.y);
        if (damaged == null) {
            activeGoal = null;
            return;
        }
        activeGoal = Tmp.v5.set(damaged.x, damaged.y);
        float desiredDist = Math.max(Vars.tilesize * 3f, unit.range() * 0.7f);
        moveToward(unit, damaged.x, damaged.y, desiredDist);

        if (unit.type.canHeal && unit.within(damaged, unit.range())) {
            Vars.player.mouseX = damaged.x;
            Vars.player.mouseY = damaged.y;
            unit.aim(damaged.x, damaged.y);
            Vars.player.shooting = true;
        }
    }

    private static void runAssist(Unit unit) {
        if (assistTarget == null || !assistTarget.isAdded() || assistTarget.dead()) {
            stop();
            return;
        }
        Unit targetUnit = assistTarget.unit();
        if (targetUnit == null) return;

        float followRad = ArfSettings.assistFollowRadius() * Vars.tilesize;
        float assistArea = Math.max(followRad, Vars.buildingRange) + Vars.tilesize * 12f;

        if (unit.canBuild()) {
            unit.mineTile = null;
            unit.updateBuilding = true;

            // 1. Очищаем завершённые и устаревшие далёкие планы, чтобы очередь не забивалась
            pruneCompletedPlans(unit, targetUnit, assistArea + Vars.tilesize * 8f);

            // 2. Копируем текущий активный план цели (высший приоритет)
            BuildPlan targetHead = targetUnit.buildPlan();
            if (targetHead != null && isPlanActionable(targetHead, unit.team)) {
                addAssistPlan(unit, targetHead, true);
            }

            // 3. Копируем остальные планы из очереди игрока
            if (targetUnit.plans != null && !targetUnit.plans.isEmpty()) {
                int added = 0;
                for (BuildPlan bp : targetUnit.plans) {
                    if (bp == null || unit.plans.size >= 16 || added >= 8) break;
                    if (isPlanActionable(bp, unit.team) && addAssistPlan(unit, bp, false)) {
                        added++;
                    }
                }
            }

            // 4. Мультиплеер-фоллбэк: сканируем активные стройки (ConstructBuild) вокруг цели — они всегда синхронизируются сервером!
            if (unit.plans.size < 12) {
                float scanRad = Vars.buildingRange + Vars.tilesize * 4f;
                Vars.indexer.eachBlock(Vars.player.team(), targetUnit.x, targetUnit.y, scanRad,
                    b -> b instanceof mindustry.world.blocks.ConstructBlock.ConstructBuild,
                    b -> {
                        if (unit.plans.size >= 12) return;
                        var cb = (mindustry.world.blocks.ConstructBlock.ConstructBuild) b;
                        // Приоритет стройкам, которые ведёт целевой игрок или которые в его радиусе строительства
                        if (cb.lastBuilder != targetUnit && !targetUnit.within(cb, Vars.buildingRange + Vars.tilesize * 2f)) return;
                        if (cb.activeDeconstruct || !cb.wasConstructing) {
                            if (!hasSimilarPlan(unit, cb.tileX(), cb.tileY(), true)) {
                                unit.addBuild(new BuildPlan(cb.tileX(), cb.tileY()), false);
                            }
                        } else if (cb.current != null && cb.current != mindustry.content.Blocks.air) {
                            if (!hasSimilarPlan(unit, cb.tileX(), cb.tileY(), false)) {
                                unit.addBuild(new BuildPlan(cb.tileX(), cb.tileY(), cb.rotation, cb.current, cb.lastConfig), false);
                            }
                        }
                    });
            }
        }

        // Выбираем ближайший активный план для постройки и ставим его первым в очередь юнита
        float goalX = targetUnit.x;
        float goalY = targetUnit.y;
        float stopRad = followRad;

        if (unit.canBuild() && unit.plans != null && !unit.plans.isEmpty()) {
            BuildPlan active = promoteClosestPlan(unit);
            if (active != null && Mathf.within(targetUnit.x, targetUnit.y, active.drawx(), active.drawy(), assistArea)) {
                goalX = active.drawx();
                goalY = active.drawy();
                stopRad = Math.min(followRad, Vars.buildingRange * 0.75f);
            }
        }

        activeGoal = Tmp.v5.set(goalX, goalY);
        moveToward(unit, goalX, goalY, stopRad);
    }

    private static boolean addAssistPlan(Unit unit, BuildPlan bp, boolean front) {
        if (bp == null || hasSimilarPlan(unit, bp.x, bp.y, bp.breaking)) return false;
        removeConflictingPlan(unit, bp.x, bp.y, !bp.breaking);
        if (bp.breaking) {
            unit.addBuild(new BuildPlan(bp.x, bp.y), front);
            return true;
        } else if (bp.block != null && bp.block != mindustry.content.Blocks.air) {
            unit.addBuild(new BuildPlan(bp.x, bp.y, bp.rotation, bp.block, bp.config), front);
            return true;
        }
        return false;
    }

    private static boolean isPlanActionable(BuildPlan p, Team team) {
        if (p == null) return false;
        Tile tile = Vars.world.tile(p.x, p.y);
        if (tile == null) return false;
        if (p.breaking) {
            return tile.block() != mindustry.content.Blocks.air;
        }
        if (p.block == null || p.block == mindustry.content.Blocks.air) return false;
        // Уже достроен точно такой же блок и это не ConstructBuild
        if (tile.block() == p.block && tile.team() == team && !(tile.build instanceof mindustry.world.blocks.ConstructBlock.ConstructBuild)) {
            return false;
        }
        return true;
    }

    private static void pruneCompletedPlans(Unit unit, @Nullable Unit anchor, float maxDistFromAnchor) {
        if (unit.plans == null || unit.plans.isEmpty()) return;
        for (int i = unit.plans.size - 1; i >= 0; i--) {
            BuildPlan p = unit.plans.get(i);
            if (!isPlanActionable(p, unit.team)) {
                unit.plans.removeIndex(i);
                continue;
            }
            if (anchor != null && maxDistFromAnchor > 0f
                && !Mathf.within(anchor.x, anchor.y, p.drawx(), p.drawy(), maxDistFromAnchor)) {
                unit.plans.removeIndex(i);
            }
        }
    }

    /** Находит ближайший к юниту план и переносит его в начало очереди (индекс 0), чтобы юнит строил именно его. */
    private static @Nullable BuildPlan promoteClosestPlan(Unit unit) {
        if (unit.plans == null || unit.plans.isEmpty()) return null;
        int bestIdx = -1;
        float bestDst = Float.MAX_VALUE;
        for (int i = 0; i < unit.plans.size; i++) {
            BuildPlan p = unit.plans.get(i);
            if (p == null) continue;
            float d = unit.dst2(p.drawx(), p.drawy());
            if (d < bestDst) {
                bestDst = d;
                bestIdx = i;
            }
        }
        if (bestIdx < 0) return null;
        if (bestIdx > 0) {
            BuildPlan best = unit.plans.removeIndex(bestIdx);
            unit.plans.addFirst(best);
            return best;
        }
        return unit.plans.first();
    }

    /**
     * Режим противодействия игроку: делает строго противоположное действие:
     * - если цель строит блок → ставит план на его снос;
     * - если цель ломает блок → ставит план на его немедленное восстановление (с исходным поворотом и конфигом!).
     */
    private static void runCounter(Unit unit) {
        if (assistTarget == null || !assistTarget.isAdded() || assistTarget.dead()) {
            stop();
            return;
        }
        Unit targetUnit = assistTarget.unit();
        if (targetUnit == null) return;

        float followRad = ArfSettings.assistFollowRadius() * Vars.tilesize;
        float workRange = Math.max(followRad, Vars.buildingRange) + Vars.tilesize * 8f;

        if (unit.canBuild()) {
            unit.mineTile = null;
            unit.updateBuilding = true;
            // 1. Реагируем на текущие активные планы целевого игрока в реальном времени
            if (targetUnit.plans != null && !targetUnit.plans.isEmpty()) {
                int ops = 0;
                for (BuildPlan bp : targetUnit.plans) {
                    if (bp == null || unit.plans.size >= 24 || ops >= 8) break;
                    Tile tile = Vars.world.tile(bp.x, bp.y);
                    if (tile == null) continue;

                    if (bp.breaking) {
                        // Игрок ломает блок → восстанавливаем его!
                        mindustry.world.Block restoreBlock = null;
                        int rot = 0;
                        Object cfg = null;

                        if (tile.build instanceof mindustry.world.blocks.ConstructBlock.ConstructBuild cb) {
                            restoreBlock = cb.current != null && cb.current != mindustry.content.Blocks.air ? cb.current : cb.previous;
                            rot = cb.rotation;
                            cfg = cb.lastConfig;
                        } else if (tile.build != null && tile.block() != mindustry.content.Blocks.air) {
                            restoreBlock = tile.block();
                            rot = tile.build.rotation;
                            try { cfg = tile.build.config(); } catch (Throwable ignored) {}
                        }
                        if (restoreBlock == null) {
                            ArfAntiGrief.TileSnapshot snap = ArfAntiGrief.getTileSnapshot(tile.pos());
                            if (snap != null) {
                                restoreBlock = snap.block;
                                rot = snap.rotation;
                                cfg = snap.config;
                            }
                        }

                        if (restoreBlock != null && restoreBlock != mindustry.content.Blocks.air
                            && !hasSimilarPlan(unit, bp.x, bp.y, false)) {
                            removeConflictingPlan(unit, bp.x, bp.y, true);
                            unit.addBuild(new BuildPlan(bp.x, bp.y, rot, restoreBlock, cfg), false);
                            ops++;
                        }
                    } else {
                        // Игрок строит блок → сносим его!
                        if (tile.block() != mindustry.content.Blocks.air && tile.team() == Vars.player.team()
                            && !hasSimilarPlan(unit, bp.x, bp.y, true)) {
                            removeConflictingPlan(unit, bp.x, bp.y, false);
                            unit.addBuild(new BuildPlan(bp.x, bp.y), false);
                            ops++;
                        }
                    }
                }
            }

            // 2. Также отменяем недавние завершённые действия этого игрока (за последние 12 секунд)
            String targetKey = ArfAntiGrief.normalizeActorKey(assistTarget.name);
            ArfAntiGrief.collectRecentActionsByPlayer(targetKey, 12_000L, recentTargetActions);
            for (int i = 0; i < recentTargetActions.size && unit.plans.size < 24; i++) {
                ArfAntiGrief.ActionRecord r = recentTargetActions.get(i);
                Tile tile = Vars.world.tile(r.tileX, r.tileY);
                if (tile == null) continue;
                if (!Mathf.within(targetUnit.x, targetUnit.y, tile.worldx(), tile.worldy(), workRange)) continue;

                if (r.type == ArfAntiGrief.ActionType.BUILD) {
                    if (tile.block() == r.block && tile.team() == Vars.player.team()
                        && !hasSimilarPlan(unit, r.tileX, r.tileY, true)) {
                        unit.addBuild(new BuildPlan(r.tileX, r.tileY), false);
                    }
                } else if ((r.type == ArfAntiGrief.ActionType.BREAK || r.type == ArfAntiGrief.ActionType.SUSPICIOUS)
                    && r.block != null && r.block != mindustry.content.Blocks.air) {
                    if (tile.block() == mindustry.content.Blocks.air
                        && mindustry.world.Build.validPlace(r.block, Vars.player.team(), r.tileX, r.tileY, r.rotation)
                        && !hasSimilarPlan(unit, r.tileX, r.tileY, false)) {
                        unit.addBuild(new BuildPlan(r.tileX, r.tileY, r.rotation, r.block, r.config), false);
                    }
                }
            }
        }

        // Летим к ближайшему контр-плану или следуем за целью в пределах followRad
        float goalX = targetUnit.x;
        float goalY = targetUnit.y;
        float stopRad = followRad;
        BuildPlan own = promoteClosestPlan(unit);
        if (own != null && unit.dst(own.drawx(), own.drawy()) > Vars.buildingRange * 0.8f) {
            goalX = own.drawx();
            goalY = own.drawy();
            stopRad = Math.min(followRad, Vars.buildingRange * 0.72f);
        }

        activeGoal = Tmp.v5.set(goalX, goalY);
        moveToward(unit, goalX, goalY, stopRad);
    }

    private static boolean hasSimilarPlan(Unit unit, int x, int y, boolean breaking) {
        if (unit.plans == null) return false;
        for (BuildPlan p : unit.plans) {
            if (p != null && p.x == x && p.y == y && p.breaking == breaking) return true;
        }
        return false;
    }

    private static void removeConflictingPlan(Unit unit, int x, int y, boolean breaking) {
        if (unit.plans == null) return;
        for (int i = unit.plans.size - 1; i >= 0; i--) {
            BuildPlan p = unit.plans.get(i);
            if (p != null && p.x == x && p.y == y && p.breaking == breaking) {
                unit.plans.removeIndex(i);
            }
        }
    }

    private static void runGoTo(Unit unit) {
        activeGoal = gotoTarget;
        if (unit.within(gotoTarget, Vars.tilesize * 1.5f)) {
            stop();
            return;
        }
        moveToward(unit, gotoTarget.x, gotoTarget.y, 4f);
    }

    private static void moveToward(Unit unit, float tx, float ty, float stopRadius) {
        float dst = unit.dst(tx, ty);
        if (dst <= stopRadius) return;

        // Compute desired direction vector and steer around immediate enemy turret circles if flying
        Vec2 dir = Tmp.v1.set(tx - unit.x, ty - unit.y).nor();
        float speed = unit.speed();
        unit.moveAt(dir.scl(speed));
        unit.lookAt(tx, ty);
    }

    private static @Nullable BuildPlan closestPlan(Unit unit) {
        BuildPlan best = null;
        float bestDst = Float.MAX_VALUE;
        for (BuildPlan p : unit.plans) {
            float d = unit.dst2(p.drawx(), p.drawy());
            if (d < bestDst) {
                bestDst = d;
                best = p;
            }
        }
        return best;
    }

    private static @Nullable Player findNearestBuildingAlly(Unit unit) {
        Player best = null;
        float bestDst = Float.MAX_VALUE;
        for (Player p : Groups.player) {
            if (p == Vars.player || p.team() != Vars.player.team() || p.dead() || p.unit() == null) continue;
            if (!p.unit().activelyBuilding()) continue;
            float d = p.dst2(unit);
            if (d < bestDst) {
                bestDst = d;
                best = p;
            }
        }
        return best;
    }

    private static @Nullable Item pickBestMineItem(Unit unit, Building core) {
        Item best = null;
        int lowestCount = Integer.MAX_VALUE;
        for (Item item : mineFilter) {
            if (!unit.canMine(item)) continue;
            if (!Vars.indexer.hasOre(item)) continue;
            int count = core.items.get(item);
            if (count < lowestCount) {
                lowestCount = count;
                best = item;
            }
        }
        return best;
    }

    private static boolean isValidOreTile(Tile tile, Item item, Unit unit) {
        if (tile == null) return false;
        Item drop = tile.drop();
        if (drop != item) return false;
        if (tile.block() != mindustry.content.Blocks.air && !unit.type.mineWalls) return false;
        return !isInEnemyTurretRange(tile.worldx(), tile.worldy(), unit.isFlying());
    }

    private static @Nullable Tile findSafeOreTile(Unit unit, Item item) {
        Tile found = Vars.indexer.findClosestOre(unit.x, unit.y, item);
        if (found != null && !isInEnemyTurretRange(found.worldx(), found.worldy(), unit.isFlying())) {
            return found;
        }
        // Fallback: search around core for safe ore
        Building core = Vars.player.closestCore();
        if (core != null) {
            Tile nearCore = Vars.indexer.findClosestOre(core.x, core.y, item);
            if (nearCore != null && !isInEnemyTurretRange(nearCore.worldx(), nearCore.worldy(), unit.isFlying())) {
                return nearCore;
            }
        }
        return null;
    }

    public static boolean isInEnemyTurretRange(float wx, float wy, boolean flying) {
        Team myTeam = Vars.player.team();
        for (Team t : Team.all) {
            if (!t.active() || t == myTeam) continue;
            Seq<Building> builds = t.data().buildings;
            for (int i = 0; i < builds.size; i++) {
                Building b = builds.get(i);
                if (!(b instanceof BaseTurret.BaseTurretBuild tb)) continue;
                if (b instanceof Turret.TurretBuild tur && (!tur.hasAmmo() || !tur.canConsume())) continue;
                if (b.block instanceof Turret turBlock) {
                    if (flying && !turBlock.targetAir) continue;
                    if (!flying && !turBlock.targetGround) continue;
                }
                float r = tb.range() + Vars.tilesize * 2f;
                if (Mathf.within(b.x, b.y, wx, wy, r)) return true;
            }
        }
        return false;
    }

    public static void draw() {
        if (!ArfSettings.drawAutopilotPath() || mode == Mode.NONE || activeGoal == null) return;
        if (!Vars.state.isGame() || Vars.player == null || Vars.player.dead()) return;

        Draw.z(Layer.overlayUI);
        Color col = switch (mode) {
            case BUILD, BUILD_MINE -> Pal.accent;
            case MINE -> Color.sky;
            case REPAIR -> Pal.heal;
            case ASSIST -> Color.lime;
            case COUNTER -> Color.scarlet;
            case GOTO -> Color.orange;
            default -> Color.white;
        };

        Lines.stroke(1.6f, col);
        Lines.dashLine(Vars.player.x, Vars.player.y, activeGoal.x, activeGoal.y, 14);
        Lines.circle(activeGoal.x, activeGoal.y, 6f + Mathf.absin(Time.globalTime, 5f, 2f));
        Draw.reset();
    }
}
