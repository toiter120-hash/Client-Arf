package clientarf.features;

import arc.Core;
import arc.graphics.Color;
import arc.graphics.g2d.Draw;
import arc.graphics.g2d.Font;
import arc.graphics.g2d.Lines;
import arc.math.Mathf;
import arc.math.geom.Vec2;
import arc.struct.Seq;
import arc.util.Align;
import arc.util.Time;
import arc.util.Tmp;
import clientarf.core.ArfUtils;
import mindustry.Vars;
import mindustry.gen.BlockUnitUnit;
import mindustry.gen.Unit;
import mindustry.graphics.Layer;
import mindustry.input.DesktopInput;
import mindustry.ui.Fonts;
import mindustry.world.Tile;

import java.util.Arrays;

/**
 * Прямое движение юнита в выбранную точку по клавише Z:
 * - Воздушный юнит (или взлетевший мех) летит напрямую на полной скорости.
 * - Наземный / шагающий / морской юнит строит маршрут A* с учётом реального радиуса хитбокса,
 *   сильным штрафом за близость к стенам (держится середины проходов, не трётся о стены),
 *   строгим сглаживанием без задевания углов и живым отталкиванием от стенок при поворотах.
 * - Игнорирует все автопилоты, блокировки свободной камеры, Анти-АФК, «Без скольжения» и торможение DesktopInput.
 */
public final class ArfDirectMove {
    private static final int MAX_ASTAR_EXPANSIONS = 40000;
    private static final int[] DX = {1, -1, 0, 0, 1, 1, -1, -1};
    private static final int[] DY = {0, 0, 1, -1, 1, -1, 1, -1};
    private static final float[] STEP_COST = {1f, 1f, 1f, 1f, 1.4142f, 1.4142f, 1.4142f, 1.4142f};

    private static boolean active = false;
    private static float targetX = 0f;
    private static float targetY = 0f;
    private static int activeUnitId = -1;
    private static boolean lastFlying = false;

    private static final Seq<Vec2> waypoints = new Seq<>();
    private static int wpIndex = 0;

    // Детектор застревания для авто-перестроения пути у наземных юнитов
    private static float stuckTimer = 0f;
    private static float lastCheckX = 0f;
    private static float lastCheckY = 0f;
    private static int repathAttempts = 0;

    // Переиспользуемые буферы A*
    private static int cachedW = 0;
    private static int cachedH = 0;
    private static float[] gScore;
    private static int[] cameFrom;
    private static int[] visitedStamp;
    private static int[] closedStamp;
    private static int stampCounter = 1;

    // Бинарная куча для A*
    private static int[] heapNodes = new int[4096];
    private static float[] heapF = new float[4096];
    private static int heapSize = 0;

    private ArfDirectMove() {}

    public static boolean isActive() {
        return active;
    }

    public static void reset() {
        active = false;
        activeUnitId = -1;
        waypoints.clear();
        wpIndex = 0;
        stuckTimer = 0f;
        repathAttempts = 0;
    }

    public static void stop(boolean notify) {
        if (!active) return;
        active = false;
        activeUnitId = -1;
        waypoints.clear();
        wpIndex = 0;
        stuckTimer = 0f;
        repathAttempts = 0;
        if (Vars.player != null && !Vars.player.dead() && Vars.player.unit() != null) {
            Vars.player.unit().vel.setZero();
        }
        if (notify) {
            ArfUtils.toast("[lightgray]Движение (Z): [scarlet]остановлено");
        }
    }

    /** Вызывается при нажатии Z — отправляет юнита к курсору (повторное Z по цели/юниту отменяет). */
    public static void triggerAtCursor() {
        if (!Vars.state.isGame() || Vars.world == null || Vars.player == null || Vars.player.dead()) return;
        Unit unit = Vars.player.unit();
        if (unit == null || unit.dead() || unit instanceof BlockUnitUnit) {
            ArfUtils.toast("[scarlet]Движение (Z): текущий юнит не может двигаться");
            return;
        }

        float wx = Mathf.clamp(Core.input.mouseWorldX(), 4f, Math.max(8f, Vars.world.unitWidth() - 4f));
        float wy = Mathf.clamp(Core.input.mouseWorldY(), 4f, Math.max(8f, Vars.world.unitHeight() - 4f));

        if (active && (Mathf.dst(wx, wy, targetX, targetY) < Vars.tilesize * 2.5f
            || Mathf.dst(wx, wy, unit.x, unit.y) < Math.max(Vars.tilesize * 2f, unit.hitSize))) {
            stop(true);
            return;
        }

        startToWorld(unit, wx, wy);
    }

