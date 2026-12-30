package clientarf.features;

import arc.Core;
import arc.Events;
import arc.func.Cons;
import arc.graphics.Color;
import arc.graphics.g2d.Draw;
import arc.graphics.g2d.Lines;
import arc.input.KeyCode;
import arc.math.Mathf;
import arc.math.geom.Geometry;
import arc.math.geom.Point2;
import arc.math.geom.Rect;
import arc.math.geom.Vec2;
import arc.scene.Group;
import arc.scene.ui.layout.Table;
import arc.struct.IntMap;
import arc.struct.IntQueue;
import arc.struct.IntSet;
import arc.struct.ObjectIntMap;
import arc.struct.ObjectMap;
import arc.struct.Queue;
import arc.struct.Seq;
import arc.util.Align;
import arc.util.Time;
import clientarf.core.ArfSettings;
import clientarf.core.ArfUtils;
import mindustry.Vars;
import mindustry.content.Blocks;
import mindustry.content.Fx;
import mindustry.entities.units.BuildPlan;
import mindustry.game.EventType;
import mindustry.game.Team;
import mindustry.gen.Icon;
import mindustry.gen.Unit;
import mindustry.graphics.Layer;
import mindustry.graphics.Pal;
import mindustry.type.Item;
import mindustry.ui.Styles;
import mindustry.world.Block;
import mindustry.world.Build;
import mindustry.world.Edges;
import mindustry.world.Tile;
import mindustry.world.blocks.production.BeamDrill;
import mindustry.world.blocks.production.Drill;

/**
 * Авторасстановка буров по алгоритмам мода Auto Drill (Pointifix/AutoDrill) с улучшенным выводом:
 * - Механический и Пневматический буры (2×2): 100%-плотная решётка BridgeDrill с перебором всех 36 сдвигов фазы
 *   и гарантированно связной ациклической сетью предметных мостов (или отвод конвейерами по выбору в настройках).
 * - Лазерный (3×3), Взрывной (4×4), Ударный и Эрупционный буры: рекурсивный оптимизатор добычи OptimizationDrill,
 *   гарантированный отвод конвейерами/каналами (с мостами через преграды) в выбранном направлении,
 *   а затем автоматическая расстановка водяных экстракторов и энергоузлов.
 * - Стеновые буры Эрекира (Плазменный бур): WallDrill с каналами и лучевыми узлами.
 * - Удобное всплывающее меню выбора бура и крестовина направления вывода прямо над жилой (ПК и Android).
 */
public final class ArfAutoDrill {
    public enum Direction {
        RIGHT(1, 0, 0),
        UP(0, 1, 1),
        LEFT(-1, 0, 2),
        DOWN(0, -1, 3);

        public final int dx, dy, rot;

        Direction(int dx, int dy, int rot) {
            this.dx = dx;
            this.dy = dy;
            this.rot = rot;
        }

        public Direction opposite() {
            return switch (this) {
                case RIGHT -> LEFT;
                case UP -> DOWN;
                case LEFT -> RIGHT;
                case DOWN -> UP;
            };
        }

        public int primary(int x, int y) {
            return x * dx + y * dy;
        }

        public int secondary(int x, int y) {
            return x * dy + y * dx;
        }
    }

    private static final float POPUP_BTN_SIZE = 38f;
    private static final float POPUP_ICON_SIZE = 24f;

    private static boolean active = false;
    private static boolean uiBuilt = false;
    private static Tile selectedTile = null;
    private static boolean allowNoOutputOption = false;
    private static Cons<Direction> directionCallback = null;

    private static Table selectPopup;
    private static Table directionPopup;
    private static final Seq<Tile> linkedTmp = new Seq<>();

    private ArfAutoDrill() {}

    public static boolean isActive() {
        return active || (selectPopup != null && selectPopup.visible) || (directionPopup != null && directionPopup.visible);
    }

    public static void build(Group parent) {
        if (uiBuilt || parent == null) return;
        uiBuilt = true;

        selectPopup = new Table(Styles.black6);
        selectPopup.margin(4f);
        selectPopup.visible = false;
        selectPopup.update(() -> {
            if (!Vars.state.isGame() || selectedTile == null) {
                selectPopup.visible = false;
                return;
            }
            positionPopup(selectPopup, selectedTile);
        });
        parent.addChild(selectPopup);

        directionPopup = new Table(Styles.black6);
        directionPopup.margin(4f);
        directionPopup.visible = false;
        directionPopup.update(() -> {
            if (!Vars.state.isGame() || selectedTile == null) {
                directionPopup.visible = false;
                return;
            }
            positionPopup(directionPopup, selectedTile);
        });
        parent.addChild(directionPopup);

        Events.on(EventType.TapEvent.class, e -> {
            if (!active || !Vars.state.isGame() || e.tile == null) return;
            if (selectPopup.hasMouse() || directionPopup.hasMouse()) return;
            onTileTapped(e.tile);
        });
    }

    private static void positionPopup(Table popup, Tile tile) {
        popup.pack();
        Vec2 v = Core.camera.project(tile.worldx(), tile.worldy() + Vars.tilesize * 1.2f);
        float px = Mathf.clamp(v.x, popup.getWidth() / 2f + 6f, Math.max(popup.getWidth() / 2f + 6f, Core.scene.getWidth() - popup.getWidth() / 2f - 6f));
        float py = Mathf.clamp(v.y, 6f, Math.max(6f, Core.scene.getHeight() - popup.getHeight() - 6f));
        popup.setPosition(px, py, Align.bottom);
    }

    public static void start() {
        if (!Vars.state.isGame() || Vars.player == null) return;
        hidePopups();
        active = true;
        ArfUtils.toast("[#7dd3fc]Автобуры (Auto Drill): кликните по жиле руды (ПКМ/Esc — отмена)");
    }

    public static void cancel() {
        boolean wasActive = isActive();
        reset();
        if (wasActive) {
            ArfUtils.toast("[lightgray]Авторасстановка буров отменена");
        }
    }

    public static void reset() {
        active = false;
        selectedTile = null;
        directionCallback = null;
        hidePopups();
    }

    private static void hidePopups() {
        if (selectPopup != null) selectPopup.visible = false;
        if (directionPopup != null) directionPopup.visible = false;
    }

    public static void update() {
        if (!isActive() || !Vars.state.isGame() || Vars.player == null) return;
        if (ArfUtils.isTyping()) return;

        if (Core.input.keyTap(KeyCode.escape) || Core.input.keyTap(KeyCode.mouseRight)) {
            cancel();
        }
    }

    private static void onTileTapped(Tile tile) {
        boolean hasFloorOre = tile.drop() != null;
        boolean hasWallOre = tile.wallDrop() != null;
        if (!hasFloorOre && !hasWallOre) {
            if ((selectPopup != null && selectPopup.visible) || (directionPopup != null && directionPopup.visible)) {
                hidePopups();
                selectedTile = null;
            } else {
                ArfUtils.toast("[scarlet]На этой клетке нет руды! Кликните по жиле.");
            }
            return;
        }

        Seq<Block> drills = collectAvailableDrills(tile);
        if (drills.isEmpty()) {
            ArfUtils.toast("[scarlet]Нет доступных буров для этой руды.");
            return;
        }

        selectedTile = tile;
        Fx.tapBlock.at(tile.worldx(), tile.worldy());
        rebuildSelectPopup(drills);
        directionPopup.visible = false;
        selectPopup.visible = true;
        positionPopup(selectPopup, tile);
    }

