package clientarf.ui;

import arc.Core;
import arc.input.KeyCode;
import arc.math.Mathf;
import arc.scene.Group;
import arc.scene.event.InputEvent;
import arc.scene.event.InputListener;
import arc.scene.event.Touchable;
import arc.scene.ui.layout.Table;
import clientarf.core.ArfCamera;
import clientarf.core.ArfSettings;
import clientarf.core.ArfUtils;
import clientarf.features.ArfAutoPilot;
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
 * Свободно перетаскиваемая и сворачиваемая HUD-панель Client-Arf с сохранением позиции.
 * Перетаскивается за верхнюю полосу «≡ Client-Arf», сворачивается по CapsLock или кнопке.
 */
public class ArfHudPanel {
    private final ArfWaveInfoDialog waveDialog;
    private final ArfMapInfoDialog mapDialog;
    private final ArfFindDialog findDialog;
    private final ArfLogicToolsDialog logicDialog;
    private final ArfUnitPickerDialog unitDialog;
    private final ArfActionLogDialog logDialog;
    private final ArfCommandDialog cmdDialog;
    private final ArfSettingsDialog settingsDialog;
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
        ArfSettingsDialog settingsDialog,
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
        this.settingsDialog = settingsDialog;
        this.chatCoordsHud = chatCoordsHud;
        this.prodAnalyzer = prodAnalyzer;
        this.mineFilterDialog = createMineFilterDialog();
    }

    public void build(Group parent) {
        lastExpanded = ArfSettings.panelVisible;

        window = new Table(Styles.black6);
        window.name = "client-arf-hud";
        window.touchable = Touchable.enabled;
        window.margin(5f);
        window.visible(() -> Vars.state.isGame() && Vars.ui.hudfrag.shown);

        // Перетаскиваемая шапка панели (всегда видна, можно двигать в любом состоянии)
        window.table(header -> {
            header.touchable = Touchable.enabled;

            header.add("[#7dd3fc]≡ Client-Arf").left().growX().padLeft(2f).padRight(6f);

            header.button(Icon.terminal, Styles.cleari, cmdDialog::show)
                .size(26f).tooltip("Командная строка (Ctrl+K)");

            header.button(Icon.refresh, Styles.cleari, this::resetPosition)
                .size(26f).tooltip("Сбросить позицию панели");

            header.button(Icon.downOpen, Styles.clearNoneTogglei, () -> {
                ArfSettings.panelVisible = !ArfSettings.panelVisible;
                ArfSettings.saveToggles();
            }).checked(b -> ArfSettings.panelVisible)
              .size(26f).tooltip("Свернуть / развернуть панель (CapsLock)");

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
        }).growX().padBottom(3f).row();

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
                // Оставляем верхнюю шапку на месте при сворачивании/разворачивании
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

        // 1. Полосы энергии (баланс и запас батарей)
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

        panel.add(powerBar).width(264f).height(16f).padBottom(3f).row();
        panel.add(batteryBar).width(264f).height(16f).padBottom(6f).row();

        // 2. Оверлеи
        panel.add("[lightgray]Оверлеи").left().padBottom(2f).row();
        panel.table(row -> {
            toggleIcon(row, Icon.turret, "Радиус вражеских турелей (Alt+R)", () -> ArfSettings.showEnemyTurrets, () -> {
                ArfSettings.showEnemyTurrets = !ArfSettings.showEnemyTurrets;
                ArfSettings.saveToggles();
            });
            toggleIcon(row, Icon.defense, "Радиус союзных турелей (Alt+Y)", () -> ArfSettings.showAllyTurrets, () -> {
                ArfSettings.showAllyTurrets = !ArfSettings.showAllyTurrets;
                ArfSettings.saveToggles();
            });
            toggleIcon(row, Icon.upOpen, "Радиус ускорителей и щитов (Alt+Shift+R)", () -> ArfSettings.showOverdrives, () -> {
                ArfSettings.showOverdrives = !ArfSettings.showOverdrives;
                ArfSettings.saveToggles();
            });
            toggleIcon(row, Icon.export, "Линии массовых драйверов", () -> ArfSettings.showMassDrivers, () -> {
                ArfSettings.showMassDrivers = !ArfSettings.showMassDrivers;
                ArfSettings.saveToggles();
            });
            toggleIcon(row, Icon.waves, "Пути вражеских волн", () -> ArfSettings.showSpawnPaths, () -> {
                ArfSettings.showSpawnPaths = !ArfSettings.showSpawnPaths;
                ArfSettings.saveToggles();
            });
            toggleIcon(row, Icon.chartBar, "Эффективность блоков (%)", () -> ArfSettings.showBlockEfficiency, () -> {
                ArfSettings.showBlockEfficiency = !ArfSettings.showBlockEfficiency;
                ArfSettings.saveToggles();
            });
            toggleIcon(row, Icon.units, "Полосы HP и щитов юнитов", () -> ArfSettings.showUnitBars, () -> {
                ArfSettings.showUnitBars = !ArfSettings.showUnitBars;
                ArfSettings.saveToggles();
            });
            toggleIcon(row, Icon.grid, "Окно ресурсов ядра (вверху)", () -> ArfSettings.showCoreHud, () -> {
                ArfSettings.showCoreHud = !ArfSettings.showCoreHud;
                ArfSettings.saveToggles();
            });
        }).left().padBottom(5f).row();

        // 3. Автоматизация
        panel.add("[lightgray]Автоматизация").left().padBottom(2f).row();
        panel.table(row -> {
            toggleIcon(row, Icon.hammer, "Автостройка (Alt+B)", () -> ArfAutoPilot.getMode() == ArfAutoPilot.Mode.BUILD,
                () -> ArfAutoPilot.toggleMode(ArfAutoPilot.Mode.BUILD));
            toggleIcon(row, Icon.pick, "Автокопание (Alt+M)", () -> ArfAutoPilot.getMode() == ArfAutoPilot.Mode.MINE,
                () -> ArfAutoPilot.toggleMode(ArfAutoPilot.Mode.MINE));
            row.button(Icon.filter, Styles.cleari, mineFilterDialog::show)
                .size(31f).pad(1f).tooltip("Фильтр руд автокопания");
            toggleIcon(row, Icon.wrench, "Авторемонт зданий", () -> ArfAutoPilot.getMode() == ArfAutoPilot.Mode.REPAIR,
                () -> ArfAutoPilot.toggleMode(ArfAutoPilot.Mode.REPAIR));
            toggleIcon(row, Icon.box, "Умный автоперенос (Alt+T)", () -> ArfSettings.autoTransfer, () -> {
                ArfSettings.autoTransfer = !ArfSettings.autoTransfer;
                ArfSettings.saveToggles();
                ArfUtils.toast("Автоперенос: " + (ArfSettings.autoTransfer ? "[lime]ВКЛ" : "[scarlet]ВЫКЛ"));
            });
            toggleIcon(row, Icon.commandAttack, "Умная автострельба (Alt+Q)", () -> ArfSettings.autoShoot, () -> {
                ArfSettings.autoShoot = !ArfSettings.autoShoot;
                ArfSettings.saveToggles();
                ArfUtils.toast("Автострельба: " + (ArfSettings.autoShoot ? "[lime]ВКЛ" : "[scarlet]ВЫКЛ"));
            });
            row.button(Icon.power, Styles.cleari, () -> ArfPowerFixer.fixPower(true))
                .size(31f).pad(1f).tooltip("Починить разорванные энергосети");
            toggleIcon(row, Icon.eye, "Оверлей истории и удалённых блоков (Alt+H)", () -> ArfSettings.showHistoryOverlay, () -> {
                ArfSettings.showHistoryOverlay = !ArfSettings.showHistoryOverlay;
                ArfSettings.saveToggles();
            });
        }).left().padBottom(5f).row();

        // 4. Логистика и стройка
        panel.add("[lightgray]Логистика и стройка").left().padBottom(2f).row();
        panel.table(row -> {
            toggleIcon(row, Icon.terrain, "Авторасстановка буров и конвейеров (Alt+D)",
                clientarf.features.ArfAutoDrill::isActive, () -> {
                    if (clientarf.features.ArfAutoDrill.isActive()) clientarf.features.ArfAutoDrill.cancel();
                    else clientarf.features.ArfAutoDrill.start();
                });
            row.button(Icon.resize, Styles.cleari, prodAnalyzer::startSelection)
                .size(31f).pad(1f).tooltip("Анализатор производства в области (Alt+A)");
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
        }).left().padBottom(5f).row();

        // 5. Окна и инструменты
        panel.add("[lightgray]Инструменты и окна").left().padBottom(2f).row();
        panel.table(row -> {
            row.button(Icon.zoom, Styles.cleari, findDialog::show).size(31f).pad(1f).tooltip("Поиск блока / руды (Ctrl+F)");
            row.button(Icon.waves, Styles.cleari, waveDialog::show).size(31f).pad(1f).tooltip("Информация о волнах");
            row.button(Icon.map, Styles.cleari, mapDialog::show).size(31f).pad(1f).tooltip("Информация о карте и рудах");
            row.button(Icon.logic, Styles.cleari, () -> logicDialog.showTab(0)).size(31f).pad(1f).tooltip("Поиск логики / Юниты / Анти-Attem");
            row.button(Icon.players, Styles.cleari, unitDialog::show).size(31f).pad(1f).tooltip("Выбор юнита (Alt+U)");
            row.button(Icon.book, Styles.cleari, () -> logDialog.showTab(0)).size(31f).pad(1f).tooltip("История, тревоги и метки (Alt+P)");
            toggleIcon(row, Icon.lock, "Без скольжения юнита после остановки (Alt+S)", () -> ArfSettings.noUnitSlide, () -> {
                ArfSettings.noUnitSlide = !ArfSettings.noUnitSlide;
                ArfSettings.saveToggles();
                ArfUtils.toast("Без скольжения юнита: " + (ArfSettings.noUnitSlide ? "[lime]ВКЛ" : "[scarlet]ВЫКЛ"));
            });
            row.button(Icon.settings, Styles.cleari, settingsDialog::show).size(31f).pad(1f).tooltip("Настройки Client-Arf");
        }).left().padBottom(5f).row();

        // 5. Строка состояния (режим автопилота + координаты из чата + переход к тревоге)
        panel.table(status -> {
            status.label(() -> {
                String ap = ArfAutoPilot.isActive() ? "[accent]" + ArfAutoPilot.getMode().displayName : "[lightgray]Ожидание";
                int alerts = ArfOverlays.getBaseAlerts().size;
                return ap + (alerts > 0 ? "  [scarlet]Тревоги: " + alerts : "");
            }).left().growX();

            status.button(Icon.chat, Styles.cleari, () -> {
                if (Core.input.shift()) {
                    clientarf.features.ArfChatCoords.jumpToLatest();
                } else {
                    chatCoordsHud.showDialog();
                }
            }).size(26f).tooltip("Координаты из чата (клик — список, Shift+клик / Alt+G — сразу к последним)");

            status.button(Icon.warning, Styles.cleari, () -> {
                var alerts = ArfOverlays.getBaseAlerts();
                if (!alerts.isEmpty()) {
                    var last = alerts.peek();
                    ArfCamera.lookAtTile(last.tileX, last.tileY);
                } else {
                    logDialog.showTab(1);
                }
            }).size(26f).tooltip("Перейти к последней тревоге базы");

            status.button(Icon.cancel, Styles.cleari, () -> {
                ArfAutoPilot.stop();
                ArfCamera.reset();
            }).size(26f).tooltip("Остановить автопилот и сбросить камеру (Alt+X)");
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

    private static void toggleIcon(Table row, arc.scene.style.Drawable icon, String tooltip, arc.func.Boolp checked, Runnable onClick) {
        row.button(icon, Styles.clearNoneTogglei, onClick)
            .checked(b -> checked.get())
            .size(31f)
            .pad(1f)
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
                        b.image(item.uiIcon).size(24f).padRight(6f);
                        b.add(item.localizedName);
                    }, Styles.togglet, () -> {
                        if (ArfAutoPilot.getMineFilter().contains(item)) ArfAutoPilot.getMineFilter().remove(item);
                        else ArfAutoPilot.getMineFilter().add(item);
                    }).checked(b -> ArfAutoPilot.getMineFilter().contains(item)).width(160f).height(40f).pad(3f);
                    if (++c % 3 == 0) grid.row();
                }
            }).row();
            d.cont.button("Запустить автокопание", Icon.pick, () -> {
                d.hide();
                ArfAutoPilot.setMode(ArfAutoPilot.Mode.MINE);
            }).width(240f).height(44f).padTop(10f);
        });
        return d;
    }
}
