package clientarf.features;

import arc.math.Mathf;
import arc.struct.Seq;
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
import mindustry.world.blocks.defense.turrets.ItemTurret;
import mindustry.world.blocks.power.NuclearReactor;
import mindustry.world.blocks.storage.CoreBlock;
import mindustry.world.blocks.storage.StorageBlock;
import mindustry.world.consumers.Consume;
import mindustry.world.consumers.ConsumeItemDynamic;
import mindustry.world.consumers.ConsumeItemFilter;
import mindustry.world.consumers.ConsumeItems;

/**
 * Smart Auto-Transfer inspired by Foo's Client / Ferlern extended-ui.
 * Automatically picks needed items from nearby cores/containers and deposits them into nearby
 * factories, generators, and turrets (prioritizing high-DPS turret ammo and skipping nuclear reactors).
 */
public final class ArfAutoTransfer {
    private static final Seq<Building> nearbyBuilds = new Seq<>(false);
    private static final Seq<Building> containers = new Seq<>();

    private static int[] itemNeedCounts = new int[0];
    private static int[] ammoNeedCounts = new int[0];
    private static float[] ammoDpsWeights = new float[0];

    private static float timer = 0f;
    private static Item pendingItem = null;
    private static Building pendingSource = null;

    private ArfAutoTransfer() {}

    public static void reset() {
        nearbyBuilds.clear();
        containers.clear();
        pendingItem = null;
        pendingSource = null;
        timer = 0f;
    }

    public static void draw() {
        if (!ArfSettings.autoTransfer || !ArfSettings.transferDebug()) return;
        if (!Vars.state.isGame() || Vars.player == null || Vars.player.unit() == null) return;
        Unit u = Vars.player.unit();
        if (u.item() == null) return;

        arc.graphics.g2d.Draw.z(Layer.overlayUI);
        for (int i = 0; i < nearbyBuilds.size; i++) {
            Building b = nearbyBuilds.get(i);
            if (!b.isValid()) continue;
            int accepted = b.acceptStack(u.item(), u.stack.amount, u);
            Drawf.select(b.x, b.y, b.block.size * Vars.tilesize / 2f + 2f,
                accepted >= Mathf.clamp(u.stack.amount, 1, 5) ? Pal.place : Pal.noplace);
        }
    }

    public static void update() {
        if (!ArfSettings.autoTransfer || !Vars.state.isGame()) return;
        if (Vars.state.rules.onlyDepositCore) return;
        if (Vars.player == null || Vars.player.dead()) return;
        Unit unit = Vars.player.unit();
        if (unit == null || unit.itemCapacity() <= 0) return;
        if (!ArfUtils.canSendAction()) return;

        float delay = ArfSettings.transferDelayTicks();
        timer += Time.delta;
        if (timer < delay) return;
        timer = 0f;

        ensureArrays();
        java.util.Arrays.fill(itemNeedCounts, 0);
        java.util.Arrays.fill(ammoNeedCounts, 0);
        java.util.Arrays.fill(ammoDpsWeights, 0f);

        runTransferPass(unit, delay);
    }

    private static void ensureArrays() {
        int size = Vars.content.items().size;
        if (itemNeedCounts.length != size) {
            itemNeedCounts = new int[size];
            ammoNeedCounts = new int[size];
            ammoDpsWeights = new float[size];
        }
    }

    private static void runTransferPass(Unit unit, float delay) {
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

        // Filter to valid item consumers (excluding Nuclear Reactors for anti-boom safety)
        nearbyBuilds.retainAll(b ->
            b != null && b.isValid() && b.items != null
            && !(b instanceof NuclearReactor.NuclearReactorBuild)
            && Vars.player.within(b, range)
            && hasItemConsumer(b)
        );

        int held = unit.stack.amount;
        Item heldItem = unit.stack.item;

        if (held > 0 && heldItem != null) {
            final int initialHeld = held;
            nearbyBuilds.sort(b -> -b.acceptStack(heldItem, initialHeld, unit));
        }

        int minSourceReserve = (source instanceof CoreBlock.CoreBuild) ? ArfSettings.transferMinCoreItems() : 1;

        for (int i = 0; i < nearbyBuilds.size; i++) {
            Building b = nearbyBuilds.get(i);
            if (!ArfUtils.canSendAction()) break;

            // 1. Deposit currently held items if accepted
            if (held > 0 && heldItem != null) {
                int accepted = b.acceptStack(heldItem, held, unit);
                if (accepted >= Math.min(held, 2) && ArfUtils.consumeAction()) {
                    Call.transferInventory(Vars.player, b);
                    held -= Math.min(held, accepted);
                }
            }

            // 2. Tally what items this building still needs from source
            if (source != null) {
                tallyNeededItems(b, source, minSourceReserve, unit);
            }
        }

        // Pick best item to request from source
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

        pendingItem = chosen;
        pendingSource = source;
        final int remainingHeld = held;

        if (pendingItem != null && pendingSource != null) {
            Time.run(delay * 0.45f, () -> {
                if (!ArfSettings.autoTransfer || !Vars.state.isGame()) return;
                if (Vars.player == null || Vars.player.dead() || Vars.player.unit() == null) return;
                if (pendingItem == null || pendingSource == null || !pendingSource.isValid()) return;
                if (!Vars.player.within(pendingSource, Vars.itemTransferRange) || !ArfUtils.canSendAction()) return;

                Unit u = Vars.player.unit();
                if (remainingHeld > 0 && u.stack.amount > 0 && u.stack.item != pendingItem) {
                    if (ArfUtils.consumeAction()) {
                        Call.transferInventory(Vars.player, pendingSource);
                    }
                } else if (u.stack.amount < u.itemCapacity() && ArfUtils.consumeAction()) {
                    Call.requestItem(Vars.player, pendingSource, pendingItem, u.itemCapacity());
                }
                pendingItem = null;
                pendingSource = null;
            });
        }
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
