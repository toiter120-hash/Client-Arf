package clientarf.ui;

import arc.Core;
import arc.graphics.Color;
import arc.math.Mathf;
import arc.scene.Group;
import arc.scene.event.Touchable;
import arc.scene.ui.Image;
import arc.scene.ui.Label;
import arc.scene.ui.layout.Table;
import arc.util.Scaling;
import clientarf.core.ArfSettings;
import clientarf.core.ArfUtils;
import mindustry.Vars;
import mindustry.gen.Groups;
import mindustry.gen.Player;
import mindustry.gen.Unit;
import mindustry.graphics.Pal;
import mindustry.ui.Bar;
import mindustry.ui.Styles;

/**
 * Правая HUD-карточка при наведении курсора на любого юнита:
 * показывает его иконку, название/игрока, полоску HP и полоску щита.
 */
public class ArfUnitHoverHud {
    private Unit hoveredUnit = null;
    private Image iconImage;
    private Label titleLabel;
    private Label subLabel;
    private Table shieldRow;

    public boolean isHovered() {
        return ArfSettings.showUnitHoverHud
            && hoveredUnit != null
            && hoveredUnit.isValid()
            && !hoveredUnit.dead();
    }

    public void build(Group parent) {
        parent.fill(root -> {
            root.name = "client-arf-unit-hover";
            root.right().center();
            root.touchable = Touchable.disabled;
            root.visible(() -> ArfSettings.showUnitHoverHud
                && Vars.state.isGame()
                && Vars.ui.hudfrag.shown
                && hoveredUnit != null
                && hoveredUnit.isValid()
                && !hoveredUnit.dead());

            root.table(Styles.black6, card -> {
                card.margin(8f);
                card.defaults().left();

                // Шапка: иконка юнита + имя + владелец/команда
                card.table(hdr -> {
                    iconImage = new Image();
                    iconImage.setScaling(Scaling.fit);
                    hdr.add(iconImage).size(30f).padRight(8f);
                    hdr.table(info -> {
                        titleLabel = info.add("").left().get();
                        info.row();
                        subLabel = info.add("").left().get();
                        subLabel.setFontScale(0.84f);
                    }).left().growX();
                }).growX().padBottom(6f).row();

                // Полоса HP
                Bar hpBar = new Bar(
                    () -> {
                        Unit u = hoveredUnit;
                        if (u == null) return "HP: 0";
                        int pct = Mathf.round(Mathf.clamp(u.health / Math.max(1f, u.maxHealth)) * 100f);
                        return "HP: " + ArfUtils.formatCompact(Math.max(0f, u.health))
                            + " / " + ArfUtils.formatCompact(u.maxHealth) + " (" + pct + "%)";
                    },
                    () -> {
                        Unit u = hoveredUnit;
                        if (u == null) return Pal.heal;
                        float frac = Mathf.clamp(u.health / Math.max(1f, u.maxHealth));
                        return frac > 0.55f ? Pal.heal : (frac > 0.25f ? Pal.accent : Pal.remove);
                    },
                    () -> {
                        Unit u = hoveredUnit;
                        return u == null ? 0f : Mathf.clamp(u.health / Math.max(1f, u.maxHealth));
                    }
                );
                card.add(hpBar).width(225f).height(20f).padBottom(4f).row();

                // Полоса щита
                Bar shieldBar = new Bar(
                    () -> {
                        Unit u = hoveredUnit;
                        if (u == null || u.shield <= 0.5f) return "Щит: 0";
                        return "Щит: " + ArfUtils.formatCompact(u.shield);
                    },
                    () -> Pal.shield,
                    () -> {
                        Unit u = hoveredUnit;
                        if (u == null || u.shield <= 0.5f) return 0f;
                        float denom = Math.max(Math.max(1f, u.maxHealth), u.shield);
                        return Mathf.clamp(u.shield / denom);
                    }
                );
                shieldRow = card.table(sr -> sr.add(shieldBar).width(225f).height(18f)).left().get();
            }).right().padRight(14f);

            root.update(this::updateHover);
        });
    }

    private void updateHover() {
        if (!ArfSettings.showUnitHoverHud || !Vars.state.isGame() || Core.scene == null) {
            hoveredUnit = null;
            return;
        }
        if (Core.scene.hasDialog() || Core.scene.hasMouse()) {
            hoveredUnit = null;
            return;
        }

        float mx = Core.input.mouseWorldX();
        float my = Core.input.mouseWorldY();

        final Unit[] best = {null};
        final float[] bestDst2 = {Float.MAX_VALUE};

        Groups.unit.each(u -> {
            if (u == null || !u.isValid() || u.dead()) return;
            float pickRad = Math.max(16f, u.hitSize * 1.25f);
            float d2 = Mathf.dst2(mx, my, u.x, u.y);
            if (d2 <= pickRad * pickRad && d2 < bestDst2[0]) {
                bestDst2[0] = d2;
                best[0] = u;
            }
        });

        hoveredUnit = best[0];
        if (hoveredUnit == null) return;

        if (hoveredUnit.type != null && hoveredUnit.type.uiIcon != null) {
            iconImage.setDrawable(hoveredUnit.type.uiIcon);
        }

        String hex = hoveredUnit.team != null ? hoveredUnit.team.color.toString() : "ffffff";
        String typeName = hoveredUnit.type != null ? hoveredUnit.type.localizedName : "Юнит";
        titleLabel.setText("[#" + hex + "]" + typeName);

        Player p = hoveredUnit.getPlayer();
        if (p != null) {
            subLabel.setText("[lightgray]Игрок: [white]" + p.coloredName());
        } else {
            String teamName = hoveredUnit.team != null ? hoveredUnit.team.localized() : "";
            subLabel.setText("[lightgray]" + teamName + "  (" + hoveredUnit.tileX() + ", " + hoveredUnit.tileY() + ")");
        }

        if (shieldRow != null) {
            shieldRow.setColor(hoveredUnit.shield > 0.5f ? Color.white : Color.gray);
        }
    }
}
