package clientarf.features;

import arc.Core;
import arc.graphics.Color;
import arc.graphics.g2d.Draw;
import arc.graphics.g2d.Font;
import arc.graphics.g2d.Lines;
import arc.input.KeyCode;
import arc.math.Mathf;
import arc.struct.IntSet;
import arc.struct.Seq;
import arc.util.Align;
import arc.util.Time;
import clientarf.core.ArfSettings;
import clientarf.core.ArfUtils;
import mindustry.Vars;
import mindustry.entities.bullet.BulletType;
import mindustry.gen.Building;
import mindustry.gen.Call;
import mindustry.gen.Unit;
import mindustry.graphics.Drawf;
import mindustry.graphics.Layer;
import mindustry.graphics.Pal;
import mindustry.type.Item;
import mindustry.type.ItemStack;
import mindustry.ui.Fonts;
import mindustry.world.Block;
import mindustry.world.blocks.defense.BuildTurret;
import mindustry.world.blocks.defense.ForceProjector;
import mindustry.world.blocks.defense.MendProjector;
import mindustry.world.blocks.defense.OverdriveProjector;
import mindustry.world.blocks.defense.Radar;
import mindustry.world.blocks.defense.RegenProjector;
import mindustry.world.blocks.defense.turrets.BaseTurret;
import mindustry.world.blocks.defense.turrets.ItemTurret;
import mindustry.world.blocks.distribution.MassDriver;
import mindustry.world.blocks.payloads.PayloadMassDriver;
import mindustry.world.blocks.power.NuclearReactor;
import mindustry.world.blocks.power.PowerGenerator;
import mindustry.world.blocks.production.GenericCrafter;
import mindustry.world.blocks.production.Separator;
import mindustry.world.blocks.storage.CoreBlock;
import mindustry.world.blocks.storage.StorageBlock;
import mindustry.world.blocks.units.UnitAssembler;
import mindustry.world.blocks.units.UnitBlock;
import mindustry.world.consumers.Consume;
import mindustry.world.consumers.ConsumeItemDynamic;
import mindustry.world.consumers.ConsumeItemFilter;
import mindustry.world.consumers.ConsumeItems;

/**
 * Умный автоперенос ресурсов Client-Arf:
 * - Настраиваемое число взаимодействий за цикл и задержка;
 * - Фильтр по категориям построек (турели, заводы, генераторы, проекторы, юниты, катапульты);
 * - Интерактивный выбор конкретных построек на карте;
 * - Режим Tower Defense: перекидывает из хранилища в ядро ресурс, которого в хранилище больше, а в ядре меньше.
 */
public final class ArfAutoTransfer {
    private static final Seq<Building> nearbyBuilds = new Seq<>(false);
    private static final Seq<Building> containers = new Seq<>(false);
    private static final IntSet selectedBuildingPos = new IntSet();

    private static int[] itemNeedCounts = new int[0];
    private static int[] ammoNeedCounts = new int[0];
    private static float[] ammoDpsWeights = new float[0];

    private static float timer = 0f;
    private static boolean pickingOnMap = false;

    private ArfAutoTransfer() {}

    public static void reset() {
        nearbyBuilds.clear();
        containers.clear();
        selectedBuildingPos.clear();
        pickingOnMap = false;
        timer = 0f;
    }

    public static boolean isPickingOnMap() {
        return pickingOnMap;
    }

    public static void startMapPicker() {
        pickingOnMap = true;
        ArfUtils.toast("[accent]Выбор построек: ЛКМ — добавить/убрать | ПКМ или Esc — готово");
    }

    public static void stopMapPicker() {
        if (!pickingOnMap) return;
        pickingOnMap = false;
        ArfUtils.toast("[lime]Выбор завершён. Выбрано построек: " + selectedBuildingPos.size);
    }

    public static void clearSelectedBuildings() {
        selectedBuildingPos.clear();
    }

    public static int getSelectedCount() {
        return selectedBuildingPos.size;
    }

