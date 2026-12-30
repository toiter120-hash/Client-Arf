package clientarf.ui;

import arc.Core;
import arc.scene.ui.CheckBox;
import arc.scene.ui.TextField;
import arc.scene.ui.layout.Table;
import arc.struct.ObjectMap;
import arc.struct.Seq;
import clientarf.core.ArfCamera;
import clientarf.core.ArfSettings;
import clientarf.core.ArfUtils;
import clientarf.features.ArfAntiGrief;
import mindustry.Vars;
import mindustry.ai.types.LogicAI;
import mindustry.gen.Building;
import mindustry.gen.Groups;
import mindustry.gen.Icon;
import mindustry.gen.Unit;
import mindustry.type.UnitType;
import mindustry.ui.Styles;
import mindustry.ui.dialogs.BaseDialog;
import mindustry.world.blocks.logic.LogicBlock;

import java.util.regex.Pattern;

/**
 * Инструменты процессоров:
 * - Поиск кода (подстрока / регулярные выражения)
 * - Контроль юнитов логикой (LogicAI)
 * - Анти-Attem сканер и патчер
 */
public class ArfLogicToolsDialog extends BaseDialog {
    private int tab = 0;
    private final TextField queryField = new TextField();
    private final CheckBox regexBox = new CheckBox("Regex");
    private final Table body = new Table();

