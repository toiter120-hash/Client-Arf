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
        // 1. Интерактивный слой ПОВЕРХ игрового чата (в Core.scene.root, поверх ChatFragment) —
        //    позволяет кликать прямо по строкам с координатами в чате без открытия отдельных окон!
        ChatClickOverlay clickOverlay = new ChatClickOverlay();
        clickOverlay.name = "client-arf-chat-click-overlay";
        clickOverlay.setFillParent(true);
        clickOverlay.touchable = Touchable.enabled;
        if (Core.scene != null) {
            Core.scene.add(clickOverlay);
        } else {
            parent.addChild(clickOverlay);
        }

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
     * Интерактивный слой ПОВЕРХ ванильного ChatFragment:
     * - вычисляет точные экранные координаты (GlyphRun) КАЖДОЙ пары цифр-координат в видимых строках чата;
     * - подчёркивает все найденные координаты голубой линией прямо в тексте чата (видно сразу, что они активны);
     * - при наведении на сами цифры подсвечивает их рамкой, меняет курсор на руку и показывает бейдж «→ (X, Y)»;
     * - по ЛКМ мгновенно переносит камеру на координаты (по Shift+ЛКМ — автопилот) и поглощает клик.
     */
    private static class ChatClickOverlay extends Element {
        private static class CoordHit {
            float x, y, w, h;
            int tileX, tileY;
            float alpha;
            String preview;
        }

        private final GlyphLayout measure = new GlyphLayout();
        private final GlyphLayout badgeLayout = new GlyphLayout();
        private final Seq<CoordHit> visibleHits = new Seq<>();
        private final StringBuilder plainBuf = new StringBuilder(256);
        private float[] cx0 = new float[256];
        private float[] cx1 = new float[256];
        private float[] cy0 = new float[256];
        private float[] cy1 = new float[256];
        private float[] cRunY = new float[256];
        private boolean[] cHasBox = new boolean[256];

        private final Color idleUnderline = Color.valueOf("7dd3fc");
        private final Color idleGlow = Color.valueOf("38bdf8");
        private final Color hoverBg = Color.valueOf("38bdf8").a(0.32f);
        private final Color hoverEdge = Color.valueOf("7dd3fc").a(0.98f);
        private final Color badgeBg = new Color(0.04f, 0.08f, 0.14f, 0.94f);

        private CoordHit hoveredHit = null;
        private boolean cursorHand = false;
        private long lastRebuildFrame = -1L;

        ChatClickOverlay() {
            addListener(new arc.scene.event.InputListener() {
                @Override
                public boolean touchDown(arc.scene.event.InputEvent event, float x, float y, int pointer, KeyCode button) {
                    if (!Vars.mobile && button != KeyCode.mouseLeft) return false;
                    ensureHitsFresh();
                    CoordHit hit = findHitAt(x, y);
                    if (hit == null) return false;

                    event.stop();
                    boolean shift = Core.input.shift();
                    int tx = hit.tileX;
                    int ty = hit.tileY;
                    String prev = hit.preview;

                    if (Vars.ui != null && Vars.ui.chatfrag != null && Vars.ui.chatfrag.shown()) {
                        Vars.ui.chatfrag.hide();
                    }
                    clearCursor();
                    hoveredHit = null;

                    if (shift) {
                        ArfAutoPilot.goToTile(tx, ty);
                    } else {
                        ArfChatCoords.jumpTo(tx, ty, prev);
                    }
                    return true;
                }
            });
        }

        @Override
        public Element hit(float x, float y, boolean touchable) {
            if (touchable && this.touchable != Touchable.enabled) return null;
            ensureHitsFresh();
            return findHitAt(x, y) != null ? this : null;
        }

        @Override
        public void act(float delta) {
            super.act(delta);
            hoveredHit = null;

            if (Core.scene != null) {
                setBounds(0f, 0f, Core.scene.getWidth(), Core.scene.getHeight());
            }

            if (!Vars.state.isGame() || Vars.ui == null || Vars.ui.chatfrag == null || Core.scene == null || Core.scene.hasDialog()) {
                visibleHits.clear();
                clearCursor();
                return;
            }

            if (Vars.ui.chatfrag.visible && Vars.ui.chatfrag.parent == parent && getZIndex() < Vars.ui.chatfrag.getZIndex()) {
                toFront();
            }

            rebuildVisibleHits();

            arc.math.geom.Vec2 stageMouse = Core.scene.screenToStageCoordinates(
                arc.util.Tmp.v1.set(Core.input.mouseX(), Core.input.mouseY())
            );
            stageToLocalCoordinates(stageMouse);
            CoordHit hit = findHitAt(stageMouse.x, stageMouse.y);
            if (hit != null) {
                hoveredHit = hit;
                if (!cursorHand) {
                    Core.graphics.cursor(arc.Graphics.Cursor.SystemCursor.hand);
                    cursorHand = true;
                }
            } else {
                clearCursor();
            }
        }

        private void clearCursor() {
            if (cursorHand) {
                Core.graphics.restoreCursor();
                cursorHand = false;
            }
        }

        private void ensureHitsFresh() {
            long frame = Core.graphics != null ? Core.graphics.getFrameId() : -1L;
            if (frame != lastRebuildFrame) {
                rebuildVisibleHits();
            }
        }

        private CoordHit findHitAt(float mx, float my) {
            if (visibleHits.isEmpty()) return null;
            float padX = Scl.scl(8f);
            float padY = Scl.scl(4f);
            for (int i = 0; i < visibleHits.size; i++) {
                CoordHit h = visibleHits.get(i);
                if (mx >= h.x - padX && mx <= h.x + h.w + padX
                    && my >= h.y - padY && my <= h.y + h.h + padY) {
                    return h;
                }
            }
            return null;
        }

        private void ensureCharCapacity(int needed) {
            if (cx0.length >= needed) return;
            int cap = Math.max(needed, cx0.length * 2);
            cx0 = new float[cap];
            cx1 = new float[cap];
            cy0 = new float[cap];
            cy1 = new float[cap];
            cRunY = new float[cap];
            cHasBox = new boolean[cap];
        }

        private static <T> T getChatField(ChatFragment cf, String name) {
            try {
                return Reflect.get(ChatFragment.class, cf, name);
            } catch (Throwable ignored) {
                return Reflect.get(cf, name);
            }
        }

        @SuppressWarnings("unchecked")
        private void rebuildVisibleHits() {
            visibleHits.clear();
            lastRebuildFrame = Core.graphics != null ? Core.graphics.getFrameId() : -1L;

            if (!Vars.state.isGame() || Vars.ui == null || Vars.ui.chatfrag == null || Core.scene == null) return;
            if (Core.scene.hasDialog()) return;

            ChatFragment cf = Vars.ui.chatfrag;
            if (!cf.visible) return;

            try {
                Seq<String> messages = getChatField(cf, "messages");
                if (messages == null || messages.isEmpty()) return;

                Font font = getChatField(cf, "font");
                if (font == null) return;

                float offsetx = getChatField(cf, "offsetx");
                float offsety = getChatField(cf, "offsety");
                float fontoffsetx = getChatField(cf, "fontoffsetx");
                float chatspace = getChatField(cf, "chatspace");
                float textspacing = getChatField(cf, "textspacing");
                int scrollPos = getChatField(cf, "scrollPos");
                float fadetime = getChatField(cf, "fadetime");
                boolean shown = cf.shown();

                float chatOpacity = Core.settings.getInt("chatopacity", 100) / 100f;
                if (shown && chatOpacity < 0.2f) chatOpacity = 1f;
                if (chatOpacity <= 0.01f) return;

                float maxWidth = Math.min(Core.graphics.getWidth() / 1.5f, Scl.scl(700f));
                float theight = offsety + chatspace + cf.getMarginBottom() + Core.scene.marginBottom;

                Font.FontData data = font.getData();
                float scaleX = data.scaleX;
                float scaleY = data.scaleY;
                float ascent = data.ascent;
                float capH = font.getCapHeight();

                for (int i = scrollPos; i < messages.size && i < scrollPos + 10 && (i < fadetime || shown); i++) {
                    String msg = messages.get(i);
                    if (msg == null || msg.isEmpty()) continue;

                    measure.setText(font, msg, Color.white, maxWidth, Align.bottomLeft, true);
                    theight += measure.height + textspacing;
                    if (i - scrollPos == 0) {
                        theight -= textspacing + 1f;
                    }

                    float msgAlpha = chatOpacity;
                    if (!shown && fadetime - i < 1f && fadetime - i >= 0f) {
                        msgAlpha = (fadetime - i) * chatOpacity;
                    }
                    if (msgAlpha <= 0.02f) continue;

                    // Разворачиваем все GlyphRun сообщения в плоскую строку с точными экранными прямоугольниками каждого глифа
                    float baseX = fontoffsetx + offsetx;
                    float baseY = offsety + theight;
                    float cacheY = baseY + ascent;

                    plainBuf.setLength(0);
                    float prevRunY = Float.NaN;

                    for (int r = 0; r < measure.runs.size; r++) {
                        GlyphLayout.GlyphRun run = measure.runs.get(r);
                        if (run == null || run.glyphs == null || run.glyphs.isEmpty()) continue;

                        if (!Float.isNaN(prevRunY) && Math.abs(run.y - prevRunY) > 0.5f) {
                            int idx = plainBuf.length();
                            ensureCharCapacity(idx + 1);
                            plainBuf.append(' ');
                            cHasBox[idx] = false;
                            cRunY[idx] = run.y;
                        }
                        prevRunY = run.y;

                        float gx = baseX + run.x;
                        float runCacheY = cacheY + run.y;
                        int gCount = run.glyphs.size;
                        ensureCharCapacity(plainBuf.length() + gCount + 2);

                        for (int k = 0; k < gCount; k++) {
                            Font.Glyph g = run.glyphs.get(k);
                            if (k < run.xAdvances.size) {
                                gx += run.xAdvances.get(k);
                            }
                            float adv = (k + 1 < run.xAdvances.size)
                                ? run.xAdvances.get(k + 1)
                                : (g != null ? g.xadvance * scaleX : 0f);

                            int idx = plainBuf.length();
                            char ch = g != null ? (char) g.id : ' ';
                            plainBuf.append(ch);

                            float x0, x1, y0, y1;
                            if (g != null && g.width > 0 && g.height > 0) {
                                x0 = gx + g.xoffset * scaleX;
                                x1 = Math.max(gx + adv, x0 + g.width * scaleX);
                                float a = runCacheY + g.yoffset * scaleY;
                                float b = a + g.height * scaleY;
                                y0 = Math.min(a, b);
                                y1 = Math.max(a, b);
                            } else {
                                x0 = gx;
                                x1 = gx + adv;
                                y0 = Float.NaN;
                                y1 = Float.NaN;
                            }

                            cx0[idx] = x0;
                            cx1[idx] = x1;
                            cy0[idx] = y0;
                            cy1[idx] = y1;
                            cRunY[idx] = run.y;
                            cHasBox[idx] = true;
                        }
                    }

                    if (plainBuf.length() == 0) continue;
                    String plain = plainBuf.toString();
                    Seq<ArfChatCoords.CoordMatch> matches = ArfChatCoords.findAllCoords(plain);
                    if (matches.isEmpty()) continue;

                    String preview = plain.trim();
                    if (preview.length() > 40) preview = preview.substring(0, 40) + "...";

                    for (int mIdx = 0; mIdx < matches.size; mIdx++) {
                        ArfChatCoords.CoordMatch m = matches.get(mIdx);
                        addCoordHitBoxes(m, msgAlpha, preview, capH, baseY);
                    }
                }
            } catch (Throwable ignored) {}
        }

        /** Группирует глифы совпадения [start, end) по визуальным строкам (на случай переноса) и добавляет точные хитбоксы. */
        private void addCoordHitBoxes(ArfChatCoords.CoordMatch m, float alpha, String preview, float capH, float baseY) {
            int idx = Math.max(0, m.start);
            int end = Math.min(plainBuf.length(), m.end);

            while (idx < end) {
                while (idx < end && !cHasBox[idx]) idx++;
                if (idx >= end) break;

                float lineY = cRunY[idx];
                float minX = Float.POSITIVE_INFINITY;
                float maxX = Float.NEGATIVE_INFINITY;
                float minY = Float.POSITIVE_INFINITY;
                float maxY = Float.NEGATIVE_INFINITY;

                while (idx < end && cHasBox[idx] && Math.abs(cRunY[idx] - lineY) <= 0.5f) {
                    if (cx0[idx] < minX) minX = cx0[idx];
                    if (cx1[idx] > maxX) maxX = cx1[idx];
                    if (!Float.isNaN(cy0[idx])) {
                        if (cy0[idx] < minY) minY = cy0[idx];
                        if (cy1[idx] > maxY) maxY = cy1[idx];
                    }
                    idx++;
                }

                if (minX < maxX) {
                    if (!(minY < maxY)) {
                        maxY = baseY + lineY;
                        minY = maxY - capH;
                    }
                    float h = Math.max(maxY - minY, capH * 0.9f);
                    float w = Math.max(maxX - minX, Scl.scl(14f));
                    CoordHit hit = new CoordHit();
                    hit.x = minX;
                    hit.y = minY;
                    hit.w = w;
                    hit.h = h;
                    hit.tileX = m.tileX;
                    hit.tileY = m.tileY;
                    hit.alpha = alpha;
                    hit.preview = preview;
                    visibleHits.add(hit);
                }
            }
        }

        @Override
        public void draw() {
            if (visibleHits.isEmpty()) return;

            float padX = Scl.scl(3f);
            float padY = Scl.scl(2f);

            // 1. Все видимые координаты в чате — аккуратное голубое подчёркивание, чтобы сразу было видно, что они кликабельны
            for (int i = 0; i < visibleHits.size; i++) {
                CoordHit h = visibleHits.get(i);
                if (h == hoveredHit) continue;

                Draw.color(idleGlow, 0.10f * h.alpha);
                Fill.crect(h.x - padX * 0.5f, h.y - padY * 0.5f, h.w + padX, h.h + padY);

                Draw.color(idleUnderline, 0.85f * h.alpha);
                Lines.stroke(Scl.scl(1.3f));
                Lines.line(h.x, h.y - Scl.scl(1.5f), h.x + h.w, h.y - Scl.scl(1.5f));
            }

            // 2. Активная (наведённая) координата — яркая подсветка цифр + рамка + подсказка [→ (X, Y)]
            if (hoveredHit != null) {
                CoordHit h = hoveredHit;
                float rx = h.x - padX;
                float ry = h.y - padY;
                float rw = h.w + padX * 2f;
                float rh = h.h + padY * 2f;

                Draw.color(hoverBg);
                Fill.crect(rx, ry, rw, rh);

                Draw.color(hoverEdge);
                Lines.stroke(Scl.scl(1.4f));
                Lines.rect(rx, ry, rw, rh);
                Lines.stroke(Scl.scl(2.2f));
                Lines.line(rx, ry, rx + rw, ry);

                boolean shift = Core.input.shift();
                String badge = (shift ? "[#facc15]Полёт → (" : "[#7dd3fc]Камера → (") + h.tileX + ", " + h.tileY + ")";
                Font font = Fonts.def;
                badgeLayout.setText(font, badge);
                float bPadX = Scl.scl(6f);
                float bw = badgeLayout.width + bPadX * 2f;
                float bh = badgeLayout.height + Scl.scl(8f);
                float bx = Math.min(rx, Core.scene.getWidth() - bw - Scl.scl(6f));
                if (bx < Scl.scl(4f)) bx = Scl.scl(4f);
                float by = ry + rh + Scl.scl(4f);
                if (by + bh > Core.scene.getHeight() - Scl.scl(6f)) {
                    by = ry - bh - Scl.scl(4f);
                }

                Draw.color(badgeBg);
                Fill.crect(bx, by, bw, bh);
                Draw.color(shift ? Color.valueOf("facc15") : hoverEdge);
                Lines.stroke(Scl.scl(1.1f));
                Lines.rect(bx, by, bw, bh);

                Draw.color();
                font.draw(badge, bx + bPadX, by + bh / 2f + badgeLayout.height / 2f);
            }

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
