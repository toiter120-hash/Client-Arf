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
 * Окно истории действий игроков, смертей юнитов / тревог базы и меток карты.
 */
public class ArfActionLogDialog extends BaseDialog {
    private int tab = 0;
    private final Table body = new Table();
    private final TextField markerNameField = new TextField();

    public ArfActionLogDialog() {
        super(Core.bundle.get("arf.log.title", "История, тревоги и метки"));
        addCloseButton();

        markerNameField.setMessageText("Название метки...");

        cont.table(tabs -> {
            tabs.button(Core.bundle.get("arf.log.actions", "Лог действий"), Styles.togglet, () -> { tab = 0; rebuild(); })
                .checked(b -> tab == 0).width(170f).height(40f);
            tabs.button(Core.bundle.get("arf.log.deaths", "Смерти и тревоги"), Styles.togglet, () -> { tab = 1; rebuild(); })
                .checked(b -> tab == 1).width(185f).height(40f);
            tabs.button(Core.bundle.get("arf.log.markers", "Метки карты"), Styles.togglet, () -> { tab = 2; rebuild(); })
                .checked(b -> tab == 2).width(165f).height(40f);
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

    private final TextField actionSearchField = new TextField();
    private final Table actionsList = new Table();

    private void buildActionsTab() {
        actionSearchField.setMessageText("Фильтр по игроку или блоку...");
        actionSearchField.changed(this::rebuildActionsList);

        body.table(top -> {
            top.check("Оверлей истории на карте", ArfSettings.showHistoryOverlay, v -> {
                ArfSettings.showHistoryOverlay = v;
                ArfSettings.saveToggles();
            }).left().growX();
            top.button(ArfUtils.fitIcon(Icon.trash), Styles.cleari, 16f, () -> {
                ArfAntiGrief.clear();
                ArfAntiGrief.snapshotWorld();
                rebuildActionsList();
            }).size(32f).pad(1f).tooltip("Очистить лог");
            top.button(ArfUtils.fitIcon(Icon.refresh), Styles.cleari, 16f, this::rebuildActionsList).size(32f).pad(1f).tooltip("Обновить");
        }).growX().padBottom(6f).row();

        body.add(actionSearchField).growX().padBottom(6f).row();
        body.add(actionsList).growX().row();
        rebuildActionsList();
    }

    private void rebuildActionsList() {
        actionsList.clear();
        Seq<ArfAntiGrief.ActionRecord> list = ArfAntiGrief.getActions();
        if (list.isEmpty()) {
            actionsList.add("[lightgray]Действий игроков пока не записано.").pad(16f).row();
            return;
        }

        String filter = actionSearchField.getText().trim().toLowerCase();
        int shown = 0;

        for (int i = list.size - 1; i >= 0 && shown < 200; i--) {
            ArfAntiGrief.ActionRecord r = list.get(i);
            if (!filter.isEmpty()) {
                String actorLow = arc.util.Strings.stripColors(r.actor).toLowerCase();
                String detLow = r.detail.toLowerCase();
                if (!actorLow.contains(filter) && !detLow.contains(filter)) continue;
            }
            shown++;

            String badge = switch (r.type) {
                case BUILD -> "[lime][+]";
                case BREAK -> "[orange][-]";
                case CONFIG -> "[sky][*]";
                case DESTROY -> "[coral][X]";
                case SUSPICIOUS -> "[scarlet][!]";
            };
            actionsList.table(Styles.black5, row -> {
                row.margin(5f);
                if (r.block != null && r.block.uiIcon != null) {
                    row.image(r.block.uiIcon).size(22f).padRight(6f);
                }
                row.add(badge + " [white]" + r.actor + " [lightgray]" + r.detail
                    + " (" + r.tileX + ", " + r.tileY + ") " + ArfUtils.formatTimeAgo(r.timeMs))
                    .left().growX().ellipsis(true);
                row.button(ArfUtils.fitIcon(Icon.eye), Styles.cleari, 16f, () -> {
                    ArfCamera.lookAtTile(r.tileX, r.tileY);
                    hide();
                }).size(32f).pad(1f).tooltip("Перейти к координатам");
            }).growX().padBottom(3f).row();
        }

        if (shown == 0) {
            actionsList.add("[lightgray]Нет записей по фильтру «" + filter + "».").pad(12f).row();
        }
    }

    private void buildDeathsAndAlertsTab() {
        body.table(top -> {
            top.check("Метки смертей на карте", ArfSettings.showDeathMarkers, v -> {
                ArfSettings.showDeathMarkers = v;
                ArfSettings.saveToggles();
            }).left().padRight(12f);
            top.check("Тревоги базы", ArfSettings.showBaseAlerts, v -> {
                ArfSettings.showBaseAlerts = v;
                ArfSettings.saveToggles();
            }).left().growX();
            top.button(ArfUtils.fitIcon(Icon.refresh), Styles.cleari, 16f, this::rebuild).size(32f).tooltip("Обновить");
        }).growX().padBottom(8f).row();

        Seq<ArfOverlays.BaseAlertEntry> alerts = ArfOverlays.getBaseAlerts();
        if (!alerts.isEmpty()) {
            body.add("[scarlet]Активные тревоги базы (" + alerts.size + ")").left().padBottom(4f).row();
            for (int i = alerts.size - 1; i >= 0; i--) {
                ArfOverlays.BaseAlertEntry a = alerts.get(i);
                body.table(Styles.black5, row -> {
                    row.margin(5f);
                    row.add((a.destroyed ? "[scarlet]Разрушение" : "[accent]Урон")
                        + " [white]на (" + a.tileX + ", " + a.tileY + ") [lightgray]"
                        + ArfUtils.formatTimeAgo(a.lastHitMs) + " назад").left().growX();
                    row.button(ArfUtils.fitIcon(Icon.eye), Styles.cleari, 16f, () -> {
                        ArfCamera.lookAtTile(a.tileX, a.tileY);
                        hide();
                    }).size(32f).tooltip("Навести камеру");
                }).growX().padBottom(3f).row();
            }
        }

        body.add("[accent]Недавние смерти юнитов команды").left().padTop(8f).padBottom(4f).row();
        Seq<ArfAntiGrief.DeathRecord> deaths = ArfAntiGrief.getDeaths();
        if (deaths.isEmpty()) {
            body.add("[lightgray]Смертей союзных юнитов пока не зафиксировано.").pad(12f).row();
            return;
        }

        for (int i = deaths.size - 1; i >= Math.max(0, deaths.size - 60); i--) {
            ArfAntiGrief.DeathRecord d = deaths.get(i);
            body.table(Styles.black5, row -> {
                row.margin(5f);
                row.image(d.unitType.uiIcon).size(22f).padRight(6f);
                row.add("[white]" + d.unitType.localizedName + " [lightgray](" + d.owner + ") на ("
                    + d.tileX + ", " + d.tileY + ") " + ArfUtils.formatTimeAgo(d.timeMs)).left().growX();
                row.button(ArfUtils.fitIcon(Icon.eye), Styles.cleari, 16f, () -> {
                    ArfCamera.lookAtTile(d.tileX, d.tileY);
                    hide();
                }).size(32f).tooltip("Навести камеру");
            }).growX().padBottom(3f).row();
        }
    }

    private void buildMarkersTab() {
        body.table(add -> {
            add.add(markerNameField).growX().padRight(6f);
            add.button("На позиции", ArfUtils.fitIcon(Icon.add), Styles.flatt, 16f, () -> {
                if (!Vars.state.isGame() || Vars.player == null) return;
                String name = markerNameField.getText().isBlank() ? "Метка-" + (ArfMarkers.all().size + 1) : markerNameField.getText().trim();
                ArfMarkers.add(Vars.player.tileX(), Vars.player.tileY(), name);
                markerNameField.setText("");
                rebuild();
            }).height(38f).width(145f);
            add.button(ArfUtils.fitIcon(Icon.trash), Styles.cleari, 16f, () -> {
                ArfMarkers.clear();
                rebuild();
            }).size(36f).padLeft(4f).tooltip("Удалить все метки");
        }).growX().padBottom(10f).row();

        Seq<ArfMarkers.Marker> all = ArfMarkers.all();
        if (all.isEmpty()) {
            body.add("[lightgray]Меток на карте пока нет.").pad(14f).row();
            return;
        }

        for (int i = 0; i < all.size; i++) {
            ArfMarkers.Marker m = all.get(i);
            body.table(Styles.black5, row -> {
                row.margin(6f);
                row.add("[#" + m.color + "]" + m.name + " [lightgray](" + m.tileX + ", " + m.tileY + ")").left().growX();
                row.button(ArfUtils.fitIcon(Icon.eye), Styles.cleari, 16f, () -> {
                    ArfCamera.lookAtTile(m.tileX, m.tileY);
                    hide();
                }).size(32f).pad(1f).tooltip("Навести камеру");
                row.button(ArfUtils.fitIcon(Icon.right), Styles.cleari, 16f, () -> {
                    ArfAutoPilot.goToTile(m.tileX, m.tileY);
                    hide();
                }).size(32f).pad(1f).tooltip("Полёт автопилота");
                row.button(ArfUtils.fitIcon(Icon.cancel), Styles.cleari, 16f, () -> {
                    ArfMarkers.remove(m);
                    rebuild();
                }).size(32f).pad(1f).tooltip("Удалить");
            }).growX().padBottom(3f).row();
        }
    }
}