    /** Обрабатывает клики ЛКМ по постройкам на карте в режиме выбора целей автопереноса. */
    public static void updatePicker() {
        if (!pickingOnMap) return;
        if (!Vars.state.isGame() || Vars.player == null) {
            pickingOnMap = false;
            return;
        }

        if (Core.input.keyTap(KeyCode.escape) || Core.input.keyTap(KeyCode.mouseRight)) {
            stopMapPicker();
            return;
        }

        if (Core.input.keyTap(KeyCode.mouseLeft)) {
            if (Core.scene != null && Core.scene.hasMouse()) return;
            float wx = Core.input.mouseWorldX();
            float wy = Core.input.mouseWorldY();
            Building b = Vars.world.buildWorld(wx, wy);
            if (b != null && b.isValid() && b.team == Vars.player.team()) {
                int pos = b.pos();
                if (selectedBuildingPos.contains(pos)) {
                    selectedBuildingPos.remove(pos);
                    ArfUtils.toast("[scarlet]- Убрано: " + b.block.localizedName + " [lightgray](выбрано: " + selectedBuildingPos.size + ")");
                } else {
                    selectedBuildingPos.add(pos);
                    ArfUtils.toast("[lime]+ Выбрано: " + b.block.localizedName + " [lightgray](выбрано: " + selectedBuildingPos.size + ")");
                }
            }
        }
    }

    public static void draw() {
        if (!Vars.state.isGame() || Vars.player == null) return;

        // Подсветка выбранных на карте построек (когда автоперенос включён или идёт выбор)
        if ((ArfSettings.autoTransfer || pickingOnMap) && !selectedBuildingPos.isEmpty()) {
            Draw.z(Layer.overlayUI + 0.02f);
            float pulse = 0.65f + 0.35f * Mathf.absin(Time.globalTime, 5f, 1f);
            IntSet.IntSetIterator it = selectedBuildingPos.iterator();
            while (it.hasNext) {
                int pos = it.next();
                Building b = Vars.world.build(pos);
                if (b == null || !b.isValid() || b.team != Vars.player.team()) continue;
                float rad = b.block.size * Vars.tilesize / 2f + 2f;
                Drawf.select(b.x, b.y, rad, Color.gold.cpy().a(pulse));
            }
        }

        // Подсветка наведённой постройки и подсказка в режиме выбора
        if (pickingOnMap) {
            Draw.z(Layer.overlayUI + 0.05f);
            float wx = Core.input.mouseWorldX();
            float wy = Core.input.mouseWorldY();
            Building hovered = Vars.world.buildWorld(wx, wy);
            if (hovered != null && hovered.isValid() && hovered.team == Vars.player.team()) {
                boolean already = selectedBuildingPos.contains(hovered.pos());
                float rad = hovered.block.size * Vars.tilesize / 2f + 3f;
                Drawf.select(hovered.x, hovered.y, rad, already ? Pal.remove : Pal.heal);
            }

            Font font = Fonts.outline;
            boolean prevInt = font.usesIntegerPositions();
            font.setUseIntegerPositions(false);
            float psx = font.getData().scaleX, psy = font.getData().scaleY;
            font.getData().setScale(0.20f);
            font.setColor(Pal.accent);
            font.draw("ЛКМ: выбрать/убрать (" + selectedBuildingPos.size + ") | ПКМ/Esc: готово",
                wx, wy + 18f, 0f, Align.center, false);
            font.setColor(Color.white);
            font.getData().setScale(psx, psy);
            font.setUseIntegerPositions(prevInt);
            Draw.reset();
            return;
        }

        // Отладочная подсветка целей
        if (!ArfSettings.autoTransfer || !ArfSettings.transferDebug()) return;
        Unit u = Vars.player.unit();
        if (u == null || u.item() == null) return;

        Draw.z(Layer.overlayUI);
        for (int i = 0; i < nearbyBuilds.size; i++) {
            Building b = nearbyBuilds.get(i);
            if (!b.isValid()) continue;
            int accepted = b.acceptStack(u.item(), u.stack.amount, u);
            Drawf.select(b.x, b.y, b.block.size * Vars.tilesize / 2f + 2f,
                accepted >= Mathf.clamp(u.stack.amount, 1, 5) ? Pal.place : Pal.noplace);
        }
        Draw.reset();
    }

