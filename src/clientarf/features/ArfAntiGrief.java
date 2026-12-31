package clientarf.features;

import arc.Core;
import arc.graphics.Color;
import arc.graphics.g2d.Draw;
import arc.graphics.g2d.Font;
import arc.graphics.g2d.Lines;
import arc.math.Mathf;
import arc.math.geom.Point2;
import arc.math.geom.Rect;
import arc.struct.IntMap;
import arc.struct.IntQueue;
import arc.struct.ObjectMap;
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
 * Расширенный журнал действий игроков/юнитов, статистика по каждому игроку (+построено / -сломано / *изменено),
 * фильтр оверлея по одному игроку, объединение рядом стоящих однотипных удалённых блоков в группы
 * с общим названием и кэш конфигов для восстановления, плюс сканер/патчер Анти-Attem.
 */
public final class ArfAntiGrief {
    public enum ActionType {
        BUILD, BREAK, CONFIG, DESTROY, SUSPICIOUS
    }

    public static class PlayerStats {
        public int built;
        public int broken;
        public int configured;
    }

    public static class ActionRecord {
        public final ActionType type;
        public final String actor;
        public final String actorKey;
        public final String detail;
        public final @Nullable Block block;
        public final int rotation;
        public final @Nullable Object config;
        public final int tileX, tileY;
        public final long timeMs;

