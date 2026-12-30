package clientarf.features;

import arc.Core;
import arc.graphics.Color;
import arc.graphics.g2d.Draw;
import arc.graphics.g2d.Font;
import arc.graphics.g2d.Lines;
import arc.math.Mathf;
import arc.math.geom.Geometry;
import arc.math.geom.Intersector;
import arc.math.geom.Rect;
import arc.struct.FloatSeq;
import arc.struct.ObjectMap;
import arc.struct.Seq;
import arc.util.Align;
import arc.util.Interval;
import arc.util.Time;
import arc.util.Tmp;
import clientarf.core.ArfSettings;
import mindustry.Vars;
import mindustry.ai.Pathfinder;
import mindustry.ai.types.LogicAI;
import mindustry.content.Blocks;
import mindustry.game.Team;
import mindustry.gen.BlockUnitUnit;
import mindustry.gen.Building;
import mindustry.gen.Groups;
import mindustry.gen.Tex;
import mindustry.gen.Unit;
import mindustry.graphics.Drawf;
import mindustry.graphics.Layer;
import mindustry.graphics.Pal;
import mindustry.type.UnitType;
import mindustry.type.Weapon;
import mindustry.ui.Fonts;
import mindustry.world.Tile;
import mindustry.world.blocks.defense.ForceProjector;
import mindustry.world.blocks.defense.MendProjector;
import mindustry.world.blocks.defense.OverdriveProjector;
import mindustry.world.blocks.defense.RegenProjector;
import mindustry.world.blocks.defense.turrets.BaseTurret;
import mindustry.world.blocks.defense.turrets.Turret;
import mindustry.world.blocks.distribution.MassDriver;
import mindustry.world.blocks.logic.LogicBlock;
import mindustry.world.blocks.payloads.PayloadMassDriver;
import mindustry.world.blocks.power.PowerGenerator;
import mindustry.world.blocks.production.Drill;
import mindustry.world.blocks.production.GenericCrafter;
import mindustry.world.meta.BlockFlag;

/**
 * World-space overlays inspired by Foo's Client & FD:
 * - Enemy, Ally, and Inverted Turret + Unit ranges
 * - Overdrive / Dome / Force Projector ranges
 * - Mass Driver & Payload Mass Driver animated links
 * - Enemy ground/air spawn paths & drop zone warnings
 * - Player item transfer ring
 * - Block efficiency percentage labels & Unit HP/Shield bars
 * - Base damage/destruction alerts (outside mender coverage)
 */
public final class ArfOverlays {
    public static class BaseAlertEntry {
        public final float x, y;
        public final int tileX, tileY;
        public final boolean destroyed;
        public long lastHitMs;

        public BaseAlertEntry(float x, float y, int tileX, int tileY, boolean destroyed, long timeMs) {
            this.x = x;
            this.y = y;
            this.tileX = tileX;
            this.tileY = tileY;
            this.destroyed = destroyed;
            this.lastHitMs = timeMs;
        }
    }

    private static final Color MASS_GREEN = Color.green.cpy().a(0.75f);
    private static final Color MASS_YELLOW = Color.yellow.cpy().a(0.75f);
    private static final Color MASS_RED = Color.red.cpy().a(0.75f);

    private static final Interval timer = new Interval(4);
    private static final Seq<Tile> spawnGroundTiles = new Seq<>();
    private static final FloatSeq spawnFlyerCoords = new FloatSeq();
    private static final Seq<BaseAlertEntry> baseAlerts = new Seq<>();
    private static final Seq<Tile> tmpTiles = new Seq<>();
    private static final ObjectMap<LogicBlock.LogicBuild, Seq<Unit>> logicUnitGroups = new ObjectMap<>();
    private static final ObjectMap<UnitType, Integer> logicTypeCounts = new ObjectMap<>();

    private ArfOverlays() {}

    public static void clear() {
        spawnGroundTiles.clear();
        spawnFlyerCoords.clear();
        baseAlerts.clear();
        logicUnitGroups.clear();
        logicTypeCounts.clear();
    }

    public static Seq<BaseAlertEntry> getBaseAlerts() {
        return baseAlerts;
    }

