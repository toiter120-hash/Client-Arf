package clientarf.features;

import arc.Core;
import arc.graphics.Color;
import arc.graphics.g2d.Draw;
import arc.graphics.g2d.Lines;
import arc.input.KeyCode;
import arc.math.Mathf;
import arc.math.geom.Geometry;
import arc.math.geom.Point2;
import arc.struct.IntMap;
import arc.struct.IntQueue;
import arc.struct.IntSet;
import arc.struct.Seq;
import arc.util.Time;
import clientarf.core.ArfUtils;
import mindustry.Vars;
import mindustry.content.Blocks;
import mindustry.entities.units.BuildPlan;
import mindustry.gen.Icon;
import mindustry.gen.Unit;
import mindustry.graphics.Layer;
import mindustry.graphics.Pal;
import mindustry.type.Item;
import mindustry.ui.Styles;
import mindustry.ui.dialogs.BaseDialog;
import mindustry.world.Block;
import mindustry.world.Build;
import mindustry.world.Tile;
import mindustry.world.blocks.production.Drill;

/**
 * Авторасстановка буров (по мотивам AbyssOfStarlight AutoDrillPlacer):
 * 1) Активация (Alt+D или кнопка) → клик ЛКМ по жиле руды
 * 2) Выбор типа бура в всплывающем окне
 * 3) Предпросмотр оптимальной расстановки буров → клик ЛКМ по точке вывода (или Enter — только буры), ПКМ/Esc — отмена.
 */
public final class ArfAutoDrill {
    public enum State {
        IDLE, PICK_ORE, PICK_DRILL, PICK_OUTPUT
    }

    private static State state = State.IDLE;
    private static Item targetOre = null;
    private static Drill selectedDrill = null;
    private static final Seq<Tile> veinTiles = new Seq<>();
    private static final Seq<Point2> plannedDrills = new Seq<>();
    private static final IntSet occupied = new IntSet();

    private ArfAutoDrill() {}

    public static State getState() { return state; }
    public static boolean isActive() { return state != State.IDLE; }

    public static void start() {
        if (!Vars.state.isGame() || Vars.player == null) return;
        reset();
        state = State.PICK_ORE;
        ArfUtils.toast("[#7dd3fc]Автобуры: кликните ЛКМ по жиле руды (ПКМ/Esc — отмена)");
    }

    public static void cancel() {
        if (state != State.IDLE) {
            reset();
            ArfUtils.toast("[lightgray]Авторасстановка буров отменена");
        }
    }

    public static void reset() {
        state = State.IDLE;
        targetOre = null;
        selectedDrill = null;
        veinTiles.clear();
        plannedDrills.clear();
        occupied.clear();
    }

    public static void update() {
        if (state == State.IDLE || !Vars.state.isGame() || Vars.player == null) return;

        if (Core.input.keyTap(KeyCode.escape) || (state != State.PICK_DRILL && Core.input.keyTap(KeyCode.mouseRight))) {
            cancel();
            return;
        }

        if (ArfUtils.isTyping() || Core.scene.hasMouse()) return;

        if (state == State.PICK_ORE && Core.input.keyTap(KeyCode.mouseLeft)) {
            Tile clicked = Vars.world.tileWorld(Core.input.mouseWorldX(), Core.input.mouseWorldY());
            if (clicked == null || clicked.drop() == null) {
                ArfUtils.toast("[scarlet]На этой клетке нет руды! Кликните по жиле.");
                return;
            }
            targetOre = clicked.drop();
            collectVein(clicked, targetOre);
            if (veinTiles.isEmpty()) {
                ArfUtils.toast("[scarlet]Не удалось собрать жилу.");
                reset();
                return;
            }
            state = State.PICK_DRILL;
            showDrillPickerDialog();
        } else if (state == State.PICK_OUTPUT) {
            if (Core.input.keyTap(KeyCode.enter) || Core.input.keyTap(KeyCode.space)) {
                placePlans(null);
            } else if (Core.input.keyTap(KeyCode.mouseLeft)) {
                Tile outTile = Vars.world.tileWorld(Core.input.mouseWorldX(), Core.input.mouseWorldY());
                placePlans(outTile);
            }
        }
    }