    public ArfLogicToolsDialog() {
        super(Core.bundle.get("arf.logic.title", "Инструменты процессоров"));
        addCloseButton();

        queryField.setMessageText("Поиск фрагмента кода...");
        queryField.changed(() -> { if (tab == 0) rebuild(); });

        cont.table(tabs -> {
            tabs.button(Core.bundle.get("arf.logic.search", "Поиск кода"), Styles.togglet, () -> { tab = 0; rebuild(); })
                .checked(b -> tab == 0).width(165f).height(40f);
            tabs.button(Core.bundle.get("arf.logic.units", "Контроль юнитов"), Styles.togglet, () -> { tab = 1; rebuild(); })
                .checked(b -> tab == 1).width(180f).height(40f);
            tabs.button(Core.bundle.get("arf.logic.attem", "Анти-Attem"), Styles.togglet, () -> { tab = 2; rebuild(); })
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
        if (!Vars.state.isGame() || Vars.player == null) {
            body.add("[lightgray]Вы не в игре.").pad(12f);
            return;
        }

        switch (tab) {
            case 0 -> buildCodeSearch();
            case 1 -> buildUnitControl();
            case 2 -> buildAntiAttem();
        }
    }

    private void buildCodeSearch() {
        body.table(top -> {
            top.add(queryField).growX().padRight(8f);
            top.add(regexBox).padRight(6f);
            top.button(ArfUtils.fitIcon(Icon.zoom), Styles.cleari, 16f, this::rebuild).size(34f).tooltip("Искать");
        }).growX().padBottom(8f).row();

        String q = queryField.getText();
        Pattern pattern = null;
        if (regexBox.isChecked() && !q.isEmpty()) {
            try {
                pattern = Pattern.compile(q, Pattern.CASE_INSENSITIVE);
            } catch (Exception ex) {
                body.add("[scarlet]Ошибка регулярного выражения: " + ex.getMessage()).pad(8f).row();
                return;
            }
        }

        int matches = 0;
        Seq<Building> builds = Vars.player.team().data().buildings;
        for (int i = 0; i < builds.size; i++) {
            if (!(builds.get(i) instanceof LogicBlock.LogicBuild lb)) continue;
            String code = lb.code != null ? lb.code : "";
            boolean ok;
            if (q.isEmpty()) ok = true;
            else if (pattern != null) ok = pattern.matcher(code).find();
            else ok = code.toLowerCase().contains(q.toLowerCase());

            if (!ok) continue;
            matches++;
            if (matches > 80) break;

            String snippet = firstMatchingLine(code, q);
            body.table(Styles.black5, row -> {
                row.margin(6f);
                row.image(lb.block.uiIcon).size(24f).padRight(8f);
                row.table(info -> {
                    info.add("[accent]" + lb.block.localizedName + " [white](" + lb.tileX() + ", " + lb.tileY() + ")").left().row();
                    info.add("[lightgray]" + snippet).left().ellipsis(true).width(380f);
                }).left().growX();
                row.button(ArfUtils.fitIcon(Icon.eye), Styles.cleari, 16f, () -> {
                    ArfCamera.lookAtTile(lb.tileX(), lb.tileY());
                    hide();
                }).size(32f).tooltip("Перейти к процессору");
            }).growX().padBottom(4f).row();
        }

        if (matches == 0) {
            body.add("[lightgray]Подходящих процессоров не найдено.").pad(12f).row();
        }
    }

    private void buildUnitControl() {
        body.table(top -> {
            top.check("Рисовать линии от процессоров к юнитам на карте (Alt+V)", ArfSettings.showLogicUnitLines, v -> {
                ArfSettings.showLogicUnitLines = v;
                ArfSettings.saveToggles();
            }).left().growX();
            top.button(ArfUtils.fitIcon(Icon.refresh), Styles.cleari, 16f, this::rebuild).size(32f).tooltip("Обновить");
        }).growX().padBottom(8f).row();

        ObjectMap<LogicBlock.LogicBuild, ObjectMap<UnitType, Integer>> map = new ObjectMap<>();

        Groups.unit.each(u -> {
            if (u == null || u.dead() || u.team != Vars.player.team()) return;
            if (u.controller() instanceof LogicAI lai && lai.controller instanceof LogicBlock.LogicBuild lb) {
                var inner = map.get(lb, ObjectMap::new);
                inner.put(u.type, inner.get(u.type, 0) + 1);
            }
        });

        if (map.isEmpty()) {
            body.add("[lightgray]Сейчас ни один процессор не управляет юнитами.").pad(14f).row();
            return;
        }

        for (var entry : map.entries()) {
            LogicBlock.LogicBuild lb = entry.key;
            var counts = entry.value;
            body.table(Styles.black5, row -> {
                row.margin(6f);
                row.image(lb.block.uiIcon).size(24f).padRight(8f);
                row.add("[accent](" + lb.tileX() + ", " + lb.tileY() + ")").width(90f).left();
                row.table(icons -> {
                    for (var ue : counts.entries()) {
                        icons.image(ue.key.uiIcon).size(20f).padRight(2f);
                        icons.add("x" + ue.value).padRight(8f);
                    }
                }).left().growX();
                row.button(ArfUtils.fitIcon(Icon.eye), Styles.cleari, 16f, () -> {
                    ArfCamera.lookAtTile(lb.tileX(), lb.tileY());
                    hide();
                }).size(32f).tooltip("Перейти к процессору");
            }).growX().padBottom(4f).row();
        }
    }

    private void buildAntiAttem() {
        Seq<ArfAntiGrief.SuspiciousProc> found = ArfAntiGrief.scanProcessors();

        body.table(top -> {
            top.add(found.isEmpty() ? "[lime]Все процессоры чисты." : "[scarlet]Найдено подозрительных процессоров: " + found.size).left().growX();
            if (!found.isEmpty()) {
                top.button("Патчить все", ArfUtils.fitIcon(Icon.warning), Styles.flatt, 16f, () -> {
                    int n = 0;
                    for (ArfAntiGrief.SuspiciousProc sp : found) {
                        if (ArfAntiGrief.patchProcessor(sp.build)) n++;
                    }
                    ArfUtils.toast("[lime]Пропатчено процессоров: " + n);
                    rebuild();
                }).height(36f).width(150f);
            }
            top.button(ArfUtils.fitIcon(Icon.refresh), Styles.cleari, 16f, this::rebuild).size(34f).padLeft(4f).tooltip("Обновить");
        }).growX().padBottom(8f).row();

        for (ArfAntiGrief.SuspiciousProc sp : found) {
            body.table(Styles.black5, row -> {
                row.margin(6f);
                row.add((sp.confirmedAttem ? "[scarlet][ATTEM] " : "[orange][ПОДОЗР.] ") + sp.reason
                    + " [lightgray](" + sp.build.tileX() + ", " + sp.build.tileY() + ")").left().growX();
                row.button(ArfUtils.fitIcon(Icon.eye), Styles.cleari, 16f, () -> {
                    ArfCamera.lookAtTile(sp.build.tileX(), sp.build.tileY());
                    hide();
                }).size(32f).pad(1f).tooltip("Перейти к процессору");
                row.button(ArfUtils.fitIcon(Icon.wrench), Styles.cleari, 16f, () -> {
                    if (ArfAntiGrief.patchProcessor(sp.build)) {
                        ArfUtils.toast("[lime]Процессор пропатчен");
                        rebuild();
                    }
                }).size(32f).pad(1f).tooltip("Заменить код процессора");
            }).growX().padBottom(4f).row();
        }
    }

    private static String firstMatchingLine(String code, String query) {
        if (code.isEmpty()) return "<пусто>";
        String[] lines = code.split("\n");
        if (query != null && !query.isEmpty()) {
            String low = query.toLowerCase();
            for (String line : lines) {
                if (line.toLowerCase().contains(low)) return line.trim();
            }
        }
        return lines[0].trim();
    }
}
