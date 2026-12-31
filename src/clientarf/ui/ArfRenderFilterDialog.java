package clientarf.ui;

import arc.scene.ui.Image;
import arc.scene.ui.TextField;
import arc.scene.ui.layout.Table;
import arc.struct.Seq;
import arc.util.Scaling;
import clientarf.core.ArfSettings;
import clientarf.core.ArfUtils;
import clientarf.features.ArfRenderFilter;
import mindustry.Vars;
import mindustry.gen.Icon;
import mindustry.type.UnitType;
import mindustry.ui.Styles;
import mindustry.ui.dialogs.BaseDialog;

/**
 * Диалог настройки фильтра отрисовки (FPS):
 * отключение всех юнитов, отдельных видов юнитов, выстрелов/пуль и эффектов взрывов.
 */
public class ArfRenderFilterDialog extends BaseDialog {
    private final TextField searchField = new TextField();
    private final Table togglesTable = new Table();
    private final Table gridTable = new Table();

    public ArfRenderFilterDialog() {
        super("Фильтр отрисовки и FPS");
        addCloseButton();

        searchField.setMessageText("Поиск вида юнита...");
        searchField.changed(this::rebuildGrid);

        cont.add(togglesTable).width(600f).left().padBottom(8f).row();

        cont.table(bar -> {
            bar.add(searchField).growX().padRight(6f);
            bar.button("Скрыть воздух", () -> {
                ArfRenderFilter.hideCategory("air", true);
                rebuildAll();
            }).height(34f).padRight(4f);
            bar.button("Скрыть землю", () -> {
                ArfRenderFilter.hideCategory("ground", true);
                rebuildAll();
            }).height(34f).padRight(4f);
            bar.button("Скрыть флот", () -> {
                ArfRenderFilter.hideCategory("naval", true);
                rebuildAll();
            }).height(34f).padRight(4f);
            bar.button("Показать всех", () -> {
                ArfSettings.hideAllUnits = false;
                ArfSettings.saveToggles();
                ArfRenderFilter.clearHiddenUnits();
                rebuildAll();
            }).height(34f);
        }).width(600f).padBottom(6f).row();

        cont.pane(gridTable).width(600f).maxHeight(360f);
        shown(this::rebuildAll);
    }

    private void rebuildAll() {
        rebuildToggles();
        rebuildGrid();
    }

    private void rebuildToggles() {
        togglesTable.clear();
        togglesTable.defaults().left();

        togglesTable.table(Styles.black5, box -> {
            box.margin(8f);
            box.defaults().left().padBottom(4f);

            box.add("[accent]Быстрые переключатели FPS (скрывают только отрисовку, урон и физика работают)").left().row();

            box.check("Скрыть ВСЕХ юнитов", ArfSettings.hideAllUnits, v -> {
                ArfSettings.hideAllUnits = v;
                ArfSettings.saveToggles();
                ArfUtils.toast("Скрытие всех юнитов: " + (v ? "[lime]ВКЛ" : "[scarlet]ВЫКЛ"));
            }).left().row();

            box.check("Оставлять своего юнита видимым", ArfSettings.keepOwnUnitVisible, v -> {
                ArfSettings.keepOwnUnitVisible = v;
                ArfSettings.saveToggles();
            }).left().row();

            box.check("Скрыть выстрелы с пушек и пули (сильно повышает FPS)", ArfSettings.hideBullets, v -> {
                ArfSettings.hideBullets = v;
                ArfSettings.saveToggles();
                ArfUtils.toast("Скрытие выстрелов/пуль: " + (v ? "[lime]ВКЛ" : "[scarlet]ВЫКЛ"));
            }).left().row();

            box.check("Скрыть эффекты выстрелов, дыма и взрывов (Fx)", ArfSettings.hideEffects, v -> {
                ArfSettings.hideEffects = v;
                ArfSettings.saveToggles();
                ArfUtils.toast("Скрытие эффектов Fx: " + (v ? "[lime]ВКЛ" : "[scarlet]ВЫКЛ"));
            }).left().row();

            box.label(() -> "[lightgray]Отключено отдельных видов юнитов: [accent]" + ArfRenderFilter.getHiddenUnitTypeCount()
                + "  [gray](нажмите на юнита ниже, чтобы скрыть/показать его)")
                .left().padTop(2f);
        }).growX();
    }

    private void rebuildGrid() {
        gridTable.clear();
        if (Vars.content == null || Vars.content.units() == null) return;

        String q = searchField.getText().trim().toLowerCase();
        Seq<UnitType> units = Vars.content.units();
        int col = 0;
        int shown = 0;

        for (int i = 0; i < units.size; i++) {
            UnitType ut = units.get(i);
            if (ut == null || ut.internal) continue;

            if (!q.isEmpty()
                && !ut.localizedName.toLowerCase().contains(q)
                && !ut.name.toLowerCase().contains(q)) {
                continue;
            }

            final UnitType target = ut;
            gridTable.button(b -> {
                b.left();
                if (target.uiIcon != null) {
                    Image img = new Image(target.uiIcon);
                    img.setScaling(Scaling.fit);
                    b.add(img).size(22f).padRight(6f);
                }
                b.label(() -> (ArfRenderFilter.isUnitTypeHidden(target) ? "[scarlet]" : "[white]") + target.localizedName)
                    .left().growX().ellipsis(true);
            }, Styles.togglet, () -> {
                ArfRenderFilter.toggleUnitTypeHidden(target);
            }).checked(b -> ArfRenderFilter.isUnitTypeHidden(target))
              .width(142f).height(34f).pad(2f)
              .tooltip("Нажмите, чтобы скрыть или вернуть отрисовку: " + target.localizedName);

            shown++;
            if (++col % 4 == 0) gridTable.row();
        }

        if (shown == 0) {
            gridTable.add("[lightgray]Юниты не найдены").pad(14f);
        }
    }
}
