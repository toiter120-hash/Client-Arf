package clientarf.ui;

import arc.Core;
import arc.graphics.Color;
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
 * Floating Client-Arf HUD Panel inspired by AbyssOfStarlight PanelFragment + Foo's PowerInfo.
 * Toggled anytime via CapsLock or the compact "Arf" dock button.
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

                // Always-visible tiny toggle pill
                dock.table(Styles.black6, pill -> {
                    pill.margin(3f);
                    pill.button("[#7dd3fc]Arf", Styles.flatt, () -> {
                        ArfSettings.panelVisible = !ArfSettings.panelVisible;
                        ArfSettings.saveToggles();
                    }).size(46f, 28f).tooltip("Toggle Client-Arf Panel (CapsLock)");

                    pill.button(Icon.terminal, Styles.cleari, cmdDialog::show)
                        .size(28f).tooltip("Command Bar (Ctrl+K)");
                }).left().padLeft(6f).padBottom(4f).row();

                // Collapsible main panel
                dock.collapser(panel -> buildPanelBody(panel), true, () -> ArfSettings.panelVisible)
                    .left().padLeft(6f).padBottom(135f);
            });
        });
    }

    private void buildPanelBody(Table panel) {
        panel.background(Styles.black6);
        panel.margin(6f);

        // 1. PowerInfo compact bars (Foo's Client style)
        Bar powerBar = new Bar(
            () -> {
                PowerGraph g = ArfPowerFixer.getMainGraph();
                if (g == null) return "Power: +0";
                long bal = Math.round(g.getPowerBalance() * 60f);
                return "Power: " + (bal >= 0 ? "+" : "") + UI.formatAmount(bal);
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
                if (g == null) return "Stored: 0/0";
                return "Stored: " + UI.formatAmount((long) g.getLastPowerStored()) + "/" + UI.formatAmount((long) g.getLastCapacity());
            },
            () -> Pal.powerBar,
            () -> {
                PowerGraph g = ArfPowerFixer.getMainGraph();
                return (g != null && g.getLastCapacity() > 0f) ? Mathf.clamp(g.getLastPowerStored() / g.getLastCapacity()) : 0f;
            }
        );

        panel.add(powerBar).width(248f).height(16f).padBottom(3f).row();
        panel.add(batteryBar).width(248f).height(16f).padBottom(6f).row();

        // 2. Overlays row
        panel.add("[lightgray]Overlays").left().padBottom(2f).row();
        panel.table(row -> {
            toggleIcon(row, Icon.turret, "Enemy Turret Ranges (Alt+R)", () -> ArfSettings.showEnemyTurrets, () -> {
                ArfSettings.showEnemyTurrets = !ArfSettings.showEnemyTurrets;
                ArfSettings.saveToggles();
            });
            toggleIcon(row, Icon.defense, "Ally Turret Ranges (Alt+Y)", () -> ArfSettings.showAllyTurrets, () -> {
                ArfSettings.showAllyTurrets = !ArfSettings.showAllyTurrets;
                ArfSettings.saveToggles();
            });
            toggleIcon(row, Icon.upOpen, "Overdrive & Shield Ranges (Alt+Shift+R)", () -> ArfSettings.showOverdrives, () -> {
                ArfSettings.showOverdrives = !ArfSettings.showOverdrives;
                ArfSettings.saveToggles();
            });
            toggleIcon(row, Icon.export, "Mass Driver Links", () -> ArfSettings.showMassDrivers, () -> {
                ArfSettings.showMassDrivers = !ArfSettings.showMassDrivers;
                ArfSettings.saveToggles();
            });
            toggleIcon(row, Icon.waves, "Enemy Spawn Paths", () -> ArfSettings.showSpawnPaths, () -> {
                ArfSettings.showSpawnPaths = !ArfSettings.showSpawnPaths;
                ArfSettings.saveToggles();
            });
            toggleIcon(row, Icon.chartBar, "Block Efficiency %", () -> ArfSettings.showBlockEfficiency, () -> {
                ArfSettings.showBlockEfficiency = !ArfSettings.showBlockEfficiency;
                ArfSettings.saveToggles();
            });
            toggleIcon(row, Icon.units, "Unit HP & Shield Bars", () -> ArfSettings.showUnitBars, () -> {
                ArfSettings.showUnitBars = !ArfSettings.showUnitBars;
                ArfSettings.saveToggles();
            });
        }).left().padBottom(5f).row();

        // 3. Automation row
        panel.add("[lightgray]Automation").left().padBottom(2f).row();
        panel.table(row -> {
            toggleIcon(row, Icon.hammer, "Auto-Build (Alt+B)", () -> ArfAutoPilot.getMode() == ArfAutoPilot.Mode.BUILD,
                () -> ArfAutoPilot.toggleMode(ArfAutoPilot.Mode.BUILD));
            toggleIcon(row, Icon.pick, "Auto-Mine (Alt+M)", () -> ArfAutoPilot.getMode() == ArfAutoPilot.Mode.MINE,
                () -> ArfAutoPilot.toggleMode(ArfAutoPilot.Mode.MINE));
            row.button(Icon.filter, Styles.cleari, mineFilterDialog::show)
                .size(32f).pad(1f).tooltip("Auto-Mine Ore Filter");
            toggleIcon(row, Icon.wrench, "Auto-Repair", () -> ArfAutoPilot.getMode() == ArfAutoPilot.Mode.REPAIR,
                () -> ArfAutoPilot.toggleMode(ArfAutoPilot.Mode.REPAIR));
            toggleIcon(row, Icon.box, "Smart Auto-Transfer (Alt+T)", () -> ArfSettings.autoTransfer, () -> {
                ArfSettings.autoTransfer = !ArfSettings.autoTransfer;
                ArfSettings.saveToggles();
                ArfUtils.toast("Auto-Transfer: " + (ArfSettings.autoTransfer ? "[lime]ON" : "[scarlet]OFF"));
            });
            toggleIcon(row, Icon.commandAttack, "Smart Auto-Shoot (Alt+Q)", () -> ArfSettings.autoShoot, () -> {
                ArfSettings.autoShoot = !ArfSettings.autoShoot;
                ArfSettings.saveToggles();
                ArfUtils.toast("Auto-Shoot: " + (ArfSettings.autoShoot ? "[lime]ON" : "[scarlet]OFF"));
            });
            row.button(Icon.power, Styles.cleari, () -> ArfPowerFixer.fixPower(true))
                .size(32f).pad(1f).tooltip("Fix Disconnected Power Grids");
        }).left().padBottom(5f).row();

        // 4. Windows & Tools row ("Eye of Sauron")
        panel.add("[lightgray]Tools & Windows").left().padBottom(2f).row();
        panel.table(row -> {
            row.button(Icon.zoom, Styles.cleari, findDialog::show).size(32f).pad(1f).tooltip("Find Block / Ore (Ctrl+F)");
            row.button(Icon.waves, Styles.cleari, waveDialog::show).size(32f).pad(1f).tooltip("Wave Info");
            row.button(Icon.map, Styles.cleari, mapDialog::show).size(32f).pad(1f).tooltip("Map Info & Ores");
            row.button(Icon.logic, Styles.cleari, () -> logicDialog.showTab(0)).size(32f).pad(1f).tooltip("Logic Search / Units / Anti-Attem");
            row.button(Icon.players, Styles.cleari, unitDialog::show).size(32f).pad(1f).tooltip("Unit Picker (Alt+U)");
            row.button(Icon.book, Styles.cleari, () -> logDialog.showTab(0)).size(32f).pad(1f).tooltip("History, Alerts & Markers (Alt+P)");
            row.button(Icon.settings, Styles.cleari, settingsDialog::show).size(32f).pad(1f).tooltip("Client-Arf Settings");
        }).left().padBottom(5f).row();

        // 5. Dynamic status bar (Autopilot + Base Alerts jump)
        panel.table(status -> {
            status.label(() -> {
                String ap = ArfAutoPilot.isActive() ? "[accent]" + ArfAutoPilot.getMode().name() : "[lightgray]Idle";
                int alerts = ArfOverlays.getBaseAlerts().size;
                return ap + (alerts > 0 ? "  [scarlet]Alerts: " + alerts : "");
            }).left().growX();

            status.button(Icon.warning, Styles.cleari, () -> {
                var alerts = ArfOverlays.getBaseAlerts();
                if (!alerts.isEmpty()) {
                    var last = alerts.peek();
                    ArfCamera.lookAtTile(last.tileX, last.tileY);
                } else {
                    logDialog.showTab(1);
                }
            }).size(26f).tooltip("Jump to Latest Base Alert");

            status.button(Icon.cancel, Styles.cleari, () -> {
                ArfAutoPilot.stop();
                ArfCamera.reset();
            }).size(26f).tooltip("Stop Autopilot & Reset Camera (Alt+X)");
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
        BaseDialog d = new BaseDialog(Core.bundle.get("arf.minefilter.title", "Auto-Mine Ore Filter"));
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
                    }).checked(b -> ArfAutoPilot.getMineFilter().contains(item)).width(150f).height(40f).pad(3f);
                    if (++c % 3 == 0) grid.row();
                }
            }).row();
            d.cont.button("Start Auto-Mine", Icon.pick, () -> {
                d.hide();
                ArfAutoPilot.setMode(ArfAutoPilot.Mode.MINE);
            }).width(200f).height(44f).padTop(10f);
        });
        return d;
    }
}
