package clientarf.features;

import arc.Core;
import arc.input.KeyCode;
import arc.math.geom.Point2;
import arc.math.geom.Vec2;
import arc.struct.Seq;
import arc.util.Time;
import clientarf.core.ArfSettings;
import mindustry.Vars;
import mindustry.content.Blocks;
import mindustry.core.World;
import mindustry.entities.units.BuildPlan;
import mindustry.game.Team;
import mindustry.gen.Building;
import mindustry.gen.Unit;
import mindustry.input.Binding;
import mindustry.input.DesktopInput;
import mindustry.input.PlaceMode;
import mindustry.input.Placement;
import mindustry.world.Block;
import mindustry.world.blocks.distribution.ItemBridge;
import mindustry.world.blocks.distribution.Junction;
import mindustry.world.blocks.distribution.OverflowGate;

/**
 * Умные режимы протягивания и расстановки логистики:
 * 1) Shift + ЛКМ с мостовым/фазовым конвейером или трубопроводом (ItemBridge):
 *    ставит мосты подряд в ряд, каждый подключается к самому дальнему возможному мосту в ряду,
 *    а все последние мосты в конце сходятся в самый последний мост.
 * 2) Угловой перекрёсток → Инвертированный избыточный шлюз (Blocks.underflowGate):
 *    если с перекрёстком в руке начать протягивание от уже стоящего (или запланированного) перекрёстка
 *    перпендикулярно существующему ряду перекрёстков/шлюзов (или сделать поворот на 90°),
 *    угловой перекрёсток автоматически заменяется на инвертированный избыточный шлюз.
 */
public final class ArfSmartPlacement {
    private static final int MAX_LINE_LEN = 100;
    private static final long SHIFT_RELEASE_GRACE_MS = 180L;

    private static boolean wasWeaveActive = false;
    private static long lastShiftDownMs = 0L;

    private static Block lastBlock = null;
    private static int lastSx = Integer.MIN_VALUE;
    private static int lastSy = Integer.MIN_VALUE;
    private static int lastCx = Integer.MIN_VALUE;
    private static int lastCy = Integer.MIN_VALUE;
    private static boolean lastDiag = false;
    private static boolean lastCustomMode = false;

    private ArfSmartPlacement() {}

    public static void reset() {
        wasWeaveActive = false;
        lastShiftDownMs = 0L;
        clearSignature();
    }

    private static void clearSignature() {
        lastBlock = null;
        lastSx = Integer.MIN_VALUE;
        lastSy = Integer.MIN_VALUE;
        lastCx = Integer.MIN_VALUE;
        lastCy = Integer.MIN_VALUE;
        lastDiag = false;
        lastCustomMode = false;
    }

    /** Вызывается в Trigger.update (ДО DesktopInput.update) — гарантирует подмену планов даже в кадр отпускания ЛКМ. */
    public static void onUpdate() {
        process(false);
    }

    /** Вызывается в Trigger.preDraw (ПОСЛЕ DesktopInput.update, ДО отрисовки) — гарантирует мгновенный превью на 1-м кадре клика. */
    public static void onPreDraw() {
        process(true);
    }

    private static void process(boolean isPreDraw) {
        if (!Vars.state.isGame() || Vars.player == null || Vars.world == null || Vars.control == null) {
            reset();
            return;
        }
        if (!(Vars.control.input instanceof DesktopInput di)) {
            return;
        }

        if (di.mode != PlaceMode.placing || di.block == null) {
            if (wasWeaveActive || lastCustomMode) {
                wasWeaveActive = false;
                clearSignature();
            }
            return;
        }

        // 1. Плетёная цепочка мостов при Shift + ЛКМ
        if (ArfSettings.bridgeWeave && di.block instanceof ItemBridge bridge) {
            handleBridgeWeave(di, bridge, isPreDraw);
            return;
        }

        // 2. Угловой перекрёсток → инвертированный избыточный шлюз
        if (ArfSettings.junctionCornerGate && di.block == Blocks.junction) {
            handleJunctionCorner(di);
            return;
        }

        if (wasWeaveActive || lastCustomMode) {
            wasWeaveActive = false;
            clearSignature();
        }
    }