    private static Seq<Block> collectAvailableDrills(Tile tile) {
        Seq<Block> list = new Seq<>();
        Block[] ordered = {
            Blocks.mechanicalDrill,
            Blocks.pneumaticDrill,
            Blocks.laserDrill,
            Blocks.blastDrill,
            Blocks.plasmaBore,
            Blocks.impactDrill,
            Blocks.eruptionDrill
        };

        for (Block b : ordered) {
            if (isDrillUsableOn(b, tile)) {
                list.add(b);
            }
        }

        // Поддержка дополнительных буров (например, из других контент-модов)
        for (Block b : Vars.content.blocks()) {
            if (list.contains(b)) continue;
            if ((b instanceof Drill || b instanceof BeamDrill) && isDrillUsableOn(b, tile)) {
                list.add(b);
            }
        }
        return list;
    }

    private static boolean isDrillUsableOn(Block b, Tile tile) {
        if (b == null || !b.isVisible() || !b.environmentBuildable()) return false;
        if (Vars.state.rules.bannedBlocks.contains(b)) return false;
        if (!b.unlockedNow() && !Vars.state.rules.infiniteResources && Vars.state.isCampaign()) return false;

        if (b instanceof Drill d) {
            return tile.drop() != null && d.canMine(tile);
        }
        if (b instanceof BeamDrill bd) {
            return tile.wallDrop() != null && tile.wallDrop().hardness <= bd.tier;
        }
        return false;
    }

    private static void rebuildSelectPopup(Seq<Block> drills) {
        selectPopup.clearChildren();
        String oreName = selectedTile.drop() != null
            ? selectedTile.drop().localizedName
            : (selectedTile.wallDrop() != null ? selectedTile.wallDrop().localizedName : "Руда");
        selectPopup.add("[#7dd3fc]" + oreName).padBottom(3f).row();

        selectPopup.table(row -> {
            for (Block b : drills) {
                row.button(new arc.scene.style.TextureRegionDrawable(b.uiIcon), Styles.cleari, POPUP_ICON_SIZE, () -> onDrillChosen(b))
                    .size(POPUP_BTN_SIZE)
                    .pad(2f)
                    .tooltip(b.localizedName + " (" + b.size + "x" + b.size + ")");
            }
            row.button(ArfUtils.fitIcon(Icon.cancel), Styles.cleari, 18f, ArfAutoDrill::cancel)
                .size(POPUP_BTN_SIZE)
                .pad(2f)
                .tooltip("Отмена");
        });
        selectPopup.pack();
    }

    private static void onDrillChosen(Block chosen) {
        selectPopup.visible = false;
        Tile target = selectedTile;
        if (target == null) {
            reset();
            return;
        }

        if (chosen instanceof BeamDrill bd) {
            showDirectionPopup(false, "Направление бурения стены", dir -> {
                if (dir != null) fillWallDrill(target, bd, dir);
                reset();
            });
            return;
        }

        if (chosen instanceof Drill drill) {
            boolean useBridgeLayout = drill.size == 2 && ArfSettings.autoDrillUseBridges() && isBlockAvailable(Blocks.itemBridge);
            if (useBridgeLayout) {
                showDirectionPopup(true, "Вывод мостов (или ✓ без вывода)", dir -> {
                    if (dir != null) {
                        fillBridgeDrill(target, drill, dir);
                    } else {
                        fillOptimizedDrill(target, drill, null, false);
                    }
                    reset();
                });
            } else {
                boolean support = (drill == Blocks.laserDrill || drill == Blocks.blastDrill);
                showDirectionPopup(true, "Вывод конвейеров (или ✓ только буры)", dir -> {
                    fillOptimizedDrill(target, drill, dir, support);
                    reset();
                });
            }
        }
    }

    private static void showDirectionPopup(boolean allowNoOutput, String title, Cons<Direction> callback) {
        allowNoOutputOption = allowNoOutput;
        directionCallback = callback;

        directionPopup.clearChildren();
        directionPopup.add("[lightgray]" + title).padBottom(3f).row();
        directionPopup.table(grid -> {
            grid.add();
            grid.button(ArfUtils.fitIcon(Icon.up), Styles.cleari, 20f, () -> fireDirection(Direction.UP))
                .size(POPUP_BTN_SIZE).pad(2f).tooltip("Вывод вверх");
            grid.add().row();

            grid.button(ArfUtils.fitIcon(Icon.left), Styles.cleari, 20f, () -> fireDirection(Direction.LEFT))
                .size(POPUP_BTN_SIZE).pad(2f).tooltip("Вывод влево");
            if (allowNoOutputOption) {
                grid.button(ArfUtils.fitIcon(Icon.ok), Styles.cleari, 20f, () -> fireDirection(null))
                    .size(POPUP_BTN_SIZE).pad(2f).tooltip("Поставить без вывода конвейеров");
            } else {
                grid.button(ArfUtils.fitIcon(Icon.cancel), Styles.cleari, 18f, ArfAutoDrill::cancel)
                    .size(POPUP_BTN_SIZE).pad(2f).tooltip("Отмена");
            }
            grid.button(ArfUtils.fitIcon(Icon.right), Styles.cleari, 20f, () -> fireDirection(Direction.RIGHT))
                .size(POPUP_BTN_SIZE).pad(2f).tooltip("Вывод вправо").row();

            grid.add();
            grid.button(ArfUtils.fitIcon(Icon.down), Styles.cleari, 20f, () -> fireDirection(Direction.DOWN))
                .size(POPUP_BTN_SIZE).pad(2f).tooltip("Вывод вниз");
            grid.add();
        });
        directionPopup.pack();
        directionPopup.visible = true;
        if (selectedTile != null) positionPopup(directionPopup, selectedTile);
    }

    private static void fireDirection(Direction dir) {
        Cons<Direction> cb = directionCallback;
        directionPopup.visible = false;
        active = false;
        if (cb != null) cb.get(dir);
    }

    // =========================================================================
    // 1. BRIDGE DRILL (2x2 решётка Auto Drill с сетью предметных мостов + перебор 36 сдвигов фазы)
    // =========================================================================

