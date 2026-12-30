package clientarf.ui;

import arc.Core;
import arc.scene.ui.CheckBox;
import arc.scene.ui.layout.Table;
import arc.struct.Seq;
import clientarf.core.ArfSettings;
import clientarf.core.ArfUtils;
import clientarf.features.ArfAutoPilot;
import mindustry.Vars;
import mindustry.gen.Call;
import mindustry.gen.Unit;
import mindustry.type.UnitType;
import mindustry.ui.Styles;
import mindustry.ui.dialogs.BaseDialog;

/**
 * Quick Unit Picker dialog with live free/total counts, cursor-proximity mode, and Auto-Mega toggle.
 * Inspired by Foo's Client UnitPicker & AbyssOfStarlight AutoMega.
 */
public class ArfUnitPickerDialog extends BaseDialog {
    private final CheckBox nearCursor = new CheckBox(Core.bundle.get("arf.unitpicker.cursor", "Closest to cursor"));
    private final Table grid = new Table();

    public ArfUnitPickerDialog() {
        super(Core.bundle.get("arf.unitpicker.title", "Unit Picker"));
        addCloseButton();

        cont.table(top -> {
            top.add(nearCursor).left().padRight(16f);
            top.check(Core.bundle.get("arf.automega", "Auto-Mega (30s)"), ArfSettings.autoMega, v -> {
                ArfSettings.autoMega = v;
                ArfSettings.saveToggles();
            }).left();
        }).padBottom(10f).row();

        cont.pane(grid).width(520f).maxHeight(460f);
        shown(this::rebuild);
    }

    private void rebuild() {
        grid.clear();
        if (!Vars.state.isGame() || Vars.player == null) {
            grid.add("[lightgray]Not in a game.").pad(12f);
            return;
        }

        int col = 0;
        int shownCount = 0;
        for (UnitType type : Vars.content.units()) {
            if (!type.playerControllable) continue;
            Seq<Unit> list = Vars.player.team().data().unitCache(type);
            if (list == null || list.isEmpty()) continue;

            int free = 0;
            for (Unit u : list) {
                if (u != null && !u.dead() && !u.isPlayer()) free++;
            }
            final int freeCount = free;
            final int totalCount = list.size;
            shownCount++;

            grid.button(b -> {
                b.image(type.uiIcon).size(32f).padBottom(3f).row();
                b.add(type.localizedName).ellipsis(true).width(105f).row();
                b.add((freeCount > 0 ? "[lime]" : "[scarlet]") + freeCount + "[lightgray]/" + totalCount);
            }, Styles.flatt, () -> {
                float rx = nearCursor.isChecked() ? Core.input.mouseWorldX() : Vars.player.x;
                float ry = nearCursor.isChecked() ? Core.input.mouseWorldY() : Vars.player.y;
                Unit chosen = ArfAutoPilot.findFreeUnit(type, rx, ry);
                if (chosen == null) {
                    ArfUtils.toast("[scarlet]No free " + type.localizedName);
                } else if (ArfUtils.consumeAction()) {
                    Call.unitControl(Vars.player, chosen);
                    ArfUtils.toast("[lime]Controlled " + type.localizedName);
                    hide();
                }
            }).size(120f, 82f).pad(3f);

            if (++col % 4 == 0) grid.row();
        }

        if (shownCount == 0) {
            grid.add("[lightgray]No controllable team units exist yet.").pad(16f);
        }
    }
}
