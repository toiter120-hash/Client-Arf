package clientarf.features;

import arc.Core;
import arc.graphics.Color;
import arc.graphics.g2d.Draw;
import arc.graphics.g2d.Font;
import arc.graphics.g2d.Lines;
import arc.math.Mathf;
import arc.math.geom.Rect;
import arc.struct.IntMap;
import arc.struct.Seq;
import arc.util.Align;
import arc.util.Nullable;
import arc.util.Strings;
import arc.util.Time;
import arc.util.Tmp;
import clientarf.core.ArfCamera;
import clientarf.core.ArfSettings;
import clientarf.core.ArfUtils;
import mindustry.Vars;
import mindustry.content.Blocks;
import mindustry.game.EventType;
import mindustry.gen.Building;
import mindustry.gen.Call;
import mindustry.gen.Player;
import mindustry.gen.Unit;
import mindustry.graphics.Layer;
import mindustry.graphics.Pal;
import mindustry.type.UnitType;
import mindustry.ui.Fonts;
import mindustry.world.Block;
import mindustry.world.Tile;
import mindustry.world.blocks.ConstructBlock;
import mindustry.world.blocks.defense.OverdriveProjector;
import mindustry.world.blocks.logic.LogicBlock;
import mindustry.world.blocks.power.ImpactReactor;
import mindustry.world.blocks.power.NuclearReactor;
import mindustry.world.blocks.power.PowerNode;
import mindustry.world.blocks.storage.CoreBlock;

/**
 * Расширенный журнал действий игроков/юнитов, трекер смертей, кэш удалённых блоков (для точной отрисовки спрайта
 * и названия снесённого блока на карте) и сканер/патчер Анти-Attem.
 */
public final class ArfAntiGrief {
    public enum ActionType {
        BUILD, BREAK, CONFIG, DESTROY, SUSPICIOUS
    }

    public static class ActionRecord {
        public final ActionType type;
        public final String actor;
        public final String detail;
        public final @Nullable Block block;
        public final int rotation;
        public final int tileX, tileY;
        public final long timeMs;

        public ActionRecord(ActionType type, String actor, String detail, @Nullable Block block, int rotation, int tileX, int tileY) {
            this.type = type;
            this.actor = actor;
            this.detail = detail;
            this.block = block;
            this.rotation = rotation;
            this.tileX = tileX;
            this.tileY = tileY;
            this.timeMs = Time.millis();
        }
    }

    public static class DeathRecord {
        public final UnitType unitType;
        public final String owner;
        public final float worldX, worldY;
        public final int tileX, tileY;
        public final long timeMs;

        public DeathRecord(UnitType unitType, String owner, float worldX, float worldY) {
            this.unitType = unitType;
            this.owner = owner;
            this.worldX = worldX;
            this.worldY = worldY;
            this.tileX = Mathf.round(worldX / Vars.tilesize);
            this.tileY = Mathf.round(worldY / Vars.tilesize);
            this.timeMs = Time.millis();
        }
    }

    public static class SuspiciousProc {
        public final LogicBlock.LogicBuild build;
        public final String reason;
        public final boolean confirmedAttem;

        public SuspiciousProc(LogicBlock.LogicBuild build, String reason, boolean confirmedAttem) {
            this.build = build;
            this.reason = reason;
            this.confirmedAttem = confirmedAttem;
        }
    }

    private static class TileSnapshot {
        final Block block;
        final int rotation;

        TileSnapshot(Block block, int rotation) {
            this.block = block;
            this.rotation = rotation;
        }
    }

    private static final int MAX_RECORDS = 5000;
    private static final int MAX_DEATHS = 500;

    private static final String PATCH_CODE =
        "print \"Patched suspicious logic (Client-Arf)\"\n" +
        "print \"https://mindustry.dev/attem\"\n";

    private static final String[] CONFIRMED_ATTEM_SIGNATURES = {
        "ulocate building core false @copper outx outy found core",
        "control config sorter1 @plastanium 0 0 0",
        "print \"SET UNIT CAP HERE\"",
        "op mul fx @thisx -10000"
    };

    private static final Seq<ActionRecord> actions = new Seq<>();
    private static final IntMap<ActionRecord> latestByTile = new IntMap<>();
    private static final IntMap<TileSnapshot> tileBlockCache = new IntMap<>();
    private static final Seq<DeathRecord> deaths = new Seq<>();

    private ArfAntiGrief() {}

    public static Seq<ActionRecord> getActions() { return actions; }
    public static Seq<DeathRecord> getDeaths() { return deaths; }

    public static void clear() {
        actions.clear();
        latestByTile.clear();
        tileBlockCache.clear();
        deaths.clear();
    }