    private static void fillBridgeDrill(Tile source, Drill drill, Direction dir) {
        Team team = Vars.player.team();
        Item targetOre = source.drop();
        if (targetOre == null) return;

        int maxTiles = drill == Blocks.mechanicalDrill ? 220 : 180;
        int minOres = drill == Blocks.mechanicalDrill ? 1 : 2;

        Seq<Tile> patch = getConnectedFloorTiles(source, targetOre, maxTiles);
        if (patch.isEmpty()) return;
        expandArea(patch, 2);

        // Перебираем все 36 фазовых сдвигов (0..5 x 0..5) и выбираем тот, что даёт максимум добытой руды
        int bestOx = 0, bestOy = 0, bestOreSum = -1, bestDrillCount = 0;
        Seq<Tile> bestDrills = new Seq<>();
        Seq<Tile> bestBridges = new Seq<>();

        for (int ox = 0; ox < 6; ox++) {
            for (int oy = 0; oy < 6; oy++) {
                Seq<Tile> candDrills = new Seq<>();
                IntSet candBridgeSet = new IntSet();
                Seq<Tile> candBridges = new Seq<>();
                int oreSum = 0;

                for (int i = 0; i < patch.size; i++) {
                    Tile t = patch.get(i);
                    if (!isBridgePatternDrill(t.x, t.y, ox, oy)) continue;
                    ObjectIntMap.Entry<Item> info = countOre(t, drill);
                    if (info == null || info.key != targetOre || info.value < minOres) continue;
                    if (!canPlaceBlock(drill, team, t.x, t.y, 0)) continue;

                    // Проверяем, есть ли хотя бы одна доступная клетка моста из 3×3 сетки рядом с буром
                    Seq<Tile> adj = getEdgeTiles(t.x, t.y, drill.size);
                    Tile validBridge = null;
                    for (int k = 0; k < adj.size; k++) {
                        Tile nb = adj.get(k);
                        if (!isBridgePatternNode(nb.x, nb.y, ox, oy)) continue;
                        if (canPlaceBlock(Blocks.itemBridge, team, nb.x, nb.y, 0)
                            || (nb.build != null && nb.block() == Blocks.itemBridge && nb.team() == team)) {
                            if (validBridge == null) validBridge = nb;
                            if (candBridgeSet.add(nb.pos())) {
                                candBridges.add(nb);
                            }
                        }
                    }
                    if (validBridge != null) {
                        candDrills.add(t);
                        oreSum += info.value;
                    }
                }

                if (oreSum > bestOreSum || (oreSum == bestOreSum && candDrills.size > bestDrillCount)) {
                    bestOreSum = oreSum;
                    bestDrillCount = candDrills.size;
                    bestOx = ox;
                    bestOy = oy;
                    bestDrills = candDrills;
                    bestBridges = candBridges;
                }
            }
        }

        if (bestDrills.isEmpty() || bestBridges.isEmpty()) {
            ArfUtils.toast("[scarlet]Не удалось подобрать расстановку мостовых буров на этой жиле.");
            return;
        }

        // Выбираем самый дальний по направлению dir узел моста и добавляем выходной узел outlet на +3 клетки
        Tile outerMost = bestBridges.max(t -> dir.primary(t.x, t.y));
        Tile outlet = outerMost.nearby(dir.dx * 3, dir.dy * 3);
        if (outlet == null || !canPlaceBlock(Blocks.itemBridge, team, outlet.x, outlet.y, 0)) {
            outlet = outerMost;
        }

        // Строим ациклическое дерево мостов (BFS от outlet по сетке шагом 3), гарантируя отсутствие циклов!
        IntSet wantedBridgeSet = new IntSet();
        for (Tile bt : bestBridges) wantedBridgeSet.add(bt.pos());
        wantedBridgeSet.add(outlet.pos());

        // Границы жилы с запасом, чтобы BFS мог соединить разделённые островки руды 1–2 промежуточными мостами
        int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE;
        for (Tile bt : bestBridges) {
            minX = Math.min(minX, bt.x);
            minY = Math.min(minY, bt.y);
            maxX = Math.max(maxX, bt.x);
            maxY = Math.max(maxY, bt.y);
        }
        minX -= 6; minY -= 6; maxX += 6; maxY += 6;

        IntMap<Integer> parentMap = new IntMap<>();
        IntQueue bfs = new IntQueue();
        int outletPos = outlet.pos();
        bfs.addLast(outletPos);
        parentMap.put(outletPos, -1);

        int[][] bridgeSteps = {{3, 0}, {-3, 0}, {0, 3}, {0, -3}};
        int guard = 0;
        while (!bfs.isEmpty() && guard++ < 4000) {
            int curPos = bfs.removeFirst();
            Tile cur = Vars.world.tile(curPos);
            if (cur == null) continue;

            for (int[] st : bridgeSteps) {
                int nx = cur.x + st[0];
                int ny = cur.y + st[1];
                if (nx < minX || nx > maxX || ny < minY || ny > maxY) continue;
                Tile nb = Vars.world.tile(nx, ny);
                if (nb == null) continue;
                int nPos = nb.pos();
                if (parentMap.containsKey(nPos)) continue;
                if (!isBridgePatternNode(nx, ny, bestOx, bestOy)) continue;

                boolean validBridgeTile = canPlaceBlock(Blocks.itemBridge, team, nx, ny, 0)
                    || (nb.build != null && nb.block() == Blocks.itemBridge && nb.team() == team);
                if (!validBridgeTile) continue;

                parentMap.put(nPos, curPos);
                bfs.addLast(nPos);
            }
        }

        // Оставляем только те узлы сетки мостов, которые нужны для пути от нужных мостов до outlet
        IntSet usedBridgePos = new IntSet();
        usedBridgePos.add(outletPos);
        for (Tile bt : bestBridges) {
            int p = bt.pos();
            if (!parentMap.containsKey(p)) continue;
            while (p != -1) {
                usedBridgePos.add(p);
                p = parentMap.get(p, -1);
            }
        }

        Seq<BuildPlan> allPlans = new Seq<>();
        IntSet occupied = new IntSet();
        int drillCount = 0;
        int bridgeCount = 0;
        int beltCount = 0;

        // 1) Добавляем буры, у которых есть хотя бы один подключённый к сети мост
        for (Tile dt : bestDrills) {
            Seq<Tile> adj = getEdgeTiles(dt.x, dt.y, drill.size);
            boolean hasConnectedBridge = false;
            for (int k = 0; k < adj.size; k++) {
                if (usedBridgePos.contains(adj.get(k).pos())) {
                    hasConnectedBridge = true;
                    break;
                }
            }
            if (!hasConnectedBridge) continue;

            BuildPlan dp = new BuildPlan(dt.x, dt.y, 0, drill);
            if (tryAddPlan(dp, team, allPlans, occupied)) {
                drillCount++;
            }
        }

        // 2) Добавляем мосты (от outlet к периферии — каждый указывает строго на своего родителя!)
        IntQueue outOrder = new IntQueue();
        IntSet visitedOut = new IntSet();
        outOrder.addLast(outletPos);
        visitedOut.add(outletPos);

        Seq<Tile> orderedBridges = new Seq<>();
        for (var it = usedBridgePos.iterator(); it.hasNext; ) {
            Tile bt = Vars.world.tile(it.next());
            if (bt != null) orderedBridges.add(bt);
        }
        final Tile finalOutlet = outlet;
        orderedBridges.sort(t -> t.dst2(finalOutlet));

        for (Tile bt : orderedBridges) {
            int bPos = bt.pos();
            int parPos = parentMap.get(bPos, -1);
            Point2 cfg;
            if (parPos == -1) {
                cfg = new Point2(0, 0);
            } else {
                Tile par = Vars.world.tile(parPos);
                cfg = par != null ? new Point2(par.x - bt.x, par.y - bt.y) : new Point2(0, 0);
            }
            BuildPlan bp = new BuildPlan(bt.x, bt.y, 0, Blocks.itemBridge, cfg);
            if (tryAddPlan(bp, team, allPlans, occupied)) {
                bridgeCount++;
            }
        }

        // 3) Ставим 2 выходных конвейера от outlet в выбранном направлении, чтобы было сразу удобно вести линию
        Block belt = pickBestBelt();
        if (belt != null) {
            for (int step = 1; step <= 2; step++) {
                Tile ext = outlet.nearby(dir.dx * step, dir.dy * step);
                if (ext == null) break;
                BuildPlan ep = new BuildPlan(ext.x, ext.y, dir.rot, belt);
                if (tryAddPlan(ep, team, allPlans, occupied)) {
                    beltCount++;
                } else {
                    break;
                }
            }
        }

        commitPlans(allPlans);
        ArfUtils.chat("[lime]Автобур (мосты): [white]" + drill.localizedName + " — [accent]" + drillCount
            + "[] бур., [accent]" + bridgeCount + "[] мост."
            + (beltCount > 0 ? ", [accent]" + beltCount + "[] конв." : ""));
    }

