package clientarf.features;

import arc.Core;
import arc.graphics.Color;
import arc.graphics.g2d.Draw;
import arc.graphics.g2d.Lines;
import arc.math.Mathf;
import arc.struct.IntSet;
import arc.struct.Seq;
import arc.util.Time;
import clientarf.core.ArfSettings;
import mindustry.Vars;
import mindustry.gen.Building;
import mindustry.gen.Tex;
import mindustry.graphics.Layer;
import mindustry.world.Block;
import mindustry.world.Tile;
import mindustry.world.blocks.distribution.Conveyor;
import mindustry.world.blocks.distribution.DirectionBridge;
import mindustry.world.blocks.distribution.Duct;
import mindustry.world.blocks.distribution.DuctRouter;
import mindustry.world.blocks.distribution.ItemBridge;
import mindustry.world.blocks.distribution.Junction;
import mindustry.world.blocks.distribution.MassDriver;
import mindustry.world.blocks.distribution.OverflowDuct;
import mindustry.world.blocks.distribution.OverflowGate;
import mindustry.world.blocks.distribution.Router;
import mindustry.world.blocks.distribution.Sorter;
import mindustry.world.blocks.liquid.Conduit;
import mindustry.world.blocks.liquid.LiquidBridge;
import mindustry.world.blocks.liquid.LiquidJunction;
import mindustry.world.blocks.liquid.LiquidRouter;
import mindustry.world.blocks.storage.Unloader;

/**
 * Скан лент и труб (по мотивам morj/TransportScan):
 * При наведении на любой логистический блок подсвечивает всю входящую цепочку (голубым)
 * и всю исходящую цепочку (зелёным) с анимированными стрелками потока.
 */
public final class ArfTransportScan {
    private static final int MAX_CHAIN = 140;

    private static final Color COLOR_UPSTREAM = Color.valueOf("38bdf8");   // откуда идёт
    private static final Color COLOR_DOWNSTREAM = Color.valueOf("4ade80"); // куда идёт
    private static final Color COLOR_ORIGIN = Color.valueOf("facc15");     // блок под курсором

    private static final Seq<Building> downstream = new Seq<>();
    private static final Seq<Building> upstream = new Seq<>();
    private static final Seq<Building> edgeFrom = new Seq<>();
    private static final Seq<Building> edgeTo = new Seq<>();
    private static final Seq<Boolean> edgeIsUp = new Seq<>();

    private static int lastOriginPos = -1;
    private static float refreshTimer = 0f;

    private ArfTransportScan() {}

    public static void clear() {
        downstream.clear();
        upstream.clear();
        edgeFrom.clear();
        edgeTo.clear();
        edgeIsUp.clear();
        lastOriginPos = -1;
    }

    public static boolean isLogisticsBlock(Block b) {
        return b instanceof Conveyor
            || b instanceof Duct
            || b instanceof ItemBridge
            || b instanceof DirectionBridge
            || b instanceof Router
            || b instanceof DuctRouter
            || b instanceof Sorter
            || b instanceof OverflowGate
            || b instanceof OverflowDuct
            || b instanceof Junction
            || b instanceof Unloader
            || b instanceof Conduit
            || b instanceof LiquidBridge
            || b instanceof LiquidRouter
            || b instanceof LiquidJunction
            || b instanceof MassDriver;
    }

