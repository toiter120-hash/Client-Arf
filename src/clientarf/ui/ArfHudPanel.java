package clientarf.ui;

import arc.Core;
import arc.math.Mathf;
import arc.scene.Group;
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
 * Сворачиваемая HUD-панель Client-Arf (по мотивам FD PanelFragment + Foo PowerInfo).
 * Переключается клавишей CapsLock или компактной кнопкой «Arf».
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

    private final BaseDialog mineFilterDialog;

    public ArfHudPanel(
        ArfWaveInfoDialog waveDialog,
        ArfMapInfoDialog mapDialog,
        ArfFindDialog findDialog,
        ArfLogicToolsDialog logicDialog,
        ArfUnitPickerDialog unitDialog,
        ArfActionLogDialog logDialog,
        ArfCommandDialog cmdDialog,
        ArfSettingsDialog settingsDialog
    ) {
        this.waveDialog = waveDialog;
        this.mapDialog = mapDialog;
        this.findDialog = findDialog;
        this.logicDialog = logicDialog;
        this.unitDialog = unitDialog;
        this.logDialog = logDialog;
        this.cmdDialog = cmdDialog;
        this.settingsDialog = settingsDialog;
        this.mineFilterDialog = createMineFilterDialog();
    }

    public void build(Group parent) {
        parent.fill(root -> {
            root.name = "client-arf-hud";
            root.left().bottom();
            root.touchable = Touchable.childrenOnly;
            root.visible(() -> Vars.state.isGame() && Vars.ui.hudfrag.shown);

            root.table(dock -> {
                dock.left().bottom();

                // Компактная кнопка переключения панели
                dock.table(Styles.black6, pill -> {
                    pill.margin(3f);
                    pill.button("[#7dd3fc]Arf", Styles.flatt, () -> {
                        ArfSettings.panelVisible = !ArfSettings.panelVisible;
                        ArfSettings.saveToggles();
                    }).size(46f, 28f).tooltip("Показать/скрыть панель Client-Arf (CapsLock)");

                    pill.button(Icon.terminal, Styles.cleari, cmdDialog::show)
                        .size(28f).tooltip("Командная строка (Ctrl+K)");
                }).left().padLeft(6f).padBottom(4f).row();

                // Основная сворачиваемая панель
                dock.collapser(this::buildPanelBody, true, () -> ArfSettings.panelVisible)
                    .left().padLeft(6f).padBottom(135f);
            });
        });
    }

    private void buildPanelBody(Table panel) {
        panel.background(Styles.black6);
        panel.margin(6f);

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

        panel.add(powerBar).width(248f).height(16f).padBottom(3f).row();
        panel.add(batteryBar).width(248f).height(16f).padBottom(6f).row();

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
        }).left().padBottom(5f).row();

        // 3. Автоматизация
        panel.add("[lightgray]Автоматизация").left().padBottom(2f).row();
        panel.table(row -> {
            toggleIcon(row, Icon.hammer, "Автостройка (Alt+B)", () -> ArfAutoPilot.getMode() == ArfAutoPilot.Mode.BUILD,
                () -> ArfAutoPilot.toggleMode(ArfAutoPilot.Mode.BUILD));
            toggleIcon(row, Icon.pick, "Автокопание (Alt+M)", () -> ArfAutoPilot.getMode() == ArfAutoPilot.Mode.MINE,
                () -> ArfAutoPilot.toggleMode(ArfAutoPilot.Mode.MINE));
            row.button(Icon.filter, Styles.cleari, mineFilterDialog::show)
                .size(32f).pad(1f).tooltip("Фильтр руд автокопания");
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
                .size(32f).pad(1f).tooltip("Починить разорванные энергосети");
        }).left().padBottom(5f).row();

        // 4. Окна и инструменты
        panel.add("[lightgray]Инструменты и окна").left().padBottom(2f).row();
        panel.table(row -> {
            row.button(Icon.zoom, Styles.cleari, findDialog::show).size(32f).pad(1f).tooltip("Поиск блока / руды (Ctrl+F)");
            row.button(Icon.waves, Styles.cleari, waveDialog::show).size(32f).pad(1f).tooltip("Информация о волнах");
            row.button(Icon.map, Styles.cleari, mapDialog::show).size(32f).pad(1f).tooltip("Информация о карте и рудах");
            row.button(Icon.logic, Styles.cleari, () -> logicDialog.showTab(0)).size(32f).pad(1f).tooltip("Поиск логики / Юниты / Анти-Attem");
            row.button(Icon.players, Styles.cleari, unitDialog::show).size(32f).pad(1f).tooltip("Выбор юнита (Alt+U)");
            row.button(Icon.book, Styles.cleari, () -> logDialog.showTab(0)).size(32f).pad(1f).tooltip("История, тревоги и метки (Alt+P)");
            row.button(Icon.settings, Styles.cleari, settingsDialog::show).size(32f).pad(1f).tooltip("Настройки Client-Arf");
        }).left().padBottom(5f).row();

        // 5. Строка состояния (режим автопилота + переход к тревоге)
        panel.table(status -> {
            status.label(() -> {
                String ap = ArfAutoPilot.isActive() ? "[accent]" + ArfAutoPilot.getMode().displayName : "[lightgray]Ожидание";
                int alerts = ArfOverlays.getBaseAlerts().size;
                return ap + (alerts > 0 ? "  [scarlet]Тревоги: " + alerts : "");
            }).left().growX();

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

    private static void toggleIcon(Table row, arc.scene.style.Drawable icon, String tooltip, arc.func.Boolp checked, Runnable onClick) {
        row.button(icon, Styles.clearNoneTogglei, onClick)
            .checked(b -> checked.get())
            .size(32f)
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
