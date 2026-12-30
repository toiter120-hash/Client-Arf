package clientarf;

import arc.Core;
import arc.Events;
import arc.util.Log;
import clientarf.core.ArfCamera;
import clientarf.core.ArfKeybinds;
import clientarf.core.ArfSettings;
import clientarf.core.ArfUtils;
import clientarf.features.ArfAntiGrief;
import clientarf.features.ArfAutoPilot;
import clientarf.features.ArfAutoShoot;
import clientarf.features.ArfAutoTransfer;
import clientarf.features.ArfChatTranslator;
import clientarf.features.ArfCommands;
import clientarf.features.ArfMarkers;
import clientarf.features.ArfOverlays;
import clientarf.features.ArfPowerFixer;
import clientarf.ui.ArfActionLogDialog;
import clientarf.ui.ArfCommandDialog;
import clientarf.ui.ArfFindDialog;
import clientarf.ui.ArfHudPanel;
import clientarf.ui.ArfLogicToolsDialog;
import clientarf.ui.ArfMapInfoDialog;
import clientarf.ui.ArfSettingsDialog;
import clientarf.ui.ArfUnitPickerDialog;
import clientarf.ui.ArfWaveInfoDialog;
import mindustry.Vars;
import mindustry.game.EventType;
import mindustry.mod.Mod;

/**
 * Client-Arf: Client-side QoL, Overlays, Automation, and Anti-Grief Java Mod for Mindustry v8.
 * Inspired by AbyssOfStarlight/mindustry-client (Foo's Client + Fallen/FD features).
 */
public class ClientArfMod extends Mod {
    private ArfWaveInfoDialog waveDialog;
    private ArfMapInfoDialog mapDialog;
    private ArfFindDialog findDialog;
    private ArfLogicToolsDialog logicDialog;
    private ArfUnitPickerDialog unitDialog;
    private ArfActionLogDialog logDialog;
    private ArfCommandDialog cmdDialog;
    private ArfSettingsDialog settingsDialog;
    private ArfHudPanel hudPanel;

    private ArfKeybinds.Actions keyActions;

    public ClientArfMod() {
        Log.info("[Client-Arf] Initializing client mod...");
    }

    @Override
    public void init() {
        if (Vars.headless) return;

        ArfSettings.load();
        ArfAutoPilot.initDefaultMineFilter();
        ArfCommands.init();

        Events.on(EventType.ClientLoadEvent.class, e -> onClientLoad());
        Events.on(EventType.WorldLoadEvent.class, e -> onWorldLoad());

        Events.on(EventType.BlockBuildEndEvent.class, ArfAntiGrief::onBlockBuildEnd);
        Events.on(EventType.ConfigEvent.class, ArfAntiGrief::onConfig);
        Events.on(EventType.UnitDestroyEvent.class, ArfAntiGrief::onUnitDestroy);

        Events.on(EventType.BuildDamageEvent.class, e -> ArfOverlays.recordBaseAlert(e.build, false));
        Events.on(EventType.BlockDestroyEvent.class, e -> {
            if (e.tile != null && e.tile.build != null) {
                ArfOverlays.recordBaseAlert(e.tile.build, true);
            }
        });

        Events.on(EventType.PlayerChatEvent.class, e -> {
            if (e.message == null) return;
            ArfCamera.captureCoordsFromText(e.message);
            if (e.player != null && e.player != Vars.player) {
                ArfChatTranslator.handleIncomingChat(e.player.coloredName(), e.message);
            }
        });

        Events.run(EventType.Trigger.update, this::onUpdate);
        Events.run(EventType.Trigger.draw, this::onDraw);
    }

