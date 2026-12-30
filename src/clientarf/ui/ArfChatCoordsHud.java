package clientarf.ui;

import arc.scene.Group;
import arc.scene.event.Touchable;
import arc.scene.ui.layout.Table;
import arc.struct.Seq;
import clientarf.core.ArfUtils;
import clientarf.features.ArfAutoPilot;
import clientarf.features.ArfChatCoords;
import mindustry.Vars;
import mindustry.gen.Icon;
import mindustry.ui.Styles;
import mindustry.ui.dialogs.BaseDialog;

/**
 * Кликабельная полоса быстрых координат из чата (появляется при открытом чате)
 * и диалог со всей историей координат из чата (перелёт камеры / автопилот).
 */
public class ArfChatCoordsHud {
    private Table pillsRow;
    private int lastCount = -1;
    private long lastTimeMs = -1L;

    private final BaseDialog listDialog;
    private final Table dialogBody = new Table();

    public ArfChatCoordsHud() {
        listDialog = new BaseDialog("Координаты из чата");
        listDialog.addCloseButton();
        listDialog.cont.pane(dialogBody).width(540f).maxHeight(480f);
        listDialog.shown(this::rebuildDialog);
    }

    public void showDialog() {
        listDialog.show();
    }

    public void build(Group parent) {
        parent.fill(root -> {
            root.name = "client-arf-chat-coords";
            root.left().bottom();
            root.touchable = Touchable.childrenOnly;
            root.visible(() -> Vars.state.isGame()
                && Vars.ui.chatfrag != null
                && Vars.ui.chatfrag.shown()
                && !ArfChatCoords.all().isEmpty());

            root.table(Styles.black6, bar -> {
                bar.margin(4f);
                bar.add("[#7dd3fc]Координаты чата:").padRight(6f);
                pillsRow = new Table();
                bar.add(pillsRow).left();
                bar.button(Icon.list, Styles.cleari, () -> {
                    Vars.ui.chatfrag.hide();
                    showDialog();
                }).size(26f).padLeft(4f).tooltip("Все координаты из чата");
            }).left().padLeft(12f).padBottom(52f);

            root.update(() -> {
                if (!Vars.state.isGame()) return;
                Seq<ArfChatCoords.CoordEntry> all = ArfChatCoords.all();
                long latestTime = all.isEmpty() ? 0L : all.peek().timeMs;
                if (all.size != lastCount || latestTime != lastTimeMs) {
                    lastCount = all.size;
                    lastTimeMs = latestTime;
                    rebuildPills();
                }
            });
        });
    }

    private void rebuildPills() {
        if (pillsRow == null) return;
        pillsRow.clear();
        Seq<ArfChatCoords.CoordEntry> all = ArfChatCoords.all();
        int start = Math.max(0, all.size - 5);
        for (int i = all.size - 1; i >= start; i--) {
            ArfChatCoords.CoordEntry e = all.get(i);
            pillsRow.button("(" + e.tileX + ", " + e.tileY + ")", Styles.flatt, () -> {
                if (Vars.ui.chatfrag != null && Vars.ui.chatfrag.shown()) {
                    Vars.ui.chatfrag.hide();
                }
                ArfChatCoords.jumpTo(e.tileX, e.tileY, e.preview);
            }).height(28f).padRight(4f).tooltip(e.preview);
        }
    }

    private void rebuildDialog() {
        dialogBody.clear();
        Seq<ArfChatCoords.CoordEntry> all = ArfChatCoords.all();
        if (all.isEmpty()) {
            dialogBody.add("[lightgray]В чате пока не встречалось координат.").pad(16f).row();
            return;
        }

        for (int i = all.size - 1; i >= 0; i--) {
            ArfChatCoords.CoordEntry e = all.get(i);
            dialogBody.table(Styles.black5, row -> {
                row.margin(6f);
                row.add("[#7dd3fc](" + e.tileX + ", " + e.tileY + ")").width(96f).left();
                row.add("[white]" + e.preview + " [lightgray](" + ArfUtils.formatTimeAgo(e.timeMs) + ")")
                    .left().growX().ellipsis(true);
                row.button(Icon.eye, Styles.cleari, () -> {
                    ArfChatCoords.jumpTo(e.tileX, e.tileY, e.preview);
                    listDialog.hide();
                }).size(32f).tooltip("Переместить камеру");
                row.button(Icon.right, Styles.cleari, () -> {
                    ArfAutoPilot.goToTile(e.tileX, e.tileY);
                    listDialog.hide();
                }).size(32f).tooltip("Отправить автопилот");
            }).growX().padBottom(3f).row();
        }
    }
}