    /** Индексирует все существующие блоки на карте после загрузки мира, чтобы всегда знать тип сносимого блока. */
    public static void snapshotWorld() {
        tileBlockCache.clear();
        if (Vars.world == null || Vars.world.tiles == null) return;
        for (Tile t : Vars.world.tiles) {
            if (t == null || !t.isCenter()) continue;
            Block b = t.block();
            if (b != null && b != Blocks.air && !(b instanceof ConstructBlock)) {
                int rot = t.build != null ? t.build.rotation : 0;
                tileBlockCache.put(t.pos(), new TileSnapshot(b, rot));
            }
        }
    }

    /** Запоминает блок на тайле ДО его изменения/удаления. */
    public static void onTilePreChange(EventType.TilePreChangeEvent e) {
        if (e.tile == null) return;
        Tile t = e.tile;
        Block b = t.block();
        if (b instanceof ConstructBlock && t.build instanceof ConstructBlock.ConstructBuild cb) {
            if (cb.current != null && cb.current != Blocks.air) {
                tileBlockCache.put(t.pos(), new TileSnapshot(cb.current, cb.rotation));
            }
            return;
        }
        if (b != null && b != Blocks.air && t.isCenter()) {
            int rot = t.build != null ? t.build.rotation : 0;
            tileBlockCache.put(t.pos(), new TileSnapshot(b, rot));
        }
    }

    /** Запоминает какой именно блок начали строить или сносить (из ConstructBuild.current). */
    public static void onBlockBuildBegin(EventType.BlockBuildBeginEvent e) {
        if (e.tile == null) return;
        if (e.tile.build instanceof ConstructBlock.ConstructBuild cb) {
            Block real = cb.current != null && cb.current != Blocks.air ? cb.current : cb.previous;
            if (real != null && real != Blocks.air) {
                tileBlockCache.put(e.tile.pos(), new TileSnapshot(real, cb.rotation));
            }
        }
    }

    public static void onBlockBuildEnd(EventType.BlockBuildEndEvent e) {
        if (e.tile == null || Vars.player == null || e.team != Vars.player.team()) return;

        String actor;
        Player p = null;
        if (e.unit != null && e.unit.isPlayer()) {
            p = e.unit.getPlayer();
            actor = p != null ? p.coloredName() : "Игрок";
        } else if (e.unit != null) {
            actor = "[lightgray]" + e.unit.type.localizedName;
        } else {
            actor = "[lightgray]Команда";
        }

        Block block;
        int rotation = 0;

        if (e.breaking) {
            // К моменту BlockBuildEndEvent(breaking=true) тайл уже стал Blocks.air — берём реальный блок из кэша!
            TileSnapshot snap = tileBlockCache.get(e.tile.pos());
            block = snap != null ? snap.block : e.tile.block();
            rotation = snap != null ? snap.rotation : 0;
            tileBlockCache.remove(e.tile.pos());
        } else {
            block = e.tile.block();
            rotation = e.tile.build != null ? e.tile.build.rotation : 0;
            if (block != null && block != Blocks.air && !(block instanceof ConstructBlock)) {
                tileBlockCache.put(e.tile.pos(), new TileSnapshot(block, rotation));
            }
        }

        if (block == null || block == Blocks.air) return;

        ActionType type = e.breaking ? ActionType.BREAK : ActionType.BUILD;

        boolean highValue = e.breaking && (block instanceof NuclearReactor
            || block instanceof ImpactReactor
            || block instanceof OverdriveProjector
            || block instanceof CoreBlock);

        if (highValue) {
            type = ActionType.SUSPICIOUS;
            if (ArfSettings.griefChatAlerts() && p != null && p != Vars.player) {
                ArfUtils.chat("[scarlet]! " + actor + " [white]снёс [accent]" + block.localizedName
                    + "[] на (" + e.tile.x + ", " + e.tile.y + ")");
                ArfCamera.lastTileCoords.set(e.tile.x, e.tile.y);
            }
        }

        addAction(new ActionRecord(
            type,
            actor,
            (e.breaking ? "Снёс " : "Построил ") + block.localizedName,
            block,
            rotation,
            e.tile.x,
            e.tile.y
        ));
    }

    /** Записывает уничтожение союзного блока врагом/взрывом с сохранением типа и поворота блока. */
    public static void onBlockDestroy(EventType.BlockDestroyEvent e) {
        if (e.tile == null || Vars.player == null) return;
        Building build = e.tile.build;
        if (build == null || build.team != Vars.player.team()) return;
        Block block = build.block;
        if (block == null || block == Blocks.air || block instanceof ConstructBlock) return;

        int rot = build.rotation;
        tileBlockCache.remove(e.tile.pos());
        addAction(new ActionRecord(
            ActionType.DESTROY,
            "[scarlet]Разрушен",
            "Уничтожен " + block.localizedName,
            block,
            rot,
            build.tileX(),
            build.tileY()
        ));
    }

