package clientarf.ui;

import arc.Core;
import arc.graphics.Color;
import arc.math.Mathf;
import arc.scene.Group;
import arc.scene.event.Touchable;
import arc.scene.ui.Image;
import arc.scene.ui.Label;
import arc.scene.ui.layout.Cell;
import arc.scene.ui.layout.Table;
import arc.struct.ObjectIntMap;
import arc.struct.Seq;
import arc.util.Scaling;
import arc.util.Time;
import clientarf.core.ArfSettings;
import clientarf.core.ArfUtils;
import mindustry.Vars;
import mindustry.core.World;
import mindustry.entities.bullet.BulletType;
import mindustry.gen.Building;
import mindustry.graphics.Pal;
import mindustry.type.Item;
import mindustry.type.Liquid;
import mindustry.ui.Bar;
import mindustry.ui.Styles;
import mindustry.world.blocks.defense.turrets.BaseTurret;
import mindustry.world.blocks.defense.turrets.ItemTurret;
import mindustry.world.blocks.defense.turrets.LiquidTurret;
import mindustry.world.blocks.defense.turrets.Turret;
import mindustry.world.blocks.liquid.LiquidRouter;
import mindustry.world.blocks.storage.CoreBlock;
import mindustry.world.blocks.storage.StorageBlock;
import mindustry.world.modules.ItemModule;

/**
 * Правая HUD-карточка при наведении курсора на вражеское ядро, хранилище (или бак) и турель:
 * показывает точное количество ресурсов, патронов, жидкостей и статус питания.
 */
public class ArfEnemyInspectHud {
    private static final float CARD_WIDTH = 250f;

    private final ArfUnitHoverHud unitHoverHud;

    private Building hovered = null;
    private Cell<Table> cardCell;
    private Image iconImage;
    private Label titleLabel;
    private Label subLabel;
    private Table contentTable;

    private Building lastBuiltFor = null;
    private long lastSignature = Long.MIN_VALUE;
    private float refreshTimer = 0f;
    private float currentPadRight = 14f;

    public ArfEnemyInspectHud(ArfUnitHoverHud unitHoverHud) {
        this.unitHoverHud = unitHoverHud;
    }

    public void reset() {
        hovered = null;
        lastBuiltFor = null;
        lastSignature = Long.MIN_VALUE;
        refreshTimer = 0f;
    }

    public void build(Group parent) {
        parent.fill(root -> {
            root.name = "client-arf-enemy-inspect";
            root.right().center();
            root.touchable = Touchable.disabled;
            root.visible(() -> ArfSettings.showEnemyInspectHud
                && Vars.state.isGame()
                && Vars.ui.hudfrag.shown
                && hovered != null
                && hovered.isValid());

            cardCell = root.table(Styles.black6, card -> {
                card.margin(8f);
                card.defaults().left();

                // Шапка: иконка блока + название + команда и координаты
                card.table(hdr -> {
                    iconImage = new Image();
                    iconImage.setScaling(Scaling.fit);
                    hdr.add(iconImage).size(30f).padRight(8f);
                    hdr.table(info -> {
                        titleLabel = info.add("").left().get();
                        info.row();
                        subLabel = info.add("").left().get();
                        subLabel.setFontScale(0.82f);
                    }).left().growX();
                }).width(CARD_WIDTH).padBottom(6f).row();

                // Полоса HP
                Bar hpBar = new Bar(
                    () -> {
                        Building b = hovered;
                        if (b == null) return "HP: 0";
                        int pct = Mathf.round(Mathf.clamp(b.health / Math.max(1f, b.maxHealth)) * 100f);
                        return "HP: " + ArfUtils.formatCompact(Math.max(0f, b.health))
                            + " / " + ArfUtils.formatCompact(b.maxHealth) + " (" + pct + "%)";
                    },
                    () -> {
                        Building b = hovered;
                        if (b == null) return Pal.heal;
                        float frac = Mathf.clamp(b.health / Math.max(1f, b.maxHealth));
                        return frac > 0.55f ? Pal.heal : (frac > 0.25f ? Pal.accent : Pal.remove);
                    },
                    () -> {
                        Building b = hovered;
                        return b == null ? 0f : Mathf.clamp(b.health / Math.max(1f, b.maxHealth));
                    }
                );
                card.add(hpBar).width(CARD_WIDTH).height(19f).padBottom(6f).row();

                // Динамический блок ресурсов / патронов / жидкостей / энергии
                contentTable = card.table().width(CARD_WIDTH).left().get();
            }).right().padRight(14f);

            root.update(this::updateHover);
        });
    }