    /** Records a base damage or destruction alert if not already covered by an active allied mender. */
    public static void recordBaseAlert(Building build, boolean destroyed) {
        if (!ArfSettings.showBaseAlerts || build == null || Vars.player == null) return;
        if (build.team != Vars.player.team()) return;

        // Ignore minor hits inside an active mend projector unless the block was actually destroyed
        if (!destroyed && isCoveredByMender(build.x, build.y, build.team)) return;

        long now = Time.millis();
        for (int i = 0; i < baseAlerts.size; i++) {
            BaseAlertEntry e = baseAlerts.get(i);
            if (Mathf.within(e.x, e.y, build.x, build.y, Vars.tilesize * 8f)) {
                e.lastHitMs = now;
                return;
            }
        }
        if (baseAlerts.size >= 24) baseAlerts.remove(0);
        baseAlerts.add(new BaseAlertEntry(build.x, build.y, build.tileX(), build.tileY(), destroyed, now));
    }

    private static boolean isCoveredByMender(float wx, float wy, Team team) {
        final boolean[] covered = {false};
        Vars.indexer.eachBlock(team, wx, wy, 120f, b -> b instanceof MendProjector.MendBuild && b.efficiency > 0.1f, b -> {
            MendProjector mp = (MendProjector) b.block;
            if (Mathf.within(b.x, b.y, wx, wy, mp.range)) {
                covered[0] = true;
            }
        });
        return covered[0];
    }

    public static void update() {
        if (!Vars.state.isGame()) return;

        // Expire old base alerts
        long maxAgeMs = ArfSettings.baseAlertDurationSec() * 1000L;
        long now = Time.millis();
        for (int i = baseAlerts.size - 1; i >= 0; i--) {
            if (now - baseAlerts.get(i).lastHitMs > maxAgeMs) {
                baseAlerts.remove(i);
            }
        }
    }

    public static void draw() {
        if (!Vars.state.isGame() || Vars.player == null) return;

        Rect bounds = Core.camera.bounds(Tmp.r3).grow(Vars.tilesize * 4f);
        Draw.z(Layer.overlayUI);

        if (ArfSettings.showSpawnPaths) {
            drawSpawnPaths();
        }

        if (ArfSettings.showEnemyTurrets || ArfSettings.showInvertedTurrets || ArfSettings.showAllyTurrets) {
            drawTurretRanges(bounds);
        }

        drawPlayerControlledTurretRange();
        drawTransferRing();

        if (ArfSettings.showOverdrives) {
            drawOverdrives(bounds);
        }

        if (ArfSettings.showMenderZones) {
            drawMendersAndRegens(bounds);
        }

        if (ArfSettings.showMassDrivers) {
            drawMassDrivers(bounds);
        }

        if (ArfSettings.showLogicUnitLines) {
            drawLogicUnitLines(bounds);
        }

        if (ArfSettings.showBlockEfficiency) {
            drawBlockEfficiency(bounds);
        }

        if (ArfSettings.showUnitBars) {
            drawUnitBars(bounds);
        }

        if (ArfSettings.showBaseAlerts && !baseAlerts.isEmpty()) {
            drawBaseAlerts();
        }

        ArfMarkers.draw();
        Draw.reset();
    }

