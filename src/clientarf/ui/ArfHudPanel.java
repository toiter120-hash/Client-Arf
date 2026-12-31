package clientarf.ui;

import arc.Core;
import arc.input.KeyCode;
import arc.math.Mathf;
import arc.scene.Group;
import arc.scene.event.InputEvent;
import arc.scene.event.InputListener;
import arc.scene.event.Touchable;
import arc.scene.style.Drawable;
import arc.scene.ui.layout.Table;
import clientarf.core.ArfCamera;
import clientarf.core.ArfSettings;
import clientarf.core.ArfUtils;
import clientarf.features.ArfAutoDrill;
import clientarf.features.ArfAutoPilot;
import clientarf.features.ArfAutoTransfer;
import clientarf.features.ArfChatCoords;
import clientarf.features.ArfOverlays;
import clientarf.features.ArfPowerFixer;
import mindustry.Vars;
import mindustry.content.Items;
import mindustry.core.UI;
import mindustry.gen.Icon;
import mindustry.graphics.Pal;
import mindustry.type.Item;
import mindustry.ui.Bar;
import mindustry.ui.Styles;
import mindustry.ui.dialogs.BaseDialog;
import mindustry.world.blocks.power.PowerGraph;

/**
 * Свободно перетаскиваемая и сворачиваемая HUD-панель Client-Arf с сохранением позиции
 * и аккуратными пропорциональными иконками без наездов.
 */
public class ArfHudPanel {
    private static final float BTN_SIZE = 32f;
    private static final float ICON_SIZE = 18f;
    private static final float HDR_BTN_SIZE = 26f;
    private static final float HDR_ICON_SIZE = 15f;

    private final ArfWaveInfoDialog waveDialog;
    private final ArfMapInfoDialog mapDialog;
    private final ArfFindDialog findDialog;
    private final ArfLogicToolsDialog logicDialog;
    private final ArfUnitPickerDialog unitDialog;
    private final ArfActionLogDialog logDialog;
    private final ArfCommandDialog cmdDialog;
    private final ArfAutoTransferDialog autoTransferDialog;
    private final ArfSettingsDialog settingsDialog;
    private final ArfRenderFilterDialog renderFilterDialog;
    private final ArfChatCoordsHud chatCoordsHud;
    private final ArfProductionAnalyzer prodAnalyzer;

    private final BaseDialog mineFilterDialog;

    private Table window;
    private boolean positioned = false;
    private boolean lastExpanded = true;

    public ArfHudPanel(
        ArfWaveInfoDialog waveDialog,
        ArfMapInfoDialog mapDialog,
        ArfFindDialog findDialog,
        ArfLogicToolsDialog logicDialog,
        ArfUnitPickerDialog unitDialog,
        ArfActionLogDialog logDialog,
        ArfCommandDialog cmdDialog,
        ArfAutoTransferDialog autoTransferDialog,
        ArfSettingsDialog settingsDialog,
        ArfRenderFilterDialog renderFilterDialog,
        ArfChatCoordsHud chatCoordsHud,
        ArfProductionAnalyzer prodAnalyzer
    ) {
        this.waveDialog = waveDialog;
        this.mapDialog = mapDialog;
        this.findDialog = findDialog;
        this.logicDialog = logicDialog;
        this.unitDialog = unitDialog;
        this.logDialog = logDialog;
        this.cmdDialog = cmdDialog;
        this.autoTransferDialog = autoTransferDialog;
        this.settingsDialog = settingsDialog;
        this.renderFilterDialog = renderFilterDialog;
        this.chatCoordsHud = chatCoordsHud;
        this.prodAnalyzer = prodAnalyzer;
        this.mineFilterDialog = createMineFilterDialog();
    }

