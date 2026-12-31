package clientarf.ui;

import arc.Core;
import arc.graphics.Color;
import arc.graphics.g2d.Draw;
import arc.graphics.g2d.Lines;
import arc.input.KeyCode;
import arc.math.Mathf;
import arc.scene.Element;
import arc.scene.Group;
import arc.scene.event.InputEvent;
import arc.scene.event.InputListener;
import arc.scene.event.Touchable;
import arc.scene.ui.Image;
import arc.scene.ui.Label;
import arc.scene.ui.layout.Table;
import arc.struct.Seq;
import arc.util.Scaling;
import arc.util.Strings;
import arc.util.Time;
import clientarf.core.ArfCamera;
import clientarf.core.ArfSettings;
import clientarf.core.ArfUtils;
import clientarf.features.ArfAntiGrief;
import clientarf.features.ArfAutoDrill;
import clientarf.features.ArfAutoTransfer;
import mindustry.Vars;
import mindustry.content.Blocks;
import mindustry.gen.Building;
import mindustry.gen.Call;
import mindustry.gen.Icon;
import mindustry.graphics.Layer;
import mindustry.ui.Styles;
import mindustry.world.Block;
import mindustry.world.Tile;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Инспектор истории любой координаты на карте по Alt + ЛКМ:
 * - перехватывает Alt + ЛКМ по пустому пространству карты (не мешая кнопкам HUD и не открывая конфиг блока под курсором);
 * - открывает компактное перетаскиваемое окно со всей историей тайла с момента входа на сервер/карту;
 * - позволяет в 1 клик отфильтровать оверлей по игроку из лога, перевести камеру или вызвать серверную команду /history.
 */
public class ArfTileHistoryHud {
    private static final SimpleDateFormat TIME_FMT = new SimpleDateFormat("HH:mm:ss", Locale.ROOT);

    private Table window;
    private Label titleLabel;
    private Table content;

    private boolean open = false;
    private boolean positioned = false;
    private int selectedX = -1;
    private int selectedY = -1;
    private int lastHistorySize = -1;
    private float refreshTimer = 0f;

    public void build(Group parent) {
        // 1. Нижний перехватчик Alt+ЛКМ (индекс 0 в hudGroup — ниже всех кнопок HUD, но выше карты/DesktopInput)
        Element altCatcher = new Element() {
            @Override
            public Element hit(float x, float y, boolean touchable) {
                if (touchable && this.touchable != Touchable.enabled) return null;
                if (!canInterceptAltClick()) return null;
                return this;
            }

            @Override
            public void act(float delta) {
                super.act(delta);
                if (Core.scene != null) {
                    setBounds(0f, 0f, Core.scene.getWidth(), Core.scene.getHeight());
                }
            }
        };
        altCatcher.name = "client-arf-alt-history-catcher";
        altCatcher.touchable = Touchable.enabled;
        altCatcher.addListener(new InputListener() {
            @Override
            public boolean touchDown(InputEvent event, float x, float y, int pointer, KeyCode button) {
                if (button != KeyCode.mouseLeft || !canInterceptAltClick()) return false;
                if (Vars.world == null || Vars.world.width() <= 0) return false;

                int tx = Mathf.round(Core.input.mouseWorldX() / Vars.tilesize);
                int ty = Mathf.round(Core.input.mouseWorldY() / Vars.tilesize);
                if (tx < 0 || ty < 0 || tx >= Vars.world.width() || ty >= Vars.world.height()) return false;

                event.stop();
                inspectTile(tx, ty);
                return true;
            }
        });
        parent.addChildAt(0, altCatcher);

        // 2. Перетаскиваемое окно истории выбранной координаты
        window = new Table(Styles.black6);
        window.name = "client-arf-tile-history-hud";
        window.touchable = Touchable.enabled;
        window.margin(6f);
        window.visible(() -> open && Vars.state.isGame() && Vars.ui.hudfrag.shown);

        window.table(hdr -> {
            hdr.touchable = Touchable.enabled;
            titleLabel = hdr.add("[#7dd3fc]≡ История (0, 0)").left().growX().padRight(8f).get();

            hdr.button(ArfUtils.fitIcon(Icon.eye), Styles.cleari, 14f, () -> {
                if (selectedX >= 0 && selectedY >= 0) {
                    ArfCamera.lookAtTile(selectedX, selectedY);
                }
            }).size(24f).padLeft(2f).tooltip("Перевести камеру на эту координату");

            hdr.button(ArfUtils.fitIcon(Icon.refresh), Styles.cleari, 14f, this::rebuildContent)
                .size(24f).padLeft(2f).tooltip("Обновить историю");

            hdr.button(ArfUtils.fitIcon(Icon.cancel), Styles.cleari, 14f, this::close)
                .size(24f).padLeft(2f).tooltip("Закрыть окно (Esc)");

            hdr.addListener(new InputListener() {
                float dragX, dragY;

                @Override
                public boolean touchDown(InputEvent event, float x, float y, int pointer, KeyCode button) {
                    dragX = x;
                    dragY = y;
                    return true;
                }

                @Override
                public void touchDragged(InputEvent event, float x, float y, int pointer) {
                    window.moveBy(x - dragX, y - dragY);
                    clampToScreen();
                    savePos();
                }
            });
        }).growX().padBottom(4f).row();

        content = new Table();
        window.add(content).left();

        window.update(() -> {
            if (!open || !Vars.state.isGame()) return;

            if (!ArfUtils.isTyping() && Core.input.keyTap(KeyCode.escape)) {
                close();
                return;
            }

            refreshTimer += Time.delta;
            if (refreshTimer >= 25f) {
                refreshTimer = 0f;
                int curSize = ArfAntiGrief.getTileHistory(selectedX, selectedY).size;
                if (curSize != lastHistorySize) {
                    rebuildContent();
                }
            }

            if (!positioned) {
                applySavedOrDefaultPos();
                positioned = true;
            } else {
                clampToScreen();
            }
        });

        parent.addChild(window);
    }

