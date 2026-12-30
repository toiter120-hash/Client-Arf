package clientarf.ui;

import arc.Core;
import arc.scene.ui.TextField;
import arc.scene.ui.layout.Table;
import arc.struct.Seq;
import clientarf.core.ArfCamera;
import clientarf.core.ArfSettings;
import clientarf.core.ArfUtils;
import clientarf.features.ArfAntiGrief;
import clientarf.features.ArfAutoPilot;
import clientarf.features.ArfMarkers;
import clientarf.features.ArfOverlays;
import mindustry.Vars;
import mindustry.gen.Icon;
import mindustry.ui.Styles;
import mindustry.ui.dialogs.BaseDialog;

/**
 * Combined Activity History, Unit Deaths / Base Alerts, and Map Markers manager.
 * Inspired by AbyssOfStarlight HistoryFragment / PlayerBlockListFragment & Foo's MarkerDialog.
 */
public class ArfActionLogDialog extends BaseDialog {
    private int tab = 0;
    private final Table body = new Table();
    private final TextField markerNameField = new TextField();

    public ArfActionLogDialog() {
        super(Core.bundle.get("arf.log.title", "History, Alerts & Markers"));
        addCloseButton();

        markerNameField.setMessageText("Marker name...");

        cont.table(tabs -> {
            tabs.button(Core.bundle.get("arf.log.actions", "Action Log"), Styles.togglet, () -> { tab = 0; rebuild(); })
                .checked(b -> tab == 0).width(170f).height(40f);
            tabs.button(Core.bundle.get("arf.log.deaths", "Deaths & Alerts"), Styles.togglet, () -> { tab = 1; rebuild(); })
                .checked(b -> tab == 1).width(170f).height(40f);
            tabs.button(Core.bundle.get("arf.log.markers", "Markers"), Styles.togglet, () -> { tab = 2; rebuild(); })
                .checked(b -> tab == 2).width(170f).height(40f);
        }).padBottom(8f).row();

        cont.pane(body).width(560f).maxHeight(500f);
        shown(this::rebuild);
    }

    public void showTab(int tabIndex) {
        this.tab = tabIndex;
        show();
    }

    private void rebuild() {
        body.clear();
        switch (tab) {
            case 0 -> buildActionsTab();
            case 1 -> buildDeathsAndAlertsTab();
            case 2 -> buildMarkersTab();
        }
    }

    private void buildActionsTab() {
        body.table(top -> {
            top.check("World History Overlay", ArfSettings.showHistoryOverlay, v -> {
                ArfSettings.showHistoryOverlay = v;
                ArfSettings.saveToggles();
            }).left().growX();
            top.button(Icon.trash, Styles.cleari, () -> {
                ArfAntiGrief.getActions().clear();
                rebuild();
            }).size(34f).tooltip("Clear log");
            top.button(Icon.refresh, Styles.cleari, this::rebuild).size(34f);
        }).growX().padBottom(8f).row();

        Seq<ArfAntiGrief.ActionRecord> list = ArfAntiGrief.getActions();
        if (list.isEmpty()) {
            body.add("[lightgray]No player actions recorded yet.").pad(16f).row();
            return;
        }

        for (int i = list.size - 1; i >= Math.max(0, list.size - 100); i--) {
            ArfAntiGrief.ActionRecord r = list.get(i);
            String badge = switch (r.type) {
                case BUILD -> "[lime][+]";
                case BREAK -> "[orange][-]";
                case CONFIG -> "[sky][*]";
                case SUSPICIOUS -> "[scarlet][!]";
            };
            body.table(Styles.black5, row -> {
                row.margin(5f);
                if (r.block != null && r.block.uiIcon != null) {
                    row.image(r.block.uiIcon).size(22f).padRight(6f);
                }
                row.add(badge + " [white]" + r.actor + " [lightgray]" + r.detail
                    + " (" + r.tileX + ", " + r.tileY + ") " + ArfUtils.formatTimeAgo(r.timeMs))
                    .left().growX().ellipsis(true);
                row.button(Icon.eye, Styles.cleari, () -> {
                    ArfCamera.lookAtTile(r.tileX, r.tileY);
                    hide();
                }).size(32f);
            }).growX().padBottom(3f).row();
        }
    }