    public void build(Group parent) {
        lastExpanded = ArfSettings.panelVisible;

        window = new Table(Styles.black6);
        window.name = "client-arf-hud";
        window.touchable = Touchable.enabled;
        window.margin(6f);
        window.visible(() -> Vars.state.isGame() && Vars.ui.hudfrag.shown);

        // Перетаскиваемая шапка панели
        window.table(header -> {
            header.touchable = Touchable.enabled;

            header.add("[#7dd3fc]≡ Client-Arf").left().growX().padLeft(2f).padRight(8f);

            header.button(ArfUtils.fitIcon(Icon.terminal), Styles.cleari, HDR_ICON_SIZE, cmdDialog::show)
                .size(HDR_BTN_SIZE).pad(1f).tooltip("Командная строка (Ctrl+K)");

            header.button(ArfUtils.fitIcon(Icon.refresh), Styles.cleari, HDR_ICON_SIZE, this::resetPosition)
                .size(HDR_BTN_SIZE).pad(1f).tooltip("Сбросить позицию панели");

            header.button(ArfUtils.fitIcon(Icon.downOpen), Styles.clearNoneTogglei, HDR_ICON_SIZE, () -> {
                ArfSettings.panelVisible = !ArfSettings.panelVisible;
                ArfSettings.saveToggles();
            }).checked(b -> ArfSettings.panelVisible)
              .size(HDR_BTN_SIZE).pad(1f).tooltip("Свернуть / развернуть панель (CapsLock)");

            header.addListener(new InputListener() {
                float dragX, dragY;

                @Override
                public boolean touchDown(InputEvent event, float x, float y, int pointer, KeyCode button) {
                    dragX = x;
                    dragY = y;
                    return true;
                }

                @Override
                public void touchDragged(InputEvent event, float x, float y, int pointer) {
                    window.moveBy(x - dragX, y - dragY);
                    clampToScreen();
                    savePos();
                }
            });
        }).growX().padBottom(4f).row();

        // Сворачиваемое тело с иконками
        window.collapser(this::buildPanelBody, false, () -> ArfSettings.panelVisible).left();

        window.update(() -> {
            if (!Vars.state.isGame()) return;
            if (!positioned) {
                applySavedOrDefaultPos();
                positioned = true;
            }
            if (lastExpanded != ArfSettings.panelVisible) {
                lastExpanded = ArfSettings.panelVisible;
                float prevTop = window.y + window.getHeight();
                window.pack();
                window.setPosition(window.x, prevTop - window.getHeight());
            }
            window.pack();
            clampToScreen();
        });

        parent.addChild(window);
        window.pack();
    }

