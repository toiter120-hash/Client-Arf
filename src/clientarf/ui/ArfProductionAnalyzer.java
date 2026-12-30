package clientarf.ui;

import arc.Core;
import arc.graphics.Color;
import arc.graphics.g2d.Draw;
import arc.graphics.g2d.Fill;
import arc.graphics.g2d.Lines;
import arc.input.KeyCode;
import arc.math.Mathf;
import arc.scene.Group;
import arc.scene.event.InputEvent;
import arc.scene.event.InputListener;
import arc.scene.event.Touchable;
import arc.scene.ui.layout.Table;
import arc.struct.IntSet;
import arc.struct.ObjectFloatMap;
import arc.util.Strings;
import arc.util.Time;
import clientarf.core.ArfSettings;
import clientarf.core.ArfUtils;
import mindustry.Vars;
import mindustry.gen.Building;
import mindustry.gen.Icon;
import mindustry.graphics.Layer;
import mindustry.graphics.Pal;
import mindustry.type.Item;
import mindustry.type.ItemStack;
import mindustry.type.Liquid;
import mindustry.type.LiquidStack;
import mindustry.ui.Styles;
import mindustry.world.Tile;
import mindustry.world.blocks.power.PowerGenerator;
import mindustry.world.blocks.production.Drill;
import mindustry.world.blocks.production.GenericCrafter;
import mindustry.world.blocks.production.Pump;
import mindustry.world.consumers.Consume;
import mindustry.world.consumers.ConsumeItems;
import mindustry.world.consumers.ConsumeLiquid;
import mindustry.world.consumers.ConsumeLiquids;
import mindustry.world.consumers.ConsumePower;

/**
 * Анализатор производства в выделенной области карты (по мотивам FD ProductionAnalyzerFrag):
 * Считает входы, выходы и итоговый баланс всех предметов, жидкостей и энергии в секунду.
 */
public class ArfProductionAnalyzer {
    private boolean selecting = false;
    private boolean hasFirstCorner = false;
    private int x1, y1, x2, y2;
    private boolean hasArea = false;

    private boolean windowVisible = false;
    private boolean useRealEfficiency = true;
    private boolean positioned = false;
    private float refreshTimer = 0f;

    private Table window;
    private Table resultsBody;