    public static void update() {
        updatePicker();

        if (!ArfSettings.autoTransfer || !Vars.state.isGame() || Vars.state.isPaused()) return;
        if (Vars.player == null || Vars.player.dead()) return;
        Unit unit = Vars.player.unit();
        if (unit == null || unit.itemCapacity() <= 0) return;
        if (!ArfUtils.canSendAction()) return;

        float delay = ArfSettings.transferDelayTicks();
        timer += Time.delta;
        if (timer < delay) return;
        timer = 0f;

        int maxActions = ArfSettings.transferActionsPerCycle();

        // 1. Приоритет: режим Tower Defense (Хранилище → Ядро)
        if (ArfSettings.transferTowerDefense()) {
            if (runTowerDefensePass(unit, maxActions, delay)) {
                return;
            }
        }

        // Обычное заполнение зданий недоступно, если карта разрешает сдачу только в ядро
        if (Vars.state.rules.onlyDepositCore) return;

        ensureArrays();
        java.util.Arrays.fill(itemNeedCounts, 0);
        java.util.Arrays.fill(ammoNeedCounts, 0);
        java.util.Arrays.fill(ammoDpsWeights, 0f);

        runTransferPass(unit, maxActions, delay);
    }

    /**
     * Режим Tower Defense: берёт из ближайших автономных хранилищ/контейнеров ресурс,
     * которого в хранилище БОЛЬШЕ, а в ядре МЕНЬШЕ, и сразу переносит его в ядро.
     */
    private static boolean runTowerDefensePass(Unit unit, int maxActions, float delay) {
        var buildTree = Vars.player.team().data().buildingTree;
        if (buildTree == null) return false;

        float range = Vars.itemTransferRange;
        Building core = Vars.player.closestCore();
        if (core == null || !core.isValid() || !Vars.player.within(core, range)) return false;

        nearbyBuilds.clear();
        buildTree.intersect(Vars.player.x - range, Vars.player.y - range, range * 2f, range * 2f, nearbyBuilds);

        containers.clear();
        for (int i = 0; i < nearbyBuilds.size; i++) {
            Building b = nearbyBuilds.get(i);
            if (b == null || !b.isValid() || b.items == null || b.items.total() <= 0) continue;
            if (b instanceof CoreBlock.CoreBuild) continue;
            if (b instanceof StorageBlock.StorageBuild sb && sb.linkedCore == null && Vars.player.within(sb, range)) {
                containers.add(sb);
            }
        }

        int actionsUsed = 0;

        // Если юнит уже держит ресурсы, которые влезают в ядро — сразу сдаём в ядро
        if (unit.stack.amount > 0 && unit.stack.item != null) {
            if (core.acceptStack(unit.stack.item, unit.stack.amount, unit) > 0 && actionsUsed < maxActions && ArfUtils.consumeAction()) {
                Call.transferInventory(Vars.player, core);
                actionsUsed++;
            }
        }

        if (containers.isEmpty()) return actionsUsed > 0;

        // Выбираем лучший ресурс (максимум в хранилище, минимум в ядре)
        Building bestStorage = null;
        Item bestItem = null;
        float bestScore = -1f;
        int bestStorageAmt = 0;
        int bestCoreAmt = Integer.MAX_VALUE;

        Seq<Item> allItems = Vars.content.items();
        for (int c = 0; c < containers.size; c++) {
            Building sb = containers.get(c);
            for (int i = 0; i < allItems.size; i++) {
                Item item = allItems.get(i);
                int inStorage = sb.items.get(item);
                if (inStorage <= 0) continue;
                int inCore = core.items.get(item);
                int coreCap = core.getMaximumAccepted(item);
                if (inCore >= coreCap) continue;

                // Чем больше в хранилище и чем меньше в ядре — тем выше приоритет
                float score = inStorage / (float) (inCore + 10);
                if (score > bestScore + 0.0001f
                    || (Math.abs(score - bestScore) <= 0.0001f && (inStorage > bestStorageAmt || (inStorage == bestStorageAmt && inCore < bestCoreAmt)))) {
                    bestScore = score;
                    bestStorage = sb;
                    bestItem = item;
                    bestStorageAmt = inStorage;
                    bestCoreAmt = inCore;
                }
            }
        }

        if (bestStorage == null || bestItem == null) return actionsUsed > 0;

        // Запрашиваем ресурс из хранилища и через несколько тиков сдаём в ядро
        if (actionsUsed < maxActions && ArfUtils.consumeAction()) {
            Call.requestItem(Vars.player, bestStorage, bestItem, unit.itemCapacity());
            actionsUsed++;

            final Building targetCore = core;
            final Building targetStorage = bestStorage;
            final Item chosenItem = bestItem;
            final int remainingBudget = Math.max(0, maxActions - actionsUsed);
            float stepDelay = Math.max(4f, Math.min(10f, delay * 0.35f));

            Time.run(stepDelay, () -> {
                if (!ArfSettings.autoTransfer || !ArfSettings.transferTowerDefense() || !Vars.state.isGame()) return;
                if (Vars.player == null || Vars.player.dead() || Vars.player.unit() == null) return;
                if (!targetCore.isValid() || !Vars.player.within(targetCore, Vars.itemTransferRange)) return;

                Unit u = Vars.player.unit();
                if (u.stack.amount > 0 && ArfUtils.consumeAction()) {
                    Call.transferInventory(Vars.player, targetCore);
                }

                // Дополнительный забор в этом же цикле, если разрешено больше взаимодействий
                if (remainingBudget >= 2 && targetStorage.isValid()
                    && Vars.player.within(targetStorage, Vars.itemTransferRange)
                    && targetStorage.items.get(chosenItem) > 0
                    && targetCore.items.get(chosenItem) < targetCore.getMaximumAccepted(chosenItem)) {
                    Time.run(4f, () -> {
                        if (!ArfSettings.autoTransfer || !Vars.state.isGame() || Vars.player == null || Vars.player.dead()) return;
                        if (!targetStorage.isValid() || !Vars.player.within(targetStorage, Vars.itemTransferRange)) return;
                        if (ArfUtils.consumeAction()) {
                            Call.requestItem(Vars.player, targetStorage, chosenItem, u.itemCapacity());
                        }
                    });
                }
            });
            return true;
        }

        return actionsUsed > 0;
    }

