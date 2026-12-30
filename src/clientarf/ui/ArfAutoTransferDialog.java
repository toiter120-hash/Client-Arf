package clientarf.ui;

import arc.scene.ui.layout.Table;
import clientarf.core.ArfSettings;
import clientarf.core.ArfUtils;
import clientarf.features.ArfAutoTransfer;
import mindustry.gen.Icon;
import mindustry.ui.Styles;
import mindustry.ui.dialogs.BaseDialog;

/**
 * Отдельное окно управления умным автозаполнением:
 * - число взаимодействий с игрой за цикл и задержка;
 * - выбор категорий построек для заполнения;
 * - интерактивный выбор конкретных построек на карте;
 * - режим Tower Defense (Хранилище → Ядро: больше в хранилище, меньше в ядре).
 */
public class ArfAutoTransferDialog extends BaseDialog {
    private final Table body = new Table();

    public ArfAutoTransferDialog() {
        super("Умное автозаполнение");
        addCloseButton();
        cont.pane(body).width(580f).maxHeight(540f);
        shown(this::rebuild);
    }

    private void rebuild() {
        body.clear();
        body.left().defaults().left();

        // 1. Главный тумблер вверху
        body.table(Styles.black5, top -> {
            top.margin(8f);
            top.button(b -> {
                b.image(ArfUtils.fitIcon(Icon.box)).size(20f).padRight(8f);
                b.label(() -> ArfSettings.autoTransfer ? "[lime]Автозаполнение: ВКЛ" : "[scarlet]Автозаполнение: ВЫКЛ");
            }, Styles.togglet, () -> {
                ArfSettings.autoTransfer = !ArfSettings.autoTransfer;
                ArfSettings.saveToggles();
                ArfUtils.toast("Автозаполнение: " + (ArfSettings.autoTransfer ? "[lime]ВКЛ" : "[scarlet]ВЫКЛ"));
            }).checked(b -> ArfSettings.autoTransfer).growX().height(44f);
        }).growX().padBottom(8f).row();

        // 2. Режим Tower Defense
        body.table(Styles.black5, td -> {
            td.margin(8f);
            td.add("[accent]Режим Tower Defense (Хранилище → Ядро)").left().padBottom(4f).row();
            td.check("Перекидывать из хранилища в ядро (больше в хранилище, меньше в ядре)",
                ArfSettings.transferTowerDefense(),
                v -> ArfSettings.put("transfer-td-mode", v)).left().row();
            td.add("[lightgray]Если рядом есть автономное хранилище/контейнер и ядро, юнит автоматически берёт ресурс,\nкоторого в хранилище больше всего, а в ядре меньше всего, и сдаёт его в ядро.")
                .left().wrap().width(530f).padTop(3f);
        }).growX().padBottom(8f).row();

        // 3. Скорость и число взаимодействий
        body.table(Styles.black5, speed -> {
            speed.margin(8f);
            speed.add("[accent]Взаимодействие с игрой").left().padBottom(4f).row();
            addSlider(speed, "Взаимодействий за цикл", ArfSettings.transferActionsPerCycle(), 1, 10, 1,
                v -> ArfSettings.put("transfer-actions-cycle", v));
            addSlider(speed, "Задержка между циклами (тики)", ArfSettings.transferDelayTicks(), 5, 120, 5,
                v -> ArfSettings.put("transfer-delay", v));
            addSlider(speed, "Мин. запас в ядре (для раздачи)", ArfSettings.transferMinCoreItems(), 0, 1000, 50,
                v -> ArfSettings.put("transfer-min-core", v));
        }).growX().padBottom(8f).row();

        // 4. Категории построек
        body.table(Styles.black5, cats -> {
            cats.margin(8f);
            cats.add("[accent]В какие постройки закидывать ресурсы").left().padBottom(6f).row();
            cats.table(grid -> {
                grid.defaults().left().width(265f).padBottom(4f);
                grid.check("Турели", ArfSettings.transferTargetTurrets(),
                    v -> ArfSettings.put("transfer-t-turrets", v));
                grid.check("Заводы и крафтеры", ArfSettings.transferTargetCrafters(),
                    v -> ArfSettings.put("transfer-t-crafters", v)).row();

                grid.check("Генераторы энергии", ArfSettings.transferTargetGenerators(),
                    v -> ArfSettings.put("transfer-t-generators", v));
                grid.check("Проекторы (ускор./хил/щит)", ArfSettings.transferTargetProjectors(),
                    v -> ArfSettings.put("transfer-t-projectors", v)).row();

                grid.check("Заводы юнитов", ArfSettings.transferTargetUnits(),
                    v -> ArfSettings.put("transfer-t-units", v));
                grid.check("Катапульты (драйверы)", ArfSettings.transferTargetDrivers(),
                    v -> ArfSettings.put("transfer-t-drivers", v)).row();
            }).left().growX();
        }).growX().padBottom(8f).row();

        // 5. Ручной выбор построек на карте
        body.table(Styles.black5, picker -> {
            picker.margin(8f);
            picker.add("[accent]Выбор конкретных построек на карте").left().padBottom(6f).row();
            picker.table(btns -> {
                btns.button("Выбрать постройки на карте", ArfUtils.fitIcon(Icon.edit), 18f, () -> {
                    hide();
                    ArfAutoTransfer.startMapPicker();
                }).height(40f).width(290f).padRight(8f);

                btns.button(b -> {
                    b.image(ArfUtils.fitIcon(Icon.trash)).size(18f).padRight(6f);
                    b.label(() -> "Очистить (" + ArfAutoTransfer.getSelectedCount() + ")");
                }, () -> {
                    ArfAutoTransfer.clearSelectedBuildings();
                    ArfUtils.toast("[lightgray]Список выбранных построек очищен");
                }).height(40f).width(175f);
            }).left().padBottom(6f).row();

            picker.check("Заполнять ТОЛЬКО выбранные на карте постройки",
                ArfSettings.transferOnlySelected(),
                v -> ArfSettings.put("transfer-only-selected", v)).left().row();
            picker.label(() -> "[lightgray]Выбрано на карте: [accent]" + ArfAutoTransfer.getSelectedCount()
                + " [lightgray](ЛКМ по блокам на карте, ПКМ/Esc — выйти)").left().padTop(3f);
        }).growX().padBottom(8f).row();

        // 6. Источники и отладка
        body.table(Styles.black5, src -> {
            src.margin(8f);
            src.add("[accent]Источники ресурсов и отладка").left().padBottom(4f).row();
            src.check("Брать ресурсы из ядер", ArfSettings.transferFromCores(),
                v -> ArfSettings.put("transfer-from-cores", v)).left().padBottom(3f).row();
            src.check("Брать ресурсы из хранилищ и контейнеров", ArfSettings.transferFromContainers(),
                v -> ArfSettings.put("transfer-from-containers", v)).left().padBottom(3f).row();
            src.check("Подсветка целей автопереноса (отладка)", ArfSettings.transferDebug(),
                v -> ArfSettings.put("transfer-debug", v)).left();
        }).growX();
    }

    private static void addSlider(Table parent, String label, int current, int min, int max, int step, arc.func.Intc setter) {
        parent.table(row -> {
            row.add(label).left().width(280f);
            var valLabel = row.add("[accent]" + current).width(55f).right().get();
            row.slider(min, max, step, current, f -> {
                int iv = Math.round(f);
                valLabel.setText("[accent]" + iv);
                setter.get(iv);
            }).width(180f).padLeft(8f);
        }).left().growX().padBottom(5f).row();
    }
}