    public void build(Group parent) {
        window = new Table(Styles.black6);
        window.name = "client-arf-prod-analyzer";
        window.touchable = Touchable.enabled;
        window.margin(6f);
        window.visible(() -> Vars.state.isGame() && Vars.ui.hudfrag.shown && windowVisible);

        window.table(hdr -> {
            hdr.touchable = Touchable.enabled;
            hdr.add("[#7dd3fc]≡ Анализатор производства").left().growX().padRight(8f);

            hdr.button(ArfUtils.fitIcon(Icon.resize), Styles.cleari, 15f, this::startSelection)
                .size(26f).padLeft(2f).tooltip("Выделить новую область (Alt+A)");

            hdr.button(ArfUtils.fitIcon(Icon.refresh), Styles.clearNoneTogglei, 15f, () -> {
                useRealEfficiency = !useRealEfficiency;
                rebuildResults();
            }).checked(b -> useRealEfficiency).size(26f).padLeft(2f)
              .tooltip("Переключить: реальная эффективность / 100% теория");

            hdr.button(ArfUtils.fitIcon(Icon.cancel), Styles.cleari, 15f, () -> {
                windowVisible = false;
                selecting = false;
                hasFirstCorner = false;
            }).size(26f).padLeft(2f).tooltip("Закрыть");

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

        resultsBody = new Table();
        window.pane(resultsBody).width(340f).maxHeight(360f);

        window.update(() -> {
            if (!Vars.state.isGame() || !windowVisible) return;
            refreshTimer += Time.delta;
            if (refreshTimer >= 30f) {
                refreshTimer = 0f;
                rebuildResults();
            }
            if (!positioned) {
                applyPos();
                positioned = true;
            }
            window.pack();
            clampToScreen();
        });

        parent.addChild(window);
        window.pack();
    }

    public void startSelection() {
        if (!Vars.state.isGame()) return;
        selecting = true;
        hasFirstCorner = false;
        windowVisible = true;
        rebuildResults();
        ArfUtils.toast("[#7dd3fc]Анализатор: кликните ЛКМ по 1-му углу области (ПКМ/Esc — отмена)");
    }

    public void reset() {
        selecting = false;
        hasFirstCorner = false;
        hasArea = false;
        windowVisible = false;
    }

    public void update() {
        if (!selecting || !Vars.state.isGame()) return;

        if (Core.input.keyTap(KeyCode.escape) || Core.input.keyTap(KeyCode.mouseRight)) {
            selecting = false;
            hasFirstCorner = false;
            ArfUtils.toast("[lightgray]Выделение области отменено");
            return;
        }

        if (ArfUtils.isTyping() || Core.scene.hasMouse()) return;

        if (Core.input.keyTap(KeyCode.mouseLeft)) {
            Tile t = Vars.world.tileWorld(Core.input.mouseWorldX(), Core.input.mouseWorldY());
            if (t == null) return;
            if (!hasFirstCorner) {
                x1 = t.x;
                y1 = t.y;
                hasFirstCorner = true;
                ArfUtils.toast("[#7dd3fc]Теперь кликните ЛКМ по 2-му углу области");
            } else {
                x2 = t.x;
                y2 = t.y;
                selecting = false;
                hasFirstCorner = false;
                hasArea = true;
                windowVisible = true;
                rebuildResults();
                ArfUtils.toast("[lime]Область проанализирована (" + (Math.abs(x2 - x1) + 1) + "x" + (Math.abs(y2 - y1) + 1) + ")");
            }
        }
    }

    public void draw() {
        if (!Vars.state.isGame()) return;
        if (!selecting && !(windowVisible && hasArea)) return;

        int minX, minY, maxX, maxY;
        if (selecting && hasFirstCorner) {
            int cx = Mathf.round(Core.input.mouseWorldX() / Vars.tilesize);
            int cy = Mathf.round(Core.input.mouseWorldY() / Vars.tilesize);
            minX = Math.min(x1, cx);
            maxX = Math.max(x1, cx);
            minY = Math.min(y1, cy);
            maxY = Math.max(y1, cy);
        } else if (hasArea) {
            minX = Math.min(x1, x2);
            maxX = Math.max(x1, x2);
            minY = Math.min(y1, y2);
            maxY = Math.max(y1, y2);
        } else {
            return;
        }

        float wx = minX * Vars.tilesize - 4f;
        float wy = minY * Vars.tilesize - 4f;
        float w = (maxX - minX + 1) * Vars.tilesize;
        float h = (maxY - minY + 1) * Vars.tilesize;

        Draw.z(Layer.overlayUI);
        Draw.color(Color.valueOf("38bdf8"), 0.12f);
        Fill.rect(wx + w / 2f, wy + h / 2f, w, h);
        Lines.stroke(1.8f, Color.valueOf("38bdf8"));
        Lines.rect(wx, wy, w, h);
        Draw.reset();
    }

    private void rebuildResults() {
        if (resultsBody == null) return;
        resultsBody.clear();

        if (!hasArea || !Vars.state.isGame() || Vars.player == null) {
            resultsBody.add("[lightgray]Нажмите значок выделения или Alt+A,\nчтобы выбрать область на карте.").pad(10f).row();
            return;
        }

        int minX = Math.max(0, Math.min(x1, x2));
        int maxX = Math.min(Vars.world.width() - 1, Math.max(x1, x2));
        int minY = Math.max(0, Math.min(y1, y2));
        int maxY = Math.min(Vars.world.height() - 1, Math.max(y1, y2));

        ObjectFloatMap<Item> itemProd = new ObjectFloatMap<>();
        ObjectFloatMap<Item> itemCons = new ObjectFloatMap<>();
        ObjectFloatMap<Liquid> liqProd = new ObjectFloatMap<>();
        ObjectFloatMap<Liquid> liqCons = new ObjectFloatMap<>();

        float powerGen = 0f;
        float powerUse = 0f;
        int buildsCount = 0;

        IntSet seenBuildings = new IntSet();

        for (int tx = minX; tx <= maxX; tx++) {
            for (int ty = minY; ty <= maxY; ty++) {
                Tile t = Vars.world.tile(tx, ty);
                if (t == null || t.build == null) continue;
                Building b = t.build;
                if (b.team != Vars.player.team() || !seenBuildings.add(b.id)) continue;
                buildsCount++;

                float eff = useRealEfficiency ? b.efficiencyScale() : 1f;

                // Выработка: заводы (GenericCrafter)
                if (b.block instanceof GenericCrafter gc && gc.craftTime > 0f) {
                    float cyclesPerSec = (60f / gc.craftTime) * eff;
                    if (gc.outputItem != null) {
                        itemProd.increment(gc.outputItem.item, 0f, gc.outputItem.amount * cyclesPerSec);
                    }
                    if (gc.outputItems != null) {
                        for (ItemStack s : gc.outputItems) {
                            itemProd.increment(s.item, 0f, s.amount * cyclesPerSec);
                        }
                    }
                    if (gc.outputLiquid != null) {
                        liqProd.increment(gc.outputLiquid.liquid, 0f, gc.outputLiquid.amount * 60f * eff);
                    }
                    if (gc.outputLiquids != null) {
                        for (LiquidStack s : gc.outputLiquids) {
                            liqProd.increment(s.liquid, 0f, s.amount * 60f * eff);
                        }
                    }
                }

                // Выработка: буры (Drill)
                if (b instanceof Drill.DrillBuild db && db.dominantItem != null && db.dominantItems > 0) {
                    Drill d = (Drill) db.block;
                    float drillTime = d.getDrillTime(db.dominantItem);
                    if (drillTime > 0f) {
                        float basePerSec = (60f / drillTime) * db.dominantItems;
                        float boost = (useRealEfficiency && db.liquids != null && db.liquids.currentAmount() > 0.01f)
                            ? d.liquidBoostIntensity * d.liquidBoostIntensity : 1f;
                        itemProd.increment(db.dominantItem, 0f, basePerSec * boost * eff);
                    }
                }

                // Выработка: насосы (Pump)
                if (b instanceof Pump.PumpBuild pb && pb.liquidDrop != null) {
                    Pump p = (Pump) pb.block;
                    liqProd.increment(pb.liquidDrop, 0f, p.pumpAmount * pb.amount * 60f * eff);
                }

                // Выработка энергии (PowerGenerator)
                if (b.block instanceof PowerGenerator pg) {
                    powerGen += pg.powerProduction * 60f * (useRealEfficiency ? b.efficiency : 1f);
                }

                // Потребители (предметы, жидкости, энергия)
                float craftTime = (b.block instanceof GenericCrafter gc && gc.craftTime > 0f) ? gc.craftTime : 60f;
                for (Consume c : b.block.consumers) {
                    if (c instanceof ConsumeItems ci) {
                        float mul = (60f / craftTime) * eff;
                        for (ItemStack s : ci.items) {
                            itemCons.increment(s.item, 0f, s.amount * mul);
                        }
                    } else if (c instanceof ConsumeLiquid cl) {
                        liqCons.increment(cl.liquid, 0f, cl.amount * 60f * eff);
                    } else if (c instanceof ConsumeLiquids cls) {
                        for (LiquidStack s : cls.liquids) {
                            liqCons.increment(s.liquid, 0f, s.amount * 60f * eff);
                        }
                    } else if (c instanceof ConsumePower cp) {
                        powerUse += cp.usage * 60f * (useRealEfficiency ? Math.min(1f, b.efficiency) : 1f);
                    }
                }
            }
        }

        // Заголовок режима и статистики
        resultsBody.add("[lightgray]Режим: [accent]" + (useRealEfficiency ? "Реальная эфф." : "Теория 100%")
            + " [lightgray]| Блоков: [white]" + buildsCount).left().padBottom(4f).row();

        float netPower = powerGen - powerUse;
        String pCol = netPower >= 0f ? "[lime]+" : "[scarlet]";
        resultsBody.add("[#facc15]Энергия: [lime]+" + Strings.fixed(powerGen, 0)
            + " [scarlet]-" + Strings.fixed(powerUse, 0)
            + " [white]= " + pCol + Strings.fixed(netPower, 0) + "/с").left().padBottom(6f).row();

        // Предметы
        boolean anyItem = false;
        for (Item item : Vars.content.items()) {
            float p = itemProd.get(item, 0f);
            float c = itemCons.get(item, 0f);
            if (p < 0.01f && c < 0.01f) continue;
            if (!anyItem) {
                resultsBody.add("[accent]Предметы (/с):").left().padBottom(2f).row();
                anyItem = true;
            }
            addResourceRow(item.uiIcon, item.localizedName, p, c);
        }

        // Жидкости
        boolean anyLiq = false;
        for (Liquid liq : Vars.content.liquids()) {
            float p = liqProd.get(liq, 0f);
            float c = liqCons.get(liq, 0f);
            if (p < 0.05f && c < 0.05f) continue;
            if (!anyLiq) {
                resultsBody.add("[accent]Жидкости (/с):").left().padTop(6f).padBottom(2f).row();
                anyLiq = true;
            }
            addResourceRow(liq.uiIcon, liq.localizedName, p, c);
        }

        if (!anyItem && !anyLiq && powerGen == 0f && powerUse == 0f) {
            resultsBody.add("[lightgray]В выбранной области нет производственных блоков.").pad(8f).row();
        }
    }

    private void addResourceRow(arc.graphics.g2d.TextureRegion icon, String name, float prod, float cons) {
        float net = prod - cons;
        String netColor = net > 0.01f ? "[lime]+" : (net < -0.01f ? "[scarlet]" : "[lightgray]");
        resultsBody.table(Styles.black5, row -> {
            row.margin(3f);
            row.image(icon).size(18f).padRight(5f);
            row.add(name).left().width(108f).ellipsis(true);
            row.add("[lime]+" + Strings.fixed(prod, 1)).right().width(56f);
            row.add("[scarlet]-" + Strings.fixed(cons, 1)).right().width(56f);
            row.add(netColor + Strings.fixed(net, 1)).right().width(64f);
        }).growX().padBottom(2f).row();
    }

    private void applyPos() {
        window.pack();
        float sx = ArfSettings.getFloat("prodhud-x", -1f);
        float sy = ArfSettings.getFloat("prodhud-y", -1f);
        if (sx >= 0f && sy >= 0f) {
            window.setPosition(sx, sy);
        } else if (Core.scene != null) {
            window.setPosition(Core.scene.getWidth() - window.getWidth() - 16f, Core.scene.getHeight() * 0.35f);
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
        ArfSettings.put("prodhud-x", window.x);
        ArfSettings.put("prodhud-y", window.y);
    }
}