    private void updateHover() {
        if (!ArfSettings.showEnemyInspectHud || !Vars.state.isGame() || Vars.world == null || Vars.player == null || Core.scene == null) {
            hovered = null;
            return;
        }
        if (Core.scene.hasDialog() || Core.scene.hasMouse()) {
            hovered = null;
            return;
        }

        int tx = World.toTile(Core.input.mouseWorldX());
        int ty = World.toTile(Core.input.mouseWorldY());
        Building b = Vars.world.build(tx, ty);

        if (!isInspectableEnemy(b)) {
            hovered = null;
            return;
        }

        hovered = b;

        // Если справа одновременно видна карточка наведения на юнита — сдвигаем карточку здания левее, чтобы не перекрывались
        if (cardCell != null) {
            float desiredPad = (unitHoverHud != null && unitHoverHud.isHovered()) ? 264f : 14f;
            if (Math.abs(currentPadRight - desiredPad) > 1f) {
                currentPadRight = desiredPad;
                cardCell.padRight(desiredPad);
                if (cardCell.getTable() != null) {
                    cardCell.getTable().invalidateHierarchy();
                }
            }
        }

        // Обновляем шапку
        if (b.block != null && b.block.uiIcon != null) {
            iconImage.setDrawable(b.block.uiIcon);
        }
        String hex = b.team != null ? b.team.color.toString() : "ff5555";
        String bName = b.block != null ? b.block.localizedName : "Постройка";
        titleLabel.setText("[#" + hex + "]" + bName);

        String kind = getBuildingKind(b);
        String teamName = b.team != null ? b.team.localized() : "Враг";
        subLabel.setText("[lightgray]" + teamName + " · " + kind + " (" + b.tileX() + ", " + b.tileY() + ")");

        // Обновляем содержимое при смене здания или раз в ~8 тиков при изменении ресурсов
        refreshTimer += Time.delta;
        boolean targetChanged = (b != lastBuiltFor);
        if (!targetChanged && refreshTimer < 8f) return;
        refreshTimer = 0f;

        long sig = computeSignature(b);
        if (!targetChanged && sig == lastSignature) return;

        lastBuiltFor = b;
        lastSignature = sig;
        rebuildContent(b);
    }

    private static boolean isInspectableEnemy(Building b) {
        if (b == null || !b.isValid() || b.block == null) return false;
        if (Vars.player == null || b.team == Vars.player.team()) return false;
        if (b.inFogTo(Vars.player.team())) return false;

        if (b instanceof CoreBlock.CoreBuild) return true;
        if (b instanceof StorageBlock.StorageBuild) return true;
        if (b instanceof BaseTurret.BaseTurretBuild) return true;
        if (b instanceof LiquidRouter.LiquidRouterBuild && b.block.liquidCapacity >= 200f) return true;
        return false;
    }

    private static String getBuildingKind(Building b) {
        if (b instanceof CoreBlock.CoreBuild) return "[accent]Ядро[lightgray]";
        if (b instanceof StorageBlock.StorageBuild sb) {
            return sb.linkedCore != null ? "[accent]Хранилище (ядро)[lightgray]" : "[accent]Хранилище[lightgray]";
        }
        if (b instanceof BaseTurret.BaseTurretBuild) return "[coral]Турель[lightgray]";
        if (b instanceof LiquidRouter.LiquidRouterBuild) return "[sky]Резервуар[lightgray]";
        return "Враг";
    }