    private static void drawTurretRanges(Rect bounds) {
        Team myTeam = Vars.player.team();
        Unit playerUnit = Vars.player.unit();
        boolean flying = playerUnit != null && playerUnit.isFlying();
        boolean ignoreFog = ArfSettings.ignoreFogForTurrets();
        boolean showEnemyUnits = ArfSettings.enemyUnitRanges();
        boolean showAllyUnits = ArfSettings.allyUnitRanges();

        boolean drewEnemy = false;
        boolean drewInv = false;
        boolean drewAlly = false;

        // Турели всех активных команд — единые зоны MI2 в контрастных цветах (отличных от ускорителей)
        for (Team team : Team.all) {
            if (!team.active()) continue;
            boolean isAlly = team == myTeam;
            if (isAlly && !ArfSettings.showAllyTurrets) continue;
            if (!isAlly && !ArfSettings.showEnemyTurrets && !ArfSettings.showInvertedTurrets) continue;

            Seq<Building> buildings = team.data().buildings;
            for (int i = 0; i < buildings.size; i++) {
                Building b = buildings.get(i);
                if (!(b instanceof BaseTurret.BaseTurretBuild tb)) continue;

                float range = tb.range();
                if (!bounds.overlaps(b.x - range, b.y - range, range * 2f, range * 2f)) continue;
                if (!isAlly && !ignoreFog && !Vars.fogControl.isDiscovered(myTeam, b.tileX(), b.tileY())) continue;

                boolean canShoot = !(b instanceof Turret.TurretBuild tur) || (tur.hasAmmo() && tur.canConsume());
                if (!canShoot) continue;

                boolean targetAir = true;
                boolean targetGround = true;
                if (b.block instanceof Turret t) {
                    targetAir = t.targetAir;
                    targetGround = t.targetGround;
                }
                if (!targetAir && !targetGround) continue;

                if (isAlly) {
                    ArfZoneRenderer.drawZoneCircle(ArfZoneRenderer.LAYER_ALLY_TURRET, b.x, b.y, range, ArfZoneRenderer.COLOR_ALLY_TURRET);
                    drewAlly = true;
                } else {
                    boolean valid = (flying && targetAir) || (!flying && targetGround);
                    boolean validInv = (!flying && targetAir) || (flying && targetGround);
                    if (valid && ArfSettings.showEnemyTurrets) {
                        ArfZoneRenderer.drawZoneCircle(ArfZoneRenderer.LAYER_ENEMY_TURRET, b.x, b.y, range, ArfZoneRenderer.COLOR_ENEMY_TURRET);
                        drewEnemy = true;
                    } else if (validInv && ArfSettings.showInvertedTurrets) {
                        ArfZoneRenderer.drawZoneCircle(ArfZoneRenderer.LAYER_INV_TURRET, b.x, b.y, range, ArfZoneRenderer.COLOR_INV_TURRET);
                        drewInv = true;
                    }
                }
            }
        }

        // Дальность вооружённых юнитов (в тех же объединённых зонах MI2)
        if ((showEnemyUnits && (ArfSettings.showEnemyTurrets || ArfSettings.showInvertedTurrets))
            || (showAllyUnits && ArfSettings.showAllyTurrets)) {
            final boolean[] flags = {drewEnemy, drewInv, drewAlly};
            Groups.unit.each(u -> {
                if (u == null || u.dead() || u == playerUnit) return;
                boolean isAlly = u.team == myTeam;
                if (isAlly && (!ArfSettings.showAllyTurrets || !showAllyUnits)) return;
                if (!isAlly && (!showEnemyUnits || (!ArfSettings.showEnemyTurrets && !ArfSettings.showInvertedTurrets))) return;

                float range = u.range();
                if (range <= 8f) return;
                if (!bounds.overlaps(u.x - range, u.y - range, range * 2f, range * 2f)) return;
                if (!isAlly && !ignoreFog && !Vars.fogControl.isDiscovered(myTeam, u.tileX(), u.tileY())) return;

                boolean targetAir = false;
                boolean targetGround = false;
                for (int w = 0; w < u.type.weapons.size; w++) {
                    Weapon wp = u.type.weapons.get(w);
                    if (wp.bullet != null) {
                        if (wp.bullet.collidesAir) targetAir = true;
                        if (wp.bullet.collidesGround) targetGround = true;
                    }
                }
                if (!targetAir && !targetGround) return;

                if (isAlly) {
                    ArfZoneRenderer.drawZoneCircle(ArfZoneRenderer.LAYER_ALLY_TURRET, u.x, u.y, range, ArfZoneRenderer.COLOR_ALLY_TURRET);
                    flags[2] = true;
                } else {
                    boolean valid = (flying && targetAir) || (!flying && targetGround);
                    boolean validInv = (!flying && targetAir) || (flying && targetGround);
                    if (valid && ArfSettings.showEnemyTurrets) {
                        ArfZoneRenderer.drawZoneCircle(ArfZoneRenderer.LAYER_ENEMY_TURRET, u.x, u.y, range, ArfZoneRenderer.COLOR_ENEMY_TURRET);
                        flags[0] = true;
                    } else if (validInv && ArfSettings.showInvertedTurrets) {
                        ArfZoneRenderer.drawZoneCircle(ArfZoneRenderer.LAYER_INV_TURRET, u.x, u.y, range, ArfZoneRenderer.COLOR_INV_TURRET);
                        flags[1] = true;
                    }
                }
            });
            drewEnemy = flags[0];
            drewInv = flags[1];
            drewAlly = flags[2];
        }

        float opacity = ArfSettings.zoneOpacity() / 100f;
        float fillA = Mathf.clamp(opacity * 0.55f, 0.04f, 0.35f);
        float borderA = Mathf.clamp(opacity * 3.0f, 0.45f, 0.95f);

        if (drewEnemy) ArfZoneRenderer.applyZonePass(ArfZoneRenderer.LAYER_ENEMY_TURRET, fillA, borderA, ArfZoneRenderer.STYLE_TURRET);
        if (drewInv) ArfZoneRenderer.applyZonePass(ArfZoneRenderer.LAYER_INV_TURRET, fillA * 0.85f, borderA * 0.85f, ArfZoneRenderer.STYLE_TURRET);
        if (drewAlly) ArfZoneRenderer.applyZonePass(ArfZoneRenderer.LAYER_ALLY_TURRET, fillA * 0.8f, borderA * 0.85f, ArfZoneRenderer.STYLE_TURRET);
    }