    private void buildDeathsAndAlertsTab() {
        body.table(top -> {
            top.check("World Death Markers", ArfSettings.showDeathMarkers, v -> {
                ArfSettings.showDeathMarkers = v;
                ArfSettings.saveToggles();
            }).left().padRight(12f);
            top.check("Base Alerts", ArfSettings.showBaseAlerts, v -> {
                ArfSettings.showBaseAlerts = v;
                ArfSettings.saveToggles();
            }).left().growX();
            top.button(Icon.refresh, Styles.cleari, this::rebuild).size(34f);
        }).growX().padBottom(8f).row();

        Seq<ArfOverlays.BaseAlertEntry> alerts = ArfOverlays.getBaseAlerts();
        if (!alerts.isEmpty()) {
            body.add("[scarlet]Active Base Alerts (" + alerts.size + ")").left().padBottom(4f).row();
            for (int i = alerts.size - 1; i >= 0; i--) {
                ArfOverlays.BaseAlertEntry a = alerts.get(i);
                body.table(Styles.black5, row -> {
                    row.margin(5f);
                    row.add((a.destroyed ? "[scarlet]Destroyed" : "[accent]Damaged")
                        + " [white]at (" + a.tileX + ", " + a.tileY + ") [lightgray]"
                        + ArfUtils.formatTimeAgo(a.lastHitMs) + " ago").left().growX();
                    row.button(Icon.eye, Styles.cleari, () -> {
                        ArfCamera.lookAtTile(a.tileX, a.tileY);
                        hide();
                    }).size(32f);
                }).growX().padBottom(3f).row();
            }
        }

        body.add("[accent]Recent Team Unit Deaths").left().padTop(8f).padBottom(4f).row();
        Seq<ArfAntiGrief.DeathRecord> deaths = ArfAntiGrief.getDeaths();
        if (deaths.isEmpty()) {
            body.add("[lightgray]No team unit deaths recorded yet.").pad(12f).row();
            return;
        }

        for (int i = deaths.size - 1; i >= Math.max(0, deaths.size - 60); i--) {
            ArfAntiGrief.DeathRecord d = deaths.get(i);
            body.table(Styles.black5, row -> {
                row.margin(5f);
                row.image(d.unitType.uiIcon).size(22f).padRight(6f);
                row.add("[white]" + d.unitType.localizedName + " [lightgray](" + d.owner + ") at ("
                    + d.tileX + ", " + d.tileY + ") " + ArfUtils.formatTimeAgo(d.timeMs)).left().growX();
                row.button(Icon.eye, Styles.cleari, () -> {
                    ArfCamera.lookAtTile(d.tileX, d.tileY);
                    hide();
                }).size(32f);
            }).growX().padBottom(3f).row();
        }
    }

    private void buildMarkersTab() {
        body.table(add -> {
            add.add(markerNameField).growX().padRight(6f);
            add.button("At Player", Icon.add, Styles.flatt, () -> {
                if (!Vars.state.isGame() || Vars.player == null) return;
                String name = markerNameField.getText().isBlank() ? "Mark-" + (ArfMarkers.all().size + 1) : markerNameField.getText().trim();
                ArfMarkers.add(Vars.player.tileX(), Vars.player.tileY(), name);
                markerNameField.setText("");
                rebuild();
            }).height(38f).width(120f);
            add.button(Icon.trash, Styles.cleari, () -> {
                ArfMarkers.clear();
                rebuild();
            }).size(38f).padLeft(4f).tooltip("Clear all markers");
        }).growX().padBottom(10f).row();

        Seq<ArfMarkers.Marker> all = ArfMarkers.all();
        if (all.isEmpty()) {
            body.add("[lightgray]No map markers yet.").pad(14f).row();
            return;
        }

        for (int i = 0; i < all.size; i++) {
            ArfMarkers.Marker m = all.get(i);
            body.table(Styles.black5, row -> {
                row.margin(6f);
                row.add("[#" + m.color + "]" + m.name + " [lightgray](" + m.tileX + ", " + m.tileY + ")").left().growX();
                row.button(Icon.eye, Styles.cleari, () -> {
                    ArfCamera.lookAtTile(m.tileX, m.tileY);
                    hide();
                }).size(32f).tooltip("Look at marker");
                row.button(Icon.right, Styles.cleari, () -> {
                    ArfAutoPilot.goToTile(m.tileX, m.tileY);
                    hide();
                }).size(32f).tooltip("Autopilot GoTo");
                row.button(Icon.cancel, Styles.cleari, () -> {
                    ArfMarkers.remove(m);
                    rebuild();
                }).size(32f).tooltip("Delete");
            }).growX().padBottom(3f).row();
        }
    }
}