    private static boolean isBridgePatternDrill(int x, int y, int ox, int oy) {
        int mx = Math.floorMod(x - ox, 6);
        int my = Math.floorMod(y - oy, 6);
        return switch (mx) {
            case 0, 2 -> my == 1;
            case 1 -> my == 3 || my == 5;
            case 3, 5 -> my == 4;
            case 4 -> my == 0 || my == 2;
            default -> false;
        };
    }

    private static boolean isBridgePatternNode(int x, int y, int ox, int oy) {
        return Math.floorMod(x - ox, 3) == 0 && Math.floorMod(y - oy, 3) == 0;
    }

    // =========================================================================
    // 2. OPTIMIZATION DRILL (Auto Drill рекурсивный оптимизатор + конвейерный отвод + вода/энергия)
    // =========================================================================

    private static void fillOptimizedDrill(Tile source, Drill drill, Direction outputDir, boolean placeSupport) {
        Team team = Vars.player.team();
        Item targetOre = source.drop();
        if (targetOre == null) return;

        int maxTiles = drill.size <= 2 ? 180 : 120;
        int minOres = switch (drill.size) {
            case 2 -> (drill == Blocks.mechanicalDrill ? 1 : 2);
            case 3 -> 5;
            default -> Math.max(4, (drill.size * drill.size) / 2);
        };

        Seq<Tile> candidates = getConnectedFloorTiles(source, targetOre, maxTiles);
        if (candidates.isEmpty()) return;
        expandArea(candidates, drill.size / 2 + 1);

        ObjectMap<Tile, ObjectIntMap.Entry<Item>> oreMap = new ObjectMap<>();
        for (Tile t : candidates) {
            oreMap.put(t, countOre(t, drill));
        }

        candidates.retainAll(t -> {
            ObjectIntMap.Entry<Item> info = oreMap.get(t);
            return info != null && info.key == targetOre && info.value >= minOres
                && canPlaceBlock(drill, team, t.x, t.y, 0);
        });

        // Если жила маленькая и порог minOres отсек все варианты, ослабляем порог до 1
        if (candidates.isEmpty()) {
            candidates = getConnectedFloorTiles(source, targetOre, maxTiles);
            expandArea(candidates, drill.size / 2 + 1);
            oreMap.clear();
            for (Tile t : candidates) oreMap.put(t, countOre(t, drill));
            candidates.retainAll(t -> {
                ObjectIntMap.Entry<Item> info = oreMap.get(t);
                return info != null && info.key == targetOre && info.value >= 1
                    && canPlaceBlock(drill, team, t.x, t.y, 0);
            });
        }

        if (candidates.isEmpty()) {
            ArfUtils.toast("[scarlet]На этой жиле не помещается бур " + drill.localizedName);
            return;
        }

        candidates.sort(t -> {
            ObjectIntMap.Entry<Item> info = oreMap.get(t);
            return info == null ? Integer.MAX_VALUE : -info.value;
        });

        // Рекурсивный поиск оптимальной расстановки буров (точно как в Pointifix/AutoDrill)
        int maxTries = Mathf.clamp(ArfSettings.autoDrillQuality(), 1, 5) * 1000;
        Seq<Tile> selection = new Seq<>();
        recursiveMaxSearch(candidates, drill, oreMap, selection, new Seq<>(), 0, new Seq<>(), maxTries, 0);

        if (selection.isEmpty()) {
            ArfUtils.toast("[scarlet]Не удалось разместить буры.");
            return;
        }

        Seq<BuildPlan> allPlans = new Seq<>();
        IntSet occupied = new IntSet();
        Seq<Tile> placedDrills = new Seq<>();

        for (Tile t : selection) {
            BuildPlan dp = new BuildPlan(t.x, t.y, 0, drill);
            if (tryAddPlan(dp, team, allPlans, occupied)) {
                placedDrills.add(t);
            }
        }

        // Сначала прокладываем конвейеры/каналы (чтобы водокачки не перекрыли выход бурам!)
        int beltCount = 0;
        int bridgeCount = 0;
        if (outputDir != null && !placedDrills.isEmpty()) {
            int[] res = routeConveyorsForDrills(placedDrills, drill, outputDir, team, allPlans, occupied);
            beltCount = res[0];
            bridgeCount = res[1];
        }

        // Затем добавляем водяные экстракторы и энергоузлы (как в Auto Drill для Лазерного и Взрывного буров)
        int waterCount = 0;
        int powerCount = 0;
        if (placeSupport && ArfSettings.autoDrillPlaceSupport()) {
            if (isBlockAvailable(Blocks.waterExtractor)) {
                for (Tile dt : placedDrills) {
                    Seq<Tile> nearby = getNearbyForSizes(dt.x, dt.y, drill.size, Blocks.waterExtractor.size);
                    for (Tile n : nearby) {
                        BuildPlan wp = new BuildPlan(n.x, n.y, 0, Blocks.waterExtractor);
                        if (tryAddPlan(wp, team, allPlans, occupied)) {
                            waterCount++;
                            break;
                        }
                    }
                }
            }
            if (isBlockAvailable(Blocks.powerNode)) {
                for (Tile dt : placedDrills) {
                    Seq<Tile> nearby = getNearbyForSizes(dt.x, dt.y, drill.size, Blocks.powerNode.size);
                    for (Tile n : nearby) {
                        BuildPlan pp = new BuildPlan(n.x, n.y, 0, Blocks.powerNode);
                        if (tryAddPlan(pp, team, allPlans, occupied)) {
                            powerCount++;
                            break;
                        }
                    }
                }
            }
        }

        commitPlans(allPlans);
        StringBuilder msg = new StringBuilder("[lime]Автобур: [white]")
            .append(drill.localizedName).append(" — [accent]").append(placedDrills.size).append("[] бур.");
        if (beltCount > 0) msg.append(", [accent]").append(beltCount).append("[] конв.");
        if (bridgeCount > 0) msg.append(", [accent]").append(bridgeCount).append("[] мост.");
        if (waterCount > 0) msg.append(", [accent]").append(waterCount).append("[] водокач.");
        if (powerCount > 0) msg.append(", [accent]").append(powerCount).append("[] энергоузл.");
        ArfUtils.chat(msg.toString());
    }