    public static void startToWorld(Unit unit, float wx, float wy) {
        if (unit == null || unit.dead() || Vars.world == null) return;

        targetX = wx;
        targetY = wy;
        activeUnitId = unit.id;
        lastFlying = unit.isFlying();
        stuckTimer = 0f;
        lastCheckX = unit.x;
        lastCheckY = unit.y;
        repathAttempts = 0;

        int goalTx = Mathf.clamp(Mathf.round(wx / Vars.tilesize), 0, Vars.world.width() - 1);
        int goalTy = Mathf.clamp(Mathf.round(wy / Vars.tilesize), 0, Vars.world.height() - 1);

        if (unit.isFlying()) {
            waypoints.clear();
            waypoints.add(new Vec2(wx, wy));
            wpIndex = 0;
            active = true;
            ArfUtils.toast("[#7dd3fc]Полёт (Z) → (" + goalTx + ", " + goalTy + ")");
            return;
        }

        if (buildGroundPath(unit, goalTx, goalTy, wx, wy)) {
            active = true;
            ArfUtils.toast("[lime]Путь (Z) → (" + goalTx + ", " + goalTy + ") [lightgray](" + waypoints.size + " точек)");
        } else {
            active = false;
            waypoints.clear();
            ArfUtils.toast("[scarlet]Путь (Z) до (" + goalTx + ", " + goalTy + ") не найден");
        }
    }

    /** Вызывается в Trigger.update (ДО Groups.unit.update). */
    public static void update() {
        if (!active) return;
        if (!Vars.state.isGame() || Vars.state.isPaused() || Vars.player == null || Vars.player.dead()) {
            reset();
            return;
        }

        Unit unit = Vars.player.unit();
        if (unit == null || unit.dead() || unit instanceof BlockUnitUnit) {
            reset();
            return;
        }

        if (unit.id != activeUnitId || unit.isFlying() != lastFlying) {
            startToWorld(unit, targetX, targetY);
            if (!active) return;
        }

        if (wpIndex >= waypoints.size) {
            finishArrival(unit);
            return;
        }

        // Плавное продвижение по точкам + lookahead, чтобы не тормозить на углах
        while (wpIndex < waypoints.size) {
            Vec2 wp = waypoints.get(wpIndex);
            boolean isFinal = (wpIndex == waypoints.size - 1);
            float arriveRadius = isFinal
                ? Math.max(5f, unit.hitSize * 0.45f)
                : Math.max(10f, unit.hitSize * 0.9f);
            if (unit.within(wp.x, wp.y, arriveRadius)) {
                wpIndex++;
                continue;
            }
            // Если следующая точка уже в чистой прямой видимости с запасом от стен — срезаем без остановки
            if (!isFinal && wpIndex + 1 < waypoints.size && !unit.isFlying()) {
                Vec2 next = waypoints.get(wpIndex + 1);
                int ux = Mathf.clamp(unit.tileX(), 0, Vars.world.width() - 1);
                int uy = Mathf.clamp(unit.tileY(), 0, Vars.world.height() - 1);
                int nx = Mathf.clamp(Mathf.round(next.x / Vars.tilesize), 0, Vars.world.width() - 1);
                int ny = Mathf.clamp(Mathf.round(next.y / Vars.tilesize), 0, Vars.world.height() - 1);
                if (unit.within(wp.x, wp.y, Math.max(24f, unit.hitSize * 2f))
                    && hasSafeClearLine(unit, ux, uy, nx, ny, calcHardRadius(unit))) {
                    wpIndex++;
                    continue;
                }
            }
            break;
        }

        if (wpIndex >= waypoints.size) {
            finishArrival(unit);
            return;
        }

        applySteering(unit, true);

        // Детектор застревания у наземных юнитов
        if (!unit.isFlying()) {
            stuckTimer += Time.delta;
            if (stuckTimer >= 50f) {
                stuckTimer = 0f;
                float moved = Mathf.dst(unit.x, unit.y, lastCheckX, lastCheckY);
                lastCheckX = unit.x;
                lastCheckY = unit.y;

                if (moved < 5f) {
                    repathAttempts++;
                    int goalTx = Mathf.clamp(Mathf.round(targetX / Vars.tilesize), 0, Vars.world.width() - 1);
                    int goalTy = Mathf.clamp(Mathf.round(targetY / Vars.tilesize), 0, Vars.world.height() - 1);
                    if (repathAttempts > 3 || !buildGroundPath(unit, goalTx, goalTy, targetX, targetY)) {
                        ArfUtils.toast("[orange]Путь (Z): препятствие, движение остановлено");
                        stop(false);
                    }
                } else {
                    repathAttempts = 0;
                }
            }
        }
    }