    private static void handleBridgeWeave(DesktopInput di, ItemBridge bridge, boolean isPreDraw) {
        boolean shiftNow = Core.input.shift();
        if (shiftNow) {
            lastShiftDownMs = Time.millis();
        }
        boolean releasingSelect = !isPreDraw && Core.input.keyRelease(Binding.select);
        boolean shiftJustReleased = Core.input.keyRelease(KeyCode.shiftLeft) || Core.input.keyRelease(KeyCode.shiftRight);
        boolean weaveNow = shiftNow || (wasWeaveActive && releasingSelect && (shiftJustReleased || Time.timeSinceMillis(lastShiftDownMs) <= SHIFT_RELEASE_GRACE_MS));

        if (!weaveNow) {
            if (wasWeaveActive) {
                wasWeaveActive = false;
                clearSignature();
                // Возвращаем ванильную расстановку мостов немедленно
                di.lastLineX = Integer.MIN_VALUE;
                di.lastLineY = Integer.MIN_VALUE;
            }
            return;
        }

        int sx = di.selectX;
        int sy = di.selectY;
        Vec2 world = Core.input.mouseWorld(di.getMouseX(), di.getMouseY());
        int cx = World.toTile(world.x - bridge.offset);
        int cy = World.toTile(world.y - bridge.offset);
        boolean diag = Core.input.keyDown(Binding.diagonalPlacement);

        boolean changed = !wasWeaveActive || !lastCustomMode || lastBlock != bridge
            || sx != lastSx || sy != lastSy || cx != lastCx || cy != lastCy || diag != lastDiag
            || di.linePlans.isEmpty();

        if (changed) {
            Seq<Point2> raw = diag
                ? Placement.pathfindLine(false, sx, sy, cx, cy)
                : Placement.normalizeLine(sx, sy, cx, cy);

            Seq<BuildPlan> woven = new Seq<>(Math.min(raw.size, MAX_LINE_LEN));
            int limit = Math.min(raw.size, MAX_LINE_LEN);
            for (int i = 0; i < limit; i++) {
                Point2 pt = raw.get(i);
                if (pt.x < 0 || pt.y < 0 || pt.x >= Vars.world.width() || pt.y >= Vars.world.height()) continue;
                if (di.validPlace(pt.x, pt.y, bridge, 0, null, true)) {
                    woven.add(makePlan(pt.x, pt.y, 0, bridge));
                }
            }

            // Каждый мост подключается к самому дальнему возможному мосту в ряду;
            // оставшиеся последние мосты автоматически сходятся в самый последний мост.
            for (int i = 0; i < woven.size; i++) {
                BuildPlan p = woven.get(i);
                p.config = null;
                for (int j = woven.size - 1; j > i; j--) {
                    BuildPlan target = woven.get(j);
                    if (bridge.positionsValid(p.x, p.y, target.x, target.y)) {
                        p.config = new Point2(target.x - p.x, target.y - p.y);
                        break;
                    }
                }
            }

            di.linePlans.clear();
            di.linePlans.addAll(woven);

            lastBlock = bridge;
            lastSx = sx;
            lastSy = sy;
            lastCx = cx;
            lastCy = cy;
            lastDiag = diag;
            lastCustomMode = true;
            wasWeaveActive = true;
        }

        // Синхронизируем lastLineX/Y, чтобы DesktopInput не перезатёр наш плетёный ряд ванильным updateLine
        di.lastLineX = cx;
        di.lastLineY = cy;
    }