    private static long computeSignature(Building b) {
        long h = b.id * 31L;
        if (b instanceof CoreBlock.CoreBuild core) {
            h = mixItems(h, core.items);
            h = h * 31L + core.storageCapacity;
        } else if (b instanceof StorageBlock.StorageBuild sb) {
            ItemModule im = (sb.linkedCore != null && sb.linkedCore.items != null) ? sb.linkedCore.items : sb.items;
            h = mixItems(h, im);
            h = h * 31L + (sb.linkedCore != null ? 1 : 0);
        } else if (b instanceof BaseTurret.BaseTurretBuild) {
            if (b instanceof Turret.TurretBuild tb) {
                h = h * 31L + tb.totalAmmo;
                if (tb.ammo != null) {
                    h = h * 31L + tb.ammo.size;
                    for (int i = 0; i < tb.ammo.size; i++) {
                        Turret.AmmoEntry e = tb.ammo.get(i);
                        if (e != null) {
                            h = h * 31L + e.amount;
                            if (e instanceof ItemTurret.ItemEntry ie && ie.item != null) {
                                h = h * 31L + ie.item.id;
                            }
                        }
                    }
                }
            }
            h = mixLiquids(h, b);
            h = mixItems(h, b.items);
            if (b.power != null) {
                h = h * 31L + Math.round(b.power.status * 100f);
            }
        } else if (b instanceof LiquidRouter.LiquidRouterBuild) {
            h = mixLiquids(h, b);
        }
        return h;
    }

    private static long mixItems(long h, ItemModule items) {
        if (items == null) return h;
        final long[] acc = {h * 31L + items.total()};
        items.each((item, amount) -> {
            if (item != null && amount > 0) {
                acc[0] = acc[0] * 31L + (item.id * 1000003L + amount);
            }
        });
        return acc[0];
    }

    private static long mixLiquids(long h, Building b) {
        if (b.liquids == null || !b.block.hasLiquids) return h;
        final long[] acc = {h};
        b.liquids.each((liq, amt) -> {
            if (liq != null && amt > 0.05f) {
                acc[0] = acc[0] * 31L + (liq.id * 100003L + Math.round(amt * 10f));
            }
        });
        return acc[0];
    }

    private void rebuildContent(Building b) {
        contentTable.clear();
        contentTable.defaults().left();

        if (b instanceof CoreBlock.CoreBuild core) {
            buildItemStorageSection(core.items, core.storageCapacity, false);
        } else if (b instanceof StorageBlock.StorageBuild sb) {
            boolean linked = sb.linkedCore != null && sb.linkedCore.items != null;
            ItemModule im = linked ? sb.linkedCore.items : sb.items;
            int cap = linked && sb.linkedCore instanceof CoreBlock.CoreBuild cb
                ? cb.storageCapacity
                : sb.block.itemCapacity;
            buildItemStorageSection(im, cap, linked);
        } else if (b instanceof BaseTurret.BaseTurretBuild) {
            buildTurretSection(b);
        } else if (b instanceof LiquidRouter.LiquidRouterBuild) {
            buildLiquidsSection(b, true);
        }
    }

