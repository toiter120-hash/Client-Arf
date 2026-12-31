package clientarf;

import arc.Core;
import arc.Events;
import arc.util.Log;
import clientarf.core.ArfCamera;
import clientarf.core.ArfKeybinds;
import clientarf.core.ArfSettings;
import clientarf.core.ArfUtils;
import clientarf.features.ArfAntiAfk;
import clientarf.features.ArfAntiGrief;
import clientarf.features.ArfAutoDrill;
import clientarf.features.ArfAutoPilot;
import clientarf.features.ArfAutoShoot;
import clientarf.features.ArfAutoTransfer;
import clientarf.features.ArfChatCoords;
import clientarf.features.ArfChatTranslator;
import clientarf.features.ArfCommands;
import clientarf.features.ArfDirectMove;
import clientarf.features.ArfMarkers;
import clientarf.features.ArfOverlays;
import clientarf.features.ArfPlanKeeper;
import clientarf.features.ArfPowerFixer;
import clientarf.features.ArfRenderFilter;
import clientarf.features.ArfSmartPlacement;
import clientarf.features.ArfTransportScan;
import clientarf.ui.ArfActionLogDialog;
import clientarf.ui.ArfAutoTransferDialog;
import clientarf.ui.ArfChatCoordsHud;
import clientarf.ui.ArfCommandDialog;
import clientarf.ui.ArfCoreItemsHud;
import clientarf.ui.ArfEnemyInspectHud;
import clientarf.ui.ArfFindDialog;
import clientarf.ui.ArfGhostCostHud;
import clientarf.ui.ArfHudPanel;
import clientarf.ui.ArfLogicToolsDialog;
import clientarf.ui.ArfMapInfoDialog;
import clientarf.ui.ArfProductionAnalyzer;
import clientarf.ui.ArfQuickSchemHud;
import clientarf.ui.ArfRenderFilterDialog;
import clientarf.ui.ArfSettingsDialog;
import clientarf.ui.ArfTileHistoryHud;
import clientarf.ui.ArfUnitHoverHud;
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
    private ArfAutoTransferDialog autoTransferDialog;
    private ArfRenderFilterDialog renderFilterDialog;
    private ArfSettingsDialog settingsDialog;
    private ArfHudPanel hudPanel;
    private ArfCoreItemsHud coreItemsHud;
    private ArfChatCoordsHud chatCoordsHud;
    private ArfProductionAnalyzer prodAnalyzer;
    private ArfQuickSchemHud quickSchemHud;
    private ArfUnitHoverHud unitHoverHud;
    private ArfEnemyInspectHud enemyInspectHud;
    private ArfGhostCostHud ghostCostHud;
    private ArfTileHistoryHud tileHistoryHud;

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

        Events.on(EventType.TilePreChangeEvent.class, ArfAntiGrief::onTilePreChange);
        Events.on(EventType.BlockBuildBeginEvent.class, ArfAntiGrief::onBlockBuildBegin);
        Events.on(EventType.BlockBuildEndEvent.class, ArfAntiGrief::onBlockBuildEnd);
        Events.on(EventType.ConfigEvent.class, ArfAntiGrief::onConfig);
        Events.on(EventType.UnitDestroyEvent.class, ArfAntiGrief::onUnitDestroy);

        Events.on(EventType.BuildDamageEvent.class, e -> ArfOverlays.recordBaseAlert(e.build, false));
        Events.on(EventType.BlockDestroyEvent.class, e -> {
            ArfAntiGrief.onBlockDestroy(e);
            if (e.tile != null && e.tile.build != null) {
                ArfOverlays.recordBaseAlert(e.tile.build, true);
            }
        });

        Events.on(EventType.PlayerChatEvent.class, e -> {
            if (e.message == null) return;
            ArfCamera.captureCoordsFromText(e.message);
            ArfChatCoords.scanMessage(e.message);
            if (e.player != null && e.player != Vars.player) {
                ArfChatTranslator.handleIncomingChat(e.player.coloredName(), e.message);
            }
        });

        Events.run(EventType.Trigger.update, this::onUpdate);
        Events.run(EventType.Trigger.preDraw, () -> {
            ArfCamera.onPreDraw();
            ArfSmartPlacement.onPreDraw();
        });
        Events.run(EventType.Trigger.draw, this::onDraw);
        Events.run(EventType.Trigger.uiDrawBegin, clientarf.ui.ArfPlayerListEnhancer::onUiDrawBegin);
    }

    private void onClientLoad() {
        ArfSettings.applySchematicLimit();
        ArfSettings.applyZoomLimits();
        ArfRenderFilter.init();

        waveDialog = new ArfWaveInfoDialog();
        mapDialog = new ArfMapInfoDialog();
        findDialog = new ArfFindDialog();
        logicDialog = new ArfLogicToolsDialog();
        unitDialog = new ArfUnitPickerDialog();
        logDialog = new ArfActionLogDialog();
        cmdDialog = new ArfCommandDialog();
        autoTransferDialog = new ArfAutoTransferDialog();
        renderFilterDialog = new ArfRenderFilterDialog();
        settingsDialog = new ArfSettingsDialog(() -> autoTransferDialog.show(), () -> renderFilterDialog.show());
        chatCoordsHud = new ArfChatCoordsHud();
        prodAnalyzer = new ArfProductionAnalyzer();
        quickSchemHud = new ArfQuickSchemHud();
        unitHoverHud = new ArfUnitHoverHud();
        enemyInspectHud = new ArfEnemyInspectHud(unitHoverHud);
        ghostCostHud = new ArfGhostCostHud();
        tileHistoryHud = new ArfTileHistoryHud();

        hudPanel = new ArfHudPanel(
            waveDialog, mapDialog, findDialog, logicDialog,
            unitDialog, logDialog, cmdDialog, autoTransferDialog, settingsDialog, renderFilterDialog, chatCoordsHud, prodAnalyzer
        );
        hudPanel.build(Vars.ui.hudGroup);

        coreItemsHud = new ArfCoreItemsHud();
        coreItemsHud.build(Vars.ui.hudGroup);

        chatCoordsHud.build(Vars.ui.hudGroup);
        prodAnalyzer.build(Vars.ui.hudGroup);
        quickSchemHud.build(Vars.ui.hudGroup);
        unitHoverHud.build(Vars.ui.hudGroup);
        enemyInspectHud.build(Vars.ui.hudGroup);
        ghostCostHud.build(Vars.ui.hudGroup);
        tileHistoryHud.build(Vars.ui.hudGroup);
        ArfAutoDrill.build(Vars.ui.hudGroup);
        clientarf.ui.ArfPlayerListEnhancer.build(Vars.ui.hudGroup);
        clientarf.features.ArfAutoRestart.init();

        clientarf.features.ArfZoneRenderer.load();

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
                    ArfUtils.toast("Зоны ускорителей: " + (ArfSettings.showOverdrives ? "[lime]ВКЛ" : "[scarlet]ВЫКЛ"));
                } else if (ally) {
                    ArfSettings.showAllyTurrets = !ArfSettings.showAllyTurrets;
                    ArfUtils.toast("Радиус союзных турелей: " + (ArfSettings.showAllyTurrets ? "[lime]ВКЛ" : "[scarlet]ВЫКЛ"));
                } else if (inverted) {
                    ArfSettings.showInvertedTurrets = !ArfSettings.showInvertedTurrets;
                    ArfUtils.toast("Инверт. радиус турелей: " + (ArfSettings.showInvertedTurrets ? "[lime]ВКЛ" : "[scarlet]ВЫКЛ"));
                } else {
                    ArfSettings.showEnemyTurrets = !ArfSettings.showEnemyTurrets;
                    ArfUtils.toast("Радиус вражеских турелей: " + (ArfSettings.showEnemyTurrets ? "[lime]ВКЛ" : "[scarlet]ВЫКЛ"));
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
                ArfUtils.toast("Автоперенос: " + (ArfSettings.autoTransfer ? "[lime]ВКЛ" : "[scarlet]ВЫКЛ"));
            }

            @Override
            public void toggleAutoShoot() {
                ArfSettings.autoShoot = !ArfSettings.autoShoot;
                ArfSettings.saveToggles();
                ArfUtils.toast("Автострельба: " + (ArfSettings.autoShoot ? "[lime]ВКЛ" : "[scarlet]ВЫКЛ"));
            }

            @Override
            public void stopAutopilot() {
                ArfAutoPilot.stop();
                ArfDirectMove.stop(false);
                ArfAutoDrill.cancel();
                ArfAutoTransfer.stopMapPicker();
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
                ArfUtils.toast("Оверлей истории: " + (ArfSettings.showHistoryOverlay ? "[lime]ВКЛ" : "[scarlet]ВЫКЛ"));
            }

            @Override
            public void toggleDeathMarkers() {
                ArfSettings.showDeathMarkers = !ArfSettings.showDeathMarkers;
                ArfSettings.saveToggles();
                ArfUtils.toast("Метки смертей юнитов: " + (ArfSettings.showDeathMarkers ? "[lime]ВКЛ" : "[scarlet]ВЫКЛ"));
            }

            @Override
            public void toggleNoSlide() {
                ArfSettings.noUnitSlide = !ArfSettings.noUnitSlide;
                ArfSettings.saveToggles();
                ArfUtils.toast("Без скольжения юнита: " + (ArfSettings.noUnitSlide ? "[lime]ВКЛ" : "[scarlet]ВЫКЛ"));
            }

            @Override
            public void jumpChatCoords(boolean previous) {
                if (previous) ArfChatCoords.jumpToPrevious();
                else ArfChatCoords.jumpToLatest();
            }

            @Override
            public void startAutoDrill() {
                if (ArfAutoDrill.isActive()) ArfAutoDrill.cancel();
                else ArfAutoDrill.start();
            }

            @Override
            public void startProdAnalyzer() {
                if (prodAnalyzer != null) prodAnalyzer.startSelection();
            }

            @Override
            public void toggleTransportScan() {
                ArfSettings.showTransportScan = !ArfSettings.showTransportScan;
                ArfSettings.saveToggles();
                ArfUtils.toast("Скан лент и труб: " + (ArfSettings.showTransportScan ? "[lime]ВКЛ" : "[scarlet]ВЫКЛ"));
            }

            @Override
            public void toggleQuickSchems() {
                ArfSettings.showQuickSchems = !ArfSettings.showQuickSchems;
                ArfSettings.saveToggles();
                ArfUtils.toast("Быстрые схемы: " + (ArfSettings.showQuickSchems ? "[lime]ВКЛ" : "[scarlet]ВЫКЛ"));
            }

            @Override
            public void toggleMenderZones() {
                ArfSettings.showMenderZones = !ArfSettings.showMenderZones;
                ArfSettings.saveToggles();
                ArfUtils.toast("Зоны хилок и регенераторов: " + (ArfSettings.showMenderZones ? "[lime]ВКЛ" : "[scarlet]ВЫКЛ"));
            }

            @Override
            public void toggleLogicUnitLines() {
                ArfSettings.showLogicUnitLines = !ArfSettings.showLogicUnitLines;
                ArfSettings.saveToggles();
                ArfUtils.toast("Линии процессор → юниты: " + (ArfSettings.showLogicUnitLines ? "[lime]ВКЛ" : "[scarlet]ВЫКЛ"));
            }

            @Override
            public void toggleMassDrivers() {
                ArfSettings.showMassDrivers = !ArfSettings.showMassDrivers;
                ArfSettings.saveToggles();
                ArfUtils.toast("Пути катапульт: " + (ArfSettings.showMassDrivers ? "[lime]ВКЛ" : "[scarlet]ВЫКЛ"));
            }

            @Override
            public void toggleFreeCamera() {
                ArfCamera.toggleFreeCamera();
            }

            @Override
            public void resetCamera() {
                ArfCamera.reset();
                ArfUtils.toast("[lightgray]Камера сброшена");
            }

            @Override
            public void directMoveToCursor() {
                ArfDirectMove.triggerAtCursor();
            }
        };

        Log.info("[Client-Arf] Мод успешно загружен.");
    }

    private void onWorldLoad() {
        ArfSettings.applySchematicLimit();
        ArfSettings.applyZoomLimits();
        ArfRenderFilter.installDrawGroup();
        ArfCamera.reset();
        ArfOverlays.clear();
        ArfMarkers.clear();
        ArfChatCoords.clear();
        ArfAutoDrill.reset();
        ArfTransportScan.clear();
        ArfAutoTransfer.reset();
        ArfAutoShoot.reset();
        ArfAutoPilot.reset();
        ArfDirectMove.reset();
        ArfAntiAfk.reset();
        ArfPlanKeeper.reset();
        ArfSmartPlacement.reset();
        ArfPowerFixer.reset();
        ArfAntiGrief.clear();
        ArfAntiGrief.snapshotWorld();
        if (coreItemsHud != null) coreItemsHud.reset();
        if (prodAnalyzer != null) prodAnalyzer.reset();
        if (ghostCostHud != null) ghostCostHud.reset();
        if (tileHistoryHud != null) tileHistoryHud.reset();
        if (enemyInspectHud != null) enemyInspectHud.reset();
        clientarf.ui.ArfSchematicHighlighter.clearCache();

        if (ArfSettings.autoScanAttemOnJoin()) {
            Core.app.post(() -> {
                var found = ArfAntiGrief.scanProcessors();
                if (!found.isEmpty()) {
                    ArfUtils.chat("[scarlet]! Анти-Attem обнаружил подозрительные процессоры: " + found.size + " шт. Откройте инструменты логики для проверки.");
                }
            });
        }
    }

    private void onUpdate() {
        ArfUtils.updateRateLimit();
        ArfCamera.update();
        ArfChatCoords.update();
        ArfOverlays.update();
        ArfPowerFixer.update();
        ArfAutoTransfer.update();
        ArfAutoShoot.update();
        ArfAutoPilot.update();
        ArfDirectMove.update();
        ArfAntiAfk.update();
        ArfPlanKeeper.update();
        ArfSmartPlacement.onUpdate();
        ArfAutoDrill.update();
        clientarf.ui.ArfPlayerListEnhancer.update();
        clientarf.ui.ArfSchematicHighlighter.update();
        if (prodAnalyzer != null) prodAnalyzer.update();
        updateNoUnitSlide();
        if (keyActions != null) {
            ArfKeybinds.update(keyActions);
        }
    }

    /** Гасит инерцию/скольжение юнита сразу после отпускания клавиш движения. */
    private void updateNoUnitSlide() {
        if (!ArfSettings.noUnitSlide || !Vars.state.isGame() || Vars.state.isPaused()) return;
        if (ArfAutoPilot.isActive() || ArfDirectMove.isActive() || ArfCamera.isFreeCamera() || ArfAntiAfk.isActive() || Vars.player == null || Vars.player.dead()) return;

        mindustry.gen.Unit unit = Vars.player.unit();
        if (unit == null || unit.dead() || unit instanceof mindustry.gen.BlockUnitUnit) return;

        boolean hasMoveInput = false;
        if (Vars.control != null && Vars.control.input instanceof mindustry.input.DesktopInput di) {
            float xa = Core.input.axis(mindustry.input.Binding.moveX);
            float ya = Core.input.axis(mindustry.input.Binding.moveY);
            boolean mouseMove = Core.input.keyDown(mindustry.input.Binding.mouseMove);
            boolean typing = ArfUtils.isTyping();
            hasMoveInput = (!typing && (Math.abs(xa) > 0.01f || Math.abs(ya) > 0.01f || mouseMove))
                || !di.movement.isZero(0.01f);
        } else if (Vars.mobile) {
            hasMoveInput = Core.input.isTouched();
        }

        if (!hasMoveInput) {
            unit.vel.setZero();
        }
    }

    private void onDraw() {
        ArfOverlays.draw();
        ArfTransportScan.draw();
        ArfAutoDrill.draw();
        if (prodAnalyzer != null) prodAnalyzer.draw();
        ArfChatCoords.draw();
        ArfAutoTransfer.draw();
        ArfAutoShoot.draw();
        ArfAutoPilot.draw();
        ArfDirectMove.draw();
        ArfAntiGrief.draw();
        if (tileHistoryHud != null) tileHistoryHud.draw();
    }
}