    private static void handleJunctionCorner(DesktopInput di) {
        if (Vars.state.rules.isBanned(Blocks.underflowGate) || !Blocks.underflowGate.unlockedNow()) {
            return;
        }

        int sx = di.selectX;
        int sy = di.selectY;
        Vec2 world = Core.input.mouseWorld(di.getMouseX(), di.getMouseY());
        int cx = World.toTile(world.x - Blocks.junction.offset);
        int cy = World.toTile(world.y - Blocks.junction.offset);
        boolean diag = Core.input.keyDown(Binding.diagonalPlacement);

        boolean changed = !lastCustomMode || lastBlock != Blocks.junction
            || sx != lastSx || sy != lastSy || cx != lastCx || cy != lastCy || diag != lastDiag
            || di.linePlans.isEmpty();

        if (changed) {
            Seq<Point2> raw = diag
                ? Placement.pathfindLine(false, sx, sy, cx, cy)
                : Placement.normalizeLine(sx, sy, cx, cy);

            int limit = Math.min(raw.size, MAX_LINE_LEN);
            Seq<BuildPlan> plans = new Seq<>(limit);
            for (int i = 0; i < limit; i++) {
                Point2 pt = raw.get(i);
                if (pt.x < 0 || pt.y < 0 || pt.x >= Vars.world.width() || pt.y >= Vars.world.height()) continue;
                plans.add(makePlan(pt.x, pt.y, 0, Blocks.junction));
            }

            if (plans.size >= 2) {
                Team team = Vars.player.team();

                // 1) Старт на уже стоящем (или запланированном) перекрёстке с поворотом 90° от существующего ряда
                BuildPlan p0 = plans.get(0);
                BuildPlan p1 = plans.get(1);
                if (hasJunctionAt(p0.x, p0.y, team)) {
                    int dx = Integer.signum(p1.x - p0.x);
                    int dy = Integer.signum(p1.y - p0.y);
                    if ((dx != 0) ^ (dy != 0)) {
                        int perpX = -dy;
                        int perpY = dx;
                        if (hasJunctionOrGateAt(p0.x + perpX, p0.y + perpY, team)
                            || hasJunctionOrGateAt(p0.x - perpX, p0.y - perpY, team)) {
                            plans.set(0, makePlan(p0.x, p0.y, 0, Blocks.underflowGate));
                        }
                    }
                }

                // 2) Внутренние повороты на 90° при Г-образном протягивании (Ctrl / диагональный режим)
                for (int k = 1; k < plans.size - 1; k++) {
                    BuildPlan prev = plans.get(k - 1);
                    BuildPlan cur = plans.get(k);
                    BuildPlan next = plans.get(k + 1);
                    int dx1 = Integer.signum(cur.x - prev.x);
                    int dy1 = Integer.signum(cur.y - prev.y);
                    int dx2 = Integer.signum(next.x - cur.x);
                    int dy2 = Integer.signum(next.y - cur.y);
                    boolean step1Ortho = (dx1 != 0) ^ (dy1 != 0);
                    boolean step2Ortho = (dx2 != 0) ^ (dy2 != 0);
                    if (step1Ortho && step2Ortho && (dx1 * dx2 + dy1 * dy2 == 0)) {
                        plans.set(k, makePlan(cur.x, cur.y, 0, Blocks.underflowGate));
                    }
                }
            }

            di.linePlans.clear();
            di.linePlans.addAll(plans);

            lastBlock = Blocks.junction;
            lastSx = sx;
            lastSy = sy;
            lastCx = cx;
            lastCy = cy;
            lastDiag = diag;
            lastCustomMode = true;
            wasWeaveActive = false;
        }

        di.lastLineX = cx;
        di.lastLineY = cy;
    }

    private static BuildPlan makePlan(int x, int y, int rotation, Block block) {
        BuildPlan plan = new BuildPlan(x, y, rotation, block, block.nextConfig());
        plan.animScale = 1f;
        return plan;
    }

    private static boolean hasJunctionAt(int x, int y, Team team) {
        Building b = Vars.world.build(x, y);
        if (b != null && b.team == team && b.block instanceof Junction) {
            return true;
        }
        Unit unit = Vars.player != null ? Vars.player.unit() : null;
        if (unit != null && unit.plans != null) {
            for (int i = 0; i < unit.plans.size; i++) {
                BuildPlan p = unit.plans.get(i);
                if (p != null && !p.breaking && p.x == x && p.y == y && p.block instanceof Junction) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean hasJunctionOrGateAt(int x, int y, Team team) {
        if (x < 0 || y < 0 || x >= Vars.world.width() || y >= Vars.world.height()) return false;
        Building b = Vars.world.build(x, y);
        if (b != null && b.team == team && (b.block instanceof Junction || b.block instanceof OverflowGate)) {
            return true;
        }
        Unit unit = Vars.player != null ? Vars.player.unit() : null;
        if (unit != null && unit.plans != null) {
            for (int i = 0; i < unit.plans.size; i++) {
                BuildPlan p = unit.plans.get(i);
                if (p != null && !p.breaking && p.x == x && p.y == y
                    && (p.block instanceof Junction || p.block instanceof OverflowGate)) {
                    return true;
                }
            }
        }
        return false;
    }
}
