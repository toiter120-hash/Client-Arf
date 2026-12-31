package clientarf.core;

import arc.Core;
import arc.math.Mathf;
import arc.scene.ui.Dialog;
import mindustry.Vars;
import mindustry.gen.Icon;
import mindustry.ui.dialogs.SettingsMenuDialog;

/**
 * Persistent settings for Client-Arf stored under the "arf-" namespace in Core.settings.
 * Also registers a dedicated Client-Arf category inside vanilla Mindustry Settings.
 */
public final class ArfSettings {
    public static final String PREFIX = "arf-";

    // Overlay toggles (runtime + persisted defaults)
    public static boolean showEnemyTurrets = false;
    public static boolean showAllyTurrets = false;
    public static boolean showInvertedTurrets = false;
    public static boolean showOverdrives = false;
    public static boolean showMenderZones = false;
    public static boolean showLogicUnitLines = false;
    public static boolean showMassDrivers = false;
    public static boolean showSpawnPaths = false;
    public static boolean showBlockEfficiency = false;
    public static boolean showUnitBars = false;
    public static boolean showHistoryOverlay = false;
    public static boolean showDeathMarkers = false;
    public static boolean showBaseAlerts = true;
    public static boolean showCoreHud = true;
    public static boolean showGhostCostHud = false;
    public static boolean showTransportScan = true;
    public static boolean showQuickSchems = false;

    // Automation toggles
    public static boolean autoTransfer = false;
    public static boolean autoShoot = false;
    public static boolean autoMega = false;
    public static boolean powerFixerContinuous = false;
    public static boolean noUnitSlide = false;
    public static boolean autoRestartOnModChange = true;
    public static boolean antiAfk = false;
    public static boolean unlimitedSchematics = true;
    public static boolean keepPlansOnRespawn = true;
    public static boolean bridgeWeave = true;
    public static boolean junctionCornerGate = true;
    public static boolean extendedZoom = true;
    public static boolean showUnitHoverHud = true;
    public static boolean showEnemyInspectHud = true;
    public static boolean hideAllUnits = false;
    public static boolean keepOwnUnitVisible = true;
    public static boolean hideBullets = false;
    public static boolean hideEffects = false;

    // Panel visibility
    public static boolean panelVisible = true;

    private ArfSettings() {}

    public static void load() {
        showEnemyTurrets = getBool("show-enemy-turrets", false);
        showAllyTurrets = getBool("show-ally-turrets", false);
        showInvertedTurrets = getBool("show-inv-turrets", false);
        showOverdrives = getBool("show-overdrives", false);
        showMenderZones = getBool("show-mender-zones", false);
        showLogicUnitLines = getBool("show-logic-unit-lines", false);
        showMassDrivers = getBool("show-mass-drivers", true);
        showSpawnPaths = getBool("show-spawn-paths", false);
        showBlockEfficiency = getBool("show-efficiency", false);
        showUnitBars = getBool("show-unit-bars", false);
        showHistoryOverlay = getBool("show-history", false);
        showDeathMarkers = getBool("show-deaths", false);
        showBaseAlerts = getBool("base-alerts", true);
        showCoreHud = getBool("show-core-hud", true);
        showGhostCostHud = getBool("show-ghost-cost-hud", false);
        showTransportScan = getBool("show-transport-scan", true);
        showQuickSchems = getBool("show-quick-schems", false);

        autoTransfer = getBool("auto-transfer", false);
        autoShoot = getBool("auto-shoot", false);
        autoMega = getBool("auto-mega", false);
        powerFixerContinuous = getBool("power-fixer-loop", false);
        noUnitSlide = getBool("no-unit-slide", false);
        autoRestartOnModChange = getBool("auto-restart-mods", true);
        antiAfk = getBool("anti-afk", false);
        unlimitedSchematics = getBool("unlimited-schematics", true);
        keepPlansOnRespawn = getBool("keep-plans-respawn", true);
        bridgeWeave = getBool("bridge-weave", true);
        junctionCornerGate = getBool("junction-corner-gate", true);
        extendedZoom = getBool("extended-zoom", true);
        showUnitHoverHud = getBool("unit-hover-hud", true);
        showEnemyInspectHud = getBool("enemy-inspect-hud", true);
        hideAllUnits = getBool("hide-all-units", false);
        keepOwnUnitVisible = getBool("keep-own-unit", true);
        hideBullets = getBool("hide-bullets", false);
        hideEffects = getBool("hide-effects", false);

        panelVisible = getBool("panel-visible", true);
        applySchematicLimit();
        applyZoomLimits();
    }

