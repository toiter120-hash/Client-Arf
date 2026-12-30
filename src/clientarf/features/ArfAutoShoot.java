package clientarf.features;

import arc.Core;
import arc.graphics.Color;
import arc.graphics.g2d.Draw;
import arc.graphics.g2d.Lines;
import arc.input.KeyCode;
import arc.math.Mathf;
import arc.math.geom.Position;
import arc.util.Nullable;
import arc.util.Time;
import clientarf.core.ArfSettings;
import clientarf.core.ArfUtils;
import mindustry.Vars;
import mindustry.entities.Units;
import mindustry.gen.Building;
import mindustry.gen.Entityc;
import mindustry.gen.Healthc;
import mindustry.gen.Mechc;
import mindustry.gen.Teamc;
import mindustry.gen.Unit;
import mindustry.graphics.Drawf;
import mindustry.graphics.Layer;
import mindustry.graphics.Pal;
import mindustry.input.Binding;
import mindustry.world.blocks.defense.turrets.BaseTurret;
import mindustry.world.blocks.power.PowerGenerator;
import mindustry.world.blocks.storage.CoreBlock;

/**
 * Smart Auto-Shoot inspired by AbyssOfStarlight FDAutoShoot:
 * Priority: Manual target (Space + LMB) -> Closest enemy unit -> Damaged ally (if unit heals) ->
 * High-priority enemy blocks (turrets/generators/cores) -> Closest enemy building.
 */
public final class ArfAutoShoot {
    private static @Nullable Entityc manualTarget = null;
    private static @Nullable Position currentTarget = null;
    private static boolean healingMode = false;

    private ArfAutoShoot() {}

    public static void reset() {
        manualTarget = null;
        currentTarget = null;
        healingMode = false;
    }

    public static void update() {
        if (!ArfSettings.autoShoot || !Vars.state.isGame() || Vars.player == null || Vars.player.dead()) {
            currentTarget = null;
            return;
        }

        Unit unit = Vars.player.unit();
        if (unit == null || unit.mounts.length == 0 || unit.mining() || unit.activelyBuilding()) {
            currentTarget = null;
            return;
        }

        // Manual target lock via Space + LMB
        if (!ArfUtils.isTyping() && Core.input.keyDown(KeyCode.space) && Core.input.keyTap(Binding.select)) {
            pickManualTarget(unit);
        }

        if (manualTarget != null && !isValidTarget(manualTarget, unit)) {
            manualTarget = null;
        }

        // Yield to manual LMB shooting when not locking a target
        if (Core.input.keyDown(Binding.select) && !Core.input.keyDown(KeyCode.space)) {
            return;
        }

        // Boosted mechs cannot shoot while flying
        if (unit instanceof Mechc && unit.isFlying()) {
            currentTarget = null;
            Vars.player.shooting = false;
            return;
        }

        float mult = Math.max(0.2f, 1f + ArfSettings.autoShootOverrange() / 100f);
        float range = unit.range() * mult;
        healingMode = false;
        Position target = null;

        // 1. Manual target
        if (manualTarget instanceof Position p && unit.within(p, range)) {
            target = p;
            if (manualTarget instanceof Teamc tc && tc.team() == Vars.player.team()) {
                healingMode = true;
            }
        }

        // 2. Enemy units
        if (target == null && !ArfSettings.autoShootIgnoreUnits()) {
            target = Units.closestEnemy(Vars.player.team(), unit.x, unit.y, range, u -> u.targetable(Vars.player.team()));
        }

        // 3. Heal damaged allied buildings (if unit has healing weapons)
        if (target == null && !ArfSettings.autoShootIgnoreHeal() && unit.type.canHeal) {
            Building damaged = Units.findDamagedTile(Vars.player.team(), unit.x, unit.y);
            if (damaged != null && unit.within(damaged, range)) {
                target = damaged;
                healingMode = true;
            }
        }

        // 4. Enemy buildings (turrets/generators/cores prioritized first)
        if (target == null && !ArfSettings.autoShootIgnoreBlocks()) {
            target = Units.findEnemyTile(Vars.player.team(), unit.x, unit.y, range,
                b -> b.block instanceof BaseTurret || b.block instanceof PowerGenerator || b.block instanceof CoreBlock);
            if (target == null) {
                target = Units.findEnemyTile(Vars.player.team(), unit.x, unit.y, range, b -> true);
            }
        }

        currentTarget = target;
        if (target != null) {
            Vars.player.mouseX = target.getX();
            Vars.player.mouseY = target.getY();
            unit.aim(target.getX(), target.getY());
            Vars.player.shooting = true;
        } else {
            Vars.player.shooting = false;
        }
    }

    private static void pickManualTarget(Unit unit) {
        float wx = Core.input.mouseWorldX();
        float wy = Core.input.mouseWorldY();

        Unit clickedUnit = Units.closestEnemy(Vars.player.team(), wx, wy, 24f, u -> u.targetable(Vars.player.team()));
        if (clickedUnit != null) {
            manualTarget = clickedUnit;
            ArfUtils.toast("[accent]Цель захвачена: " + clickedUnit.type.localizedName);
            return;
        }

        Building clickedBuild = Vars.world.buildWorld(wx, wy);
        if (clickedBuild != null && (clickedBuild.team != Vars.player.team() || (unit.type.canHeal && clickedBuild.damaged()))) {
            manualTarget = clickedBuild;
            ArfUtils.toast("[accent]Цель захвачена: " + clickedBuild.block.localizedName);
            return;
        }

        if (manualTarget != null) {
            manualTarget = null;
            ArfUtils.toast("[lightgray]Ручная цель сброшена");
        }
    }

    private static boolean isValidTarget(Entityc e, Unit shooter) {
        if (!e.isAdded()) return false;
        if (e instanceof Healthc h && h.dead()) return false;
        if (e instanceof Building b && b.team == Vars.player.team() && (!shooter.type.canHeal || !b.damaged())) return false;
        return true;
    }

    public static void draw() {
        if (!ArfSettings.autoShoot || !ArfSettings.autoShootShowAim()) return;
        if (!Vars.state.isGame() || Vars.player == null || Vars.player.dead()) return;
        Unit unit = Vars.player.unit();
        if (unit == null) return;

        Draw.z(Layer.overlayUI);
        float mult = Math.max(0.2f, 1f + ArfSettings.autoShootOverrange() / 100f);
        float range = unit.range() * mult;

        // Subtle weapon range circle
        Drawf.dashCircle(unit.x, unit.y, range, healingMode ? Pal.heal : Pal.accent);

        // Reticle on active target
        if (currentTarget != null) {
            Color c = manualTarget != null ? Color.orange : (healingMode ? Pal.heal : Color.scarlet);
            float tx = currentTarget.getX();
            float ty = currentTarget.getY();
            float rad = 7f + Mathf.absin(Time.globalTime, 4f, 2f);
            Lines.stroke(1.8f, c);
            Lines.poly(tx, ty, 4, rad, Time.globalTime * 2f);
            Lines.stroke(1f, c.cpy().a(0.45f));
            Lines.line(unit.x, unit.y, tx, ty);
        }
        Draw.reset();
    }
}