    private void buildItemStorageSection(ItemModule items, int capacity, boolean linkedToCore) {
        if (linkedToCore) {
            Label lnk = contentTable.add("[accent]Подключено к вражескому ядру").left().padBottom(3f).get();
            lnk.setFontScale(0.82f);
            contentTable.row();
        }

        int total = items != null ? items.total() : 0;
        Label sum = contentTable.add("[lightgray]Всего: [white]" + ArfUtils.formatCompact(total)
            + "  [lightgray]|  Лимит: [accent]" + ArfUtils.formatCompact(capacity)).left().padBottom(5f).get();
        sum.setFontScale(0.84f);
        contentTable.row();

        if (items == null || total <= 0) {
            Label empty = contentTable.add("[lightgray]Ресурсов нет (пусто)").left().get();
            empty.setFontScale(0.86f);
            contentTable.row();
            return;
        }

        // Собираем ненулевые ресурсы и сортируем по убыванию количества
        Seq<Item> list = new Seq<>();
        items.each((item, amount) -> {
            if (item != null && amount > 0) list.add(item);
        });
        list.sort((a, c) -> Integer.compare(items.get(c), items.get(a)));

        contentTable.table(grid -> {
            grid.left();
            int col = 0;
            for (int i = 0; i < list.size; i++) {
                Item item = list.get(i);
                int amt = items.get(item);
                String color = (capacity > 0 && amt >= capacity * 0.9f) ? "[lime]" : "[white]";

                grid.table(cell -> {
                    cell.left();
                    Image ic = new Image(item.uiIcon);
                    ic.setScaling(Scaling.fit);
                    cell.add(ic).size(17f).padRight(4f);
                    Label val = cell.add(color + ArfUtils.formatCompact(amt)).left().get();
                    val.setFontScale(0.86f);
                }).width(80f).left().padRight(3f).padBottom(3f);

                col++;
                if (col >= 3) {
                    col = 0;
                    grid.row();
                }
            }
        }).left().growX().row();
    }

    private void buildTurretSection(Building b) {
        boolean anyInfo = false;

        if (b instanceof Turret.TurretBuild tb && b.block instanceof Turret turretBlock) {
            boolean isLiquidTurret = b instanceof LiquidTurret.LiquidTurretBuild;

            // 1. Патроны (ItemTurret и другие турели с maxAmmo > 0)
            if (!isLiquidTurret && turretBlock.maxAmmo > 0) {
                anyInfo = true;
                int totalAmmo = Math.max(0, tb.totalAmmo);
                int maxAmmo = Math.max(1, turretBlock.maxAmmo);
                float frac = Mathf.clamp((float) totalAmmo / maxAmmo);
                int pct = Mathf.round(frac * 100f);

                final String barText = totalAmmo > 0
                    ? "Боезапас: " + totalAmmo + " / " + maxAmmo + " (" + pct + "%)"
                    : "Нет патронов (0 / " + maxAmmo + ")";
                final Color barColor = totalAmmo <= 0 ? Pal.remove : (frac > 0.35f ? Pal.ammo : Pal.accent);
                final float barFrac = frac;

                contentTable.add(new Bar(() -> barText, () -> barColor, () -> barFrac))
                    .width(CARD_WIDTH).height(18f).padBottom(5f).row();

                // Разбивка по видам патронов (ItemTurret.ItemEntry)
                if (tb.ammo != null && !tb.ammo.isEmpty()) {
                    ObjectIntMap<Item> byItem = new ObjectIntMap<>();
                    Seq<Item> order = new Seq<>();
                    int otherAmmo = 0;

                    for (int i = 0; i < tb.ammo.size; i++) {
                        Turret.AmmoEntry entry = tb.ammo.get(i);
                        if (entry == null || entry.amount <= 0) continue;
                        if (entry instanceof ItemTurret.ItemEntry ie && ie.item != null) {
                            if (!byItem.containsKey(ie.item)) order.add(ie.item);
                            byItem.increment(ie.item, 0, entry.amount);
                        } else {
                            otherAmmo += entry.amount;
                        }
                    }

                    ItemTurret it = (b.block instanceof ItemTurret itemT) ? itemT : null;
                    int perShot = Math.max(1, turretBlock.ammoPerShot);

                    for (int i = 0; i < order.size; i++) {
                        Item item = order.get(i);
                        int ammoPts = byItem.get(item, 0);
                        float mult = 1f;
                        if (it != null && it.ammoTypes != null) {
                            BulletType bt = it.ammoTypes.get(item);
                            if (bt != null && bt.ammoMultiplier > 0f) mult = bt.ammoMultiplier;
                        }
                        int approxItems = Math.max(1, Math.round(ammoPts / mult));
                        int shots = ammoPts / perShot;
                        String itemStr = (Math.abs(mult - 1f) < 0.01f ? "" : "~") + approxItems + " шт.";

                        contentTable.table(row -> {
                            row.left();
                            Image ic = new Image(item.uiIcon);
                            ic.setScaling(Scaling.fit);
                            row.add(ic).size(18f).padRight(5f);
                            Label lbl = row.add("[white]" + item.localizedName + ": [accent]" + itemStr
                                + " [lightgray](" + shots + " выстр.)").left().get();
                            lbl.setFontScale(0.84f);
                        }).left().padBottom(3f).row();
                    }

                    if (otherAmmo > 0) {
                        int shots = otherAmmo / perShot;
                        Label lbl = contentTable.add("[accent]Заряд: " + otherAmmo
                            + " [lightgray](" + shots + " выстр.)").left().padBottom(3f).get();
                        lbl.setFontScale(0.84f);
                        contentTable.row();
                    }
                }
            }
        }

        // 2. Жидкости (жидкостные турели и охлаждение водой/криожидкостью)
        if (b.liquids != null && b.block.hasLiquids) {
            boolean showEmpty = (b instanceof LiquidTurret.LiquidTurretBuild);
            if (buildLiquidsSection(b, showEmpty)) {
                anyInfo = true;
            }
        }

        // 3. Предметы напрямую в инвентаре турели (если есть)
        if (b.items != null && b.items.total() > 0) {
            anyInfo = true;
            buildItemStorageSection(b.items, b.block.itemCapacity, false);
        }

        // 4. Энергия (энергетические / лазерные / потребляющие питание турели)
        if (b.power != null && b.block.consPower != null) {
            anyInfo = true;
            float pStatus = Mathf.clamp(b.power.status);
            int pPct = Mathf.round(pStatus * 100f);
            final String pText = pPct > 0 ? "Энергия: " + pPct + "%" : "Нет энергии (0%)";
            final Color pColor = pPct <= 0 ? Pal.remove : (pPct >= 95 ? Pal.powerBar : Pal.accent);
            final float pFrac = pStatus;

            contentTable.add(new Bar(() -> pText, () -> pColor, () -> pFrac))
                .width(CARD_WIDTH).height(17f).padTop(2f).row();
        }

        if (!anyInfo) {
            Label none = contentTable.add("[lightgray]Нет данных о ресурсах").left().get();
            none.setFontScale(0.84f);
            contentTable.row();
        }
    }