    public static void applySchematicLimit() {
        Vars.maxSchematicSize = unlimitedSchematics ? 1000 : 64;
    }

    public static int maxZoomOutFactor() {
        return Mathf.clamp(getInt("zoom-out-factor", 6), 2, 12);
    }

    public static void applyZoomLimits() {
        if (Vars.renderer == null) return;
        if (extendedZoom) {
            float minZ = Math.max(0.035f, 0.5f / maxZoomOutFactor());
            Vars.renderer.minZoom = minZ;
            Vars.renderer.minZoomInGame = minZ;
            Vars.renderer.maxZoom = 12f;
            Vars.renderer.maxZoomInGame = 12f;
        } else {
            Vars.renderer.minZoom = 1.5f;
            Vars.renderer.minZoomInGame = 0.5f;
            Vars.renderer.maxZoom = 6f;
            Vars.renderer.maxZoomInGame = 6f;
            Vars.renderer.clampScale();
        }
    }

    public static void saveToggles() {
        put("show-enemy-turrets", showEnemyTurrets);
        put("show-ally-turrets", showAllyTurrets);
        put("show-inv-turrets", showInvertedTurrets);
        put("show-overdrives", showOverdrives);
        put("show-mender-zones", showMenderZones);
        put("show-logic-unit-lines", showLogicUnitLines);
        put("show-mass-drivers", showMassDrivers);
        put("show-spawn-paths", showSpawnPaths);
        put("show-efficiency", showBlockEfficiency);
        put("show-unit-bars", showUnitBars);
        put("show-history", showHistoryOverlay);
        put("show-deaths", showDeathMarkers);
        put("base-alerts", showBaseAlerts);
        put("show-core-hud", showCoreHud);
        put("show-ghost-cost-hud", showGhostCostHud);
        put("show-transport-scan", showTransportScan);
        put("show-quick-schems", showQuickSchems);
        put("auto-transfer", autoTransfer);
        put("auto-shoot", autoShoot);
        put("auto-mega", autoMega);
        put("power-fixer-loop", powerFixerContinuous);
        put("no-unit-slide", noUnitSlide);
        put("auto-restart-mods", autoRestartOnModChange);
        put("anti-afk", antiAfk);
        put("unlimited-schematics", unlimitedSchematics);
        put("keep-plans-respawn", keepPlansOnRespawn);
        put("bridge-weave", bridgeWeave);
        put("junction-corner-gate", junctionCornerGate);
        put("extended-zoom", extendedZoom);
        put("unit-hover-hud", showUnitHoverHud);
        put("enemy-inspect-hud", showEnemyInspectHud);
        put("hide-all-units", hideAllUnits);
        put("keep-own-unit", keepOwnUnitVisible);
        put("hide-bullets", hideBullets);
        put("hide-effects", hideEffects);
        put("panel-visible", panelVisible);
        applySchematicLimit();
        applyZoomLimits();
    }

    public static boolean getBool(String key, boolean def) {
        return Core.settings.getBool(PREFIX + key, def);
    }

    public static int getInt(String key, int def) {
        return Core.settings.getInt(PREFIX + key, def);
    }

    public static float getFloat(String key, float def) {
        return Core.settings.getFloat(PREFIX + key, def);
    }