    private static int recursiveMaxSearch(
        Seq<Tile> tiles, Drill drill, ObjectMap<Tile, ObjectIntMap.Entry<Item>> oreMap,
        Seq<Tile> selection, Seq<Rect> rects, int sum,
        Seq<Integer> triesPerLevel, int maxTries, int level
    ) {
        int max = sum;
        Seq<Tile> maxSelection = selection.copy();

        if (triesPerLevel.size <= level) {
            triesPerLevel.setSize(level + 1);
            triesPerLevel.set(level, 0);
        }

        int limit = Math.max(1, (int) (maxTries / Math.pow(2.0, level + 1)));
        for (int i = 0; i < tiles.size; i++) {
            Tile tile = tiles.get(i);
            Rect rect = getBlockRect(tile.x, tile.y, drill);

            boolean overlaps = false;
            for (int r = 0; r < rects.size; r++) {
                if (rects.get(r).overlaps(rect)) {
                    overlaps = true;
                    break;
                }
            }
            if (overlaps) continue;

            int newSum = sum + oreMap.get(tile).value;
            Seq<Tile> newSel = selection.copy();
            newSel.add(tile);
            Seq<Rect> newRects = rects.copy();
            newRects.add(rect);

            int newMax = recursiveMaxSearch(tiles, drill, oreMap, newSel, newRects, newSum, triesPerLevel, maxTries, level + 1);
            if (newMax > max) {
                max = newMax;
                maxSelection = newSel.copy();
            }

            int tries = triesPerLevel.get(level) + 1;
            triesPerLevel.set(level, tries);
            if (tries >= limit) break;
        }

        selection.clear();
        selection.addAll(maxSelection);
        return max;
    }

    /**
     * Надёжный роутер конвейеров/каналов (с фоллбэком на предметные мосты, если бур окружён другими бурами).
     * Все буры сводятся в единую магистраль с выходом в выбранном направлении outputDir.
     */
    private static int[] routeConveyorsForDrills(
        Seq<Tile> drills, Drill drill, Direction dir, Team team,
        Seq<BuildPlan> allPlans, IntSet occupied
    ) {
        Block belt = pickBestBelt();
        if (belt == null) return new int[]{0, 0};

        // 1. Вычисляем bounding box всех буров и находим свободную точку выхода (exitTile) со стороны dir
        int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE;
        int offset = (drill.size - 1) / 2;
        int high = drill.size / 2;
        for (Tile d : drills) {
            minX = Math.min(minX, d.x - offset);
            minY = Math.min(minY, d.y - offset);
            maxX = Math.max(maxX, d.x + high);
            maxY = Math.max(maxY, d.y + high);
        }

        int midX = (minX + maxX) / 2;
        int midY = (minY + maxY) / 2;
        int rawExitX = switch (dir) {
            case RIGHT -> maxX + 2;
            case LEFT -> minX - 2;
            default -> midX;
        };
        int rawExitY = switch (dir) {
            case UP -> maxY + 2;
            case DOWN -> minY - 2;
            default -> midY;
        };

        Tile exitTile = findNearestPlaceableBelt(rawExitX, rawExitY, belt, dir.rot, team, occupied);
        if (exitTile == null) return new int[]{0, 0};

        // 2. Сортируем буры от ближайшего к выходу к дальнему — дальние буры будут аккуратно вливаться в уже проложенные ленты
        Seq<Tile> sortedDrills = drills.copy();
        sortedDrills.sort(d -> d.dst2(exitTile));

        IntSet beltPositions = new IntSet();
        int placedBelts = 0;
        int placedBridges = 0;

        // Ставим сам выходной конвейер (и +1 шаг наружу), чтобы сеть сразу имела чёткую точку выхода
        if (tryAddPlan(new BuildPlan(exitTile.x, exitTile.y, dir.rot, belt), team, allPlans, occupied)) {
            beltPositions.add(exitTile.pos());
            placedBelts++;
        }
        Tile exitExt = exitTile.nearby(dir.dx, dir.dy);
        if (exitExt != null && tryAddPlan(new BuildPlan(exitExt.x, exitExt.y, dir.rot, belt), team, allPlans, occupied)) {
            beltPositions.add(exitExt.pos());
            placedBelts++;
        }

        int searchMinX = Math.max(0, minX - 10);
        int searchMaxX = Math.min(Vars.world.width() - 1, maxX + 10);
        int searchMinY = Math.max(0, minY - 10);
        int searchMaxY = Math.min(Vars.world.height() - 1, maxY + 10);

        for (Tile dt : sortedDrills) {
            // Собираем все клетки периметра бура
            Seq<Tile> edges = getEdgeTiles(dt.x, dt.y, drill.size);

            // Если бур уже касается существующей ленты — он автоматически выгружает в неё!
            boolean alreadyTouchingBelt = false;
            for (int i = 0; i < edges.size; i++) {
                if (beltPositions.contains(edges.get(i).pos())) {
                    alreadyTouchingBelt = true;
                    break;
                }
            }
            if (alreadyTouchingBelt) continue;

            // Многоисточниковый BFS со всех свободных клеток периметра бура к ближайшей ленте или к exitTile
            Seq<Tile> path = bfsBeltPath(edges, exitTile, beltPositions, occupied, belt, team,
                searchMinX, searchMaxX, searchMinY, searchMaxY);

            if (path != null && !path.isEmpty()) {
                placedBelts += commitBeltPath(path, dir.rot, belt, team, allPlans, occupied, beltPositions);
            } else if (isBlockAvailable(Blocks.itemBridge) && belt != Blocks.duct) {
                // Фоллбэк: бур зажат со всех сторон — пытаемся вывести предметным мостом через соседние буры
                int[] br = routeBridgeEscape(edges, exitTile, beltPositions, occupied, belt, team, allPlans,
                    searchMinX, searchMaxX, searchMinY, searchMaxY);
                placedBridges += br[0];
                placedBelts += br[1];
            }
        }

        return new int[]{placedBelts, placedBridges};
    }