    private boolean canInterceptAltClick() {
        if (!Vars.state.isGame() || Vars.ui == null || Core.scene == null) return false;
        if (Core.scene.hasDialog() || ArfUtils.isTyping()) return false;
        if (!Core.input.alt() || Core.input.ctrl() || Core.input.shift()) return false;
        if (ArfAutoDrill.isActive() || ArfAutoTransfer.isPickingOnMap()) return false;
        return true;
    }

    public void inspectTile(int tx, int ty) {
        selectedX = tx;
        selectedY = ty;
        open = true;
        refreshTimer = 0f;
        rebuildContent();
        window.toFront();
    }

    public void close() {
        open = false;
        selectedX = -1;
        selectedY = -1;
        lastHistorySize = -1;
    }

    public void reset() {
        close();
    }

    private void rebuildContent() {
        if (content == null || Vars.world == null || selectedX < 0 || selectedY < 0) return;

        if (titleLabel != null) {
            titleLabel.setText("[#7dd3fc]≡ История (" + selectedX + ", " + selectedY + ")");
        }

        Seq<ArfAntiGrief.ActionRecord> list = ArfAntiGrief.getTileHistory(selectedX, selectedY);
        lastHistorySize = list.size;

        content.clear();
        content.defaults().left();

        // 1. Текущее состояние тайла на карте
        Tile tile = Vars.world.tile(selectedX, selectedY);
        content.table(Styles.black5, cur -> {
            cur.margin(5f);
            cur.left();
            if (tile != null) {
                Block block = tile.block();
                Building build = tile.build;
                if (block != null && block != Blocks.air) {
                    Image img = new Image(block.uiIcon);
                    img.setScaling(Scaling.fit);
                    cur.add(img).size(20f).padRight(6f);
                    String extra = "";
                    if (build != null) {
                        extra = " [lightgray](HP: " + Mathf.round(build.health) + "/" + Mathf.round(build.maxHealth) + ")";
                    }
                    cur.add("[white]Сейчас: [accent]" + block.localizedName + extra).left().growX();
                } else {
                    String floorName = tile.floor() != null ? tile.floor().localizedName : "пусто";
                    cur.add("[lightgray]Сейчас: [white]Пусто [lightgray](пол: " + floorName + ")").left().growX();
                }
            }
        }).growX().width(390f).padBottom(4f).row();

        // 2. Строка статуса сессии + кнопка серверного /history в мультиплеере
        long sessionMs = ArfAntiGrief.getSessionStartMs();
        String sessionAgo = sessionMs > 0L ? ArfUtils.formatTimeAgo(sessionMs) : "с входа";
        content.table(meta -> {
            meta.left();
            meta.add("[lightgray]Логи с входа (" + sessionAgo + "): [white]" + list.size).left().growX().padRight(6f);
            if (Vars.net != null && Vars.net.active()) {
                meta.button("Сервер /history", Styles.togglet, () -> {
                    Call.sendChatMessage("/history");
                    ArfUtils.toast("[#7dd3fc]Отправлено /history — нажмите на тайл для серверного лога");
                }).height(24f).padLeft(4f).tooltip("Включить/выключить серверную команду /history (для логов до вашего входа)");
            }
        }).growX().width(390f).padBottom(4f).row();

        // 3. Список всех действий по этой координате (новые сверху)
        if (list.isEmpty()) {
            content.table(Styles.black5, empty -> {
                empty.margin(8f);
                empty.add("[lightgray]С момента вашего входа на карте действий на (" + selectedX + ", " + selectedY + ") не зафиксировано.").wrap().width(370f).left().row();
                if (Vars.net != null && Vars.net.active()) {
                    empty.add("[gray]Сервер не отдаёт историю до входа напрямую без чата — используйте кнопку «Сервер /history» выше.")
                        .wrap().width(370f).left().padTop(4f).row();
                }
            }).growX().width(390f).row();
        } else {
            Table rows = new Table();
            rows.top().left();

            for (int i = list.size - 1; i >= 0; i--) {
                ArfAntiGrief.ActionRecord rec = list.get(i);
                rows.table(Styles.black5, r -> {
                    r.margin(4f);
                    r.left();

                    if (rec.block != null && rec.block.uiIcon != null) {
                        Image img = new Image(rec.block.uiIcon);
                        img.setScaling(Scaling.fit);
                        r.add(img).size(16f).padRight(5f);
                    }

                    String badge = actionBadge(rec.type);
                    String actorClean = Strings.stripColors(rec.actor);
                    String clock = formatClock(rec.timeMs);
                    String ago = ArfUtils.formatTimeAgo(rec.timeMs);

                    r.table(info -> {
                        info.left();
                        info.add(badge + " [white]" + rec.detail).left().wrap().width(280f).row();
                        info.add("[#7dd3fc]" + actorClean + "  [lightgray]" + clock + " (" + ago + ")").left();
                    }).left().growX();

                    // Кнопка фильтра оверлея по этому игроку
                    if (rec.actorKey != null && !rec.actorKey.isEmpty()) {
                        r.button(ArfUtils.fitIcon(Icon.eye), Styles.cleari, 14f, () -> {
                            ArfAntiGrief.setOverlayPlayerFilter(rec.actorKey, actorClean);
                            ArfUtils.toast("[#7dd3fc]Оверлей истории: [white]" + actorClean);
                        }).size(24f).padLeft(4f).tooltip("Показать на карте все действия игрока " + actorClean);
                    }
                }).growX().width(375f).padBottom(2f).row();
            }

            content.pane(rows).width(390f).maxHeight(280f).left().row();
        }

        repackPreservingTopLeft();
    }