    /** Flood-fill собирает связанную жилу руды (до 260 тайлов, с шагом 1–2 клетки). */
    private static void collectVein(Tile start, Item ore) {
        veinTiles.clear();
        IntSet visited = new IntSet();
        IntQueue queue = new IntQueue();
        queue.addLast(start.pos());
        visited.add(start.pos());

        while (!queue.isEmpty() && veinTiles.size < 260) {
            Tile cur = Vars.world.tile(queue.removeFirst());
            if (cur == null) continue;
            veinTiles.add(cur);

            for (int dx = -1; dx <= 1; dx++) {
                for (int dy = -1; dy <= 1; dy++) {
                    if (dx == 0 && dy == 0) continue;
                    Tile nb = Vars.world.tile(cur.x + dx, cur.y + dy);
                    if (nb == null || nb.drop() != ore) continue;
                    if (visited.add(nb.pos())) {
                        queue.addLast(nb.pos());
                    }
                }
            }
        }
    }

    private static void showDrillPickerDialog() {
        Seq<Drill> available = new Seq<>();
        for (Block b : Vars.content.blocks()) {
            if (b instanceof Drill d && d.tier >= targetOre.hardness && d.isVisible() && !Vars.state.rules.bannedBlocks.contains(d)) {
                if (d.unlockedNow() || Vars.state.rules.infiniteResources || !Vars.state.isCampaign()) {
                    available.add(d);
                }
            }
        }

        if (available.isEmpty()) {
            ArfUtils.toast("[scarlet]Нет доступных буров для руды " + targetOre.localizedName);
            reset();
            return;
        }

        BaseDialog dlg = new BaseDialog("Выбор бура — " + targetOre.localizedName + " (" + veinTiles.size + " кл.)");
        dlg.addCloseButton();
        dlg.hidden(() -> {
            if (state == State.PICK_DRILL) reset();
        });

        dlg.cont.table(grid -> {
            int col = 0;
            for (Drill drill : available) {
                grid.button(b -> {
                    b.image(drill.uiIcon).size(36f).padBottom(4f).row();
                    b.add(drill.localizedName).ellipsis(true).width(135f).row();
                    b.add("[lightgray]" + drill.size + "x" + drill.size + " | ур." + drill.tier);
                }, Styles.flatt, () -> {
                    selectedDrill = drill;
                    computeOptimalDrills(drill);
                    state = State.PICK_OUTPUT;
                    dlg.hide();
                    if (plannedDrills.isEmpty()) {
                        ArfUtils.toast("[scarlet]На этой жиле не помещается ни один бур " + drill.localizedName);
                        reset();
                    } else {
                        ArfUtils.toast("[lime]Подобрано буров: " + plannedDrills.size
                            + ". Клик ЛКМ — точка вывода конвейера, Enter — без конвейера");
                    }
                }).size(150f, 92f).pad(4f);
                if (++col % 3 == 0) grid.row();
            }
        }).row();

        dlg.show();
    }

    /** Жадная расстановка буров с максимальным покрытием клеток руды без пересечений. */
    private static void computeOptimalDrills(Drill drill) {
        plannedDrills.clear();
        occupied.clear();

        int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE;
        for (Tile t : veinTiles) {
            minX = Math.min(minX, t.x);
            minY = Math.min(minY, t.y);
            maxX = Math.max(maxX, t.x);
            maxY = Math.max(maxY, t.y);
        }

        int size = drill.size;
        int pad = size;
        int offset = -(size - 1) / 2;

        while (plannedDrills.size < 40) {
            int bestX = -1, bestY = -1;
            int bestScore = 0;

            for (int cx = minX - pad; cx <= maxX + pad; cx++) {
                for (int cy = minY - pad; cy <= maxY + pad; cy++) {
                    if (!canPlaceVirtualDrill(drill, cx, cy, offset)) continue;

                    int oreCount = 0;
                    for (int dx = 0; dx < size; dx++) {
                        for (int dy = 0; dy < size; dy++) {
                            Tile t = Vars.world.tile(cx + offset + dx, cy + offset + dy);
                            if (t != null && t.drop() == targetOre) oreCount++;
                        }
                    }
                    if (oreCount > bestScore) {
                        bestScore = oreCount;
                        bestX = cx;
                        bestY = cy;
                    }
                }
            }

            if (bestScore <= 0) break;
            plannedDrills.add(new Point2(bestX, bestY));
            for (int dx = 0; dx < size; dx++) {
                for (int dy = 0; dy < size; dy++) {
                    occupied.add(Point2.pack(bestX + offset + dx, bestY + offset + dy));
                }
            }
        }
    }