    private static Seq<Tile> bfsBeltPath(
        Seq<Tile> startCandidates, Tile exitTile, IntSet beltPositions, IntSet occupied,
        Block belt, Team team, int minX, int maxX, int minY, int maxY
    ) {
        IntMap<Integer> parent = new IntMap<>();
        IntQueue queue = new IntQueue();

        // Сортируем стартовые клетки периметра по близости к выходу
        Seq<Tile> sortedStarts = startCandidates.copy();
        sortedStarts.sort(t -> t.dst2(exitTile));

        for (int i = 0; i < sortedStarts.size; i++) {
            Tile st = sortedStarts.get(i);
            int pos = st.pos();
            if (occupied.contains(pos)) continue;
            if (!canPlaceBlock(belt, team, st.x, st.y, 0)) continue;
            if (!parent.containsKey(pos)) {
                parent.put(pos, -1);
                queue.addLast(pos);
            }
        }

        int goalPos = exitTile.pos();
        int reached = -1;
        int steps = 0;

        while (!queue.isEmpty() && steps++ < 4000) {
            int curPos = queue.removeFirst();
            Tile cur = Vars.world.tile(curPos);
            if (cur == null) continue;

            for (int d = 0; d < 4; d++) {
                int nx = cur.x + Geometry.d4x[d];
                int ny = cur.y + Geometry.d4y[d];
                if (nx < minX || nx > maxX || ny < minY || ny > maxY) continue;
                Tile nb = Vars.world.tile(nx, ny);
                if (nb == null) continue;
                int nPos = nb.pos();

                if (nPos == goalPos || beltPositions.contains(nPos)) {
                    parent.put(nPos, curPos);
                    reached = nPos;
                    break;
                }

                if (parent.containsKey(nPos)) continue;
                if (occupied.contains(nPos)) continue;
                if (!canPlaceBlock(belt, team, nx, ny, d)) continue;

                parent.put(nPos, curPos);
                queue.addLast(nPos);
            }
            if (reached != -1) break;
        }

        if (reached == -1) return null;

        Seq<Tile> path = new Seq<>();
        int cur = reached;
        while (cur != -1) {
            Tile t = Vars.world.tile(cur);
            if (t != null) path.add(t);
            cur = parent.get(cur, -1);
        }
        path.reverse();
        return path;
    }

    private static int commitBeltPath(
        Seq<Tile> path, int fallbackRot, Block belt, Team team,
        Seq<BuildPlan> allPlans, IntSet occupied, IntSet beltPositions
    ) {
        int added = 0;
        for (int i = 0; i < path.size; i++) {
            Tile t = path.get(i);
            int pos = t.pos();
            if (beltPositions.contains(pos)) break;

            int rot = fallbackRot;
            if (i + 1 < path.size) {
                Tile next = path.get(i + 1);
                rot = dirBetween(t.x, t.y, next.x, next.y);
            } else if (i > 0) {
                Tile prev = path.get(i - 1);
                rot = dirBetween(prev.x, prev.y, t.x, t.y);
            }

            BuildPlan bp = new BuildPlan(t.x, t.y, rot, belt);
            if (tryAddPlan(bp, team, allPlans, occupied)) {
                beltPositions.add(pos);
                added++;
            }
        }
        return added;
    }

    /** Пытается вывести руду из окружённого бура через предметный мост (до 4 клеток) на ближайшую свободную клетку. */
    private static int[] routeBridgeEscape(
        Seq<Tile> edges, Tile exitTile, IntSet beltPositions, IntSet occupied,
        Block belt, Team team, Seq<BuildPlan> allPlans,
        int minX, int maxX, int minY, int maxY
    ) {
        for (Tile st : edges) {
            if (occupied.contains(st.pos())) continue;
            if (!canPlaceBlock(Blocks.itemBridge, team, st.x, st.y, 0)) continue;

            for (int dist = 4; dist >= 2; dist--) {
                for (int d = 0; d < 4; d++) {
                    Tile land = st.nearby(Geometry.d4x[d] * dist, Geometry.d4y[d] * dist);
                    if (land == null) continue;
                    if (occupied.contains(land.pos())) continue;
                    if (!canPlaceBlock(Blocks.itemBridge, team, land.x, land.y, 0)) continue;

                    Seq<Tile> landEdges = getEdgeTiles(land.x, land.y, 1);
                    Seq<Tile> tail = bfsBeltPath(landEdges, exitTile, beltPositions, occupied, belt, team,
                        minX, maxX, minY, maxY);
                    if (tail != null && !tail.isEmpty()) {
                        Point2 cfg = new Point2(land.x - st.x, land.y - st.y);
                        BuildPlan inBridge = new BuildPlan(st.x, st.y, 0, Blocks.itemBridge, cfg);
                        BuildPlan outBridge = new BuildPlan(land.x, land.y, 0, Blocks.itemBridge, new Point2(0, 0));
                        int bridges = 0;
                        if (tryAddPlan(inBridge, team, allPlans, occupied)) bridges++;
                        if (tryAddPlan(outBridge, team, allPlans, occupied)) bridges++;
                        int belts = commitBeltPath(tail, d, belt, team, allPlans, occupied, beltPositions);
                        return new int[]{bridges, belts};
                    }
                }
            }
        }
        return new int[]{0, 0};
    }

    private static Tile findNearestPlaceableBelt(int cx, int cy, Block belt, int rot, Team team, IntSet occupied) {
        for (int r = 0; r <= 8; r++) {
            for (int dx = -r; dx <= r; dx++) {
                for (int dy = -r; dy <= r; dy++) {
                    if (Math.abs(dx) != r && Math.abs(dy) != r) continue;
                    Tile t = Vars.world.tile(cx + dx, cy + dy);
                    if (t == null || occupied.contains(t.pos())) continue;
                    if (canPlaceBlock(belt, team, t.x, t.y, rot)) {
                        return t;
                    }
                }
            }
        }
        return null;
    }

    // =========================================================================
    // 3. WALL DRILL (стеновые буры Эрекира: Plasma Bore + каналы + лучевые узлы)
    // =========================================================================