    private void buildPanelBody(Table panel) {
        panel.marginTop(2f);

        // 1. Полосы энергии
        Bar powerBar = new Bar(
            () -> {
                PowerGraph g = ArfPowerFixer.getMainGraph();
                if (g == null) return "Энергия: +0";
                long bal = Math.round(g.getPowerBalance() * 60f);
                return "Энергия: " + (bal >= 0 ? "+" : "") + UI.formatAmount(bal);
            },
            () -> Pal.powerBar,
            () -> {
                PowerGraph g = ArfPowerFixer.getMainGraph();
                return g != null ? g.getSatisfaction() : 0f;
            }
        );
        Bar batteryBar = new Bar(
            () -> {
                PowerGraph g = ArfPowerFixer.getMainGraph();
                if (g == null) return "Запас: 0/0";
                return "Запас: " + UI.formatAmount((long) g.getLastPowerStored()) + "/" + UI.formatAmount((long) g.getLastCapacity());
            },
            () -> Pal.powerBar,
            () -> {
                PowerGraph g = ArfPowerFixer.getMainGraph();
                return (g != null && g.getLastCapacity() > 0f) ? Mathf.clamp(g.getLastPowerStored() / g.getLastCapacity()) : 0f;
            }
        );

        panel.add(powerBar).width(288f).height(16f).padBottom(3f).row();
        panel.add(batteryBar).width(288f).height(16f).padBottom(6f).row();

        // 2. Оверлеи (2 аккуратных ряда по 5 иконок, вписываются в ширину 288px)
        panel.add("[lightgray]Оверлеи").left().padBottom(2f).row();
        panel.table(row -> {
            toggleIcon(row, Icon.turret, "Зона вражеских турелей (Alt+R)", () -> ArfSettings.showEnemyTurrets, () -> {
                ArfSettings.showEnemyTurrets = !ArfSettings.showEnemyTurrets;
                ArfSettings.saveToggles();
            });
            toggleIcon(row, Icon.defense, "Зона союзных турелей (Alt+Y)", () -> ArfSettings.showAllyTurrets, () -> {
                ArfSettings.showAllyTurrets = !ArfSettings.showAllyTurrets;
                ArfSettings.saveToggles();
            });
            toggleIcon(row, Icon.upOpen, "Зоны ускорителей MI2 (Alt+Shift+R)", () -> ArfSettings.showOverdrives, () -> {
                ArfSettings.showOverdrives = !ArfSettings.showOverdrives;
                ArfSettings.saveToggles();
            });
            toggleIcon(row, Icon.add, "Зоны хилок и регенераторов MI2 (Alt+E)", () -> ArfSettings.showMenderZones, () -> {
                ArfSettings.showMenderZones = !ArfSettings.showMenderZones;
                ArfSettings.saveToggles();
            });
            toggleIcon(row, Icon.tree, "Линии от процессоров к юнитам (Alt+V)", () -> ArfSettings.showLogicUnitLines, () -> {
                ArfSettings.showLogicUnitLines = !ArfSettings.showLogicUnitLines;
                ArfSettings.saveToggles();
            });
            row.row();
            toggleIcon(row, Icon.export, "Пути катапульт / массовых драйверов (Alt+J)", () -> ArfSettings.showMassDrivers, () -> {
                ArfSettings.showMassDrivers = !ArfSettings.showMassDrivers;
                ArfSettings.saveToggles();
                ArfUtils.toast("Пути катапульт: " + (ArfSettings.showMassDrivers ? "[lime]ВКЛ" : "[scarlet]ВЫКЛ"));
            });
            toggleIcon(row, Icon.waves, "Пути вражеских волн", () -> ArfSettings.showSpawnPaths, () -> {
                ArfSettings.showSpawnPaths = !ArfSettings.showSpawnPaths;
                ArfSettings.saveToggles();
            });
            toggleIcon(row, Icon.chartBar, "Эффективность блоков (%)", () -> ArfSettings.showBlockEfficiency, () -> {
                ArfSettings.showBlockEfficiency = !ArfSettings.showBlockEfficiency;
                ArfSettings.saveToggles();
            });
            toggleIcon(row, Icon.units, "Полосы HP и щитов над юнитами", () -> ArfSettings.showUnitBars, () -> {
                ArfSettings.showUnitBars = !ArfSettings.showUnitBars;
                ArfSettings.saveToggles();
            });
            toggleIcon(row, Icon.grid, "Окно ресурсов ядра (вверху)", () -> ArfSettings.showCoreHud, () -> {
                ArfSettings.showCoreHud = !ArfSettings.showCoreHud;
                ArfSettings.saveToggles();
            });
            toggleIcon(row, Icon.list, "Окно ресурсов и времени постройки призраков", () -> ArfSettings.showGhostCostHud, () -> {
                ArfSettings.showGhostCostHud = !ArfSettings.showGhostCostHud;
                ArfSettings.saveToggles();
                ArfUtils.toast("Окно ресурсов призраков: " + (ArfSettings.showGhostCostHud ? "[lime]ВКЛ" : "[scarlet]ВЫКЛ"));
            });
            toggleIcon(row, Icon.eyeOff, "Фильтр отрисовки и FPS (ЛКМ — выбор юнитов/выстрелов/эффектов, Shift+ЛКМ — вкл/выкл пули)",
                clientarf.features.ArfRenderFilter::isAnyFilterActive, () -> {
                    if (Core.input.shift()) {
                        ArfSettings.hideBullets = !ArfSettings.hideBullets;
                        ArfSettings.saveToggles();
                        ArfUtils.toast("Скрытие выстрелов/пуль: " + (ArfSettings.hideBullets ? "[lime]ВКЛ" : "[scarlet]ВЫКЛ"));
                    } else if (renderFilterDialog != null) {
                        renderFilterDialog.show();
                    }
                });
        }).left().padBottom(5f).row();

        // 3. Автоматизация (8 кнопок)
        panel.add("[lightgray]Автоматизация").left().padBottom(2f).row();
        panel.table(row -> {
            toggleIcon(row, Icon.hammer, "Автостройка своих построек (ближние → дальние, Alt+B)", () -> ArfAutoPilot.getMode() == ArfAutoPilot.Mode.BUILD,
                () -> ArfAutoPilot.toggleMode(ArfAutoPilot.Mode.BUILD));
            toggleIcon(row, Icon.pick, "Автокопание (Alt+M)", () -> ArfAutoPilot.getMode() == ArfAutoPilot.Mode.MINE,
                () -> ArfAutoPilot.toggleMode(ArfAutoPilot.Mode.MINE));
            actionIcon(row, Icon.filter, "Фильтр руд автокопания", mineFilterDialog::show);
            toggleIcon(row, Icon.wrench, "Авторемонт зданий", () -> ArfAutoPilot.getMode() == ArfAutoPilot.Mode.REPAIR,
                () -> ArfAutoPilot.toggleMode(ArfAutoPilot.Mode.REPAIR));
            toggleIcon(row, Icon.box, "Умное автозаполнение (ЛКМ — окно настроек, Shift+ЛКМ / Alt+T — вкл/выкл)",
                () -> ArfSettings.autoTransfer || ArfAutoTransfer.isPickingOnMap(), () -> {
                    if (Core.input.shift()) {
                        ArfSettings.autoTransfer = !ArfSettings.autoTransfer;
                        ArfSettings.saveToggles();
                        ArfUtils.toast("Автозаполнение: " + (ArfSettings.autoTransfer ? "[lime]ВКЛ" : "[scarlet]ВЫКЛ"));
                    } else {
                        autoTransferDialog.show();
                    }
                });
            toggleIcon(row, Icon.commandAttack, "Умная автострельба (Alt+Q)", () -> ArfSettings.autoShoot, () -> {
                ArfSettings.autoShoot = !ArfSettings.autoShoot;
                ArfSettings.saveToggles();
                ArfUtils.toast("Автострельба: " + (ArfSettings.autoShoot ? "[lime]ВКЛ" : "[scarlet]ВЫКЛ"));
            });
            actionIcon(row, Icon.power, "Починить разорванные энергосети", () -> ArfPowerFixer.fixPower(true));
            toggleIcon(row, Icon.eye, "Оверлей истории и удалённых блоков (Alt+H)", () -> ArfSettings.showHistoryOverlay, () -> {
                ArfSettings.showHistoryOverlay = !ArfSettings.showHistoryOverlay;
                ArfSettings.saveToggles();
            });
        }).left().padBottom(5f).row();

        // 4. Логистика, камера и управление (7 кнопок)
        panel.add("[lightgray]Логистика и управление").left().padBottom(2f).row();
        panel.table(row -> {
            toggleIcon(row, Icon.terrain, "Авторасстановка буров и конвейеров (Alt+D)",
                ArfAutoDrill::isActive, () -> {
                    if (ArfAutoDrill.isActive()) ArfAutoDrill.cancel();
                    else ArfAutoDrill.start();
                });
            actionIcon(row, Icon.resize, "Анализатор производства в области (Alt+A)", prodAnalyzer::startSelection);
            toggleIcon(row, Icon.link, "Скан лент и труб при наведении (Alt+L)", () -> ArfSettings.showTransportScan, () -> {
                ArfSettings.showTransportScan = !ArfSettings.showTransportScan;
                ArfSettings.saveToggles();
                ArfUtils.toast("Скан лент и труб: " + (ArfSettings.showTransportScan ? "[lime]ВКЛ" : "[scarlet]ВЫКЛ"));
            });
            toggleIcon(row, Icon.paste, "Панель быстрых схем (Alt+Z)", () -> ArfSettings.showQuickSchems, () -> {
                ArfSettings.showQuickSchems = !ArfSettings.showQuickSchems;
                ArfSettings.saveToggles();
                ArfUtils.toast("Быстрые схемы: " + (ArfSettings.showQuickSchems ? "[lime]ВКЛ" : "[scarlet]ВЫКЛ"));
            });
            toggleIcon(row, Icon.move, "Свободная камера: юнит стоит, камера движется; Shift — быстро + юнит к камере (Alt+F)",
                ArfCamera::isFreeCamera, ArfCamera::toggleFreeCamera);
            toggleIcon(row, Icon.lock, "Без скольжения юнита после остановки (Alt+S)", () -> ArfSettings.noUnitSlide, () -> {
                ArfSettings.noUnitSlide = !ArfSettings.noUnitSlide;
                ArfSettings.saveToggles();
                ArfUtils.toast("Без скольжения юнита: " + (ArfSettings.noUnitSlide ? "[lime]ВКЛ" : "[scarlet]ВЫКЛ"));
            });
            toggleIcon(row, Icon.play, "Анти-АФК: плавное смещение юнита без стрельбы при простое (" + ArfSettings.antiAfkSeconds() + "с)", () -> ArfSettings.antiAfk, () -> {
                ArfSettings.antiAfk = !ArfSettings.antiAfk;
                ArfSettings.saveToggles();
                ArfUtils.toast("Анти-АФК (" + ArfSettings.antiAfkSeconds() + "с): " + (ArfSettings.antiAfk ? "[lime]ВКЛ" : "[scarlet]ВЫКЛ"));
            });
        }).left().padBottom(5f).row();

        // 5. Инструменты и окна (8 кнопок)
        panel.add("[lightgray]Инструменты и окна").left().padBottom(2f).row();
        panel.table(row -> {
            actionIcon(row, Icon.zoom, "Поиск блока / руды (Ctrl+F)", findDialog::show);
            actionIcon(row, Icon.waves, "Информация о волнах", waveDialog::show);
            actionIcon(row, Icon.map, "Информация о карте и рудах", mapDialog::show);
            actionIcon(row, Icon.logic, "Поиск логики / Юниты / Анти-Attem", () -> logicDialog.showTab(0));
            actionIcon(row, Icon.players, "Выбор юнита (Alt+U)", unitDialog::show);
            actionIcon(row, Icon.book, "История, тревоги и метки (Alt+P)", () -> logDialog.showTab(0));
            actionIcon(row, Icon.chat, "Список координат из чата (Shift+клик / Alt+G — сразу к последним)", () -> {
                if (Core.input.shift()) ArfChatCoords.jumpToLatest();
                else chatCoordsHud.showDialog();
            });
            actionIcon(row, Icon.settings, "Настройки Client-Arf", settingsDialog::show);
        }).left().padBottom(5f).row();

        // 6. Строка состояния
        panel.table(status -> {
            status.label(() -> {
                String ap = ArfAutoPilot.isActive() ? "[accent]" + ArfAutoPilot.getMode().displayName : "[lightgray]Ожидание";
                int coords = ArfChatCoords.all().size;
                int alerts = ArfOverlays.getBaseAlerts().size;
                StringBuilder sb = new StringBuilder(ap);
                if (ArfCamera.isFreeCamera()) sb.append("  [#7dd3fc]Камера");
                if (ArfSettings.antiAfk) sb.append("  [lime]АФК");
                if (coords > 0) sb.append("  [#7dd3fc]Чат:").append(coords);
                if (alerts > 0) sb.append("  [scarlet]!").append(alerts);
                return sb.toString();
            }).left().growX();

            status.button(ArfUtils.fitIcon(Icon.warning), Styles.cleari, HDR_ICON_SIZE, () -> {
                var alerts = ArfOverlays.getBaseAlerts();
                if (!alerts.isEmpty()) {
                    var last = alerts.peek();
                    ArfCamera.lookAtTile(last.tileX, last.tileY);
                } else {
                    logDialog.showTab(1);
                }
            }).size(HDR_BTN_SIZE).pad(1f).tooltip("Перейти к последней тревоге базы");

            status.button(ArfUtils.fitIcon(Icon.cancel), Styles.cleari, HDR_ICON_SIZE, () -> {
                ArfAutoPilot.stop();
                ArfAutoDrill.cancel();
                ArfAutoTransfer.stopMapPicker();
                ArfCamera.reset();
            }).size(HDR_BTN_SIZE).pad(1f).tooltip("Остановить автопилот и сбросить камеру (Alt+X)");
        }).growX();
    }

