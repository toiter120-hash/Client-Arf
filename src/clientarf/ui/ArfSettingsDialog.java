package clientarf.ui;

import arc.Core;
import arc.scene.ui.layout.Table;
import clientarf.core.ArfSettings;
import clientarf.features.ArfChatTranslator;
import mindustry.ui.Styles;
import mindustry.ui.dialogs.BaseDialog;

/**
 * Full tabbed Client-Arf Settings & Hotkeys reference dialog (inspired by FD Settings + TrashDialog).
 */
public class ArfSettingsDialog extends BaseDialog {
    private int tab = 0;
    private final Table body = new Table();

    public ArfSettingsDialog() {
        super(Core.bundle.get("arf.settings.title", "Client-Arf Settings"));
        addCloseButton();

        cont.table(tabs -> {
            tabs.button(Core.bundle.get("arf.tab.overlays", "Overlays"), Styles.togglet, () -> { tab = 0; rebuild(); })
                .checked(b -> tab == 0).width(135f).height(40f);
            tabs.button(Core.bundle.get("arf.tab.automation", "Automation"), Styles.togglet, () -> { tab = 1; rebuild(); })
                .checked(b -> tab == 1).width(135f).height(40f);
            tabs.button(Core.bundle.get("arf.tab.chat", "Anti-Grief & Chat"), Styles.togglet, () -> { tab = 2; rebuild(); })
                .checked(b -> tab == 2).width(155f).height(40f);
            tabs.button(Core.bundle.get("arf.tab.keys", "Hotkeys"), Styles.togglet, () -> { tab = 3; rebuild(); })
                .checked(b -> tab == 3).width(120f).height(40f);
        }).padBottom(10f).row();

        cont.pane(body).width(560f).maxHeight(500f);
        shown(this::rebuild);
    }

    private void rebuild() {
        body.clear();
        switch (tab) {
            case 0 -> buildOverlaysTab();
            case 1 -> buildAutomationTab();
            case 2 -> buildAntiGriefChatTab();
            case 3 -> buildHotkeysTab();
        }
    }

    private void buildOverlaysTab() {
        addToggle("Enemy Turret Ranges", ArfSettings.showEnemyTurrets, v -> ArfSettings.showEnemyTurrets = v);
        addToggle("Ally Turret Ranges", ArfSettings.showAllyTurrets, v -> ArfSettings.showAllyTurrets = v);
        addToggle("Inverted Turret Ranges (Air/Ground swap)", ArfSettings.showInvertedTurrets, v -> ArfSettings.showInvertedTurrets = v);
        addToggle("Include Enemy Unit Ranges", ArfSettings.enemyUnitRanges(), v -> ArfSettings.put("enemy-unit-ranges", v));
        addToggle("Include Ally Unit Ranges", ArfSettings.allyUnitRanges(), v -> ArfSettings.put("ally-unit-ranges", v));
        addToggle("Show Turrets Through Fog", ArfSettings.ignoreFogForTurrets(), v -> ArfSettings.put("turrets-ignore-fog", v));
        addToggle("Overdrive & Force Projector Ranges", ArfSettings.showOverdrives, v -> ArfSettings.showOverdrives = v);
        addToggle("Mass Driver Animated Links", ArfSettings.showMassDrivers, v -> ArfSettings.showMassDrivers = v);
        addToggle("Enemy Spawn Paths & Drop Zones", ArfSettings.showSpawnPaths, v -> ArfSettings.showSpawnPaths = v);
        addToggle("Block Efficiency % Labels", ArfSettings.showBlockEfficiency, v -> ArfSettings.showBlockEfficiency = v);
        addToggle("Unit Health & Shield Bars", ArfSettings.showUnitBars, v -> ArfSettings.showUnitBars = v);
        addToggle("Base Damage/Destruction Alerts", ArfSettings.showBaseAlerts, v -> ArfSettings.showBaseAlerts = v);
        addToggle("Draw Autopilot Path Line", ArfSettings.drawAutopilotPath(), v -> ArfSettings.put("draw-path", v));
        addToggle("Smooth Camera Panning", ArfSettings.smoothCamera(), v -> ArfSettings.put("smooth-camera", v));

        addSlider("Item Transfer Ring Opacity (%)", ArfSettings.transferRingOpacity(), 0, 100, 5, v -> ArfSettings.put("transfer-ring-opacity", v));
    }

    private void buildAutomationTab() {
        body.add("[accent]Auto-Transfer").left().padBottom(4f).row();
        addToggle("Enable Auto-Transfer", ArfSettings.autoTransfer, v -> ArfSettings.autoTransfer = v);
        addToggle("Pull Items from Core", ArfSettings.transferFromCores(), v -> ArfSettings.put("transfer-from-cores", v));
        addToggle("Pull Items from Containers/Vaults", ArfSettings.transferFromContainers(), v -> ArfSettings.put("transfer-from-containers", v));
        addToggle("Debug Auto-Transfer Highlights", ArfSettings.transferDebug(), v -> ArfSettings.put("transfer-debug", v));
        addSlider("Min Core Reserve", ArfSettings.transferMinCoreItems(), 0, 1000, 50, v -> ArfSettings.put("transfer-min-core", v));
        addSlider("Transfer Delay (ticks)", ArfSettings.transferDelayTicks(), 10, 120, 5, v -> ArfSettings.put("transfer-delay", v));

        body.add("[accent]Smart Auto-Shoot").left().padTop(10f).padBottom(4f).row();
        addToggle("Enable Smart Auto-Shoot (Space+LMB = Lock Target)", ArfSettings.autoShoot, v -> ArfSettings.autoShoot = v);
        addToggle("Show Aim Reticle & Weapon Range", ArfSettings.autoShootShowAim(), v -> ArfSettings.put("autoshoot-show-aim", v));
        addToggle("Ignore Enemy Units", ArfSettings.autoShootIgnoreUnits(), v -> ArfSettings.put("autoshoot-ignore-units", v));
        addToggle("Ignore Healing Allied Buildings", ArfSettings.autoShootIgnoreHeal(), v -> ArfSettings.put("autoshoot-ignore-heal", v));
        addToggle("Ignore Enemy Buildings", ArfSettings.autoShootIgnoreBlocks(), v -> ArfSettings.put("autoshoot-ignore-blocks", v));
        addSlider("Auto-Shoot Range Modifier (%)", ArfSettings.autoShootOverrange(), -30, 30, 5, v -> ArfSettings.put("autoshoot-overrange", v));

        body.add("[accent]Other Automation").left().padTop(10f).padBottom(4f).row();
        addToggle("Auto-Mega (switch to free Mega every 30s)", ArfSettings.autoMega, v -> ArfSettings.autoMega = v);
        addToggle("Continuous Power Fixer Loop", ArfSettings.powerFixerContinuous, v -> ArfSettings.powerFixerContinuous = v);
    }