    private static void fillWallDrill(Tile source, BeamDrill drill, Direction dir) {
        Team team = Vars.player.team();
        Item wallOre = source.wallDrop();
        if (wallOre == null) return;

        Seq<Tile> wallTiles = getConnectedWallTiles(source, wallOre, dir);
        if (wallTiles.isEmpty()) return;

        Direction opp = dir.opposite();
        Point2 drillOff = wallDrillOffset(dir, drill.size);
        Point2 ductOff = wallDuctOffset(opp, drill.size);

        Seq<BuildPlan> allPlans = new Seq<>();
        IntSet occupied = new IntSet();
        Seq<Tile> boreTiles = new Seq<>();
        IntSet usedSecondary = new IntSet();

        // 1) Расставляем стеновые буры вдоль стены
        for (Tile wt : wallTiles) {
            for (int i = 0; i < drill.range; i++) {
                Tile bt = wt.nearby((i + 1) * -dir.dx + drillOff.x, (i + 1) * -dir.dy + drillOff.y);
                if (bt == null) continue;

                int sa = dir.secondary(bt.x, bt.y);
                boolean secBusy = false;
                for (int j = -(drill.size - 1) / 2; j <= drill.size / 2; j++) {
                    if (usedSecondary.contains(sa + j)) {
                        secBusy = true;
                        break;
                    }
                }
                if (secBusy) continue;

                BuildPlan bp = new BuildPlan(bt.x, bt.y, dir.rot, drill);
                if (tryAddPlan(bp, team, allPlans, occupied)) {
                    for (int j = -(drill.size - 1) / 2; j <= drill.size / 2; j++) {
                        usedSecondary.add(sa + j);
                    }
                    boreTiles.add(bt);
                    break;
                }
            }
        }

        if (boreTiles.isEmpty()) {
            ArfUtils.toast("[scarlet]Не удалось разместить стеновые буры у этой стены.");
            return;
        }

        // 2) Прокладываем единую линию каналов (Blocks.duct) за бурами и выводим в сторону opp
        int ductCount = 0;
        if (isBlockAvailable(Blocks.duct)) {
            Tile outerBore = boreTiles.max(t -> -dir.primary(t.x, t.y));
            int trunkPrimary = dir.primary(outerBore.x, outerBore.y) + opp.primary(opp.dx - ductOff.x, opp.dy - ductOff.y);
            int minSec = Integer.MAX_VALUE, maxSec = Integer.MIN_VALUE;
            for (Tile bt : boreTiles) {
                int s = dir.secondary(bt.x, bt.y);
                minSec = Math.min(minSec, s - (drill.size - 1) / 2);
                maxSec = Math.max(maxSec, s + drill.size / 2);
            }
            int midSec = (minSec + maxSec) / 2;

            Tile exitTile = tileFromAxes(dir, trunkPrimary, midSec);
            if (exitTile == null || occupied.contains(exitTile.pos()) || !canPlaceBlock(Blocks.duct, team, exitTile.x, exitTile.y, opp.rot)) {
                exitTile = findNearestPlaceableBelt(
                    outerBore.x + opp.dx * (drill.size / 2 + 1),
                    outerBore.y + opp.dy * (drill.size / 2 + 1),
                    Blocks.duct, opp.rot, team, occupied);
            }

            if (exitTile != null) {
                IntSet ductPositions = new IntSet();
                if (tryAddPlan(new BuildPlan(exitTile.x, exitTile.y, opp.rot, Blocks.duct), team, allPlans, occupied)) {
                    ductPositions.add(exitTile.pos());
                    ductCount++;
                }
                Tile ext = exitTile.nearby(opp.dx, opp.dy);
                if (ext != null && tryAddPlan(new BuildPlan(ext.x, ext.y, opp.rot, Blocks.duct), team, allPlans, occupied)) {
                    ductPositions.add(ext.pos());
                    ductCount++;
                }

                int minX = Math.max(0, outerBore.x - 24);
                int maxX = Math.min(Vars.world.width() - 1, outerBore.x + 24);
                int minY = Math.max(0, outerBore.y - 24);
                int maxY = Math.min(Vars.world.height() - 1, outerBore.y + 24);

                final Tile finalExit = exitTile;
                Seq<Tile> sortedBores = boreTiles.copy();
                sortedBores.sort(t -> t.dst2(finalExit));
                for (Tile bt : sortedBores) {
                    Seq<Tile> edges = getEdgeTiles(bt.x, bt.y, drill.size);
                    boolean touches = false;
                    for (Tile e : edges) {
                        if (ductPositions.contains(e.pos())) {
                            touches = true;
                            break;
                        }
                    }
                    if (touches) continue;
                    Seq<Tile> path = bfsBeltPath(edges, exitTile, ductPositions, occupied, Blocks.duct, team,
                        minX, maxX, minY, maxY);
                    if (path != null && !path.isEmpty()) {
                        ductCount += commitBeltPath(path, opp.rot, Blocks.duct, team, allPlans, occupied, ductPositions);
                    }
                }
            }
        }

        // 3) Ставим лучевые энергоузлы (Blocks.beamNode) рядом с бурами
        int nodeCount = 0;
        if (isBlockAvailable(Blocks.beamNode)) {
            for (Tile bt : boreTiles) {
                Seq<Tile> nearby = getEdgeTiles(bt.x, bt.y, drill.size);
                for (Tile n : nearby) {
                    BuildPlan np = new BuildPlan(n.x, n.y, 0, Blocks.beamNode);
                    if (tryAddPlan(np, team, allPlans, occupied)) {
                        nodeCount++;
                        break;
                    }
                }
            }
        }

        commitPlans(allPlans);
        ArfUtils.chat("[lime]Автобур (стены): [white]" + drill.localizedName + " — [accent]" + boreTiles.size
            + "[] бур., [accent]" + ductCount + "[] канал., [accent]" + nodeCount + "[] лучев. узл.");
    }

    private static Tile tileFromAxes(Direction dir, int primary, int secondary) {
        int x = dir.dx != 0 ? primary * dir.dx : secondary * dir.dy;
        int y = dir.dy != 0 ? primary * dir.dy : secondary * dir.dx;
        return Vars.world.tile(x, y);
    }

    private static Seq<Tile> getConnectedWallTiles(Tile start, Item wallOre, Direction dir) {
        Queue<Tile> q = new Queue<>();
        IntSet visited = new IntSet();
        Seq<Tile> tiles = new Seq<>();
        q.addLast(start);
        visited.add(start.pos());

        while (!q.isEmpty() && tiles.size < 60) {
            Tile cur = q.removeFirst();
            if (cur.wallDrop() == wallOre) {
                tiles.add(cur);
                for (int dx = -2; dx <= 2; dx++) {
                    for (int dy = -2; dy <= 2; dy++) {
                        if (dx == 0 && dy == 0) continue;
                        Tile nb = cur.nearby(dx, dy);
                        if (nb == null || visited.contains(nb.pos())) continue;
                        Tile front = nb.nearby(-dir.dx, -dir.dy);
                        if (front != null && !front.solid()) {
                            visited.add(nb.pos());
                            q.addLast(nb);
                        }
                    }
                }
            }
        }

        Seq<Tile> copy = tiles.copy();
        tiles.retainAll(t1 -> {
            int pa1 = dir.primary(t1.x, t1.y);
            int sa1 = dir.secondary(t1.x, t1.y);
            return !copy.contains(t2 -> t2 != t1 && dir.secondary(t2.x, t2.y) == sa1 && dir.primary(t2.x, t2.y) < pa1);
        });
        tiles.sort(t -> dir.secondary(t.x, t.y));
        return tiles;
    }

    private static Point2 wallDrillOffset(Direction dir, int size) {
        int off2 = size / 2;
        return switch (dir) {
            case RIGHT -> new Point2(-off2, 0);
            case UP -> new Point2(0, -off2);
            case LEFT -> new Point2(-off2, -1);
            case DOWN -> new Point2(-off2, 0);
        };
    }

    private static Point2 wallDuctOffset(Direction dir, int size) {
        int off1 = (size - 1) / 2;
        int off2 = size / 2;
        return switch (dir) {
            case RIGHT -> new Point2(-off2, 0);
            case UP -> new Point2(0, -off2);
            case LEFT, DOWN -> new Point2(off1, 0);
        };
    }

    // =========================================================================
    // Общие утилиты проверки и постановки планов
    // =========================================================================