    public static void onConfig(EventType.ConfigEvent e) {
        if (e.tile == null || Vars.player == null) return;
        if (e.tile.team != Vars.player.team()) return;

        String actor = e.player != null ? e.player.coloredName() : "[lightgray]Логика";
        Block block = e.tile.block;
        ActionType type = ActionType.CONFIG;
        String detail = "Настроил " + block.localizedName;

        if (e.tile instanceof PowerNode.PowerNodeBuild pn && e.value instanceof Integer targetPos) {
            if (pn.power != null && pn.power.links.contains(targetPos)) {
                detail = "Разорвал связь " + block.localizedName;
                if (e.player != null && e.player != Vars.player && ArfSettings.griefChatAlerts()) {
                    ArfUtils.chat("[yellow]Разрыв энергосети от " + actor + " [lightgray]на (" + e.tile.tileX() + ", " + e.tile.tileY() + ")");
                }
            }
        }

        if (e.tile instanceof LogicBlock.LogicBuild lb) {
            SuspiciousProc check = inspectProcessor(lb);
            if (check != null) {
                type = ActionType.SUSPICIOUS;
                detail = "Подозрительная логика (" + check.reason + ")";
                if (ArfSettings.griefChatAlerts()) {
                    ArfUtils.chat("[scarlet]! Подозрительный процессор от " + actor + " [white](" + check.reason
                        + ") на (" + lb.tileX() + ", " + lb.tileY() + ")");
                    ArfCamera.lastTileCoords.set(lb.tileX(), lb.tileY());
                }
            }
        }

        addAction(new ActionRecord(type, actor, detail, block, e.tile.rotation, e.tile.tileX(), e.tile.tileY()));
    }

    public static void onUnitDestroy(EventType.UnitDestroyEvent e) {
        Unit u = e.unit;
        if (u == null || Vars.player == null || u.team != Vars.player.team()) return;

        String owner = u.isPlayer() && u.getPlayer() != null ? u.getPlayer().coloredName() : "ИИ";
        if (deaths.size >= MAX_DEATHS) deaths.remove(0);
        deaths.add(new DeathRecord(u.type, owner, u.x, u.y));
    }

    private static void addAction(ActionRecord rec) {
        if (actions.size >= MAX_RECORDS) {
            actions.remove(0);
        }
        actions.add(rec);
        int key = arc.math.geom.Point2.pack(rec.tileX, rec.tileY);
        latestByTile.put(key, rec);
    }

    /** Сканирует все союзные процессоры на шаблоны Attem / грифа. */
    public static Seq<SuspiciousProc> scanProcessors() {
        Seq<SuspiciousProc> results = new Seq<>();
        if (!Vars.state.isGame() || Vars.player == null) return results;

        Seq<Building> buildings = Vars.player.team().data().buildings;
        for (int i = 0; i < buildings.size; i++) {
            if (buildings.get(i) instanceof LogicBlock.LogicBuild lb) {
                SuspiciousProc sp = inspectProcessor(lb);
                if (sp != null) results.add(sp);
            }
        }
        return results;
    }

    public static @Nullable SuspiciousProc inspectProcessor(LogicBlock.LogicBuild lb) {
        if (lb == null || lb.code == null || lb.code.isEmpty()) return null;
        String code = lb.code;
        String lower = code.toLowerCase();

        for (String sig : CONFIRMED_ATTEM_SIGNATURES) {
            if (code.contains(sig)) {
                return new SuspiciousProc(lb, "Подтверждённый шаблон Attem", true);
            }
        }

        boolean bindsUnit = lower.contains("ubind ");
        boolean takesFromCore = lower.contains("itemtake") && lower.contains("core");
        boolean dropsItems = lower.contains("itemdrop @air") || lower.contains("itemdrop null");
        boolean buildsDeconstruct = lower.contains("ucontrol build") && lower.contains("@air");

        if (bindsUnit && takesFromCore && dropsItems) {
            return new SuspiciousProc(lb, "Слив ресурсов из ядра", true);
        }
        if (bindsUnit && buildsDeconstruct) {
            return new SuspiciousProc(lb, "Автоснос блоков юнитами", false);
        }
        if (lower.contains("ucontrol flag") && lower.contains("ucontrol move 0 0")) {
            return new SuspiciousProc(lb, "Увод/похищение юнитов", false);
        }
        return null;
    }

