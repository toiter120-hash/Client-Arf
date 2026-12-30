package clientarf.features;

import arc.graphics.Color;
import arc.graphics.g2d.Draw;
import arc.graphics.g2d.Font;
import arc.graphics.g2d.Lines;
import arc.math.Mathf;
import arc.struct.Seq;
import arc.util.Align;
import arc.util.Nullable;
import arc.util.Strings;
import arc.util.Time;
import clientarf.core.ArfCamera;
import clientarf.core.ArfSettings;
import clientarf.core.ArfUtils;
import mindustry.Vars;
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
import mindustry.world.blocks.defense.OverdriveProjector;
import mindustry.world.blocks.logic.LogicBlock;
import mindustry.world.blocks.power.ImpactReactor;
import mindustry.world.blocks.power.NuclearReactor;
import mindustry.world.blocks.power.PowerNode;
import mindustry.world.blocks.storage.CoreBlock;

/**
 * Anti-grief action tracker, unit death tracker, and Anti-Attem malicious logic scanner/patcher.
 * Inspired by Foo's Client TileRecords/MaliciousLogicDetector and AbyssOfStarlight ActivityLogger/AntiAttemPatcher.
 */
public final class ArfAntiGrief {
    public enum ActionType {
        BUILD, BREAK, CONFIG, SUSPICIOUS
    }

    public static class ActionRecord {
        public final ActionType type;
        public final String actor;
        public final String detail;
        public final @Nullable Block block;
        public final int tileX, tileY;
        public final long timeMs;

