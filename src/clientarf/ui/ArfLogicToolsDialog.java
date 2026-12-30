package clientarf.ui;

import arc.Core;
import arc.scene.ui.CheckBox;
import arc.scene.ui.TextField;
import arc.scene.ui.layout.Table;
import arc.struct.ObjectMap;
import arc.struct.Seq;
import clientarf.core.ArfCamera;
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
 * Unified Logic Processor tools dialog:
 * - Tab 0: Code Search across allied processors (substring or regex)
 * - Tab 1: Logic Unit Control monitor (which processors control which units)
 * - Tab 2: Anti-Attem / Malicious Logic scanner & one-click patcher
 */
public class ArfLogicToolsDialog extends BaseDialog {
    private int tab = 0;
    private final TextField queryField = new TextField();
    private final CheckBox regexBox = new CheckBox("Regex");
    private final Table body = new Table();

    public ArfLogicToolsDialog() {
        super(Core.bundle.get("arf.logic.title", "Logic Processor Tools"));
        addCloseButton();

        queryField.setMessageText("Search processor code...");
        queryField.changed(() -> { if (tab == 0) rebuild(); });

        cont.table(tabs -> {
            tabs.button(Core.bundle.get("arf.logic.search", "Code Search"), Styles.togglet, () -> { tab = 0; rebuild(); })
                .checked(b -> tab == 0).width(165f).height(40f);
            tabs.button(Core.bundle.get("arf.logic.units", "Unit Control"), Styles.togglet, () -> { tab = 1; rebuild(); })
                .checked(b -> tab == 1).width(165f).height(40f);
            tabs.button(Core.bundle.get("arf.logic.attem", "Anti-Attem"), Styles.togglet, () -> { tab = 2; rebuild(); })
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
            body.add("[lightgray]Not in a game.").pad(12f);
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
            top.button(Icon.zoom, Styles.cleari, this::rebuild).size(36f);
        }).growX().padBottom(8f).row();

        String q = queryField.getText();
        Pattern pattern = null;
        if (regexBox.isChecked() && !q.isEmpty()) {
            try {
                pattern = Pattern.compile(q, Pattern.CASE_INSENSITIVE);
            } catch (Exception ex) {
                body.add("[scarlet]Invalid regex: " + ex.getMessage()).pad(8f).row();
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
                row.button(Icon.eye, Styles.cleari, () -> {
                    ArfCamera.lookAtTile(lb.tileX(), lb.tileY());
                    hide();
                }).size(34f);
            }).growX().padBottom(4f).row();
        }

        if (matches == 0) {
            body.add("[lightgray]No matching processors found.").pad(12f).row();
        }
    }

    private void buildUnitControl() {
        ObjectMap<LogicBlock.LogicBuild, ObjectMap<UnitType, Integer>> map = new ObjectMap<>();

        Groups.unit.each(u -> {
            if (u == null || u.dead() || u.team != Vars.player.team()) return;
            if (u.controller() instanceof LogicAI lai && lai.controller instanceof LogicBlock.LogicBuild lb) {
                var inner = map.get(lb, ObjectMap::new);
                inner.put(u.type, inner.get(u.type, 0) + 1);
            }
        });

        if (map.isEmpty()) {
            body.add("[lightgray]No units are currently controlled by logic processors.").pad(14f).row();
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
                row.button(Icon.eye, Styles.cleari, () -> {
                    ArfCamera.lookAtTile(lb.tileX(), lb.tileY());
                    hide();
                }).size(34f);
            }).growX().padBottom(4f).row();
        }
    }

    private void buildAntiAttem() {
        Seq<ArfAntiGrief.SuspiciousProc> found = ArfAntiGrief.scanProcessors();

        body.table(top -> {
            top.add(found.isEmpty() ? "[lime]All processors look clean." : "[scarlet]Detected " + found.size + " suspicious processor(s)").left().growX();
            if (!found.isEmpty()) {
                top.button("Patch All", Icon.warning, Styles.flatt, () -> {
                    int n = 0;
                    for (ArfAntiGrief.SuspiciousProc sp : found) {
                        if (ArfAntiGrief.patchProcessor(sp.build)) n++;
                    }
                    ArfUtils.toast("[lime]Patched " + n + " processor(s)");
                    rebuild();
                }).height(36f).width(130f);
            }
            top.button(Icon.refresh, Styles.cleari, this::rebuild).size(36f).padLeft(4f);
        }).growX().padBottom(8f).row();

        for (ArfAntiGrief.SuspiciousProc sp : found) {
            body.table(Styles.black5, row -> {
                row.margin(6f);
                row.add((sp.confirmedAttem ? "[scarlet][ATTEM] " : "[orange][SUS] ") + sp.reason
                    + " [lightgray](" + sp.build.tileX() + ", " + sp.build.tileY() + ")").left().growX();
                row.button(Icon.eye, Styles.cleari, () -> {
                    ArfCamera.lookAtTile(sp.build.tileX(), sp.build.tileY());
                    hide();
                }).size(34f).tooltip("Jump to processor");
                row.button(Icon.wrench, Styles.cleari, () -> {
                    if (ArfAntiGrief.patchProcessor(sp.build)) {
                        ArfUtils.toast("[lime]Processor patched");
                        rebuild();
                    }
                }).size(34f).tooltip("Patch processor");
            }).growX().padBottom(4f).row();
        }
    }

    private static String firstMatchingLine(String code, String query) {
        if (code.isEmpty()) return "<empty>";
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