    private static void ensureArrays() {
        int size = Vars.content.items().size;
        if (itemNeedCounts.length != size) {
            itemNeedCounts = new int[size];
            ammoNeedCounts = new int[size];
            ammoDpsWeights = new float[size];
        }
    }

    private static void runTransferPass(Unit unit, int maxActions, float delay) {
        var buildTree = Vars.player.team().data().buildingTree;
        if (buildTree == null) return;

        float range = Vars.itemTransferRange;
        nearbyBuilds.clear();
        buildTree.intersect(Vars.player.x - range, Vars.player.y - range, range * 2f, range * 2f, nearbyBuilds);

        Building source = ArfSettings.transferFromCores() ? Vars.player.closestCore() : null;
        if (source != null && !Vars.player.within(source, range)) {
            source = null;
        }
        if (source == null && ArfSettings.transferFromContainers()) {
            containers.clear();
            for (int i = 0; i < nearbyBuilds.size; i++) {
                Building b = nearbyBuilds.get(i);
                if (b.block instanceof StorageBlock && b.items != null && b.items.total() > 0 && Vars.player.within(b, range)) {
                    containers.add(b);
                }
            }
            source = containers.min(b -> b.dst2(Vars.player));
        }

        boolean onlySelected = ArfSettings.transferOnlySelected();

        // Фильтруем целевые здания с учётом категорий и ручного выбора на карте (и пропускаем Ядерные реакторы)
        nearbyBuilds.retainAll(b ->
            b != null && b.isValid() && b.items != null
            && !(b instanceof NuclearReactor.NuclearReactorBuild)
            && Vars.player.within(b, range)
            && hasItemConsumer(b)
            && matchesTargetFilter(b, onlySelected)
        );

        if (nearbyBuilds.isEmpty()) return;

        int held = unit.stack.amount;
        Item heldItem = unit.stack.item;

        if (held > 0 && heldItem != null) {
            final int initialHeld = held;
            nearbyBuilds.sort(b -> -b.acceptStack(heldItem, initialHeld, unit));
        }

        int minSourceReserve = (source instanceof CoreBlock.CoreBuild) ? ArfSettings.transferMinCoreItems() : 1;
        int actionsUsed = 0;

        for (int i = 0; i < nearbyBuilds.size; i++) {
            Building b = nearbyBuilds.get(i);

            // 1. Скидываем уже имеющиеся у юнита предметы, если постройка их принимает
            if (held > 0 && heldItem != null && actionsUsed < maxActions && ArfUtils.canSendAction()) {
                int accepted = b.acceptStack(heldItem, held, unit);
                if (accepted >= Math.min(held, 2) && ArfUtils.consumeAction()) {
                    Call.transferInventory(Vars.player, b);
                    held -= Math.min(held, accepted);
                    actionsUsed++;
                }
            }

            // 2. Подсчитываем, какие ресурсы ещё нужны этим постройкам
            if (source != null) {
                tallyNeededItems(b, source, minSourceReserve, unit);
            }
        }

        if (source == null || actionsUsed >= maxActions) return;

        // Выбираем лучший предмет для запроса из источника
        int minTotal = ArfSettings.transferMinAmount();
        int bestItemId = -1;
        int bestCount = 0;
        for (int i = 0; i < itemNeedCounts.length; i++) {
            if (itemNeedCounts[i] > bestCount) {
                bestCount = itemNeedCounts[i];
                bestItemId = i;
            }
        }

        int bestAmmoId = -1;
        float bestAmmoDps = 0f;
        boolean prioritizeAmmo = false;
        for (int i = 0; i < ammoNeedCounts.length; i++) {
            if (ammoNeedCounts[i] >= minTotal && (ammoNeedCounts[i] + 1) * 0.5f > bestCount) {
                prioritizeAmmo = true;
            }
            if (ammoNeedCounts[i] >= minTotal && ammoDpsWeights[i] > bestAmmoDps) {
                bestAmmoDps = ammoDpsWeights[i];
                bestAmmoId = i;
            }
        }

        Item chosen = null;
        if (prioritizeAmmo && bestAmmoId >= 0) {
            chosen = Vars.content.item(bestAmmoId);
        } else if (bestItemId >= 0 && bestCount >= minTotal) {
            chosen = Vars.content.item(bestItemId);
        }

        if (chosen == null) return;

        final Item pendingItem = chosen;
        final Building pendingSource = source;
        final int remainingHeld = held;

        Time.run(Math.max(3f, delay * 0.40f), () -> {
            if (!ArfSettings.autoTransfer || !Vars.state.isGame()) return;
            if (Vars.player == null || Vars.player.dead() || Vars.player.unit() == null) return;
            if (!pendingSource.isValid() || !Vars.player.within(pendingSource, Vars.itemTransferRange)) return;
            if (!ArfUtils.canSendAction()) return;

            Unit u = Vars.player.unit();
            if (remainingHeld > 0 && u.stack.amount > 0 && u.stack.item != pendingItem) {
                if (ArfUtils.consumeAction()) {
                    Call.transferInventory(Vars.player, pendingSource);
                }
            } else if (u.stack.amount < u.itemCapacity() && ArfUtils.consumeAction()) {
                Call.requestItem(Vars.player, pendingSource, pendingItem, u.itemCapacity());
            }
        });
    }

