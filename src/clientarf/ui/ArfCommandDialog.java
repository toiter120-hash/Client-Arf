package clientarf.ui;

import arc.Core;
import arc.input.KeyCode;
import arc.scene.ui.TextField;
import arc.scene.ui.layout.Table;
import clientarf.core.ArfSettings;
import clientarf.features.ArfCommands;
import mindustry.gen.Icon;
import mindustry.ui.Styles;
import mindustry.ui.dialogs.BaseDialog;

/**
 * Быстрая командная строка Client-Arf (Ctrl+K) с живой фильтрацией и автозаполнением команд.
 */
public class ArfCommandDialog extends BaseDialog {
    private final TextField input = new TextField();
    private final Table list = new Table();

    public ArfCommandDialog() {
        super(Core.bundle.get("arf.cmd.title", "Командная строка Client-Arf"));
        addCloseButton();

        input.setMessageText("Введите команду (например: !go 100 100, !unit poly, !fixpower, !help)...");
        input.changed(this::rebuildList);

        cont.table(row -> {
            row.add(input).growX().padRight(6f);
            row.button(clientarf.core.ArfUtils.fitIcon(Icon.ok), Styles.cleari, 18f, this::runInput).size(40f).tooltip("Выполнить");
        }).width(540f).padBottom(8f).row();

        cont.pane(list).width(540f).maxHeight(400f);

        keyDown(KeyCode.enter, this::runInput);

        shown(() -> {
            input.setText(ArfSettings.commandPrefix());
            input.setCursorPosition(input.getText().length());
            rebuildList();
            Core.app.post(() -> Core.scene.setKeyboardFocus(input));
        });
    }

    private void runInput() {
        String cmd = input.getText();
        hide();
        ArfCommands.execute(cmd);
    }

    private void rebuildList() {
        list.clear();
        String prefix = ArfSettings.commandPrefix();
        String filter = input.getText().trim();
        if (filter.startsWith(prefix)) filter = filter.substring(prefix.length()).trim();
        String firstWord = filter.contains(" ") ? filter.substring(0, filter.indexOf(' ')).toLowerCase() : filter.toLowerCase();

        for (ArfCommands.CommandDef def : ArfCommands.all().values()) {
            if (!firstWord.isEmpty() && !def.name.contains(firstWord) && !def.description.toLowerCase().contains(firstWord)) {
                continue;
            }
            list.button(b -> {
                b.left();
                b.add("[accent]" + prefix + def.name + " [white]" + def.params).left().width(210f);
                b.add("[lightgray]" + def.description).left().growX().ellipsis(true);
            }, Styles.flatt, () -> {
                String filled = prefix + def.name + (def.params.isEmpty() ? "" : " ");
                input.setText(filled);
                input.setCursorPosition(filled.length());
                Core.scene.setKeyboardFocus(input);
            }).growX().height(34f).padBottom(2f).row();
        }
    }
}
