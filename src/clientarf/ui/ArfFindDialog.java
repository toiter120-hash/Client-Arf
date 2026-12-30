package clientarf.ui;

import arc.Core;
import arc.input.KeyCode;
import arc.scene.ui.CheckBox;
import arc.scene.ui.TextField;
import arc.scene.ui.layout.Table;
import arc.struct.Seq;
import clientarf.core.ArfCamera;
import clientarf.core.ArfUtils;
import clientarf.features.ArfAutoPilot;
import mindustry.Vars;
import mindustry.gen.Icon;
import mindustry.ui.Styles;
import mindustry.ui.dialogs.BaseDialog;
import mindustry.world.Block;
import mindustry.world.Tile;
import mindustry.world.blocks.environment.OreBlock;

/**
 * Быстрый нечёткий поиск блоков и руд на карте.
 */
public class ArfFindDialog extends BaseDialog {
    private final TextField input = new TextField();
    private final CheckBox allyOnly = new CheckBox(Core.bundle.get("arf.find.allyonly", "Только союзные"));
    private final Table resultsTable = new Table();
    private Seq<Block> matches = new Seq<>();

    public ArfFindDialog() {
        super(Core.bundle.get("arf.find.title", "Поиск блока / руды"));
        addCloseButton();

        input.setMessageText(Core.bundle.get("arf.find.hint", "Введите название блока или руды..."));
        input.changed(this::refreshMatches);

        cont.add(allyOnly).left().padBottom(6f).row();
        cont.add(input).width(440f).padBottom(8f).row();
        cont.pane(resultsTable).width(460f).maxHeight(400f);

        keyDown(KeyCode.enter, () -> {
            if (!matches.isEmpty()) {
                locateBlock(matches.first(), false);
            }
        });

        shown(() -> {
            input.setText("");
            refreshMatches();
            Core.app.post(() -> Core.scene.setKeyboardFocus(input));
        });
    }

    private void refreshMatches() {
        resultsTable.clear();
        matches = ArfUtils.sortedBlockMatches(input.getText(), 14);
        for (int i = 0; i < matches.size; i++) {
            Block block = matches.get(i);
            resultsTable.table(Styles.black5, row -> {
                row.margin(4f);
                row.image(block.uiIcon).size(28f).padRight(8f);
                row.add(block.localizedName).left().growX();
                row.button(ArfUtils.fitIcon(Icon.eye), Styles.cleari, 16f, () -> locateBlock(block, false)).size(32f).pad(1f).tooltip("Навести камеру");
                row.button(ArfUtils.fitIcon(Icon.right), Styles.cleari, 16f, () -> locateBlock(block, true)).size(32f).pad(1f).tooltip("Полёт автопилота");
            }).growX().padBottom(3f).row();
        }
    }

    private void locateBlock(Block block, boolean navigate) {
        if (!Vars.state.isGame() || block == null) return;
        boolean disallowCoveredOre = block instanceof OreBlock ob && !ob.wallOre;
        Seq<Tile> found = new Seq<>();

        for (Tile t : Vars.world.tiles) {
            if (!t.isCenter()) continue;
            if (disallowCoveredOre && t.solid() && !t.breakable()) continue;
            if (t.block() != block && t.floor() != block && t.overlay() != block) continue;
            if (allyOnly.isChecked() && t.team() != Vars.player.team()) continue;
            found.add(t);
        }

        if (found.isEmpty()) {
            ArfUtils.chat("[scarlet]Блок [accent]" + block.localizedName + "[scarlet] не найден.");
            return;
        }

        found.sort(t -> t.dst2(Vars.player));
        Tile closest = found.first();
        ArfCamera.lastTileCoords.set(closest.x, closest.y);
        if (navigate) {
            ArfAutoPilot.goToTile(closest.x, closest.y);
        } else {
            ArfCamera.lookAtTile(closest.x, closest.y);
        }
        ArfUtils.chat("[lime]Найдено " + found.size + " шт. [accent]" + block.localizedName
            + "[] — ближайший на (" + closest.x + ", " + closest.y + ")");
        hide();
    }
}