    private static void drawPlayerControlledTurretRange() {
        if (Vars.player.unit() instanceof BlockUnitUnit bu && bu.tile() instanceof BaseTurret.BaseTurretBuild) {
            Drawf.dashCircle(Vars.player.x, Vars.player.y, Vars.player.unit().range(), Vars.player.team().color);
        }
    }

    private static void drawTransferRing() {
        int opacityPct = ArfSettings.transferRingOpacity();
        if (opacityPct <= 0 || Vars.player.dead()) return;
        float alpha = opacityPct / 100f;
        Lines.stroke(2.5f);
        Draw.color(Pal.gray, alpha);
        Lines.circle(Vars.player.x, Vars.player.y, Vars.itemTransferRange);
        Lines.stroke(1f);
        Draw.color(Vars.player.team().color, alpha);
        Lines.circle(Vars.player.x, Vars.player.y, Vars.itemTransferRange);
        Draw.reset();
    }

    private static void drawOverdrives(Rect bounds) {
        Seq<Building> buildings = Vars.player.team().data().buildings;
        boolean drewOverdrive = false;

        for (int i = 0; i < buildings.size; i++) {
            Building b = buildings.get(i);
            if (b instanceof OverdriveProjector.OverdriveBuild ob) {
                OverdriveProjector op = (OverdriveProjector) ob.block;
                float range = op.range + ob.phaseHeat * op.phaseRangeBoost;
                if (bounds.overlaps(b.x - range, b.y - range, range * 2f, range * 2f)) {
                    // Как в MI2: цвет ускорителя переходит от baseColor к phaseColor и темнеет без питания
                    Color odColor = Tmp.c1.set(op.baseColor).lerp(op.phaseColor, ob.phaseHeat);
                    if (ob.efficiency < 0.99f) {
                        odColor.lerp(Color.darkGray, (1f - ob.efficiency) * 0.65f);
                    }
                    ArfZoneRenderer.drawZoneCircle(ArfZoneRenderer.LAYER_OVERDRIVE, b.x, b.y, range, odColor);
                    drewOverdrive = true;
                }
            }
        }

        if (drewOverdrive) {
            float opacity = ArfSettings.zoneOpacity() / 100f;
            float fillA = Mathf.clamp(opacity * 0.65f, 0.06f, 0.35f);
            float borderA = Mathf.clamp(opacity * 3.4f, 0.55f, 0.98f);
            ArfZoneRenderer.applyZonePass(ArfZoneRenderer.LAYER_OVERDRIVE, fillA, borderA, ArfZoneRenderer.STYLE_OVERDRIVE);
        }
    }

    /** Шейдерные зоны MI2 для ремонтных проекторов (MendProjector, круг) и регенераторов Эрекира (RegenProjector, квадрат). */
    private static void drawMendersAndRegens(Rect bounds) {
        Seq<Building> buildings = Vars.player.team().data().buildings;
        boolean drewMender = false;
        boolean drewRegen = false;

        for (int i = 0; i < buildings.size; i++) {
            Building b = buildings.get(i);
            if (b instanceof MendProjector.MendBuild mb) {
                MendProjector mp = (MendProjector) mb.block;
                float range = mp.range + mb.phaseHeat * mp.phaseRangeBoost;
                if (bounds.overlaps(mb.x - range, mb.y - range, range * 2f, range * 2f)) {
                    Color col = Tmp.c1.set(mp.baseColor).lerp(mp.phaseColor, mb.phaseHeat);
                    if (mb.efficiency < 0.99f) {
                        col.lerp(Color.darkGray, (1f - mb.efficiency) * 0.65f);
                    }
                    ArfZoneRenderer.drawZoneCircle(ArfZoneRenderer.LAYER_MENDER, mb.x, mb.y, range, col);
                    drewMender = true;
                }
            } else if (b instanceof RegenProjector.RegenProjectorBuild rb) {
                RegenProjector rp = (RegenProjector) rb.block;
                float size = rp.range * Vars.tilesize;
                float half = size / 2f;
                if (size > 0f && bounds.overlaps(rb.x - half, rb.y - half, size, size)) {
                    Color col = Tmp.c1.set(rp.baseColor);
                    if (rb.efficiency < 0.99f) {
                        col.lerp(Color.darkGray, (1f - rb.efficiency) * 0.65f);
                    }
                    ArfZoneRenderer.drawZoneRect(ArfZoneRenderer.LAYER_REGEN, rb.x, rb.y, size, col);
                    drewRegen = true;
                }
            }
        }

        float opacity = ArfSettings.zoneOpacity() / 100f;
        float fillA = Mathf.clamp(opacity * 0.60f, 0.05f, 0.35f);
        float borderA = Mathf.clamp(opacity * 3.1f, 0.48f, 0.95f);

        if (drewMender) ArfZoneRenderer.applyZonePass(ArfZoneRenderer.LAYER_MENDER, fillA, borderA, ArfZoneRenderer.STYLE_HEAL);
        if (drewRegen) ArfZoneRenderer.applyZonePass(ArfZoneRenderer.LAYER_REGEN, fillA, borderA, ArfZoneRenderer.STYLE_HEAL);
    }

