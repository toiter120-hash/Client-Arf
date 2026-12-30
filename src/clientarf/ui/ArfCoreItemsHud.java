package clientarf.ui;

import arc.Core;
import arc.input.KeyCode;
import arc.math.Mathf;
import arc.scene.Group;
import arc.scene.event.InputEvent;
import arc.scene.event.InputListener;
import arc.scene.event.Touchable;
import arc.scene.ui.layout.Table;
import arc.util.Time;
import clientarf.core.ArfSettings;
import mindustry.Vars;
import mindustry.core.UI;
import mindustry.gen.Icon;
import mindustry.type.Item;
import mindustry.ui.Styles;
import mindustry.world.blocks.storage.CoreBlock;

/**
 * Отдельное перетаскиваемое окно вывода ресурсов ядра в верхней части экрана
 * с отображением количества и скорости изменения (+/- в секунду).
 */
public class ArfCoreItemsHud {
    private Table window;
    private Table itemsGrid;

    private boolean positioned = false;
    private boolean showRates = true;
    private float rebuildTimer = 0f;

    private int[] prevCounts = new int[0];
    private float[] ratesPerSec = new float[0];
    private long lastSampleMs = 0L;

    public void build(Group parent) {
        showRates = ArfSettings.getBool("corehud-rates", true);

        window = new Table(Styles.black6);
        window.name = "client-arf-core-hud";
        window.touchable = Touchable.enabled;
        window.margin(4f);
        window.visible(() -> Vars.state.isGame() && Vars.ui.hudfrag.shown && ArfSettings.showCoreHud);

        // Компактная шапка для перетаскивания
        window.table(hdr -> {
            hdr.touchable = Touchable.enabled;
            hdr.add("[#7dd3fc]≡ Ресурсы ядра").left().padRight(8f);

            hdr.button(clientarf.core.ArfUtils.fitIcon(Icon.chartBar), Styles.clearNoneTogglei, 14f, () -> {
                showRates = !showRates;
                ArfSettings.put("corehud-rates", showRates);
                rebuildGrid();
            }).checked(b -> showRates).size(24f).padLeft(2f).tooltip("Показывать приток/расход в секунду");

            hdr.button(clientarf.core.ArfUtils.fitIcon(Icon.refresh), Styles.cleari, 14f, this::resetToTopCenter)
                .size(24f).padLeft(2f).tooltip("Вернуть в верхний центр экрана");

            hdr.button(clientarf.core.ArfUtils.fitIcon(Icon.cancel), Styles.cleari, 14f, () -> {
                ArfSettings.showCoreHud = false;
                ArfSettings.saveToggles();
            }).size(24f).padLeft(2f).tooltip("Скрыть окно ресурсов ядра");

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
        }).growX().padBottom(3f).row();

        itemsGrid = new Table();
        window.add(itemsGrid).left();

        window.update(() -> {
            if (!Vars.state.isGame() || !ArfSettings.showCoreHud) return;
            rebuildTimer += Time.delta;
            if (rebuildTimer >= 30f) { // обновляем ~2 раза в секунду
                rebuildTimer = 0f;
                sampleRates();
                rebuildGrid();
            }
            if (!positioned) {
                applySavedOrDefaultPos();
                positioned = true;
            } else {
                clampToScreen();
            }
        });

        parent.addChild(window);
        window.pack();
    }

    public void reset() {
        prevCounts = new int[0];
        ratesPerSec = new float[0];
        lastSampleMs = 0L;
        rebuildTimer = 30f;
    }

    private void sampleRates() {
        if (Vars.player == null) return;
        CoreBlock.CoreBuild core = Vars.player.team().core();
        if (core == null || core.items == null) return;

        int n = Vars.content.items().size;
        if (prevCounts.length != n) {
            prevCounts = new int[n];
            ratesPerSec = new float[n];
            for (int i = 0; i < n; i++) {
                prevCounts[i] = core.items.get(Vars.content.item(i));
            }
            lastSampleMs = Time.millis();
            return;
        }

        long now = Time.millis();
        float dtSec = (now - lastSampleMs) / 1000f;
        if (dtSec < 1.5f) return;

        for (int i = 0; i < n; i++) {
            int cur = core.items.get(Vars.content.item(i));
            float instant = (cur - prevCounts[i]) / dtSec;
            ratesPerSec[i] = ratesPerSec[i] * 0.35f + instant * 0.65f;
            if (Math.abs(ratesPerSec[i]) < 0.4f) ratesPerSec[i] = 0f;
            prevCounts[i] = cur;
        }
        lastSampleMs = now;
    }

    private void rebuildGrid() {
        if (itemsGrid == null || Vars.player == null) return;
        CoreBlock.CoreBuild core = Vars.player.team().core();
        itemsGrid.clear();

        if (core == null || core.items == null) {
            itemsGrid.add("[lightgray]Нет ядра").pad(4f);
            window.pack();
            return;
        }

        int col = 0;
        int shown = 0;
        int colsPerRow = showRates ? 6 : 8;

        for (int i = 0; i < Vars.content.items().size; i++) {
            Item item = Vars.content.item(i);
            int amount = core.items.get(item);
            float rate = i < ratesPerSec.length ? ratesPerSec[i] : 0f;
            if (amount <= 0 && Math.abs(rate) < 0.5f) continue;

            shown++;
            final int amt = amount;
            final int rInt = Mathf.round(rate);

            itemsGrid.table(cell -> {
                cell.image(item.uiIcon).size(18f).padRight(3f);
                cell.add("[white]" + UI.formatAmount(amt)).left();
                if (showRates && rInt != 0) {
                    String color = rInt > 0 ? "[lime]+" : "[scarlet]";
                    cell.add(" " + color + rInt + "/с").left();
                }
            }).left().padRight(8f).padBottom(2f);

            if (++col % colsPerRow == 0) itemsGrid.row();
        }

        if (shown == 0) {
            itemsGrid.add("[lightgray]Ядро пусто").pad(4f);
        }

        float prevCenterX = window.x + window.getWidth() / 2f;
        float prevTopY = window.y + window.getHeight();
        window.pack();

        if (positioned) {
            // Сохраняем выравнивание по центру и верхнему краю при изменении ширины таблицы
            window.setPosition(prevCenterX - window.getWidth() / 2f, prevTopY - window.getHeight());
            clampToScreen();
        }
    }

    private void applySavedOrDefaultPos() {
        window.pack();
        float savedX = ArfSettings.getFloat("corehud-x", -1f);
        float savedY = ArfSettings.getFloat("corehud-y", -1f);
        if (savedX >= 0f && savedY >= 0f) {
            window.setPosition(savedX, savedY);
            clampToScreen();
        } else {
            resetToTopCenter();
        }
    }

    public void resetToTopCenter() {
        if (window == null || Core.scene == null) return;
        window.pack();
        float x = (Core.scene.getWidth() - window.getWidth()) / 2f;
        float y = Core.scene.getHeight() - window.getHeight() - 8f;
        window.setPosition(x, y);
        clampToScreen();
        savePos();
    }

    private void clampToScreen() {
        if (window == null || Core.scene == null) return;
        float maxX = Math.max(0f, Core.scene.getWidth() - window.getWidth());
        float maxY = Math.max(0f, Core.scene.getHeight() - window.getHeight());
        window.setPosition(Mathf.clamp(window.x, 0f, maxX), Mathf.clamp(window.y, 0f, maxY));
    }

    private void savePos() {
        ArfSettings.put("corehud-x", window.x);
        ArfSettings.put("corehud-y", window.y);
    }
}