    /**
     * Вызывается в Trigger.preDraw (ПОСЛЕ DesktopInput.update()), чтобы ванильное гашение скорости
     * при отпущенных WASD не тормозило юнита между кадрами.
     */
    public static void onPreDraw() {
        if (!active || !Vars.state.isGame() || Vars.state.isPaused() || Vars.player == null || Vars.player.dead()) return;
        Unit unit = Vars.player.unit();
        if (unit == null || unit.dead() || unit instanceof BlockUnitUnit) return;
        if (wpIndex >= waypoints.size) return;

        if (Vars.control != null && Vars.control.input instanceof DesktopInput di) {
            di.movement.setZero();
        }
        applySteering(unit, false);
    }

    private static void applySteering(Unit unit, boolean applyDrive) {
        if (wpIndex >= waypoints.size) return;
        Vec2 wp = waypoints.get(wpIndex);
        boolean isFinal = (wpIndex == waypoints.size - 1);

        float dx = wp.x - unit.x;
        float dy = wp.y - unit.y;
        float dist = Mathf.len(dx, dy);
        if (dist <= 0.01f) return;

        float dirX = dx / dist;
        float dirY = dy / dist;

        // Живое мягкое отталкивание от стен/углов для наземных и морских юнитов, чтобы не тереться о стенки
        if (!unit.isFlying() && !unit.type.allowLegStep && Vars.world != null) {
            float repX = 0f;
            float repY = 0f;
            float avoidDist = unit.hitSize * 0.55f + Vars.tilesize * 0.85f;
            int utx = unit.tileX();
            int uty = unit.tileY();
            int rTiles = Math.max(1, Mathf.ceil(avoidDist / Vars.tilesize));
            int w = Vars.world.width();
            int h = Vars.world.height();

            for (int oy = -rTiles; oy <= rTiles; oy++) {
                for (int ox = -rTiles; ox <= rTiles; ox++) {
                    if (ox == 0 && oy == 0) continue;
                    int tx = utx + ox;
                    int ty = uty + oy;
                    if (tx < 0 || ty < 0 || tx >= w || ty >= h) continue;
                    if (isSingleTilePassable(unit, tx, ty)) continue;

                    float tileWx = tx * Vars.tilesize;
                    float tileWy = ty * Vars.tilesize;
                    float rx = unit.x - tileWx;
                    float ry = unit.y - tileWy;
                    float d = Mathf.len(rx, ry);
                    if (d > 0.01f && d < avoidDist) {
                        float strength = (avoidDist - d) / avoidDist;
                        strength = strength * strength * 1.45f;
                        repX += (rx / d) * strength;
                        repY += (ry / d) * strength;
                    }
                }
            }

            if (Math.abs(repX) > 0.01f || Math.abs(repY) > 0.01f) {
                float combX = dirX + repX;
                float combY = dirY + repY;
                float combLen = Mathf.len(combX, combY);
                if (combLen > 0.05f) {
                    dirX = combX / combLen;
                    dirY = combY / combLen;
                }
            }
        }

        float maxSpd = Math.max(0.5f, unit.speed());
        float spd = isFinal ? Math.min(maxSpd, Math.max(0.45f, dist * 0.45f)) : maxSpd;
        Tmp.v1.set(dirX * spd, dirY * spd);

        if (unit.isFlying() || unit.type.omniMovement) {
            // Полный привод без торможения от DesktopInput
            unit.moveAt(Tmp.v1);
            if (applyDrive) {
                float accel = Math.max(0.25f, unit.type.accel * maxSpd * 1.5f);
                unit.vel.approachDelta(Tmp.v1, accel);
            }
            if (!Vars.player.shooting) {
                unit.lookAt(unit.x + dirX * 32f, unit.y + dirY * 32f);
            }
        } else {
            // Танки и корабли (не-omni): плавный поворот корпуса + полная тяга
            unit.movePref(Tmp.v1);
        }
    }