    private void applySavedOrDefaultPos() {
        window.pack();
        float sx = ArfSettings.getFloat("panel-x", -1f);
        float sy = ArfSettings.getFloat("panel-y", -1f);
        if (sx >= 0f && sy >= 0f) {
            window.setPosition(sx, sy);
            clampToScreen();
        } else {
            resetPosition();
        }
    }

    private void resetPosition() {
        if (window == null || Core.scene == null) return;
        window.pack();
        window.setPosition(8f, 150f);
        clampToScreen();
        savePos();
    }

    private void clampToScreen() {
        if (window == null || Core.scene == null) return;
        float maxX = Math.max(0f, Core.scene.getWidth() - window.getWidth());
        float maxY = Math.max(0f, Core.scene.getHeight() - window.getHeight());
        window.setPosition(Mathf.clamp(window.x, 0f, maxX), Mathf.clamp(window.y, 0f, maxY));
    }

    private void savePos() {
        ArfSettings.put("panel-x", window.x);
        ArfSettings.put("panel-y", window.y);
    }

    private static void toggleIcon(Table row, Drawable icon, String tooltip, arc.func.Boolp checked, Runnable onClick) {
        row.button(ArfUtils.fitIcon(icon), Styles.clearNoneTogglei, ICON_SIZE, onClick)
            .checked(b -> checked.get())
            .size(BTN_SIZE)
            .pad(2f)
            .tooltip(tooltip);
    }