    public static boolean patchProcessor(LogicBlock.LogicBuild lb) {
        if (lb == null || !lb.isValid() || !ArfUtils.consumeAction()) return false;
        byte[] compressed = LogicBlock.compress(PATCH_CODE, lb.relativeConnections());
        Call.tileConfig(Vars.player, lb, compressed);
        return true;
    }

    /**
     * Отрисовывает на карте историю блоков (включая полупрозрачный спрайт, поворот и название удалённых блоков!)
     * и метки смертей юнитов в пределах видимой области камеры.
     */
    public static void draw() {
        if (!Vars.state.isGame()) return;
        if (!ArfSettings.showHistoryOverlay && !ArfSettings.showDeathMarkers) return;

        Rect bounds = Core.camera.bounds(Tmp.r3).grow(Vars.tilesize * 8f);
        Draw.z(Layer.overlayUI);

        Font font = Fonts.outline;
        boolean prevInt = font.usesIntegerPositions();
        font.setUseIntegerPositions(false);
        float prevSX = font.getData().scaleX;
        float prevSY = font.getData().scaleY;
        font.getData().setScale(0.17f);

        if (ArfSettings.showHistoryOverlay) {
            for (ActionRecord r : latestByTile.values()) {
                float offset = r.block != null ? r.block.offset : 0f;
                float wx = r.tileX * Vars.tilesize + offset;
                float wy = r.tileY * Vars.tilesize + offset;
                if (!bounds.contains(wx, wy)) continue;

                float size = r.block != null ? r.block.size * Vars.tilesize : Vars.tilesize;
                Color col = switch (r.type) {
                    case BUILD -> Pal.heal;
                    case BREAK -> Color.orange;
                    case CONFIG -> Color.sky;
                    case DESTROY -> Color.coral;
                    case SUSPICIOUS -> Color.scarlet;
                };

                // Для удалённых/уничтоженных блоков (или если клетка сейчас пуста) рисуем сам спрайт блока с поворотом!
                boolean isRemoved = r.type == ActionType.BREAK || r.type == ActionType.DESTROY || r.type == ActionType.SUSPICIOUS;
                Tile liveTile = Vars.world.tile(r.tileX, r.tileY);
                boolean tileEmpty = liveTile == null || liveTile.block() == Blocks.air;

                if (r.block != null && r.block != Blocks.air && r.block.fullIcon != null && (isRemoved || tileEmpty)) {
                    Draw.color(col, 0.55f);
                    Draw.rect(r.block.fullIcon, wx, wy, r.block.rotate ? r.rotation * 90f : 0f);
                    Draw.color();
                }

                // Контур блока
                Lines.stroke(1.4f, col);
                Lines.rect(wx - size / 2f, wy - size / 2f, size, size);

                // Подписи: сверху имя игрока, чуть ниже — название типа блока
                String actorClean = Strings.stripColors(r.actor);
                String blockName = r.block != null ? r.block.localizedName : "";
                float topY = wy + size / 2f + 3.5f;

                if (!blockName.isEmpty()) {
                    font.setColor(Color.white);
                    font.draw(blockName, wx, topY, 0f, Align.center, false);
                    font.setColor(col);
                    font.draw(actorClean, wx, topY + 4.2f, 0f, Align.center, false);
                } else {
                    font.setColor(col);
                    font.draw(actorClean, wx, topY, 0f, Align.center, false);
                }
            }
        }

        if (ArfSettings.showDeathMarkers) {
            for (int i = 0; i < deaths.size; i++) {
                DeathRecord d = deaths.get(i);
                if (!bounds.contains(d.worldX, d.worldY)) continue;

                // Мини-иконка погибшего юнита + красный крест
                if (d.unitType.fullIcon != null) {
                    Draw.color(Color.scarlet, 0.6f);
                    Draw.rect(d.unitType.fullIcon, d.worldX, d.worldY, 10f, 10f);
                    Draw.color();
                }
                Lines.stroke(1.5f, Color.scarlet);
                Lines.line(d.worldX - 5f, d.worldY - 5f, d.worldX + 5f, d.worldY + 5f);
                Lines.line(d.worldX - 5f, d.worldY + 5f, d.worldX + 5f, d.worldY - 5f);
                font.setColor(Color.scarlet);
                font.draw(d.unitType.localizedName + " (" + ArfUtils.formatTimeAgo(d.timeMs) + ")",
                    d.worldX, d.worldY + 9f, 0f, Align.center, false);
            }
        }

        font.setColor(Color.white);
        font.getData().setScale(prevSX, prevSY);
        font.setUseIntegerPositions(prevInt);
        Draw.reset();
    }
}