    public static void draw() {
        if (!ArfSettings.showTransportScan || !Vars.state.isGame() || Vars.player == null) return;
        if (Core.scene != null && Core.scene.hasMouse()) return;

        Building hovered = Vars.world.buildWorld(Core.input.mouseWorldX(), Core.input.mouseWorldY());
        if (hovered == null || !isLogisticsBlock(hovered.block)) {
            lastOriginPos = -1;
            return;
        }

        refreshTimer += Time.delta;
        if (hovered.pos() != lastOriginPos || refreshTimer >= 15f) {
            lastOriginPos = hovered.pos();
            refreshTimer = 0f;
            traceChain(hovered);
        }

        Draw.z(Layer.overlayUI);
        float progress = (Time.globalTime % 45f) / 45f;

        // Входящая цепочка (откуда)
        drawNodes(upstream, COLOR_UPSTREAM);
        // Исходящая цепочка (куда)
        drawNodes(downstream, COLOR_DOWNSTREAM);

        // Соединительные линии и стрелки направления потока
        for (int i = 0; i < edgeFrom.size; i++) {
            Building a = edgeFrom.get(i);
            Building b = edgeTo.get(i);
            Color col = edgeIsUp.get(i) ? COLOR_UPSTREAM : COLOR_DOWNSTREAM;

            Lines.stroke(1.4f, col.cpy().a(0.75f));
            Lines.line(a.x, a.y, b.x, b.y);

            float ax = Mathf.lerp(a.x, b.x, progress);
            float ay = Mathf.lerp(a.y, b.y, progress);
            float angle = Mathf.angle(b.x - a.x, b.y - a.y);
            Draw.color(col);
            Tex.logicNode.draw(ax - 3.5f, ay - 3.5f, 3.5f, 3.5f, 7f, 7f, 1f, 1f, angle);
        }

        // Сам блок под курсором
        float hs = hovered.block.size * Vars.tilesize;
        Lines.stroke(2.2f, COLOR_ORIGIN);
        Lines.rect(hovered.x - hs / 2f, hovered.y - hs / 2f, hs, hs);

        Draw.reset();
    }

    private static void drawNodes(Seq<Building> nodes, Color col) {
        Lines.stroke(1.4f, col.cpy().a(0.85f));
        for (int i = 0; i < nodes.size; i++) {
            Building b = nodes.get(i);
            float sz = b.block.size * Vars.tilesize;
            Lines.rect(b.x - sz / 2f, b.y - sz / 2f, sz, sz);
        }
    }

    private static void traceChain(Building origin) {
        downstream.clear();
        upstream.clear();
        edgeFrom.clear();
        edgeTo.clear();
        edgeIsUp.clear();

        boolean liquidMode = isLiquidBlock(origin.block);

        // 1. Трассировка вперёд (куда уходят ресурсы)
        IntSet visitedDown = new IntSet();
        Seq<Building> queue = new Seq<>();
        visitedDown.add(origin.pos());
        queue.add(origin);

        Seq<Building> nexts = new Seq<>();
        while (!queue.isEmpty() && downstream.size < MAX_CHAIN) {
            Building cur = queue.remove(0);
            nexts.clear();
            collectOutputs(cur, liquidMode, nexts);
            for (int i = 0; i < nexts.size; i++) {
                Building nb = nexts.get(i);
                if (nb == null || nb.team != origin.team) continue;
                edgeFrom.add(cur);
                edgeTo.add(nb);
                edgeIsUp.add(false);
                if (visitedDown.add(nb.pos())) {
                    downstream.add(nb);
                    if (isLogisticsBlock(nb.block)) {
                        queue.add(nb);
                    }
                }
            }
        }

        // 2. Трассировка назад (откуда приходят ресурсы)
        IntSet visitedUp = new IntSet();
        queue.clear();
        visitedUp.add(origin.pos());
        queue.add(origin);

        while (!queue.isEmpty() && upstream.size < MAX_CHAIN) {
            Building cur = queue.remove(0);
            nexts.clear();
            collectInputs(cur, liquidMode, nexts);
            for (int i = 0; i < nexts.size; i++) {
                Building nb = nexts.get(i);
                if (nb == null || nb.team != origin.team) continue;
                edgeFrom.add(nb);
                edgeTo.add(cur);
                edgeIsUp.add(true);
                if (visitedUp.add(nb.pos())) {
                    upstream.add(nb);
                    if (isLogisticsBlock(nb.block)) {
                        queue.add(nb);
                    }
                }
            }
        }
    }