        public ActionRecord(ActionType type, String actor, String detail, @Nullable Block block, int rotation, @Nullable Object config, int tileX, int tileY) {
            this.type = type;
            this.actor = actor;
            this.actorKey = normalizeActorKey(actor);
            this.detail = detail;
            this.block = block;
            this.rotation = rotation;
            this.config = config;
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

    public static class TileSnapshot {
        public final Block block;
        public final int rotation;
        public final @Nullable Object config;

        TileSnapshot(Block block, int rotation, @Nullable Object config) {
            this.block = block;
            this.rotation = rotation;
            this.config = config;
        }
    }

    private static final int MAX_RECORDS = 25000;
    private static final int MAX_TILE_HISTORY = 120;
    private static final int MAX_DEATHS = 500;
    private static final PlayerStats EMPTY_STATS = new PlayerStats();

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
    private static final IntMap<Seq<ActionRecord>> historyByTile = new IntMap<>();
    private static final IntMap<TileSnapshot> tileBlockCache = new IntMap<>();
    private static final ObjectMap<String, PlayerStats> playerStats = new ObjectMap<>();
    private static final Seq<DeathRecord> deaths = new Seq<>();
    private static final Seq<ActionRecord> EMPTY_TILE_HISTORY = new Seq<>(0);
    private static long sessionStartMs = 0L;

    // Фильтр оверлея истории по конкретному игроку (выбирается из Tab)
    private static @Nullable String overlayPlayerFilterKey = null;
    private static @Nullable String overlayPlayerFilterDisplay = null;

    // Переиспользуемые коллекции для кластеризации в draw()
    private static final Seq<ActionRecord> visibleRecs = new Seq<>();
    private static final IntQueue clusterQueue = new IntQueue();

    private ArfAntiGrief() {}

    public static Seq<ActionRecord> getActions() { return actions; }
    public static Seq<DeathRecord> getDeaths() { return deaths; }
    public static long getSessionStartMs() { return sessionStartMs; }

    /** Возвращает всю историю действий на конкретном тайле (с момента входа на карту/сервер). */
    public static Seq<ActionRecord> getTileHistory(int tileX, int tileY) {
        Seq<ActionRecord> list = historyByTile.get(Point2.pack(tileX, tileY));
        return list != null ? list : EMPTY_TILE_HISTORY;
    }

    public static String normalizeActorKey(@Nullable String rawName) {
        if (rawName == null) return "";
        return Strings.stripColors(rawName).trim().toLowerCase();
    }

    public static PlayerStats getPlayerStats(@Nullable Player p) {
        if (p == null) return EMPTY_STATS;
        return getPlayerStats(p.name);
    }

    public static PlayerStats getPlayerStats(@Nullable String actorName) {
        String key = normalizeActorKey(actorName);
        if (key.isEmpty()) return EMPTY_STATS;
        PlayerStats st = playerStats.get(key);
        return st != null ? st : EMPTY_STATS;
    }

    private static PlayerStats getOrCreateStats(String actorName) {
        String key = normalizeActorKey(actorName);
        PlayerStats st = playerStats.get(key);
        if (st == null) {
            st = new PlayerStats();
            playerStats.put(key, st);
        }
        return st;
    }

    public static @Nullable TileSnapshot getTileSnapshot(int tilePos) {
        return tileBlockCache.get(tilePos);
    }

    public static boolean hasOverlayPlayerFilter() {
        return overlayPlayerFilterKey != null && !overlayPlayerFilterKey.isEmpty();
    }

    public static @Nullable String getOverlayPlayerFilterKey() {
        return overlayPlayerFilterKey;
    }

    public static @Nullable String getOverlayPlayerFilterDisplay() {
        return overlayPlayerFilterDisplay;
    }

    public static boolean isFilteringPlayer(@Nullable Player p) {
        if (p == null || overlayPlayerFilterKey == null) return false;
        return overlayPlayerFilterKey.equals(normalizeActorKey(p.name)) && ArfSettings.showHistoryOverlay;
    }

    public static void toggleOverlayPlayerFilter(Player p) {
        if (p == null) return;
        String key = normalizeActorKey(p.name);
        if (key.isEmpty()) return;

        if (ArfSettings.showHistoryOverlay && key.equals(overlayPlayerFilterKey)) {
            clearOverlayPlayerFilter();
            ArfUtils.toast("[lightgray]Оверлей истории: показаны все игроки");
        } else {
            overlayPlayerFilterKey = key;
            overlayPlayerFilterDisplay = p.coloredName();
            ArfSettings.showHistoryOverlay = true;
            ArfSettings.saveToggles();
            PlayerStats st = getPlayerStats(p);
            ArfUtils.toast("[#7dd3fc]Оверлей истории: только " + p.coloredName()
                + " [lime]+" + st.built + " [orange]-" + st.broken + " [sky]*" + st.configured);
        }
    }

    public static void setOverlayPlayerFilter(String actorKey, String displayName) {
        if (actorKey == null || actorKey.isEmpty()) return;
        overlayPlayerFilterKey = actorKey;
        overlayPlayerFilterDisplay = displayName;
        ArfSettings.showHistoryOverlay = true;
        ArfSettings.saveToggles();
    }

    public static void clearOverlayPlayerFilter() {
        overlayPlayerFilterKey = null;
        overlayPlayerFilterDisplay = null;
    }

    /** Возвращает последнее действие указанного игрока (для быстрого перехода камеры, если нужно). */
    public static @Nullable ActionRecord findLatestActionByPlayer(String actorKey) {
        if (actorKey == null || actorKey.isEmpty()) return null;
        for (int i = actions.size - 1; i >= 0; i--) {
            ActionRecord r = actions.get(i);
            if (actorKey.equals(r.actorKey)) return r;
        }
        return null;
    }

    /** Заполняет out последними действиями игрока за maxAgeMs миллисекунд (используется в режиме противодействия). */
    public static void collectRecentActionsByPlayer(String actorKey, long maxAgeMs, Seq<ActionRecord> out) {
        out.clear();
        if (actorKey == null || actorKey.isEmpty()) return;
        long cutoff = Time.millis() - maxAgeMs;
        for (int i = actions.size - 1; i >= 0; i--) {
            ActionRecord r = actions.get(i);
            if (r.timeMs < cutoff) break;
            if (actorKey.equals(r.actorKey)) {
                out.add(r);
                if (out.size >= 32) break;
            }
        }
    }

    public static void clear() {
        actions.clear();
        latestByTile.clear();
        historyByTile.clear();
        tileBlockCache.clear();
        playerStats.clear();
        deaths.clear();
        sessionStartMs = Time.millis();
        clearOverlayPlayerFilter();
    }

    /** Индексирует все существующие блоки на карте после загрузки мира, чтобы всегда знать тип и конфиг сносимого блока. */
    public static void snapshotWorld() {
        tileBlockCache.clear();
        if (Vars.world == null || Vars.world.tiles == null) return;
        for (Tile t : Vars.world.tiles) {
            if (t == null || !t.isCenter()) continue;
            Block b = t.block();
            if (b != null && b != Blocks.air && !(b instanceof ConstructBlock)) {
                int rot = t.build != null ? t.build.rotation : 0;
                Object cfg = safeConfig(t.build);
                tileBlockCache.put(t.pos(), new TileSnapshot(b, rot, cfg));
            }
        }
    }

    private static @Nullable Object safeConfig(@Nullable Building b) {
        if (b == null) return null;
        try {
            return b.config();
        } catch (Throwable ignored) {
            return null;
        }
    }

    /** Запоминает блок на тайле ДО его изменения/удаления. */
    public static void onTilePreChange(EventType.TilePreChangeEvent e) {
        if (e.tile == null) return;
        Tile t = e.tile;
        Block b = t.block();
        if (b instanceof ConstructBlock && t.build instanceof ConstructBlock.ConstructBuild cb) {
            if (cb.current != null && cb.current != Blocks.air) {
                tileBlockCache.put(t.pos(), new TileSnapshot(cb.current, cb.rotation, cb.lastConfig));
            }
            return;
        }
        if (b != null && b != Blocks.air && t.isCenter()) {
            int rot = t.build != null ? t.build.rotation : 0;
            tileBlockCache.put(t.pos(), new TileSnapshot(b, rot, safeConfig(t.build)));
        }
    }

    /** Запоминает какой именно блок начали строить или сносить (из ConstructBuild.current). */
    public static void onBlockBuildBegin(EventType.BlockBuildBeginEvent e) {
        if (e.tile == null) return;
        if (e.tile.build instanceof ConstructBlock.ConstructBuild cb) {
            Block real = cb.current != null && cb.current != Blocks.air ? cb.current : cb.previous;
            if (real != null && real != Blocks.air) {
                TileSnapshot existing = tileBlockCache.get(e.tile.pos());
                Object cfg = cb.lastConfig != null ? cb.lastConfig : (existing != null ? existing.config : null);
                tileBlockCache.put(e.tile.pos(), new TileSnapshot(real, cb.rotation, cfg));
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
        Object config = null;

        if (e.breaking) {
            // К моменту BlockBuildEndEvent(breaking=true) тайл уже стал Blocks.air — берём реальный блок из кэша!
            TileSnapshot snap = tileBlockCache.get(e.tile.pos());
            block = snap != null ? snap.block : e.tile.block();
            rotation = snap != null ? snap.rotation : 0;
            config = snap != null ? snap.config : null;
            tileBlockCache.remove(e.tile.pos());
        } else {
            block = e.tile.block();
            rotation = e.tile.build != null ? e.tile.build.rotation : 0;
            config = safeConfig(e.tile.build);
            if (block != null && block != Blocks.air && !(block instanceof ConstructBlock)) {
                tileBlockCache.put(e.tile.pos(), new TileSnapshot(block, rotation, config));
            }
        }

        if (block == null || block == Blocks.air) return;

        // Обновляем счётчики статистики игрока
        if (p != null) {
            PlayerStats st = getOrCreateStats(p.name);
            if (e.breaking) st.broken++;
            else st.built++;
        }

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
            config,
            e.tile.x,
            e.tile.y
        ));
    }

    /** Записывает уничтожение союзного блока врагом/взрывом с сохранением типа, поворота и конфига блока. */
    public static void onBlockDestroy(EventType.BlockDestroyEvent e) {
        if (e.tile == null || Vars.player == null) return;
        Building build = e.tile.build;
        if (build == null || build.team != Vars.player.team()) return;
        Block block = build.block;
        if (block == null || block == Blocks.air || block instanceof ConstructBlock) return;

        int rot = build.rotation;
        Object cfg = safeConfig(build);
        tileBlockCache.remove(e.tile.pos());
        addAction(new ActionRecord(
            ActionType.DESTROY,
            "[scarlet]Разрушен",
            "Уничтожен " + block.localizedName,
            block,
            rot,
            cfg,
            build.tileX(),
            build.tileY()
        ));
    }

    public static void onConfig(EventType.ConfigEvent e) {
        if (e.tile == null || Vars.player == null) return;
        if (e.tile.team != Vars.player.team()) return;

        String actor = e.player != null ? e.player.coloredName() : "[lightgray]Логика";
        if (e.player != null) {
            getOrCreateStats(e.player.name).configured++;
        }

        Block block = e.tile.block;
        ActionType type = ActionType.CONFIG;
        String detail = "Настроил " + block.localizedName;

        // Обновляем кэш конфига
        tileBlockCache.put(e.tile.pos(), new TileSnapshot(block, e.tile.rotation, safeConfig(e.tile)));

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

        addAction(new ActionRecord(type, actor, detail, block, e.tile.rotation, safeConfig(e.tile), e.tile.tileX(), e.tile.tileY()));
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
        int centerKey = Point2.pack(rec.tileX, rec.tileY);
        latestByTile.put(centerKey, rec);

        // Записываем действие по ВСЕМ тайлам, которые занимает блок (чтобы Alt+ЛКМ по любому углу 2x2/3x3/4x4 показывал историю)
        int size = rec.block != null ? Math.max(1, rec.block.size) : 1;
        int offset = -(size - 1) / 2;
        int maxW = Vars.world != null ? Vars.world.width() : Integer.MAX_VALUE;
        int maxH = Vars.world != null ? Vars.world.height() : Integer.MAX_VALUE;

        for (int dx = 0; dx < size; dx++) {
            for (int dy = 0; dy < size; dy++) {
                int tx = rec.tileX + offset + dx;
                int ty = rec.tileY + offset + dy;
                if (tx < 0 || ty < 0 || tx >= maxW || ty >= maxH) continue;
                int k = Point2.pack(tx, ty);
                Seq<ActionRecord> list = historyByTile.get(k);
                if (list == null) {
                    list = new Seq<>(4);
                    historyByTile.put(k, list);
                }
                if (list.size >= MAX_TILE_HISTORY) {
                    list.remove(0);
                }
                list.add(rec);
            }
        }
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
     * Отрисовывает на карте историю блоков с объединением соседних однотипных блоков в единую группу
     * (одно общее название «Конвейер x12» + игрок вместо кучи наезжающих подписей), поддержкой
     * фильтра по одному игроку и метками смертей юнитов.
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

        // Адаптивный масштаб шрифта при отдалении камеры: на близком зуме 0.18f,
        // при увеличении дальности просмотра буквы увеличиваются пропорционально камере и не сливаются
        float worldPerPx = Core.camera.width / Math.max(1f, (float) Core.graphics.getWidth());
        float fontScale = Mathf.clamp(Math.max(0.18f, worldPerPx * 0.78f), 0.18f, 6.0f);
        float zoomFactor = fontScale / 0.18f;
        font.getData().setScale(fontScale);
        float lineGap = Math.max(4.6f * zoomFactor, font.getLineHeight() * 1.08f);

        if (ArfSettings.showHistoryOverlay) {
            drawHistoryOverlay(bounds, font, lineGap, zoomFactor);
        }

        if (ArfSettings.showDeathMarkers) {
            float markerSize = 5f * Mathf.clamp(zoomFactor, 1f, 2.5f);
            for (int i = 0; i < deaths.size; i++) {
                DeathRecord d = deaths.get(i);
                if (!bounds.contains(d.worldX, d.worldY)) continue;

                if (d.unitType.fullIcon != null) {
                    Draw.color(Color.scarlet, 0.6f);
                    Draw.rect(d.unitType.fullIcon, d.worldX, d.worldY, markerSize * 2f, markerSize * 2f);
                    Draw.color();
                }
                Lines.stroke(1.5f * Mathf.clamp(zoomFactor, 1f, 2.2f), Color.scarlet);
                Lines.line(d.worldX - markerSize, d.worldY - markerSize, d.worldX + markerSize, d.worldY + markerSize);
                Lines.line(d.worldX - markerSize, d.worldY + markerSize, d.worldX + markerSize, d.worldY - markerSize);
                font.setColor(Color.scarlet);
                font.draw(d.unitType.localizedName + " (" + ArfUtils.formatTimeAgo(d.timeMs) + ")",
                    d.worldX, d.worldY + markerSize + lineGap * 0.9f, 0f, Align.center, false);
            }
        }

        font.setColor(Color.white);
        font.getData().setScale(prevSX, prevSY);
        font.setUseIntegerPositions(prevInt);
        Draw.reset();
    }

    private static void drawHistoryOverlay(Rect bounds, Font font, float lineGap, float zoomFactor) {
        visibleRecs.clear();
        String filterKey = overlayPlayerFilterKey;

        for (ActionRecord r : latestByTile.values()) {
            if (filterKey != null && !filterKey.equals(r.actorKey)) continue;
            float offset = r.block != null ? r.block.offset : 0f;
            float wx = r.tileX * Vars.tilesize + offset;
            float wy = r.tileY * Vars.tilesize + offset;
            if (!bounds.contains(wx, wy)) continue;
            visibleRecs.add(r);
        }

        if (visibleRecs.isEmpty()) return;

        int n = visibleRecs.size;
        boolean[] visited = new boolean[n];
        float strokeScale = Mathf.clamp(zoomFactor, 1f, 2.4f);

        // 1. Сначала рисуем спрайты и лёгкие контуры каждого блока
        for (int i = 0; i < n; i++) {
            ActionRecord r = visibleRecs.get(i);
            float offset = r.block != null ? r.block.offset : 0f;
            float wx = r.tileX * Vars.tilesize + offset;
            float wy = r.tileY * Vars.tilesize + offset;
            float size = r.block != null ? r.block.size * Vars.tilesize : Vars.tilesize;
            Color col = colorForAction(r.type);

            boolean isRemoved = r.type == ActionType.BREAK || r.type == ActionType.DESTROY || r.type == ActionType.SUSPICIOUS;
            Tile liveTile = Vars.world.tile(r.tileX, r.tileY);
            boolean tileEmpty = liveTile == null || liveTile.block() == Blocks.air;

            if (r.block != null && r.block != Blocks.air && r.block.fullIcon != null && (isRemoved || tileEmpty)) {
                Draw.color(col, 0.55f);
                Draw.rect(r.block.fullIcon, wx, wy, r.block.rotate ? r.rotation * 90f : 0f);
                Draw.color();
            }

            Lines.stroke(1.1f * strokeScale, Tmp.c1.set(col).a(0.65f));
            Lines.rect(wx - size / 2f, wy - size / 2f, size, size);
        }

        // 2. Объединяем идущие рядом однотипные блоки (одного типа, действия и игрока) в кластеры с общей подписью
        for (int i = 0; i < n; i++) {
            if (visited[i]) continue;
            visited[i] = true;

            ActionRecord seed = visibleRecs.get(i);
            clusterQueue.clear();
            clusterQueue.addLast(i);

            int count = 0;
            float minX = Float.MAX_VALUE, minY = Float.MAX_VALUE;
            float maxX = -Float.MAX_VALUE, maxY = -Float.MAX_VALUE;
            float sumX = 0f, sumY = 0f;
            int stepTiles = (seed.block != null ? seed.block.size : 1) + 1;

            while (!clusterQueue.isEmpty()) {
                int idx = clusterQueue.removeFirst();
                ActionRecord cur = visibleRecs.get(idx);
                float off = cur.block != null ? cur.block.offset : 0f;
                float wx = cur.tileX * Vars.tilesize + off;
                float wy = cur.tileY * Vars.tilesize + off;
                float half = (cur.block != null ? cur.block.size * Vars.tilesize : Vars.tilesize) * 0.5f;

                count++;
                sumX += wx;
                sumY += wy;
                if (wx - half < minX) minX = wx - half;
                if (wy - half < minY) minY = wy - half;
                if (wx + half > maxX) maxX = wx + half;
                if (wy + half > maxY) maxY = wy + half;

                if (seed.block == null) continue;

                for (int j = 0; j < n; j++) {
                    if (visited[j]) continue;
                    ActionRecord cand = visibleRecs.get(j);
                    if (cand.block != seed.block || cand.type != seed.type) continue;
                    if (!cand.actorKey.equals(seed.actorKey)) continue;
                    if (Math.abs(cand.tileX - cur.tileX) <= stepTiles && Math.abs(cand.tileY - cur.tileY) <= stepTiles) {
                        visited[j] = true;
                        clusterQueue.addLast(j);
                    }
                }
            }

            Color col = colorForAction(seed.type);
            float cx = sumX / count;
            float padTop = Math.max(3.5f, lineGap * 0.55f);
            float labelY;

            if (count > 1) {
                // Общая рамка объединённой группы однотипных блоков
                Lines.stroke(1.6f * strokeScale, col);
                Lines.rect(minX - 1.5f, minY - 1.5f, (maxX - minX) + 3f, (maxY - minY) + 3f);
                cx = (minX + maxX) * 0.5f;
                labelY = maxY + padTop + 1f;
            } else {
                labelY = maxY + padTop;
            }

            String actorClean = Strings.stripColors(seed.actor);
            String blockName = seed.block != null ? seed.block.localizedName : "";
            String title = !blockName.isEmpty()
                ? (count > 1 ? blockName + " x" + count : blockName)
                : (count > 1 ? "x" + count : "");

            if (!title.isEmpty()) {
                font.setColor(Color.white);
                font.draw(title, cx, labelY, 0f, Align.center, false);
                font.setColor(col);
                font.draw(actorClean, cx, labelY + lineGap, 0f, Align.center, false);
            } else {
                font.setColor(col);
                font.draw(actorClean, cx, labelY, 0f, Align.center, false);
            }
        }
    }

    private static Color colorForAction(ActionType type) {
        return switch (type) {
            case BUILD -> Pal.heal;
            case BREAK -> Color.orange;
            case CONFIG -> Color.sky;
            case DESTROY -> Color.coral;
            case SUSPICIOUS -> Color.scarlet;
        };
    }
}