    private static void actionIcon(Table row, Drawable icon, String tooltip, Runnable onClick) {
        row.button(ArfUtils.fitIcon(icon), Styles.cleari, ICON_SIZE, onClick)
            .size(BTN_SIZE)
            .pad(2f)
            .tooltip(tooltip);
    }

    private BaseDialog createMineFilterDialog() {
        BaseDialog d = new BaseDialog(Core.bundle.get("arf.minefilter.title", "Фильтр руд автокопания"));
        d.addCloseButton();
        d.shown(() -> {
            d.cont.clear();
            ArfAutoPilot.initDefaultMineFilter();
            Item[] ores = {
                Items.copper, Items.lead, Items.titanium, Items.sand, Items.coal,
                Items.scrap, Items.beryllium, Items.graphite, Items.tungsten
            };
            d.cont.table(grid -> {
                int c = 0;
                for (Item item : ores) {
                    grid.button(b -> {
                        b.image(item.uiIcon).size(22f).padRight(6f);
                        b.add(item.localizedName);
                    }, Styles.togglet, () -> {
                        if (ArfAutoPilot.getMineFilter().contains(item)) ArfAutoPilot.getMineFilter().remove(item);
                        else ArfAutoPilot.getMineFilter().add(item);
                    }).checked(b -> ArfAutoPilot.getMineFilter().contains(item)).width(160f).height(40f).pad(3f);
                    if (++c % 3 == 0) grid.row();
                }
            }).row();
            d.cont.button("Запустить автокопание", ArfUtils.fitIcon(Icon.pick), 20f, () -> {
                d.hide();
                ArfAutoPilot.setMode(ArfAutoPilot.Mode.MINE);
            }).width(240f).height(44f).padTop(10f);
        });
        return d;
    }
}