        public ActionRecord(ActionType type, String actor, String detail, @Nullable Block block, int tileX, int tileY) {
            this.type = type;
            this.actor = actor;
            this.detail = detail;
            this.block = block;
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

    private static final int MAX_RECORDS = 250;
    private static final int MAX_DEATHS = 120;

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
    private static final Seq<DeathRecord> deaths = new Seq<>();

    private ArfAntiGrief() {}

    public static Seq<ActionRecord> getActions() { return actions; }
    public static Seq<DeathRecord> getDeaths() { return deaths; }

    public static void clear() {
        actions.clear();
        deaths.clear();
    }

    public static void onBlockBuildEnd(EventType.BlockBuildEndEvent e) {
        if (e.tile == null || Vars.player == null || e.team != Vars.player.team()) return;
        if (e.unit == null || !e.unit.isPlayer()) return;

        Player p = e.unit.getPlayer();
        String actor = p != null ? p.coloredName() : "Юнит";
        Block block = e.tile.block();
        ActionType type = e.breaking ? ActionType.BREAK : ActionType.BUILD;

        boolean highValue = e.breaking && (block instanceof NuclearReactor
            || block instanceof ImpactReactor
            || block instanceof OverdriveProjector
            || block instanceof CoreBlock);

        if (highValue) {
            type = ActionType.SUSPICIOUS;
            if (ArfSettings.griefChatAlerts() && p != Vars.player) {
                ArfUtils.chat("[scarlet]! " + actor + " [white]снёс [accent]" + block.localizedName
                    + "[] на (" + e.tile.x + ", " + e.tile.y + ")");
                ArfCamera.lastTileCoords.set(e.tile.x, e.tile.y);
            }
        }

        addAction(new ActionRecord(type, actor, (e.breaking ? "Снёс " : "Построил ") + block.localizedName, block, e.tile.x, e.tile.y));
    }

    public static void onConfig(EventType.ConfigEvent e) {
        if (e.tile == null || e.player == null || Vars.player == null) return;
        if (e.tile.team != Vars.player.team()) return;

        String actor = e.player.coloredName();
        Block block = e.tile.block;
        ActionType type = ActionType.CONFIG;
        String detail = "Настроил " + block.localizedName;

        // Flag power node disconnections by other players if significant
        if (e.tile instanceof PowerNode.PowerNodeBuild pn && e.value instanceof Integer targetPos) {
            if (pn.power != null && pn.power.links.contains(targetPos)) {
                detail = "Разорвал связь " + block.localizedName;
                if (e.player != Vars.player && ArfSettings.griefChatAlerts()) {
                    ArfUtils.chat("[yellow]Разрыв энергосети от " + actor + " [lightgray]на (" + e.tile.tileX() + ", " + e.tile.tileY() + ")");
                }
            }
        }

        // Check configured logic processor for malicious/attem code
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

        addAction(new ActionRecord(type, actor, detail, block, e.tile.tileX(), e.tile.tileY()));
    }

    public static void onUnitDestroy(EventType.UnitDestroyEvent e) {
        Unit u = e.unit;
        if (u == null || Vars.player == null || u.team != Vars.player.team()) return;

        String owner = u.isPlayer() && u.getPlayer() != null ? u.getPlayer().coloredName() : "ИИ";
        if (deaths.size >= MAX_DEATHS) deaths.remove(0);
        deaths.add(new DeathRecord(u.type, owner, u.x, u.y));
    }

    private static void addAction(ActionRecord rec) {
        if (actions.size >= MAX_RECORDS) actions.remove(0);
        actions.add(rec);
    }

    /** Scans all allied processors for known attem / griefing logic patterns. */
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

    /** Replaces a malicious processor's code with a harmless notice (respecting rate limit). */
    public static boolean patchProcessor(LogicBlock.LogicBuild lb) {
        if (lb == null || !lb.isValid() || !ArfUtils.consumeAction()) return false;
        byte[] compressed = LogicBlock.compress(PATCH_CODE, lb.relativeConnections());
        Call.tileConfig(Vars.player, lb, compressed);
        return true;
    }

    /** Draws world-space overlays for recent player build/break actions and unit deaths. */
    public static void draw() {
        if (!Vars.state.isGame()) return;
        if (!ArfSettings.showHistoryOverlay && !ArfSettings.showDeathMarkers) return;

        Draw.z(Layer.overlayUI);
        Font font = Fonts.outline;
        boolean prevInt = font.usesIntegerPositions();
        font.setUseIntegerPositions(false);
        float prevSX = font.getData().scaleX;
        float prevSY = font.getData().scaleY;
        font.getData().setScale(0.18f);

        if (ArfSettings.showHistoryOverlay) {
            int start = Math.max(0, actions.size - 80);
            for (int i = start; i < actions.size; i++) {
                ActionRecord r = actions.get(i);
                float wx = r.tileX * Vars.tilesize;
                float wy = r.tileY * Vars.tilesize;
                float size = r.block != null ? r.block.size * Vars.tilesize : Vars.tilesize;
                Color col = switch (r.type) {
                    case BUILD -> Pal.heal;
                    case BREAK -> Color.orange;
                    case CONFIG -> Color.sky;
                    case SUSPICIOUS -> Color.scarlet;
                };
                Lines.stroke(1.4f, col);
                Lines.rect(wx - size / 2f, wy - size / 2f, size, size);
                font.setColor(col);
                font.draw(Strings.stripColors(r.actor), wx, wy + size / 2f + 4f, 0f, Align.center, false);
            }
        }

        if (ArfSettings.showDeathMarkers) {
            int start = Math.max(0, deaths.size - 60);
            for (int i = start; i < deaths.size; i++) {
                DeathRecord d = deaths.get(i);
                Lines.stroke(1.5f, Color.scarlet);
                Lines.line(d.worldX - 4f, d.worldY - 4f, d.worldX + 4f, d.worldY + 4f);
                Lines.line(d.worldX - 4f, d.worldY + 4f, d.worldX + 4f, d.worldY - 4f);
                font.setColor(Color.scarlet);
                font.draw(d.unitType.localizedName + " (" + ArfUtils.formatTimeAgo(d.timeMs) + ")",
                    d.worldX, d.worldY + 8f, 0f, Align.center, false);
            }
        }

        font.setColor(Color.white);
        font.getData().setScale(prevSX, prevSY);
        font.setUseIntegerPositions(prevInt);
        Draw.reset();
    }
}