    /** Цветные линии от логических процессоров к управляемым ими союзным юнитам (LogicAI) с фокусом при наведении. */
    private static void drawLogicUnitLines(Rect bounds) {
        Team myTeam = Vars.player.team();
        logicUnitGroups.clear();

        Groups.unit.each(u -> {
            if (u == null || u.dead() || u.team != myTeam) return;
            if (u.controller() instanceof LogicAI lai && lai.controller instanceof LogicBlock.LogicBuild lb && lb.isValid()) {
                Seq<Unit> list = logicUnitGroups.get(lb);
                if (list == null) {
                    list = new Seq<>(false, 8);
                    logicUnitGroups.put(lb, list);
                }
                list.add(u);
            }
        });

        if (logicUnitGroups.isEmpty()) return;

        // Определяем, наведён ли курсор на процессор или на управляемого им юнита
        float mx = Core.input.mouseWorldX();
        float my = Core.input.mouseWorldY();
        LogicBlock.LogicBuild hoveredProc = null;

        for (var entry : logicUnitGroups.entries()) {
            LogicBlock.LogicBuild lb = entry.key;
            float procRad = lb.block.size * Vars.tilesize * 0.65f;
            if (Mathf.within(mx, my, lb.x, lb.y, procRad)) {
                hoveredProc = lb;
                break;
            }
            Seq<Unit> units = entry.value;
            for (int i = 0; i < units.size; i++) {
                Unit u = units.get(i);
                if (Mathf.within(mx, my, u.x, u.y, Math.max(10f, u.hitSize * 0.9f))) {
                    hoveredProc = lb;
                    break;
                }
            }
            if (hoveredProc != null) break;
        }

        float prevZ = Draw.z();
        Draw.z(Layer.overlayUI + 0.05f);

        Font font = Fonts.outline;
        boolean prevInt = font.usesIntegerPositions();
        font.setUseIntegerPositions(false);
        float prevScaleX = font.getData().scaleX;
        float prevScaleY = font.getData().scaleY;
        font.getData().setScale(0.19f);

        for (var entry : logicUnitGroups.entries()) {
            LogicBlock.LogicBuild lb = entry.key;
            Seq<Unit> units = entry.value;
            boolean isFocused = hoveredProc == lb;
            boolean dimmed = hoveredProc != null && !isFocused;

            float alpha = isFocused ? 0.96f : (dimmed ? 0.20f : 0.78f);
            float stroke = isFocused ? 2.2f : (dimmed ? 1.0f : 1.5f);

            float hue = Math.abs(lb.pos() * 137 + 41) % 360f;
            Color procColor = Tmp.c1.fromHsv(hue, 0.78f, 0.98f);

            boolean procVisible = bounds.contains(lb.x, lb.y);
            if (procVisible) {
                float size = lb.block.size * Vars.tilesize;
                float half = size / 2f;
                Lines.stroke(isFocused ? 2.6f : 1.6f);
                Draw.color(Color.black, alpha * 0.55f);
                Lines.rect(lb.x - half - 2.5f, lb.y - half - 2.5f, size + 5f, size + 5f);
                Draw.color(procColor, alpha);
                Lines.rect(lb.x - half - 2f, lb.y - half - 2f, size + 4f, size + 4f);
            }

            logicTypeCounts.clear();
            for (int i = 0; i < units.size; i++) {
                Unit u = units.get(i);
                logicTypeCounts.put(u.type, logicTypeCounts.get(u.type, 0) + 1);

                boolean unitVisible = bounds.contains(u.x, u.y);
                boolean segVisible = procVisible || unitVisible
                    || Intersector.intersectSegmentRectangle(lb.x, lb.y, u.x, u.y, bounds);

                if (segVisible) {
                    Lines.stroke(stroke + 1.2f);
                    Draw.color(Color.black, alpha * 0.42f);
                    Lines.line(lb.x, lb.y, u.x, u.y);

                    Lines.stroke(stroke);
                    Draw.color(procColor, alpha);
                    Lines.line(lb.x, lb.y, u.x, u.y);

                    // Бегущая стрелка направления от процессора к юниту
                    float prog = ((Time.globalTime * 0.014f) + (Math.abs(u.id) % 100) * 0.07f) % 1f;
                    float ax = Mathf.lerp(lb.x, u.x, prog);
                    float ay = Mathf.lerp(lb.y, u.y, prog);
                    if (bounds.contains(ax, ay)) {
                        float ang = Mathf.angle(u.x - lb.x, u.y - lb.y);
                        float triRad = isFocused ? 4.4f : 3.2f;
                        Draw.color(Color.black, alpha * 0.6f);
                        arc.graphics.g2d.Fill.poly(ax, ay, 3, triRad + 0.9f, ang);
                        Draw.color(procColor, Math.min(1f, alpha + 0.15f));
                        arc.graphics.g2d.Fill.poly(ax, ay, 3, triRad, ang);
                    }
                }

                if (unitVisible) {
                    float ringRad = Math.max(6f, u.hitSize * 0.85f);
                    Lines.stroke(isFocused ? 2.0f : 1.3f);
                    Draw.color(procColor, alpha);
                    Lines.circle(u.x, u.y, ringRad);
                }
            }

            // Компактная подпись над процессором с типами и количеством юнитов
            if (procVisible) {
                StringBuilder sb = new StringBuilder();
                int shownTypes = 0;
                int extraTypes = 0;
                for (var te : logicTypeCounts.entries()) {
                    if (shownTypes < 3) {
                        if (shownTypes > 0) sb.append(", ");
                        sb.append(te.key.localizedName).append(" x").append(te.value);
                        shownTypes++;
                    } else {
                        extraTypes += te.value;
                    }
                }
                if (extraTypes > 0) {
                    sb.append(" (+").append(extraTypes).append(")");
                }
                font.setColor(procColor.r, procColor.g, procColor.b, alpha);
                font.draw(sb.toString(), lb.x, lb.y + lb.block.size * Vars.tilesize * 0.5f + 8f, 0f, Align.center, false);
            }
        }

        font.setColor(Color.white);
        font.getData().setScale(prevScaleX, prevScaleY);
        font.setUseIntegerPositions(prevInt);
        Draw.z(prevZ);
        Draw.reset();
    }