    private boolean buildLiquidsSection(Building b, boolean showIfEmpty) {
        if (b.liquids == null || !b.block.hasLiquids) return false;

        Seq<Liquid> liqs = new Seq<>();
        b.liquids.each((liq, amt) -> {
            if (liq != null && amt > 0.05f) liqs.add(liq);
        });
        float cap = Math.max(1f, b.block.liquidCapacity);

        if (liqs.isEmpty()) {
            if (!showIfEmpty) return false;
            Label empty = contentTable.add("[scarlet]Жидкость: 0 / " + ArfUtils.formatCompact(cap)).left().padBottom(3f).get();
            empty.setFontScale(0.84f);
            contentTable.row();
            return true;
        }

        liqs.sort((a, c) -> Float.compare(b.liquids.get(c), b.liquids.get(a)));
        for (int i = 0; i < liqs.size; i++) {
            Liquid liq = liqs.get(i);
            float amt = b.liquids.get(liq);
            contentTable.table(row -> {
                row.left();
                Image ic = new Image(liq.uiIcon);
                ic.setScaling(Scaling.fit);
                row.add(ic).size(18f).padRight(5f);
                Label lbl = row.add("[white]" + liq.localizedName + ": [sky]"
                    + ArfUtils.formatCompact(amt) + " [lightgray]/ " + ArfUtils.formatCompact(cap)).left().get();
                lbl.setFontScale(0.84f);
            }).left().padBottom(3f).row();
        }
        return true;
    }
}