    private static boolean matchesTargetFilter(Building b, boolean onlySelected) {
        if (onlySelected) {
            return selectedBuildingPos.contains(b.pos());
        }
        if (selectedBuildingPos.contains(b.pos())) {
            return true;
        }
        Block blk = b.block;
        if (blk instanceof BaseTurret) return ArfSettings.transferTargetTurrets();
        if (blk instanceof PowerGenerator) return ArfSettings.transferTargetGenerators();
        if (blk instanceof OverdriveProjector || blk instanceof MendProjector
            || blk instanceof ForceProjector || blk instanceof RegenProjector
            || blk instanceof Radar || blk instanceof BuildTurret) {
            return ArfSettings.transferTargetProjectors();
        }
        if (blk instanceof UnitBlock || blk instanceof UnitAssembler) {
            return ArfSettings.transferTargetUnits();
        }
        if (blk instanceof MassDriver || blk instanceof PayloadMassDriver) {
            return ArfSettings.transferTargetDrivers();
        }
        if (blk instanceof GenericCrafter || blk instanceof Separator) {
            return ArfSettings.transferTargetCrafters();
        }
        return ArfSettings.transferTargetCrafters();
    }

    private static boolean hasItemConsumer(Building b) {
        if (b.block instanceof ItemTurret) return true;
        for (Consume c : b.block.consumers) {
            if (c instanceof ConsumeItems || c instanceof ConsumeItemFilter || c instanceof ConsumeItemDynamic) {
                return true;
            }
        }
        return false;
    }