    private static void drawMassDrivers(Rect bounds) {
        float progress = (Time.globalTime % 80f) / 60f;
        float arrowSize = Mathf.clamp(bounds.width / 100f, 8f, 20f);
        Team myTeam = Vars.player.team();

        for (Team team : Team.all) {
            if (!team.active()) continue;
            Seq<Building> buildings = team.data().buildings;
            for (int i = 0; i < buildings.size; i++) {
                Building b = buildings.get(i);
                if (b instanceof MassDriver.MassDriverBuild md) {
                    if (md.link == -1 || !md.isDiscovered(myTeam)) continue;
                    Tile targetTile = Vars.world.tile(md.link);
                    if (targetTile == null || !(targetTile.build instanceof MassDriver.MassDriverBuild to) || to.team != md.team) continue;

                    if (bounds.contains(md.x, md.y) || bounds.contains(to.x, to.y)
                        || Intersector.intersectSegmentRectangle(md.x, md.y, to.x, to.y, bounds)) {
                        MassDriver toBlock = (MassDriver) to.block;
                        Color c = md.efficiency <= 0f ? MASS_RED
                            : (md.state == MassDriver.DriverState.idle && toBlock.itemCapacity - to.items.total() < toBlock.minDistribute ? MASS_YELLOW : MASS_GREEN);
                        Lines.stroke(1.5f, c);
                        Lines.line(md.x, md.y, to.x, to.y);
                        if (progress <= 1f) {
                            float ax = Mathf.lerp(md.x, to.x, progress);
                            float ay = Mathf.lerp(md.y, to.y, progress);
                            if (bounds.contains(ax, ay)) {
                                Tex.logicNode.draw(ax - arrowSize / 2f, ay - arrowSize / 2f,
                                    arrowSize / 2f, arrowSize / 2f, arrowSize, arrowSize, 1f, 1f,
                                    Mathf.angle(to.x - md.x, to.y - md.y));
                            }
                        }
                    }
                } else if (b instanceof PayloadMassDriver.PayloadDriverBuild pmd) {
                    if (pmd.link == -1 || !pmd.isDiscovered(myTeam)) continue;
                    Tile targetTile = Vars.world.tile(pmd.link);
                    if (targetTile == null || !(targetTile.build instanceof PayloadMassDriver.PayloadDriverBuild to) || to.team != pmd.team) continue;

                    if (bounds.contains(pmd.x, pmd.y) || bounds.contains(to.x, to.y)
                        || Intersector.intersectSegmentRectangle(pmd.x, pmd.y, to.x, to.y, bounds)) {
                        Lines.stroke(1.5f, to.state == PayloadMassDriver.PayloadDriverState.idle ? MASS_YELLOW : MASS_GREEN);
                        Lines.line(pmd.x, pmd.y, to.x, to.y);
                        if (progress <= 1f) {
                            float ax = Mathf.lerp(pmd.x, to.x, progress);
                            float ay = Mathf.lerp(pmd.y, to.y, progress);
                            if (bounds.contains(ax, ay)) {
                                Tex.logicNode.draw(ax - arrowSize / 2f, ay - arrowSize / 2f,
                                    arrowSize / 2f, arrowSize / 2f, arrowSize, arrowSize, 1f, 1f,
                                    Mathf.angle(to.x - pmd.x, to.y - pmd.y));
                            }
                        }
                    }
                }
            }
        }
        Draw.reset();
    }

