package clientarf.ui;

import arc.scene.Group;
import arc.scene.event.Touchable;
import arc.scene.ui.TextField;
import arc.scene.ui.layout.Table;
import arc.struct.Seq;
import arc.util.Strings;
import clientarf.core.ArfUtils;
import clientarf.features.ArfAutoPilot;
import clientarf.features.ArfChatCoords;
import mindustry.Vars;
import mindustry.gen.Icon;
import mindustry.ui.Styles;
import mindustry.ui.dialogs.BaseDialog;

/**
 * Вертикальный список координат из чата (появляется справа от открытого чата)
 * и отдельное окно со всей историей координат из чата + ручным переходом по X/Y.
 */
public class ArfChatCoordsHud {
    private Table listRows;
    private int lastCount = -1;
    private long lastTimeMs = -1L;

    private final BaseDialog listDialog;
    private final Table dialogBody = new Table();
    private final TextField fieldX = new TextField();
    private final TextField fieldY = new TextField();

    public ArfChatCoordsHud() {
        listDialog = new BaseDialog("Координаты из чата");
        listDialog.addCloseButton();

        fieldX.setMessageText("X");
        fieldY.setMessageText("Y");

        listDialog.cont.table(manual -> {
            manual.add("[lightgray]Перейти вручную:").padRight(6f);
            manual.add(fieldX).width(78f).padRight(4f);
            manual.add(fieldY).width(78f).padRight(6f);
            manual.button("Камера", ArfUtils.fitIcon(Icon.eye), 16f, () -> jumpManual(false)).height(36f).width(120f).padRight(4f);
            manual.button("Полёт", ArfUtils.fitIcon(Icon.right), 16f, () -> jumpManual(true)).height(36f).width(110f).padRight(4f);
            manual.button(ArfUtils.fitIcon(Icon.refresh), Styles.cleari, 16f, () -> {
                ArfChatCoords.rescanAllChat();
                rebuildDialog();
            }).size(36f).tooltip("Пересканировать чат");
        }).padBottom(8f).row();

        listDialog.cont.pane(dialogBody).width(560f).maxHeight(460f);
        listDialog.shown(() -> {
            ArfChatCoords.rescanAllChat();
            rebuildDialog();
        });
    }

    private void jumpManual(boolean autopilot) {
        if (!Strings.canParseInt(fieldX.getText().trim()) || !Strings.canParseInt(fieldY.getText().trim())) {
            ArfUtils.toast("[scarlet]Введите числа X и Y");
            return;
        }
        int x = Strings.parseInt(fieldX.getText().trim());
        int y = Strings.parseInt(fieldY.getText().trim());
        if (autopilot) ArfAutoPilot.goToTile(x, y);
        else ArfChatCoords.jumpTo(x, y, "вручную");
        listDialog.hide();
    }

    public void showDialog() {
        listDialog.show();
    }

    public void build(Group parent) {
        parent.fill(root -> {
            root.name = "client-arf-chat-coords";
            root.right().bottom();
            root.touchable = Touchable.childrenOnly;
            root.visible(() -> Vars.state.isGame()
                && Vars.ui.chatfrag != null
                && Vars.ui.chatfrag.shown());

            root.table(Styles.black6, panel -> {
                panel.margin(6f);
                panel.table(hdr -> {
                    hdr.add("[#7dd3fc]Координаты из чата").left().growX().padRight(6f);
                    hdr.button(ArfUtils.fitIcon(Icon.refresh), Styles.cleari, 14f, () -> {
                        ArfChatCoords.rescanAllChat();
                        rebuildListRows();
                    }).size(24f).padLeft(2f).tooltip("Обновить из чата");
                    hdr.button(ArfUtils.fitIcon(Icon.list), Styles.cleari, 14f, () -> {
                        Vars.ui.chatfrag.hide();
                        showDialog();
                    }).size(24f).padLeft(2f).tooltip("Открыть полный список");
                }).growX().padBottom(4f).row();

                listRows = new Table();
                panel.pane(listRows).width(310f).maxHeight(220f);
            }).right().padRight(14f).padBottom(60f);

            // Обновляем список даже пока чат закрыт, чтобы при открытии он уже был актуален
            root.update(() -> {
                if (!Vars.state.isGame()) return;
                Seq<ArfChatCoords.CoordEntry> all = ArfChatCoords.all();
                long latestTime = all.isEmpty() ? 0L : all.peek().timeMs;
                if (all.size != lastCount || latestTime != lastTimeMs) {
                    lastCount = all.size;
                    lastTimeMs = latestTime;
                    rebuildListRows();
                }
            });
        });
    }

    private void rebuildListRows() {
        if (listRows == null) return;
        listRows.clear();

        Seq<ArfChatCoords.CoordEntry> all = ArfChatCoords.all();
        if (all.isEmpty()) {
            listRows.add("[lightgray]Координат в чате пока нет.\nПишите (x, y), x,y или x y").pad(6f).row();
            return;
        }

        int start = Math.max(0, all.size - 12);
        for (int i = all.size - 1; i >= start; i--) {
            ArfChatCoords.CoordEntry e = all.get(i);
            listRows.table(Styles.black5, row -> {
                row.margin(4f);
                row.button(b -> {
                    b.left();
                    b.add("[#7dd3fc](" + e.tileX + ", " + e.tileY + ")").width(82f).left();
                    b.add("[white]" + e.preview).left().growX().ellipsis(true);
                }, Styles.flatt, () -> {
                    if (Vars.ui.chatfrag != null && Vars.ui.chatfrag.shown()) {
                        Vars.ui.chatfrag.hide();
                    }
                    ArfChatCoords.jumpTo(e.tileX, e.tileY, e.preview);
                }).growX().height(28f).padRight(2f);

                row.button(ArfUtils.fitIcon(Icon.right), Styles.cleari, 14f, () -> {
                    if (Vars.ui.chatfrag != null && Vars.ui.chatfrag.shown()) {
                        Vars.ui.chatfrag.hide();
                    }
                    ArfAutoPilot.goToTile(e.tileX, e.tileY);
                }).size(26f).tooltip("Автопилот к точке");
            }).growX().padBottom(2f).row();
        }
    }

    private void rebuildDialog() {
        dialogBody.clear();
        Seq<ArfChatCoords.CoordEntry> all = ArfChatCoords.all();
        if (all.isEmpty()) {
            dialogBody.add("[lightgray]В чате пока не встречалось координат.\nПоддерживаются: (120, 45), 120,45, 120 45, x:120 y:45").pad(16f).row();
            return;
        }

        for (int i = all.size - 1; i >= 0; i--) {
            ArfChatCoords.CoordEntry e = all.get(i);
            dialogBody.table(Styles.black5, row -> {
                row.margin(5f);
                row.add("[#7dd3fc](" + e.tileX + ", " + e.tileY + ")").width(92f).left();
                row.add("[white]" + e.preview + " [lightgray](" + ArfUtils.formatTimeAgo(e.timeMs) + ")")
                    .left().growX().ellipsis(true);
                row.button(ArfUtils.fitIcon(Icon.eye), Styles.cleari, 16f, () -> {
                    ArfChatCoords.jumpTo(e.tileX, e.tileY, e.preview);
                    listDialog.hide();
                }).size(32f).pad(1f).tooltip("Переместить камеру");
                row.button(ArfUtils.fitIcon(Icon.right), Styles.cleari, 16f, () -> {
                    ArfAutoPilot.goToTile(e.tileX, e.tileY);
                    listDialog.hide();
                }).size(32f).pad(1f).tooltip("Отправить автопилот");
            }).growX().padBottom(3f).row();
        }
    }
}