    private static void tallyNeededItems(Building target, Building source, int minReserve, Unit unit) {
        if (target.block instanceof ItemTurret turret) {
            Item bestAmmo = null;
            float bestScore = 0f;
            int bestNeed = 0;

            for (var entry : turret.ammoTypes.entries()) {
                Item item = entry.key;
                BulletType bt = entry.value;
                if (source.items.get(item) <= minReserve) continue;
                int need = target.acceptStack(item, unit.itemCapacity(), unit);
                if (need <= 0) continue;
                float score = (bt.damage + bt.splashDamage) * bt.reloadMultiplier * bt.ammoMultiplier;
                if (score > bestScore) {
                    bestScore = score;
                    bestAmmo = item;
                    bestNeed = need;
                }
            }
            if (bestAmmo != null) {
                ammoNeedCounts[bestAmmo.id] += bestNeed;
                ammoDpsWeights[bestAmmo.id] += bestScore;
            }
            return;
        }

        for (Consume c : target.block.consumers) {
            if (c instanceof ConsumeItems ci) {
                for (ItemStack stack : ci.items) {
                    if (source.items.get(stack.item) <= minReserve) continue;
                    int need = target.acceptStack(stack.item, unit.itemCapacity(), unit);
                    if (need > 0) itemNeedCounts[stack.item.id] += need;
                }
            } else if (c instanceof ConsumeItemDynamic cid) {
                ItemStack[] stacks = cid.items.get(target);
                if (stacks != null) {
                    for (ItemStack stack : stacks) {
                        if (source.items.get(stack.item) <= minReserve) continue;
                        int need = target.acceptStack(stack.item, unit.itemCapacity(), unit);
                        if (need > 0) itemNeedCounts[stack.item.id] += need;
                    }
                }
            } else if (c instanceof ConsumeItemFilter cif) {
                for (int i = 0; i < Vars.content.items().size; i++) {
                    Item item = Vars.content.item(i);
                    if (!cif.filter.get(item) || source.items.get(item) <= minReserve) continue;
                    int need = target.acceptStack(item, unit.itemCapacity(), unit);
                    if (need > 0) itemNeedCounts[item.id] += need;
                }
            }
        }
    }
}