    private void onClientLoad() {
        waveDialog = new ArfWaveInfoDialog();
        mapDialog = new ArfMapInfoDialog();
        findDialog = new ArfFindDialog();
        logicDialog = new ArfLogicToolsDialog();
        unitDialog = new ArfUnitPickerDialog();
        logDialog = new ArfActionLogDialog();
        cmdDialog = new ArfCommandDialog();
        settingsDialog = new ArfSettingsDialog();

        hudPanel = new ArfHudPanel(
            waveDialog, mapDialog, findDialog, logicDialog,
            unitDialog, logDialog, cmdDialog, settingsDialog
        );
        hudPanel.build(Vars.ui.hudGroup);

        ArfSettings.registerVanillaSettings(() -> settingsDialog.show());

        keyActions = new ArfKeybinds.Actions() {
            @Override
            public void togglePanel() {
                ArfSettings.panelVisible = !ArfSettings.panelVisible;
                ArfSettings.saveToggles();
            }

            @Override
            public void toggleTurretRanges(boolean ally, boolean inverted, boolean overdrives) {
                if (overdrives) {
                    ArfSettings.showOverdrives = !ArfSettings.showOverdrives;
                    ArfUtils.toast("Overdrive Ranges: " + (ArfSettings.showOverdrives ? "[lime]ON" : "[scarlet]OFF"));
                } else if (ally) {
                    ArfSettings.showAllyTurrets = !ArfSettings.showAllyTurrets;
                    ArfUtils.toast("Ally Turret Ranges: " + (ArfSettings.showAllyTurrets ? "[lime]ON" : "[scarlet]OFF"));
                } else if (inverted) {
                    ArfSettings.showInvertedTurrets = !ArfSettings.showInvertedTurrets;
                    ArfUtils.toast("Inverted Turret Ranges: " + (ArfSettings.showInvertedTurrets ? "[lime]ON" : "[scarlet]OFF"));
                } else {
                    ArfSettings.showEnemyTurrets = !ArfSettings.showEnemyTurrets;
                    ArfUtils.toast("Enemy Turret Ranges: " + (ArfSettings.showEnemyTurrets ? "[lime]ON" : "[scarlet]OFF"));
                }
                ArfSettings.saveToggles();
            }

            @Override
            public void toggleAutoBuild() {
                ArfAutoPilot.toggleMode(ArfAutoPilot.Mode.BUILD);
            }

            @Override
            public void toggleAutoMine() {
                ArfAutoPilot.toggleMode(ArfAutoPilot.Mode.MINE);
            }

            @Override
            public void toggleAutoTransfer() {
                ArfSettings.autoTransfer = !ArfSettings.autoTransfer;
                ArfSettings.saveToggles();
                ArfUtils.toast("Auto-Transfer: " + (ArfSettings.autoTransfer ? "[lime]ON" : "[scarlet]OFF"));
            }

            @Override
            public void toggleAutoShoot() {
                ArfSettings.autoShoot = !ArfSettings.autoShoot;
                ArfSettings.saveToggles();
                ArfUtils.toast("Auto-Shoot: " + (ArfSettings.autoShoot ? "[lime]ON" : "[scarlet]OFF"));
            }

            @Override
            public void stopAutopilot() {
                ArfAutoPilot.stop();
                ArfCamera.reset();
            }

            @Override
            public void openBlockFinder() { findDialog.show(); }

            @Override
            public void openLogicSearch() { logicDialog.showTab(0); }

            @Override
            public void openUnitPicker() { unitDialog.show(); }

            @Override
            public void openActionLog() { logDialog.showTab(0); }

            @Override
            public void openCommandPrompt() { cmdDialog.show(); }

            @Override
            public void toggleHistoryOverlay() {
                ArfSettings.showHistoryOverlay = !ArfSettings.showHistoryOverlay;
                ArfSettings.saveToggles();
                ArfUtils.toast("History Overlay: " + (ArfSettings.showHistoryOverlay ? "[lime]ON" : "[scarlet]OFF"));
            }

            @Override
            public void toggleDeathMarkers() {
                ArfSettings.showDeathMarkers = !ArfSettings.showDeathMarkers;
                ArfSettings.saveToggles();
                ArfUtils.toast("Death Markers: " + (ArfSettings.showDeathMarkers ? "[lime]ON" : "[scarlet]OFF"));
            }

            @Override
            public void resetCamera() {
                ArfCamera.reset();
                ArfUtils.toast("[lightgray]Camera reset");
            }
        };

        Log.info("[Client-Arf] Loaded successfully.");
    }

    private void onWorldLoad() {
        ArfCamera.reset();
        ArfOverlays.clear();
        ArfMarkers.clear();
        ArfAutoTransfer.reset();
        ArfAutoShoot.reset();
        ArfAutoPilot.reset();
        ArfPowerFixer.reset();
        ArfAntiGrief.clear();

        if (ArfSettings.autoScanAttemOnJoin()) {
            Core.app.post(() -> {
                var found = ArfAntiGrief.scanProcessors();
                if (!found.isEmpty()) {
                    ArfUtils.chat("[scarlet]! Anti-Attem detected " + found.size + " suspicious processor(s). Open Logic Tools to inspect/patch.");
                }
            });
        }
    }

    private void onUpdate() {
        ArfUtils.updateRateLimit();
        ArfCamera.update();
        ArfOverlays.update();
        ArfPowerFixer.update();
        ArfAutoTransfer.update();
        ArfAutoShoot.update();
        ArfAutoPilot.update();
        if (keyActions != null) {
            ArfKeybinds.update(keyActions);
        }
    }

    private void onDraw() {
        ArfOverlays.draw();
        ArfAutoTransfer.draw();
        ArfAutoShoot.draw();
        ArfAutoPilot.draw();
        ArfAntiGrief.draw();
    }
}
