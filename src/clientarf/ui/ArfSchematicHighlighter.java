package clientarf.ui;

import arc.graphics.Color;
import arc.scene.Element;
import arc.scene.Group;
import arc.scene.ui.Button;
import arc.struct.ObjectMap;
import arc.struct.Seq;
import arc.util.Reflect;
import arc.util.Time;
import mindustry.Vars;
import mindustry.game.Schematic;
import mindustry.game.Team;
import mindustry.graphics.Pal;
import mindustry.type.ItemSeq;
import mindustry.type.ItemStack;
import mindustry.ui.dialogs.SchematicsDialog;
import mindustry.world.blocks.storage.CoreBlock;

/**
 * Подсвечивает красным цветом схемы в ванильном окне схем (Vars.ui.schematics)
 * и в быстрых схемах, на которые прямо сейчас не хватает ресурсов в ядре.
 */
public final class ArfSchematicHighlighter {
    private static final Color RED_IMAGE_TINT = new Color(1f, 0.50f, 0.50f, 1f);
    private static final Color RED_BUTTON_TINT = new Color(1f, 0.42f, 0.42f, 1f);

    private static final ObjectMap<Schematic, ItemSeq> reqCache = new ObjectMap<>();
    private static boolean wasShown = false;
    private static float refreshTimer = 0f;

    private ArfSchematicHighlighter() {}

    public static void clearCache() {
        reqCache.clear();
    }

    /** Возвращает true, если ресурсов в ядре хватает на постройку всей схемы (или если игрок в главном меню / бесконечные ресурсы). */
    public static boolean canAfford(Schematic schematic) {
        if (schematic == null) return true;
        if (!Vars.state.isGame() || Vars.player == null) return true;

        Team team = Vars.player.team();
        if (Vars.state.rules.infiniteResources || team.rules().infiniteResources) return true;

        CoreBlock.CoreBuild core = team.core();
        if (core == null || core.items == null) return false;

        ItemSeq reqs = reqCache.get(schematic);
        if (reqs == null) {
            reqs = schematic.requirements();
            reqCache.put(schematic, reqs);
        }

        float costMult = Math.max(0f, Vars.state.rules.buildCostMultiplier);
        for (ItemStack st : reqs) {
            if (st == null || st.item == null || st.amount <= 0) continue;
            int need = Math.round(st.amount * costMult);
            if (need > 0 && core.items.get(st.item) < need) {
                return false;
            }
        }
        return true;
    }

    /** Вызывается в Trigger.uiDrawBegin / update: подсвечивает карточки недоступных схем в открытом SchematicsDialog. */
    public static void update() {
        if (Vars.ui == null || Vars.ui.schematics == null) return;
        SchematicsDialog dlg = Vars.ui.schematics;

        boolean shown = dlg.isShown();
        if (!shown) {
            if (wasShown) {
                wasShown = false;
                reqCache.clear();
            }
            return;
        }

        if (!wasShown) {
            wasShown = true;
            reqCache.clear();
            refreshTimer = 999f;
        }

        refreshTimer += Time.delta;
        if (refreshTimer < 12f) return;
        refreshTimer = 0f;

        if (dlg.cont != null) {
            applyTintRecursive(dlg.cont);
        }
    }

    private static void applyTintRecursive(Element el) {
        if (el == null) return;

        if (el instanceof SchematicsDialog.SchematicImage img) {
            Schematic schem = getSchematic(img);
            if (schem != null) {
                boolean ok = canAfford(schem);
                Button cardBtn = findParentButton(img);

                if (!ok) {
                    img.borderColor = Color.scarlet;
                    img.color.set(RED_IMAGE_TINT);
                    if (cardBtn != null) {
                        cardBtn.color.set(RED_BUTTON_TINT);
                    }
                } else {
                    img.borderColor = Pal.gray;
                    img.color.set(Color.white);
                    if (cardBtn != null) {
                        cardBtn.color.set(Color.white);
                    }
                }
            }
            return;
        }

        if (el instanceof Group g) {
            Seq<Element> children = g.getChildren();
            for (int i = 0; i < children.size; i++) {
                applyTintRecursive(children.get(i));
            }
        }
    }

    private static Schematic getSchematic(SchematicsDialog.SchematicImage img) {
        try {
            return Reflect.get(SchematicsDialog.SchematicImage.class, img, "schematic");
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Button findParentButton(Element el) {
        Element p = el.parent;
        for (int depth = 0; depth < 4 && p != null; depth++) {
            if (p instanceof Button b) return b;
            p = p.parent;
        }
        return null;
    }
}