    private static String actionBadge(ArfAntiGrief.ActionType type) {
        return switch (type) {
            case BUILD -> "[lime]+";
            case BREAK -> "[orange]-";
            case CONFIG -> "[sky]*";
            case DESTROY -> "[coral]!";
            case SUSPICIOUS -> "[scarlet]!!";
        };
    }

    private static String formatClock(long timeMs) {
        synchronized (TIME_FMT) {
            return TIME_FMT.format(new Date(timeMs));
        }
    }

    /** Подсвечивает выбранную координату (или контур блока на ней) пульсирующей рамкой на карте. */
    public void draw() {
        if (!open || !Vars.state.isGame() || Vars.world == null || selectedX < 0 || selectedY < 0) return;

        Draw.z(Layer.overlayUI);
        float worldPerPx = Core.camera.width / Math.max(1f, (float) Core.graphics.getWidth());
        float stroke = Mathf.clamp(worldPerPx * 5.5f, 1.4f, 4.5f);
        float pulse = 0.65f + Mathf.absin(Time.globalTime, 6f, 0.35f);

        Tile tile = Vars.world.tile(selectedX, selectedY);
        float cx = selectedX * Vars.tilesize;
        float cy = selectedY * Vars.tilesize;
        float size = Vars.tilesize;

        if (tile != null && tile.build != null && tile.block() != null && tile.block().size > 1) {
            cx = tile.build.x;
            cy = tile.build.y;
            size = tile.block().size * Vars.tilesize;
        }

        Lines.stroke(stroke, Color.valueOf("38bdf8").a(pulse));
        Lines.rect(cx - size / 2f - 1f, cy - size / 2f - 1f, size + 2f, size + 2f);
        Draw.reset();
    }

    private void repackPreservingTopLeft() {
        float prevX = window.x;
        float prevTopY = window.y + window.getHeight();
        window.pack();
        if (positioned) {
            window.setPosition(prevX, prevTopY - window.getHeight());
            clampToScreen();
        }
    }

    private void applySavedOrDefaultPos() {
        window.pack();
        float savedX = ArfSettings.getFloat("tilehist-x", -1f);
        float savedY = ArfSettings.getFloat("tilehist-y", -1f);
        if (savedX >= 0f && savedY >= 0f) {
            window.setPosition(savedX, savedY);
            clampToScreen();
        } else {
            float x = Math.max(14f, Core.scene.getWidth() - window.getWidth() - 18f);
            float y = Math.max(140f, Core.scene.getHeight() * 0.55f - window.getHeight() / 2f);
            window.setPosition(x, y);
            clampToScreen();
        }
    }

    private void clampToScreen() {
        if (window == null || Core.scene == null) return;
        float maxX = Math.max(0f, Core.scene.getWidth() - window.getWidth());
        float maxY = Math.max(0f, Core.scene.getHeight() - window.getHeight());
        window.setPosition(Mathf.clamp(window.x, 0f, maxX), Mathf.clamp(window.y, 0f, maxY));
    }

    private void savePos() {
        ArfSettings.put("tilehist-x", window.x);
        ArfSettings.put("tilehist-y", window.y);
    }
}