    private static Seq<Tile> getConnectedFloorTiles(Tile start, Item ore, int maxTiles) {
        IntQueue queue = new IntQueue();
        IntSet visited = new IntSet();
        Seq<Tile> result = new Seq<>();
        queue.addLast(start.pos());
        visited.add(start.pos());

        Block checkWall = Blocks.copperWall.environmentBuildable() ? Blocks.copperWall : Blocks.berylliumWall;
        Team team = Vars.player.team();

        while (!queue.isEmpty() && result.size < maxTiles) {
            Tile cur = Vars.world.tile(queue.removeFirst());
            if (cur == null) continue;
            if (!Build.validPlace(checkWall, team, cur.x, cur.y, 0)) continue;

            if (cur.drop() == ore) {
                result.add(cur);
                for (int dx = -1; dx <= 1; dx++) {
                    for (int dy = -1; dy <= 1; dy++) {
                        if (dx == 0 && dy == 0) continue;
                        Tile nb = cur.nearby(dx, dy);
                        if (nb != null && visited.add(nb.pos())) {
                            queue.addLast(nb.pos());
                        }
                    }
                }
            }
        }
        result.sort(Tile::pos);
        return result;
    }

    private static void expandArea(Seq<Tile> tiles, int radius) {
        IntSet present = new IntSet();
        for (Tile t : tiles) present.add(t.pos());
        Seq<Tile> extra = new Seq<>();

        for (int i = 0; i < tiles.size; i++) {
            Tile t = tiles.get(i);
            for (int dx = -radius; dx <= radius; dx++) {
                for (int dy = -radius; dy <= radius; dy++) {
                    if (dx == 0 && dy == 0) continue;
                    Tile nb = t.nearby(dx, dy);
                    if (nb != null && present.add(nb.pos())) {
                        extra.add(nb);
                    }
                }
            }
        }
        tiles.addAll(extra);
    }

    private static ObjectIntMap.Entry<Item> countOre(Tile tile, Drill drill) {
        ObjectIntMap<Item> counts = new ObjectIntMap<>();
        linkedTmp.clear();
        tile.getLinkedTilesAs(drill, linkedTmp);
        for (int i = 0; i < linkedTmp.size; i++) {
            Tile other = linkedTmp.get(i);
            if (drill.canMine(other)) {
                Item drop = drill.getDrop(other);
                if (drop != null) counts.increment(drop, 0, 1);
            }
        }
        if (counts.isEmpty()) return null;

        Item bestItem = null;
        int bestCount = -1;
        for (ObjectIntMap.Entry<Item> e : counts.entries()) {
            if (bestItem == null
                || (!e.key.lowPriority && bestItem.lowPriority)
                || (e.key.lowPriority == bestItem.lowPriority && (e.value > bestCount || (e.value == bestCount && e.key.id > bestItem.id)))) {
                bestItem = e.key;
                bestCount = e.value;
            }
        }
        ObjectIntMap.Entry<Item> res = new ObjectIntMap.Entry<>();
        res.key = bestItem;
        res.value = bestCount;
        return res;
    }

    private static boolean isWithinWorld(Block block, int x, int y) {
        int low = (block.size - 1) / 2;
        int high = block.size / 2;
        return x - low >= 0 && y - low >= 0
            && x + high < Vars.world.width()
            && y + high < Vars.world.height();
    }

    private static boolean canPlaceBlock(Block block, Team team, int x, int y, int rot) {
        return isWithinWorld(block, x, y) && Build.validPlace(block, team, x, y, rot);
    }

    private static boolean tryAddPlan(BuildPlan plan, Team team, Seq<BuildPlan> allPlans, IntSet occupied) {
        if (!canPlaceBlock(plan.block, team, plan.x, plan.y, plan.rotation)) return false;

        int low = (plan.block.size - 1) / 2;
        int high = plan.block.size / 2;
        for (int tx = plan.x - low; tx <= plan.x + high; tx++) {
            for (int ty = plan.y - low; ty <= plan.y + high; ty++) {
                Tile t = Vars.world.tile(tx, ty);
                if (t == null || occupied.contains(t.pos())) return false;
            }
        }

        for (int tx = plan.x - low; tx <= plan.x + high; tx++) {
            for (int ty = plan.y - low; ty <= plan.y + high; ty++) {
                Tile t = Vars.world.tile(tx, ty);
                if (t != null) occupied.add(t.pos());
            }
        }
        allPlans.add(plan);
        return true;
    }

    private static void commitPlans(Seq<BuildPlan> plans) {
        Unit unit = Vars.player != null ? Vars.player.unit() : null;
        if (unit == null) return;
        for (int i = 0; i < plans.size; i++) {
            unit.addBuild(plans.get(i));
        }
    }

    private static Rect getBlockRect(int x, int y, Block block) {
        int offset = (block.size - 1) / 2;
        return new Rect(x - offset, y - offset, block.size, block.size);
    }

    private static Seq<Tile> getEdgeTiles(int x, int y, int size) {
        Seq<Tile> out = new Seq<>();
        Point2[] edges = Edges.getEdges(size);
        for (Point2 p : edges) {
            Tile t = Vars.world.tile(x + p.x, y + p.y);
            if (t != null) out.add(t);
        }
        return out;
    }

    private static Seq<Tile> getNearbyForSizes(int x, int y, int size1, int size2) {
        int off1 = (size1 % 2 == 1 && size2 % 2 == 0) ? 1 : 0;
        int off2 = (size2 * 2 - 1) / 2;
        return getEdgeTiles(x - off1, y - off1, size1 + off2);
    }

    private static boolean isBlockAvailable(Block b) {
        if (b == null || !b.isVisible() || !b.environmentBuildable()) return false;
        if (Vars.state.rules.bannedBlocks.contains(b)) return false;
        return b.unlockedNow() || Vars.state.rules.infiniteResources || !Vars.state.isCampaign();
    }

    private static Block pickBestBelt() {
        Block[] candidates = {Blocks.titaniumConveyor, Blocks.conveyor, Blocks.duct};
        for (Block b : candidates) {
            if (isBlockAvailable(b)) return b;
        }
        return Blocks.conveyor;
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
        if (!isActive() || !Vars.state.isGame()) return;

        Draw.z(Layer.overlayUI);
        float pulse = 0.6f + 0.35f * Mathf.absin(Time.globalTime, 5f, 1f);

        if (active && selectedTile == null && !Core.scene.hasMouse()) {
            Tile hover = Vars.world.tileWorld(Core.input.mouseWorldX(), Core.input.mouseWorldY());
            if (hover != null) {
                boolean hasOre = hover.drop() != null || hover.wallDrop() != null;
                Color c = hasOre ? Pal.heal : Color.scarlet;
                Lines.stroke(2f, c.cpy().a(pulse));
                Lines.rect(hover.worldx() - 4f, hover.worldy() - 4f, 8f, 8f);
            }
        } else if (selectedTile != null) {
            Lines.stroke(2f, Pal.accent.cpy().a(pulse));
            Lines.rect(selectedTile.worldx() - 4.5f, selectedTile.worldy() - 4.5f, 9f, 9f);
        }

        Draw.reset();
    }
}
