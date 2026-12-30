package clientarf.ui;

import arc.Core;
import arc.graphics.Color;
import arc.graphics.g2d.Draw;
import arc.graphics.g2d.Fill;
import arc.graphics.g2d.Font;
import arc.graphics.g2d.GlyphLayout;
import arc.graphics.g2d.Lines;
import arc.input.KeyCode;
import arc.math.geom.Point2;
import arc.math.geom.Vec2;
import arc.scene.Element;
import arc.scene.Group;
import arc.scene.event.Touchable;
import arc.scene.ui.TextField;
import arc.scene.ui.layout.Scl;
import arc.scene.ui.layout.Table;
import arc.struct.Seq;
import arc.util.Align;
import arc.util.Reflect;
import arc.util.Strings;
import arc.util.Tmp;
import clientarf.core.ArfUtils;
import clientarf.features.ArfAutoPilot;
import clientarf.features.ArfChatCoords;
import mindustry.Vars;
import mindustry.gen.Icon;
import mindustry.ui.Fonts;
import mindustry.ui.Styles;
import mindustry.ui.dialogs.BaseDialog;
import mindustry.ui.fragments.ChatFragment;

/**
 * 1) Прямой клик по любым строкам с координатами прямо в игровом чате (подсветка + бейдж [→ X, Y], ЛКМ — камера, Shift+ЛКМ — автопилот).
 * 2) Вертикальный список координат из чата справа от открытого чата + отдельное окно со всей историей и ручным X/Y.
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
        // 1. Интерактивный слой поверх игрового чата — позволяет кликать прямо по строкам с координатами
        ChatClickOverlay clickOverlay = new ChatClickOverlay();
        clickOverlay.name = "client-arf-chat-click-overlay";
        clickOverlay.setFillParent(true);
        clickOverlay.touchable = Touchable.disabled;
        parent.addChild(clickOverlay);

        // 2. Список всех координат справа при открытом чате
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

    /**
     * Прозрачный HUD-слой, повторяющий геометрию строк ванильного ChatFragment:
     * подсвечивает наведённую строку чата с координатами и переводит камеру по прямому клику ЛКМ.
     */
    private static class ChatClickOverlay extends Element {
        private final GlyphLayout measure = new GlyphLayout();
        private final GlyphLayout badgeLayout = new GlyphLayout();
        private final Color hlBg = Color.valueOf("38bdf8").a(0.24f);
        private final Color hlEdge = Color.valueOf("7dd3fc").a(0.95f);
        private final Color badgeBg = new Color(0.04f, 0.08f, 0.14f, 0.90f);

        private boolean hasHover = false;
        private float hoverX, hoverY, hoverW, hoverH;
        private int hoverTileX, hoverTileY;
        private String hoverPreview = "";

        @Override
        public void act(float delta) {
            super.act(delta);
            hasHover = false;

            if (!Vars.state.isGame() || Vars.ui == null || Vars.ui.chatfrag == null || Core.scene == null) return;
            if (Core.scene.hasDialog()) return;

            ChatFragment cf = Vars.ui.chatfrag;
            if (!cf.visible) return;

            hitTestChat(cf);

            if (hasHover) {
                toFront();
                if (Core.input.keyTap(KeyCode.mouseLeft)) {
                    boolean shift = Core.input.shift();
                    int tx = hoverTileX;
                    int ty = hoverTileY;
                    String prev = hoverPreview;
                    if (cf.shown()) cf.hide();
                    if (shift) {
                        ArfAutoPilot.goToTile(tx, ty);
                    } else {
                        ArfChatCoords.jumpTo(tx, ty, prev);
                    }
                }
            }
        }

        @SuppressWarnings("unchecked")
        private void hitTestChat(ChatFragment cf) {
            try {
                Seq<String> messages = Reflect.get(cf, "messages");
                if (messages == null || messages.isEmpty()) return;

                Font font = Reflect.get(cf, "font");
                if (font == null) return;

                float offsetx = Reflect.get(cf, "offsetx");
                float offsety = Reflect.get(cf, "offsety");
                float chatspace = Reflect.get(cf, "chatspace");
                float textspacing = Reflect.get(cf, "textspacing");
                int scrollPos = Reflect.get(cf, "scrollPos");
                float fadetime = Reflect.get(cf, "fadetime");
                boolean shown = cf.shown();

                // Core.input.mouseX/mouseY в Arc УЖЕ идут снизу вверх (0..width, 0..height),
                // совпадая с системой координат ChatFragment.draw() — без переворота Y!
                float scaleX = Core.scene.getWidth() / Math.max(1f, (float) Core.graphics.getWidth());
                float scaleY = Core.scene.getHeight() / Math.max(1f, (float) Core.graphics.getHeight());
                float mx = Core.input.mouseX() * scaleX;
                float my = Core.input.mouseY() * scaleY;

                float maxWidth = Math.min(Core.graphics.getWidth() / 1.5f, Scl.scl(700f));
                float barMaxW = maxWidth + Scl.scl(4f);
                if (mx < offsetx - Scl.scl(4f) || mx > offsetx + barMaxW + Scl.scl(10f)) return;

                float theight = offsety + chatspace + cf.getMarginBottom() + Core.scene.marginBottom;

                for (int i = scrollPos; i < messages.size && i < scrollPos + 10 && (i < fadetime || shown); i++) {
                    String msg = messages.get(i);
                    if (msg == null) continue;

                    measure.setText(font, msg, Color.white, maxWidth, Align.bottomLeft, true);
                    theight += measure.height + textspacing;
                    if (i - scrollPos == 0) {
                        theight -= textspacing + 1f;
                    }

                    float rx = offsetx;
                    float ry = theight - measure.height - 2f;
                    float rw = Math.min(barMaxW, Math.max(measure.width + Scl.scl(28f), Scl.scl(180f)));
                    float rh = measure.height + textspacing;

                    if (mx >= rx && mx <= rx + rw && my >= ry && my <= ry + rh) {
                        Point2 pt = ArfChatCoords.extractFirstCoord(msg);
                        if (pt != null) {
                            hasHover = true;
                            hoverX = rx;
                            hoverY = ry;
                            hoverW = rw;
                            hoverH = rh;
                            hoverTileX = pt.x;
                            hoverTileY = pt.y;
                            String clean = Strings.stripColors(msg).trim();
                            hoverPreview = clean.length() > 40 ? clean.substring(0, 40) + "..." : clean;
                        }
                        return;
                    }
                }
            } catch (Throwable ignored) {}
        }

        @Override
        public void draw() {
            if (!hasHover) return;

            // Мягкая голубая подсветка наведённой строки чата с координатами
            Draw.color(hlBg);
            Fill.crect(hoverX, hoverY, hoverW, hoverH);

            Draw.color(hlEdge);
            Fill.crect(hoverX, hoverY, Scl.scl(3f), hoverH);
            Lines.stroke(Scl.scl(1.2f));
            Lines.line(hoverX, hoverY, hoverX + hoverW, hoverY);

            // Бейдж [→ X, Y] справа от строки
            String badge = "[#7dd3fc]→ (" + hoverTileX + ", " + hoverTileY + ")";
            Font font = Fonts.def;
            badgeLayout.setText(font, badge);
            float padX = Scl.scl(6f);
            float bw = badgeLayout.width + padX * 2f;
            float bh = Math.max(hoverH, badgeLayout.height + Scl.scl(6f));
            float bx = Math.min(hoverX + hoverW + Scl.scl(4f), Core.scene.getWidth() - bw - Scl.scl(6f));
            float by = hoverY;

            Draw.color(badgeBg);
            Fill.crect(bx, by, bw, bh);
            Draw.color(hlEdge);
            Lines.stroke(Scl.scl(1f));
            Lines.rect(bx, by, bw, bh);

            Draw.color();
            font.draw(badge, bx + padX, by + bh / 2f + badgeLayout.height / 2f);
            Draw.reset();
        }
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