    private static void finishArrival(Unit unit) {
        int tx = Mathf.round(targetX / Vars.tilesize);
        int ty = Mathf.round(targetY / Vars.tilesize);
        active = false;
        activeUnitId = -1;
        waypoints.clear();
        wpIndex = 0;
        if (unit != null && !unit.dead()) {
            unit.vel.setZero();
        }
        ArfUtils.toast("[lime]Прибыл в точку (" + tx + ", " + ty + ")");
    }

    // ==================== A* ПОИСК ПУТИ С УЧЁТОМ ХИТБОКСА И ЗАЗОРА ОТ СТЕН ====================

    /** Жёсткий радиус клиренса в тайлах (0 для мелких, 1 для средних/крупных 15-23, 2 для 24-35, 3 для гигантов). */
    private static int calcHardRadius(Unit unit) {
        if (unit == null || unit.type == null || unit.type.allowLegStep) return 0;
        float half = unit.hitSize * 0.5f;
        if (half <= 7.0f) return 0;
        return Mathf.clamp(Mathf.ceil((half - 2.5f) / Vars.tilesize), 1, 3);
    }

    private static boolean buildGroundPath(Unit unit, int goalTx, int goalTy, float exactGoalX, float exactGoalY) {
        int w = Vars.world.width();
        int h = Vars.world.height();
        if (w <= 0 || h <= 0) return false;

        int hardR = calcHardRadius(unit);
        // Пробуем сначала с полным радиусом хитбокса; если проход слишком узкий — запасной проход с меньшим радиусом
        if (runAStar(unit, goalTx, goalTy, exactGoalX, exactGoalY, w, h, hardR)) {
            return true;
        }
        if (hardR > 0) {
            return runAStar(unit, goalTx, goalTy, exactGoalX, exactGoalY, w, h, hardR - 1);
        }
        return false;
    }