    private static boolean canPlaceVirtualDrill(Drill drill, int cx, int cy, int offset) {
        if (!Build.validPlace(drill, Vars.player.team(), cx, cy, 0)) return false;
        for (int dx = 0; dx < drill.size; dx++) {
            for (int dy = 0; dy < drill.size; dy++) {
                int tx = cx + offset + dx;
                int ty = cy + offset + dy;
                if (occupied.contains(Point2.pack(tx, ty))) return false;
                Tile t = Vars.world.tile(tx, ty);
                if (t == null) return false;
            }
        }
        return true;
    }

    /** Ставит планы буров и (если указана точка вывода) прокладывает линию конвейеров от каждого бура. */
    private static void placePlans(Tile outputTile) {
        Unit unit = Vars.player.unit();
        if (unit == null || selectedDrill == null) {
            reset();
            return;
        }

        int placedDrills = 0;
        for (Point2 p : plannedDrills) {
            unit.addBuild(new BuildPlan(p.x, p.y, 0, selectedDrill));
            placedDrills++;
        }

        int placedBelts = 0;
        if (outputTile != null) {
            Block belt = pickBestBelt();
            if (belt != null) {
                IntSet beltTiles = new IntSet();
                for (Point2 drillPos : plannedDrills) {
                    placedBelts += routeBeltFromDrill(unit, drillPos, selectedDrill.size, outputTile, belt, beltTiles);
                }
            }
        }

        ArfUtils.chat("[lime]Автобуры: [white]добавлено в очередь [accent]" + placedDrills + "[] бур(ов)"
            + (placedBelts > 0 ? " и [accent]" + placedBelts + "[] конвейер(ов)." : "."));
        reset();
    }

    private static Block pickBestBelt() {
        Block[] candidates = {Blocks.titaniumConveyor, Blocks.conveyor, Blocks.duct};
        for (Block b : candidates) {
            if (b != null && b.isVisible() && !Vars.state.rules.bannedBlocks.contains(b)) {
                if (b.unlockedNow() || Vars.state.rules.infiniteResources || !Vars.state.isCampaign()) {
                    return b;
                }
            }
        }
        return Blocks.conveyor;
    }

    private static int routeBeltFromDrill(Unit unit, Point2 drillCenter, int size, Tile target, Block belt, IntSet existingBelts) {
        int offset = -(size - 1) / 2;

        // Ищем ближайшую свободную клетку по периметру бура в сторону цели
        Tile bestStart = null;
        float bestDst = Float.MAX_VALUE;
        for (int dx = -1; dx <= size; dx++) {
            for (int dy = -1; dy <= size; dy++) {
                boolean onEdge = dx == -1 || dx == size || dy == -1 || dy == size;
                boolean isCorner = (dx == -1 || dx == size) && (dy == -1 || dy == size);
                if (!onEdge || isCorner) continue;

                int tx = drillCenter.x + offset + dx;
                int ty = drillCenter.y + offset + dy;
                int packed = Point2.pack(tx, ty);
                if (occupied.contains(packed)) continue;
                Tile t = Vars.world.tile(tx, ty);
                if (t == null) continue;
                if (!existingBelts.contains(packed) && !Build.validPlace(belt, Vars.player.team(), tx, ty, 0)) continue;

                float d = Mathf.dst2(tx, ty, target.x, target.y);
                if (d < bestDst) {
                    bestDst = d;
                    bestStart = t;
                }
            }
        }
        if (bestStart == null) return 0;

        // Короткий BFS до цели (или до уже проложенной ветки конвейера!)
        IntMap<Integer> parent = new IntMap<>();
        IntQueue queue = new IntQueue();
        int startPos = bestStart.pos();
        int goalPos = target.pos();
        queue.addLast(startPos);
        parent.put(startPos, -1);

        int reached = -1;
        int steps = 0;
        while (!queue.isEmpty() && steps++ < 2500) {
            int curPos = queue.removeFirst();
            if (curPos == goalPos || (curPos != startPos && existingBelts.contains(curPos))) {
                reached = curPos;
                break;
            }
            Tile cur = Vars.world.tile(curPos);
            if (cur == null) continue;

            for (int dir = 0; dir < 4; dir++) {
                int nx = cur.x + Geometry.d4x[dir];
                int ny = cur.y + Geometry.d4y[dir];
                Tile nb = Vars.world.tile(nx, ny);
                if (nb == null) continue;
                int nPos = nb.pos();
                if (parent.containsKey(nPos)) continue;
                if (occupied.contains(Point2.pack(nx, ny))) continue;
                if (nPos != goalPos && !existingBelts.contains(nPos)
                    && !Build.validPlace(belt, Vars.player.team(), nx, ny, dir)) continue;

                parent.put(nPos, curPos);
                queue.addLast(nPos);
            }
        }

        if (reached == -1) return 0;

        // Восстанавливаем путь от старта к цели
        Seq<Tile> path = new Seq<>();
        int cur = reached;
        while (cur != -1) {
            Tile t = Vars.world.tile(cur);
            if (t != null) path.add(t);
            cur = parent.get(cur, -1);
        }
        path.reverse();

        int added = 0;
        for (int i = 0; i < path.size; i++) {
            Tile t = path.get(i);
            int packed = Point2.pack(t.x, t.y);
            if (existingBelts.contains(packed)) break;

            int rot = 0;
            if (i + 1 < path.size) {
                Tile next = path.get(i + 1);
                rot = dirBetween(t.x, t.y, next.x, next.y);
            } else if (i > 0) {
                Tile prev = path.get(i - 1);
                rot = dirBetween(prev.x, prev.y, t.x, t.y);
            }

            if (Build.validPlace(belt, Vars.player.team(), t.x, t.y, rot)) {
                unit.addBuild(new BuildPlan(t.x, t.y, rot, belt));
                existingBelts.add(packed);
                added++;
            }
        }
        return added;
    }