    private static void drawSpawnPaths() {
        Seq<Tile> spawns = Vars.spawner.getSpawns();
        if (!Vars.state.hasSpawns() || spawns.size > 50) return;

        if (timer.get(0, 60f) || spawnGroundTiles.isEmpty()) {
            spawnGroundTiles.clear();
            spawnFlyerCoords.clear();
            Vars.spawner.eachGroundSpawn((x, y) -> {
                Tile t = Vars.world.tile(x, y);
                if (t != null) spawnGroundTiles.add(t);
            });
            for (int i = 0; i < spawns.size; i++) {
                Tile s = spawns.get(i);
                spawnFlyerCoords.add(s.worldx());
                spawnFlyerCoords.add(s.worldy());
            }
        }

        Team waveTeam = Vars.state.rules.waveTeam;
        Lines.stroke(1.5f);
        Draw.color(waveTeam.color, 0.75f);

        Pathfinder.Flowfield field = Vars.pathfinder.getField(waveTeam, Pathfinder.costGround, Pathfinder.fieldCore);
        for (int i = 0; i < spawnGroundTiles.size; i++) {
            Tile curr = spawnGroundTiles.get(i);
            Lines.beginLine();
            Lines.linePoint(curr);
            int guard = 0;
            while (guard++ < 512) {
                Tile next = Vars.pathfinder.getTargetTile(curr, field);
                if (next == null || next == curr) break;
                curr = next;
                Lines.linePoint(curr);
            }
            Lines.endLine();
        }

        // Air spawn direct trajectories to nearest core
        Draw.color(waveTeam.color, 0.4f);
        for (int i = 0; i + 1 < spawnFlyerCoords.size; i += 2) {
            float fx = spawnFlyerCoords.get(i);
            float fy = spawnFlyerCoords.get(i + 1);
            Building core = Geometry.findClosest(fx, fy, Vars.indexer.getEnemy(waveTeam, BlockFlag.core));
            if (core != null) {
                Lines.line(fx, fy, core.x, core.y);
            }
        }

        // Highlight allied buildings standing inside enemy drop zones
        int intRad = Mathf.floor(Vars.state.rules.dropZoneRadius / Vars.tilesize);
        float worldRad = intRad * Vars.tilesize;
        for (int i = 0; i < spawns.size; i++) {
            Tile s = spawns.get(i);
            Vars.indexer.eachBlock(Vars.player.team(), s.worldx(), s.worldy(), worldRad, b -> true, b -> {
                b.tile.getLinkedTiles(tmpTiles);
                for (int k = 0; k < tmpTiles.size; k++) {
                    Tile t = tmpTiles.get(k);
                    int dx = t.x - s.x;
                    int dy = t.y - s.y;
                    if (dx * dx + dy * dy < intRad * intRad) {
                        Drawf.selected(b, Tmp.c1.set(Color.red).a(Mathf.absin(4f, 1f)));
                        break;
                    }
                }
            });
        }
        Draw.reset();
    }