    private static boolean runAStar(Unit unit, int goalTx, int goalTy, float exactGoalX, float exactGoalY, int w, int h, int hardR) {
        int startTx = Mathf.clamp(unit.tileX(), 0, w - 1);
        int startTy = Mathf.clamp(unit.tileY(), 0, h - 1);

        int snappedGoal = snapToPassable(unit, goalTx, goalTy, w, h, 7, hardR);
        if (snappedGoal < 0) return false;
        int gTx = snappedGoal % w;
        int gTy = snappedGoal / w;

        int startIdx = startTy * w + startTx;
        if (!isFootprintPassable(unit, startTx, startTy, w, h, hardR)) {
            int snappedStart = snapToPassable(unit, startTx, startTy, w, h, 4, hardR);
            if (snappedStart >= 0) {
                startTx = snappedStart % w;
                startTy = snappedStart / w;
                startIdx = snappedStart;
            }
        }

        int goalIdx = gTy * w + gTx;
        if (startIdx == goalIdx) {
            waypoints.clear();
            waypoints.add(new Vec2(gTx * Vars.tilesize, gTy * Vars.tilesize));
            wpIndex = 0;
            return true;
        }

        if (hasSafeClearLine(unit, startTx, startTy, gTx, gTy, hardR)) {
            waypoints.clear();
            float fx = (gTx == goalTx && gTy == goalTy) ? exactGoalX : gTx * Vars.tilesize;
            float fy = (gTx == goalTx && gTy == goalTy) ? exactGoalY : gTy * Vars.tilesize;
            waypoints.add(new Vec2(fx, fy));
            wpIndex = 0;
            return true;
        }

        ensureBuffers(w, h);
        stampCounter++;
        if (stampCounter <= 0) {
            Arrays.fill(visitedStamp, 0);
            Arrays.fill(closedStamp, 0);
            stampCounter = 1;
        }
        int stamp = stampCounter;

        boolean legUnit = unit.type.allowLegStep;
        int softMargin = hardR + 1;

        heapSize = 0;
        gScore[startIdx] = 0f;
        cameFrom[startIdx] = -1;
        visitedStamp[startIdx] = stamp;
        heapPush(startIdx, octileHeuristic(startTx, startTy, gTx, gTy));

        int expanded = 0;
        boolean found = false;

        while (heapSize > 0 && expanded < MAX_ASTAR_EXPANSIONS) {
            int cur = heapPop();
            if (closedStamp[cur] == stamp) continue;
            closedStamp[cur] = stamp;

            if (cur == goalIdx) {
                found = true;
                break;
            }

            expanded++;
            int cx = cur % w;
            int cy = cur / w;
            float curG = gScore[cur];

            for (int d = 0; d < 8; d++) {
                int nx = cx + DX[d];
                int ny = cy + DY[d];
                if (nx < 0 || ny < 0 || nx >= w || ny >= h) continue;

                int nIdx = ny * w + nx;
                if (closedStamp[nIdx] == stamp) continue;
                if (!isFootprintPassable(unit, nx, ny, w, h, hardR)) continue;

                // Запрещаем срезать углы стен по диагонали
                if (d >= 4) {
                    if (!isFootprintPassable(unit, cx + DX[d], cy, w, h, hardR)
                        || !isFootprintPassable(unit, cx, cy + DY[d], w, h, hardR)) {
                        continue;
                    }
                }

                // Сильный штраф за прижатие к стенам — A* ведёт юнита по центру коридора с запасом!
                float wallPenalty = 0f;
                if (legUnit) {
                    Tile nt = Vars.world.tile(nx, ny);
                    if (nt != null && nt.solid()) wallPenalty = 1.5f;
                } else {
                    if (hasBlockedWithin(unit, nx, ny, w, h, softMargin)) {
                        wallPenalty = 6.5f;
                    } else if (hasBlockedWithin(unit, nx, ny, w, h, softMargin + 1)) {
                        wallPenalty = 1.2f;
                    }
                }

                float tentativeG = curG + STEP_COST[d] + wallPenalty;
                if (visitedStamp[nIdx] != stamp || tentativeG < gScore[nIdx]) {
                    visitedStamp[nIdx] = stamp;
                    gScore[nIdx] = tentativeG;
                    cameFrom[nIdx] = cur;
                    float f = tentativeG + octileHeuristic(nx, ny, gTx, gTy) * 1.04f;
                    heapPush(nIdx, f);
                }
            }
        }

        if (!found) return false;

        Seq<Integer> rawPath = new Seq<>();
        int node = goalIdx;
        while (node != -1) {
            rawPath.add(node);
            if (node == startIdx) break;
            node = cameFrom[node];
        }
        rawPath.reverse();

        // Сглаживание ТОЛЬКО по безопасным линиям, которые не прижимают траекторию к углам стен!
        waypoints.clear();
        int anchor = 0;
        while (anchor < rawPath.size - 1) {
            int ax = rawPath.get(anchor) % w;
            int ay = rawPath.get(anchor) / w;
            int farthest = anchor + 1;

            int maxLook = Math.min(rawPath.size - 1, anchor + 32);
            for (int probe = maxLook; probe > anchor + 1; probe--) {
                int px = rawPath.get(probe) % w;
                int py = rawPath.get(probe) / w;
                if (hasSafeClearLine(unit, ax, ay, px, py, hardR)) {
                    farthest = probe;
                    break;
                }
            }

            int nextNode = rawPath.get(farthest);
            int tx = nextNode % w;
            int ty = nextNode / w;
            boolean isEnd = (farthest == rawPath.size - 1);
            if (isEnd && gTx == goalTx && gTy == goalTy && !hasBlockedWithin(unit, tx, ty, w, h, hardR)) {
                waypoints.add(new Vec2(exactGoalX, exactGoalY));
            } else {
                waypoints.add(new Vec2(tx * Vars.tilesize, ty * Vars.tilesize));
            }
            anchor = farthest;
        }

        if (waypoints.isEmpty()) {
            waypoints.add(new Vec2(gTx * Vars.tilesize, gTy * Vars.tilesize));
        }
        wpIndex = 0;
        return true;
    }

    private static boolean isSingleTilePassable(Unit unit, int tx, int ty) {
        Tile t = Vars.world.tile(tx, ty);
        if (t == null) return false;

        if (unit.type.naval) {
            return t.floor().isLiquid && !t.solid();
        }
        if (unit.type.allowLegStep) {
            return !(t.floor().isDeep() && unit.canDrown());
        }
        if (unit.type.hovering) {
            return !t.solid();
        }
        return !t.solid() && !(t.floor().isDeep() && unit.canDrown());
    }