    private static int dirBetween(int x1, int y1, int x2, int y2) {
        int dx = x2 - x1;
        int dy = y2 - y1;
        if (dx > 0) return 0;
        if (dy > 0) return 1;
        if (dx < 0) return 2;
        return 3;
    }

    public static void draw() {
        if (state == State.IDLE || !Vars.state.isGame()) return;

        Draw.z(Layer.overlayUI);
        float pulse = 0.55f + 0.35f * Mathf.absin(Time.globalTime, 5f, 1f);

        // Подсветка выбранной жилы руды
        if (!veinTiles.isEmpty()) {
            Lines.stroke(1f, Color.sky.cpy().a(0.6f));
            for (int i = 0; i < veinTiles.size; i++) {
                Tile t = veinTiles.get(i);
                Lines.rect(t.worldx() - 4f, t.worldy() - 4f, 8f, 8f);
            }
        }

        // Предпросмотр буров и линии к курсору вывода
        if (state == State.PICK_OUTPUT && selectedDrill != null) {
            float sz = selectedDrill.size * Vars.tilesize;
            float off = selectedDrill.offset;
            float mx = Core.input.mouseWorldX();
            float my = Core.input.mouseWorldY();

            for (Point2 p : plannedDrills) {
                float wx = p.x * Vars.tilesize + off;
                float wy = p.y * Vars.tilesize + off;
                if (selectedDrill.fullIcon != null) {
                    Draw.color(Pal.heal, 0.55f);
                    Draw.rect(selectedDrill.fullIcon, wx, wy);
                    Draw.color();
                }
                Lines.stroke(1.6f, Pal.heal.cpy().a(pulse));
                Lines.rect(wx - sz / 2f, wy - sz / 2f, sz, sz);
                Lines.stroke(1f, Pal.accent.cpy().a(0.35f));
                Lines.dashLine(wx, wy, mx, my, 12);
            }

            // Подсветка клетки вывода под курсором
            Tile hover = Vars.world.tileWorld(mx, my);
            if (hover != null) {
                Lines.stroke(2f, Pal.accent);
                Lines.circle(hover.worldx(), hover.worldy(), 8f);
            }
        } else if (state == State.PICK_ORE) {
            Tile hover = Vars.world.tileWorld(Core.input.mouseWorldX(), Core.input.mouseWorldY());
            if (hover != null) {
                Color c = hover.drop() != null ? Pal.heal : Color.scarlet;
                Lines.stroke(1.8f, c);
                Lines.rect(hover.worldx() - 4f, hover.worldy() - 4f, 8f, 8f);
            }
        }

        Draw.reset();
    }
}