    public static String getString(String key, String def) {
        return Core.settings.getString(PREFIX + key, def);
    }

    public static void put(String key, Object value) {
        Core.settings.put(PREFIX + key, value);
    }

    // Typed getters for frequently read config parameters
    public static boolean enemyUnitRanges() { return getBool("enemy-unit-ranges", true); }
    public static boolean allyUnitRanges() { return getBool("ally-unit-ranges", false); }
    public static boolean ignoreFogForTurrets() { return getBool("turrets-ignore-fog", false); }
    public static int transferRingOpacity() { return Mathf.clamp(getInt("transfer-ring-opacity", 35), 0, 100); }
    public static int zoneOpacity() { return Mathf.clamp(getInt("zone-opacity", 25), 5, 70); }
    public static boolean drawAutopilotPath() { return getBool("draw-path", true); }
    public static boolean smoothCamera() { return getBool("smooth-camera", true); }

    // Auto-drill settings
    public static boolean autoDrillUseBridges() { return getBool("autodrill-use-bridges", true); }
    public static boolean autoDrillPlaceSupport() { return getBool("autodrill-support", true); }
    public static int autoDrillQuality() { return Mathf.clamp(getInt("autodrill-quality", 2), 1, 5); }

    // Auto-transfer settings
    public static boolean transferFromCores() { return getBool("transfer-from-cores", true); }
    public static boolean transferFromContainers() { return getBool("transfer-from-containers", true); }
    public static int transferMinCoreItems() { return getInt("transfer-min-core", 100); }
    public static int transferDelayTicks() { return Mathf.clamp(getInt("transfer-delay", 30), 5, 180); }
    public static int transferActionsPerCycle() { return Mathf.clamp(getInt("transfer-actions-cycle", 3), 1, 10); }
    public static int transferMinAmount() { return Mathf.clamp(getInt("transfer-min-amount", 1), 1, 100); }
    public static boolean transferDebug() { return getBool("transfer-debug", false); }
    public static boolean transferTargetTurrets() { return getBool("transfer-t-turrets", true); }
    public static boolean transferTargetCrafters() { return getBool("transfer-t-crafters", true); }
    public static boolean transferTargetGenerators() { return getBool("transfer-t-generators", true); }
    public static boolean transferTargetProjectors() { return getBool("transfer-t-projectors", true); }
    public static boolean transferTargetUnits() { return getBool("transfer-t-units", true); }
    public static boolean transferTargetDrivers() { return getBool("transfer-t-drivers", true); }
    public static boolean transferOnlySelected() { return getBool("transfer-only-selected", false); }
    public static boolean transferTowerDefense() { return getBool("transfer-td-mode", false); }

    // Anti-AFK settings (только плавное смещение без возврата и стрельбы)
    public static int antiAfkSeconds() {
        if (!getBool("anti-afk-migrated-45", false)) {
            if (getInt("anti-afk-sec", 45) == 50) {
                put("anti-afk-sec", 45);
            }
            put("anti-afk-migrated-45", true);
        }
        return Mathf.clamp(getInt("anti-afk-sec", 45), 15, 180);
    }
    public static int antiAfkStepTiles() { return Mathf.clamp(getInt("anti-afk-step", 2), 1, 6); }

    // Auto-shoot settings
    public static int autoShootOverrange() { return Mathf.clamp(getInt("autoshoot-overrange", 0), -50, 50); }
    public static boolean autoShootIgnoreUnits() { return getBool("autoshoot-ignore-units", false); }
    public static boolean autoShootIgnoreHeal() { return getBool("autoshoot-ignore-heal", false); }
    public static boolean autoShootIgnoreBlocks() { return getBool("autoshoot-ignore-blocks", false); }
    public static boolean autoShootShowAim() { return getBool("autoshoot-show-aim", true); }