    private void buildAntiGriefChatTab() {
        body.add("[accent]Anti-Grief & Alerts").left().padBottom(4f).row();
        addToggle("Chat Alerts for High-Value Deconstruct / Suspicious Logic", ArfSettings.griefChatAlerts(), v -> ArfSettings.put("grief-chat-alerts", v));
        addToggle("Auto-Scan Processors on Map Load", ArfSettings.autoScanAttemOnJoin(), v -> ArfSettings.put("auto-scan-attem", v));
        addToggle("World Action History Overlay", ArfSettings.showHistoryOverlay, v -> ArfSettings.showHistoryOverlay = v);
        addToggle("World Unit Death Markers", ArfSettings.showDeathMarkers, v -> ArfSettings.showDeathMarkers = v);
        addSlider("Base Alert Duration (sec)", ArfSettings.baseAlertDurationSec(), 5, 60, 5, v -> ArfSettings.put("base-alert-sec", v));

        body.add("[accent]Chat Translator (Google Translate, no API key)").left().padTop(12f).padBottom(4f).row();
        addToggle("Auto-Translate Incoming Chat Messages", ArfSettings.translateIncoming(), v -> ArfSettings.put("chat-trans-in", v));

        body.table(langRow -> {
            langRow.add("[lightgray]Target Language: [accent]" + ArfSettings.translateTargetLang()).left().padRight(10f);
            int col = 0;
            langRow.table(grid -> {
                int c = 0;
                for (String lang : ArfChatTranslator.LANGUAGES) {
                    grid.button(lang, Styles.togglet, () -> {
                        ArfSettings.put("chat-trans-lang", lang);
                        rebuild();
                    }).checked(b -> ArfSettings.translateTargetLang().equals(lang)).size(54f, 30f).pad(2f);
                    if (++c % 6 == 0) grid.row();
                }
            }).left();
        }).left().padTop(6f).row();
    }

    private void buildHotkeysTab() {
        addHotkey("CapsLock", "Toggle Client-Arf HUD Panel");
        addHotkey("Ctrl + K", "Open Client-Arf Command Bar");
        addHotkey("Ctrl + F", "Open Fuzzy Block / Ore Finder");
        addHotkey("Ctrl + Shift + F", "Open Logic Processor Code Search");
        addHotkey("Alt + R", "Toggle Enemy Turret Ranges");
        addHotkey("Alt + Shift + R", "Toggle Overdrive & Shield Ranges");
        addHotkey("Alt + Ctrl + R", "Toggle Inverted Turret Ranges");
        addHotkey("Alt + Y", "Toggle Ally Turret Ranges");
        addHotkey("Alt + B", "Toggle Auto-Build Autopilot");
        addHotkey("Alt + M", "Toggle Auto-Mine Autopilot");
        addHotkey("Alt + T", "Toggle Smart Auto-Transfer");
        addHotkey("Alt + Q", "Toggle Smart Auto-Shoot");
        addHotkey("Space + LMB", "Lock / Clear Auto-Shoot Manual Target");
        addHotkey("Alt + X", "Stop Autopilot & Camera Spectate");
        addHotkey("Alt + U", "Open Quick Unit Picker");
        addHotkey("Alt + P", "Open Action History, Alerts & Markers");
        addHotkey("Alt + H", "Toggle World Action History Overlay");
        addHotkey("Alt + Shift + H", "Toggle World Unit Death Markers");
        addHotkey("Alt + C", "Reset Camera to Player");
    }

    private void addToggle(String label, boolean current, arc.func.Boolc setter) {
        body.check(label, current, v -> {
            setter.get(v);
            ArfSettings.saveToggles();
        }).left().padBottom(4f).row();
    }

    private void addSlider(String label, int current, int min, int max, int step, arc.func.Intc setter) {
        body.table(row -> {
            row.add(label).left().width(280f);
            var valLabel = row.add("[accent]" + current).width(55f).right().get();
            row.slider(min, max, step, current, f -> {
                int iv = Math.round(f);
                valLabel.setText("[accent]" + iv);
                setter.get(iv);
            }).width(190f).padLeft(8f);
        }).left().growX().padBottom(6f).row();
    }

    private void addHotkey(String key, String desc) {
        body.table(Styles.black5, row -> {
            row.margin(5f);
            row.add("[accent]" + key).left().width(160f);
            row.add("[white]" + desc).left().growX();
        }).growX().padBottom(3f).row();
    }
}