    private static boolean isLiquidBlock(Block b) {
        return b instanceof Conduit || b instanceof LiquidBridge || b instanceof LiquidRouter || b instanceof LiquidJunction;
    }

    private static void collectOutputs(Building b, boolean liquidMode, Seq<Building> out) {
        if (b instanceof ItemBridge.ItemBridgeBuild ib && ib.link != -1) {
            Tile t = Vars.world.tile(ib.link);
            if (t != null && t.build != null && t.build != b) {
                out.add(t.build);
                return;
            }
        }
        if (b instanceof DirectionBridge.DirectionBridgeBuild db) {
            Building linked = db.findLink();
            if (linked != null && linked != b) {
                out.add(linked);
                return;
            }
        }
        if (b instanceof MassDriver.MassDriverBuild md && md.link != -1) {
            Tile t = Vars.world.tile(md.link);
            if (t != null && t.build != null && t.build != b) {
                out.add(t.build);
                return;
            }
        }

        if (b.block.rotate && (b.block instanceof Conveyor || b.block instanceof Duct || b.block instanceof Conduit)) {
            Building f = b.front();
            if (f != null && f != b && compatible(f, liquidMode)) out.add(f);
            return;
        }

        // Маршрутизаторы, мосты-выходы, сортировщики, перекрёстки — все соседние совместимые блоки, не смотрящие в нас
        if (b.proximity != null) {
            for (int i = 0; i < b.proximity.size; i++) {
                Building nb = b.proximity.get(i);
                if (nb == null || nb == b || !compatible(nb, liquidMode)) continue;
                if (nb.block.rotate && (nb.block instanceof Conveyor || nb.block instanceof Duct || nb.block instanceof Conduit)
                    && nb.front() == b) {
                    continue;
                }
                out.add(nb);
            }
        }
    }

    private static void collectInputs(Building b, boolean liquidMode, Seq<Building> in) {
        // Обычные соседи, которые выдают в b
        if (b.proximity != null) {
            for (int i = 0; i < b.proximity.size; i++) {
                Building nb = b.proximity.get(i);
                if (nb == null || nb == b) continue;
                if (nb.block.rotate && (nb.block instanceof Conveyor || nb.block instanceof Duct || nb.block instanceof Conduit)) {
                    if (nb.front() == b && compatible(nb, liquidMode)) {
                        in.add(nb);
                    }
                } else if (isLogisticsBlock(nb.block) && compatible(nb, liquidMode)) {
                    // Мост-приёмник или роутер рядом
                    if (nb instanceof ItemBridge.ItemBridgeBuild ib && ib.link != -1) continue;
                    in.add(nb);
                } else if (!isLogisticsBlock(nb.block) && (liquidMode ? nb.block.outputsLiquid : nb.block.hasItems)) {
                    // Источник (завод/бур/насос/ядро), примыкающий напрямую
                    in.add(nb);
                }
            }
        }

        // Проверяем входящие мосты (ItemBridge / LiquidBridge) и MassDriver в радиусе 25 тайлов
        if (b instanceof ItemBridge.ItemBridgeBuild || b instanceof MassDriver.MassDriverBuild) {
            Seq<Building> builds = b.team.data().buildings;
            for (int i = 0; i < builds.size; i++) {
                Building cand = builds.get(i);
                if (cand instanceof ItemBridge.ItemBridgeBuild ib && ib.link == b.pos()) {
                    in.add(ib);
                } else if (cand instanceof MassDriver.MassDriverBuild md && md.link == b.pos()) {
                    in.add(md);
                }
            }
        }
    }

    private static boolean compatible(Building b, boolean liquidMode) {
        if (!isLogisticsBlock(b.block)) {
            return liquidMode ? b.block.hasLiquids : b.block.hasItems;
        }
        return isLiquidBlock(b.block) == liquidMode;
    }
}