    // Anti-grief & alerts
    public static boolean griefChatAlerts() { return getBool("grief-chat-alerts", true); }
    public static boolean autoScanAttemOnJoin() { return getBool("auto-scan-attem", false); }
    public static int baseAlertDurationSec() { return Mathf.clamp(getInt("base-alert-sec", 12), 3, 60); }
    public static int assistFollowRadius() { return Mathf.clamp(getInt("assist-follow-radius", 8), 2, 30); }
    public static String quickKickCommand() {
        String cmd = getString("quick-kick-cmd", "/votekick");
        return cmd == null || cmd.isBlank() ? "/votekick" : cmd.trim();
    }
    public static boolean quickKickAutoSend() { return getBool("quick-kick-autosend", true); }

    // Chat translator
    public static boolean translateIncoming() { return getBool("chat-trans-in", false); }
    public static String translateTargetLang() { return getString("chat-trans-lang", "ru"); }

    // Command prefix
    public static String commandPrefix() {
        String p = getString("cmd-prefix", "!");
        return p == null || p.isEmpty() ? "!" : p;
    }

    /** Registers Client-Arf settings inside Mindustry's native Settings menu. */
    public static void registerVanillaSettings(Runnable openFullDialog) {
        if (Vars.ui == null || Vars.ui.settings == null) return;

        Vars.ui.settings.addCategory(Core.bundle.get("arf.category", "Client-Arf"), Icon.commandRally, t -> {
            t.checkPref(PREFIX + "auto-restart-mods", true, v -> autoRestartOnModChange = v);
            t.checkPref(PREFIX + "show-ghost-cost-hud", false, v -> showGhostCostHud = v);
            t.checkPref(PREFIX + "show-mass-drivers", true, v -> showMassDrivers = v);
            t.checkPref(PREFIX + "base-alerts", true, v -> showBaseAlerts = v);
            t.checkPref(PREFIX + "enemy-unit-ranges", true);
            t.checkPref(PREFIX + "ally-unit-ranges", false);
            t.checkPref(PREFIX + "turrets-ignore-fog", false);
            t.sliderPref(PREFIX + "transfer-ring-opacity", 35, 0, 100, 5, v -> v + "%");
            t.checkPref(PREFIX + "draw-path", true);
            t.checkPref(PREFIX + "smooth-camera", true);

            t.checkPref(PREFIX + "autodrill-use-bridges", true);
            t.checkPref(PREFIX + "autodrill-support", true);

            t.checkPref(PREFIX + "auto-transfer", false, v -> autoTransfer = v);
            t.checkPref(PREFIX + "transfer-from-cores", true);
            t.checkPref(PREFIX + "transfer-from-containers", true);
            t.sliderPref(PREFIX + "transfer-min-core", 100, 0, 1000, 50, String::valueOf);
            t.sliderPref(PREFIX + "transfer-delay", 45, 10, 120, 5, v -> v + " т.");

            t.checkPref(PREFIX + "auto-shoot", false, v -> autoShoot = v);
            t.sliderPref(PREFIX + "autoshoot-overrange", 0, -30, 30, 5, v -> (v >= 0 ? "+" : "") + v + "%");
            t.checkPref(PREFIX + "autoshoot-show-aim", true);

            t.checkPref(PREFIX + "grief-chat-alerts", true);
            t.checkPref(PREFIX + "auto-scan-attem", false);
            t.checkPref(PREFIX + "chat-trans-in", false);

            t.pref(new SettingsMenuDialog.SettingsTable.Setting(PREFIX + "open-full-settings") {
                @Override
                public void add(SettingsMenuDialog.SettingsTable table) {
                    table.button(Core.bundle.get("arf.settings.open", "Открыть настройки Client-Arf"), Icon.settings, () -> {
                        Dialog active = Core.scene.getDialog();
                        if (active != null) active.hide();
                        openFullDialog.run();
                    }).growX().height(48f).padTop(8f).row();
                }
            });
        });
    }
}