    private static void drawBlockEfficiency(Rect bounds) {
        Font font = Fonts.outline;
        boolean prevInt = font.usesIntegerPositions();
        font.setUseIntegerPositions(false);
        float prevScaleX = font.getData().scaleX;
        float prevScaleY = font.getData().scaleY;
        font.getData().setScale(0.19f);

        Color boostCol = Color.valueOf("7dd3fc");
        Seq<Building> buildings = Vars.player.team().data().buildings;
        for (int i = 0; i < buildings.size; i++) {
            Building b = buildings.get(i);
            if (!bounds.contains(b.x, b.y)) continue;

            float eff = computeRealEfficiency(b);
            if (eff < 0f) continue;

            int pct = Mathf.round(eff * 100f);
            Color col = pct >= 110 ? boostCol : (pct >= 90 ? Pal.heal : (pct >= 40 ? Pal.accent : Pal.remove));
            font.setColor(col);
            font.draw(pct + "%", b.x, b.y + b.block.size * Vars.tilesize * 0.45f, 0f, Align.center, false);
        }

        font.setColor(Color.white);
        font.getData().setScale(prevScaleX, prevScaleY);
        font.setUseIntegerPositions(prevInt);
        Draw.reset();
    }

    /** Вычисляет реальную рабочую эффективность блока с учётом питания, ресурсов, ускорителей и жидкостного буста. */
    private static float computeRealEfficiency(Building b) {
        if (b instanceof PowerGenerator.GeneratorBuild gb) {
            return Math.max(0f, gb.productionEfficiency * gb.timeScale());
        }
        if (b instanceof Drill.DrillBuild db) {
            if (db.dominantItems <= 0 || db.dominantItem == null) return 0f;
            if (db.items != null && db.items.get(db.dominantItem) >= db.block.itemCapacity) return 0f;
            Drill d = (Drill) db.block;
            float liquidBoost = db.optionalEfficiency > 0.01f
                ? Mathf.lerp(1f, d.liquidBoostIntensity * d.liquidBoostIntensity, db.optionalEfficiency)
                : 1f;
            return Math.max(0f, db.efficiency * liquidBoost * db.timeScale());
        }
        if (b.block instanceof GenericCrafter
            || b.block instanceof mindustry.world.blocks.production.Separator
            || b.block instanceof mindustry.world.blocks.production.Pump
            || b.block instanceof mindustry.world.blocks.units.UnitBlock
            || b.block instanceof mindustry.world.blocks.units.UnitAssembler) {
            return Math.max(0f, b.efficiency * b.timeScale() * b.efficiencyScale());
        }
        return -1f;
    }

    private static void drawUnitBars(Rect bounds) {
        Groups.unit.each(u -> {
            if (u == null || u.dead() || !bounds.contains(u.x, u.y)) return;
            float w = Math.max(12f, u.hitSize * 1.4f);
            float h = 2.4f;
            float bx = u.x - w / 2f;
            float by = u.y + u.hitSize * 0.75f + 3f;

            // Background
            Draw.color(Color.black, 0.65f);
            arc.graphics.g2d.Fill.rect(u.x, by, w + 1.2f, h + 1.2f);

            // Health bar
            float hpFrac = Mathf.clamp(u.health / Math.max(1f, u.maxHealth));
            Draw.color(u.team.color);
            arc.graphics.g2d.Fill.rect(bx + w * hpFrac / 2f, by, w * hpFrac, h);

            // Shield bar above HP if shielded
            if (u.shield > 0f) {
                float shieldFrac = Mathf.clamp(u.shield / Math.max(1f, u.maxHealth));
                Draw.color(Pal.shield);
                arc.graphics.g2d.Fill.rect(bx + w * shieldFrac / 2f, by + h + 0.8f, w * shieldFrac, 1.4f);
            }
        });
        Draw.reset();
    }

    private static void drawBaseAlerts() {
        float px = Vars.player.x;
        float py = Vars.player.y;
        float pulse = Mathf.absin(Time.globalTime, 5f, 1f);

        for (int i = 0; i < baseAlerts.size; i++) {
            BaseAlertEntry a = baseAlerts.get(i);
            Color c = a.destroyed ? Color.scarlet : Pal.accent;
            float rad = 10f + pulse * 6f;

            Lines.stroke(2f, Tmp.c1.set(c).a(0.6f + 0.4f * pulse));
            Lines.circle(a.x, a.y, rad);
            Lines.poly(a.x, a.y, 3, rad * 0.6f, 90f);

            // Subtle directional pointer line from player to off-screen or distant alert
            if (!Mathf.within(px, py, a.x, a.y, 120f)) {
                Lines.stroke(1.2f, Tmp.c1.set(c).a(0.35f));
                Lines.dashLine(px, py, a.x, a.y, 18);
            }
        }
        Draw.reset();
    }
}
