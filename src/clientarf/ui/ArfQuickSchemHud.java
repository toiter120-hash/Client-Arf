package clientarf.ui;

import arc.Core;
import arc.input.KeyCode;
import arc.math.Mathf;
import arc.scene.Group;
import arc.scene.event.InputEvent;
import arc.scene.event.InputListener;
import arc.scene.event.Touchable;
import arc.scene.ui.TextField;
import arc.scene.ui.layout.Table;
import arc.struct.Seq;
import arc.util.Strings;
import clientarf.core.ArfSettings;
import clientarf.core.ArfUtils;
import mindustry.Vars;
import mindustry.game.Schematic;
import mindustry.gen.Icon;
import mindustry.ui.Styles;
import mindustry.ui.dialogs.BaseDialog;

/**
 * Перетаскиваемая панель быстрых схем (8 настраиваемых слотов, по мотивам FD QuickSchemFrag).
 * ЛКМ по слоту — сразу взять схему в руку; Shift+ЛКМ или клик по пустому слоту — привязать схему.
 */
public class ArfQuickSchemHud {
    private static final int SLOT_COUNT = 8;

    private Table window;
    private Table slotsTable;
    private boolean positioned = false;

    public void build(Group parent) {
        window = new Table(Styles.black6);
        window.name = "client-arf-quick-schem";
        window.touchable = Touchable.enabled;
        window.margin(4f);
        window.visible(() -> Vars.state.isGame() && Vars.ui.hudfrag.shown && ArfSettings.showQuickSchems);

        window.table(hdr -> {
            hdr.touchable = Touchable.enabled;
            hdr.add("[#7dd3fc]≡ Быстрые схемы").left().growX().padRight(8f);

            hdr.button(ArfUtils.fitIcon(Icon.cancel), Styles.cleari, 14f, () -> {
                ArfSettings.showQuickSchems = false;
                ArfSettings.saveToggles();
            }).size(24f).tooltip("Скрыть панель быстрых схем (Alt+Z)");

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

        slotsTable = new Table();
        window.add(slotsTable).left();

        window.update(() -> {
            if (!Vars.state.isGame() || !ArfSettings.showQuickSchems) return;
            if (!positioned) {
                rebuildSlots();
                applyPos();
                positioned = true;
            }
            window.pack();
            clampToScreen();
        });

        parent.addChild(window);
        rebuildSlots();
        window.pack();
    }

    public void rebuildSlots() {
        if (slotsTable == null) return;
        slotsTable.clear();

        for (int i = 0; i < SLOT_COUNT; i++) {
            final int slot = i;
            String savedName = ArfSettings.getString("quickschem-" + slot, "");
            Schematic schem = findSchematicByName(savedName);

            if (schem != null) {
                String shortLabel = Strings.stripColors(schem.name());
                if (shortLabel.length() > 8) shortLabel = shortLabel.substring(0, 8);
                final String label = shortLabel;

                final Schematic targetSchem = schem;
                slotsTable.button(b -> {
                    b.label(() -> ArfSchematicHighlighter.canAfford(targetSchem) ? "[accent]" + (slot + 1) : "[scarlet]" + (slot + 1)).row();
                    b.label(() -> (ArfSchematicHighlighter.canAfford(targetSchem) ? "[white]" : "[scarlet]") + label).ellipsis(true).width(58f);
                }, Styles.flatt, () -> {
                    if (Core.input.shift()) {
                        openSlotPicker(slot);
                    } else if (Vars.control != null && Vars.control.input != null) {
                        Vars.control.input.useSchematic(targetSchem);
                        ArfUtils.toast("[accent]Схема: " + targetSchem.name());
                    }
                }).update(btn -> {
                    if (ArfSchematicHighlighter.canAfford(targetSchem)) {
                        btn.color.set(arc.graphics.Color.white);
                    } else {
                        btn.color.set(1f, 0.45f, 0.45f, 1f);
                    }
                }).size(64f, 42f).pad(2f).tooltip(schem.name() + " (" + schem.width + "x" + schem.height + ")\nЛКМ — взять, Shift+ЛКМ — заменить");
            } else {
                slotsTable.button(b -> {
                    b.add("[lightgray]+ " + (slot + 1));
                }, Styles.flatt, () -> openSlotPicker(slot))
                  .size(64f, 42f).pad(2f).tooltip("Назначить схему на слот " + (slot + 1));
            }

            if (i == 3) slotsTable.row();
        }

        if (window != null) window.pack();
    }

    private void openSlotPicker(int slot) {
        BaseDialog dlg = new BaseDialog("Слот быстрой схемы #" + (slot + 1));
        dlg.addCloseButton();

        TextField search = new TextField();
        search.setMessageText("Поиск схемы...");
        Table list = new Table();

        Runnable populate = () -> {
            list.clear();
            String q = search.getText().trim().toLowerCase();
            Seq<Schematic> all = Vars.schematics.all();
            int shown = 0;

            for (int i = 0; i < all.size && shown < 80; i++) {
                Schematic s = all.get(i);
                String nameClean = Strings.stripColors(s.name()).toLowerCase();
                if (!q.isEmpty() && !nameClean.contains(q)) continue;
                shown++;

                boolean affordable = ArfSchematicHighlighter.canAfford(s);
                list.button(b -> {
                    b.left();
                    b.add((affordable ? "[white]" : "[scarlet]") + Strings.stripColors(s.name())).left().growX().ellipsis(true);
                    b.add((affordable ? "[lightgray]" : "[coral]нет рес.  ") + s.width + "x" + s.height).right().padLeft(8f);
                }, Styles.flatt, () -> {
                    ArfSettings.put("quickschem-" + slot, s.name());
                    rebuildSlots();
                    dlg.hide();
                    ArfUtils.toast("[lime]Схема назначена на слот #" + (slot + 1));
                }).growX().height(34f).padBottom(2f).row();
            }

            if (shown == 0) {
                list.add("[lightgray]Подходящих схем не найдено.").pad(12f).row();
            }
        };

        search.changed(populate);

        dlg.cont.table(top -> {
            top.add(search).growX().padRight(6f);
            top.button("Очистить слот", ArfUtils.fitIcon(Icon.trash), Styles.flatt, 16f, () -> {
                ArfSettings.put("quickschem-" + slot, "");
                rebuildSlots();
                dlg.hide();
            }).height(38f).width(160f);
        }).width(480f).padBottom(8f).row();

        dlg.cont.pane(list).width(480f).maxHeight(420f);
        dlg.shown(() -> {
            populate.run();
            Core.app.post(() -> Core.scene.setKeyboardFocus(search));
        });
        dlg.show();
    }

    private static Schematic findSchematicByName(String name) {
        if (name == null || name.isEmpty() || Vars.schematics == null) return null;
        Seq<Schematic> all = Vars.schematics.all();
        for (int i = 0; i < all.size; i++) {
            Schematic s = all.get(i);
            if (name.equals(s.name())) return s;
        }
        return null;
    }

    private void applyPos() {
        window.pack();
        float sx = ArfSettings.getFloat("quickschem-x", -1f);
        float sy = ArfSettings.getFloat("quickschem-y", -1f);
        if (sx >= 0f && sy >= 0f) {
            window.setPosition(sx, sy);
        } else if (Core.scene != null) {
            window.setPosition((Core.scene.getWidth() - window.getWidth()) / 2f, 12f);
        }
        clampToScreen();
    }

    private void clampToScreen() {
        if (window == null || Core.scene == null) return;
        float maxX = Math.max(0f, Core.scene.getWidth() - window.getWidth());
        float maxY = Math.max(0f, Core.scene.getHeight() - window.getHeight());
        window.setPosition(Mathf.clamp(window.x, 0f, maxX), Mathf.clamp(window.y, 0f, maxY));
    }

    private void savePos() {
        ArfSettings.put("quickschem-x", window.x);
        ArfSettings.put("quickschem-y", window.y);
    }
}