    private static boolean isFootprintPassable(Unit unit, int tx, int ty, int w, int h, int radius) {
        if (radius <= 0) return isSingleTilePassable(unit, tx, ty);
        for (int dy = -radius; dy <= radius; dy++) {
            for (int dx = -radius; dx <= radius; dx++) {
                int nx = tx + dx;
                int ny = ty + dy;
                if (nx < 0 || ny < 0 || nx >= w || ny >= h) return false;
                if (!isSingleTilePassable(unit, nx, ny)) return false;
            }
        }
        return true;
    }

    /** Проверяет, есть ли препятствия в квадрате [-r..r] вокруг тайла (включая углы). */
    private static boolean hasBlockedWithin(Unit unit, int tx, int ty, int w, int h, int r) {
        for (int dy = -r; dy <= r; dy++) {
            for (int dx = -r; dx <= r; dx++) {
                if (dx == 0 && dy == 0) continue;
                int nx = tx + dx;
                int ny = ty + dy;
                if (nx < 0 || ny < 0 || nx >= w || ny >= h || !isSingleTilePassable(unit, nx, ny)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static int snapToPassable(Unit unit, int gx, int gy, int w, int h, int maxRadius, int hardR) {
        if (isFootprintPassable(unit, gx, gy, w, h, hardR)) return gy * w + gx;
        int bestIdx = -1;
        int bestDist2 = Integer.MAX_VALUE;
        for (int r = 1; r <= maxRadius; r++) {
            for (int dy = -r; dy <= r; dy++) {
                for (int dx = -r; dx <= r; dx++) {
                    if (Math.abs(dx) != r && Math.abs(dy) != r) continue;
                    int nx = gx + dx;
                    int ny = gy + dy;
                    if (nx < 0 || ny < 0 || nx >= w || ny >= h) continue;
                    if (isFootprintPassable(unit, nx, ny, w, h, hardR)) {
                        int d2 = dx * dx + dy * dy;
                        if (d2 < bestDist2) {
                            bestDist2 = d2;
                            bestIdx = ny * w + nx;
                        }
                    }
                }
            }
            if (bestIdx >= 0) return bestIdx;
        }
        return -1;
    }

    /**
     * Строгая проверка прямой видимости с запасом от стен (safeRadius = hardR + 1 для промежуточных тайлов),
     * чтобы сглаживание НИКОГДА не притягивало диагональный путь к углам стен!
     */
    private static boolean hasSafeClearLine(Unit unit, int x0, int y0, int x1, int y1, int hardR) {
        int w = Vars.world.width();
        int h = Vars.world.height();
        int safeR = unit.type.allowLegStep ? 0 : (hardR + 1);

        int dx = Math.abs(x1 - x0);
        int dy = Math.abs(y1 - y0);
        int sx = x0 < x1 ? 1 : -1;
        int sy = y0 < y1 ? 1 : -1;
        int err = dx - dy;

        int cx = x0;
        int cy = y0;
        while (true) {
            boolean endpoint = (cx == x0 && cy == y0) || (cx == x1 && cy == y1);
            int checkR = endpoint ? hardR : safeR;
            if (!isFootprintPassable(unit, cx, cy, w, h, checkR)) return false;

            if (cx == x1 && cy == y1) return true;

            int e2 = err * 2;
            int nx = cx;
            int ny = cy;
            if (e2 > -dy) {
                err -= dy;
                nx += sx;
            }
            if (e2 < dx) {
                err += dx;
                ny += sy;
            }
            // Суперпокрытие диагонального шага: оба смежных ортогональных тайла обязаны быть свободны с запасом
            if (nx != cx && ny != cy) {
                if (!isFootprintPassable(unit, nx, cy, w, h, safeR)
                    || !isFootprintPassable(unit, cx, ny, w, h, safeR)) {
                    return false;
                }
            }
            cx = nx;
            cy = ny;
        }
    }

    private static float octileHeuristic(int x0, int y0, int x1, int y1) {
        int dx = Math.abs(x1 - x0);
        int dy = Math.abs(y1 - y0);
        int min = Math.min(dx, dy);
        int max = Math.max(dx, dy);
        return (max - min) + 1.4142f * min;
    }

    private static void ensureBuffers(int w, int h) {
        if (cachedW == w && cachedH == h && gScore != null) return;
        cachedW = w;
        cachedH = h;
        int size = w * h;
        gScore = new float[size];
        cameFrom = new int[size];
        visitedStamp = new int[size];
        closedStamp = new int[size];
        stampCounter = 1;
    }

    private static void heapPush(int node, float f) {
        if (heapSize >= heapNodes.length) {
            int newCap = heapNodes.length * 2;
            heapNodes = Arrays.copyOf(heapNodes, newCap);
            heapF = Arrays.copyOf(heapF, newCap);
        }
        int i = heapSize++;
        while (i > 0) {
            int p = (i - 1) >>> 1;
            if (heapF[p] <= f) break;
            heapNodes[i] = heapNodes[p];
            heapF[i] = heapF[p];
            i = p;
        }
        heapNodes[i] = node;
        heapF[i] = f;
    }

    private static int heapPop() {
        int result = heapNodes[0];
        heapSize--;
        if (heapSize > 0) {
            int lastNode = heapNodes[heapSize];
            float lastF = heapF[heapSize];
            int i = 0;
            int half = heapSize >>> 1;
            while (i < half) {
                int child = (i << 1) + 1;
                int right = child + 1;
                if (right < heapSize && heapF[right] < heapF[child]) {
                    child = right;
                }
                if (lastF <= heapF[child]) break;
                heapNodes[i] = heapNodes[child];
                heapF[i] = heapF[child];
                i = child;
            }
            heapNodes[i] = lastNode;
            heapF[i] = lastF;
        }
        return result;
    }

    // ==================== ОТРИСОВКА МАРШРУТА И ЦЕЛИ ====================

    public static void draw() {
        if (!active || !Vars.state.isGame() || Vars.player == null || Vars.player.dead()) return;
        Unit unit = Vars.player.unit();
        if (unit == null || unit.dead() || wpIndex >= waypoints.size) return;

        Draw.z(Layer.overlayUI);
        float worldPerPx = Core.camera.width / Math.max(1f, (float) Core.graphics.getWidth());
        float stroke = Mathf.clamp(worldPerPx * 6f, 1.5f, 5f);

        Color lineCol = unit.isFlying() ? Color.valueOf("38bdf8") : Color.valueOf("4ade80");
        Lines.stroke(stroke, Tmp.c1.set(lineCol).a(0.85f));

        float prevX = unit.x;
        float prevY = unit.y;
        for (int i = wpIndex; i < waypoints.size; i++) {
            Vec2 wp = waypoints.get(i);
            Lines.line(prevX, prevY, wp.x, wp.y);
            if (i < waypoints.size - 1) {
                Lines.circle(wp.x, wp.y, stroke * 1.4f);
            }
            prevX = wp.x;
            prevY = wp.y;
        }

        Vec2 end = waypoints.peek();
        float pulse = (5f + Mathf.absin(Time.globalTime, 5f, 3.5f)) * Mathf.clamp(worldPerPx * 3.5f, 1f, 4f);
        Lines.stroke(stroke * 1.15f, lineCol);
        Lines.circle(end.x, end.y, pulse);
        Lines.line(end.x - pulse * 0.7f, end.y, end.x + pulse * 0.7f, end.y);
        Lines.line(end.x, end.y - pulse * 0.7f, end.x, end.y + pulse * 0.7f);

        Font font = Fonts.outline;
        boolean prevInt = font.usesIntegerPositions();
        font.setUseIntegerPositions(false);
        float prevSX = font.getData().scaleX;
        float prevSY = font.getData().scaleY;
        float fScale = Mathf.clamp(Math.max(0.18f, worldPerPx * 0.75f), 0.18f, 4.5f);
        font.getData().setScale(fScale);
        font.setColor(lineCol);

        int tx = Mathf.round(end.x / Vars.tilesize);
        int ty = Mathf.round(end.y / Vars.tilesize);
        font.draw("Z → (" + tx + ", " + ty + ")", end.x, end.y + pulse + font.getLineHeight() * 0.9f, 0f, Align.center, false);

        font.setColor(Color.white);
        font.getData().setScale(prevSX, prevSY);
        font.setUseIntegerPositions(prevInt);
        Draw.reset();
    }
}
