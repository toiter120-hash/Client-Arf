package clientarf.features;

import arc.Core;
import arc.input.KeyCode;
import arc.math.Mathf;
import arc.util.Time;
import arc.util.Tmp;
import clientarf.core.ArfCamera;
import clientarf.core.ArfSettings;
import clientarf.core.ArfUtils;
import mindustry.Vars;
import mindustry.gen.BlockUnitUnit;
import mindustry.gen.Unit;
import mindustry.input.Binding;
import mindustry.world.Tile;

/**
 * Система Анти-АФК:
 * отслеживает простой игрока (по умолчанию 50 секунд) и аккуратно сдвигает персонажа
 * в свободную сторону и обратно — полностью БЕЗ стрельбы, чтобы сервер не вешал статус АФК.
 */
public final class ArfAntiAfk {
    private static float idleSeconds = 0f;
    private static float lastUnitX = Float.NaN;
    private static float lastUnitY = Float.NaN;

    private static boolean pulseActive = false;
    private static boolean returning = false;
    private static float phaseTicks = 0f;
    private static float pulseAngle = 0f;
    private static float originX = 0f;
    private static float originY = 0f;
    private static float targetDist = 16f;

    private static final float MAX_PHASE_TICKS = 40f;

    private ArfAntiAfk() {}

    public static void reset() {
        idleSeconds = 0f;
        lastUnitX = Float.NaN;
        lastUnitY = Float.NaN;
        pulseActive = false;
        returning = false;
        phaseTicks = 0f;
    }

    public static boolean isActive() {
        return pulseActive;
    }

    public static float getIdleSeconds() {
        return idleSeconds;
    }

    public static void update() {
        if (!ArfSettings.antiAfk || !Vars.state.isGame() || Vars.state.isPaused()) {
            if (pulseActive) finishPulse(null);
            idleSeconds = 0f;
            return;
        }
        if (Vars.player == null || Vars.player.dead()) {
            if (pulseActive) finishPulse(null);
            idleSeconds = 0f;
            return;
        }

        Unit unit = Vars.player.unit();
        if (unit == null || unit.dead() || unit instanceof BlockUnitUnit) {
            if (pulseActive) finishPulse(null);
            idleSeconds = 0f;
            return;
        }

        // Если активен автопилот, прямое движение по Z или свободная камера — игрок не АФК
        if (ArfAutoPilot.isActive() || ArfDirectMove.isActive() || ArfCamera.isFreeCamera()) {
            if (pulseActive) finishPulse(unit);
            idleSeconds = 0f;
            lastUnitX = unit.x;
            lastUnitY = unit.y;
            return;
        }

        // Проверяем реальный ввод игрока
        boolean playerInput = false;
        if (!ArfUtils.isTyping()) {
            float mx = Core.input.axis(Binding.moveX);
            float my = Core.input.axis(Binding.moveY);
            if (Math.abs(mx) > 0.05f || Math.abs(my) > 0.05f
                || Core.input.keyDown(Binding.mouseMove)
                || Core.input.keyDown(KeyCode.mouseLeft)
                || Core.input.keyDown(KeyCode.mouseRight)) {
                playerInput = true;
            }
        } else {
            // Игрок печатает в чате или настраивает диалог
            playerInput = true;
        }

        if (playerInput) {
            if (pulseActive) finishPulse(null);
            idleSeconds = 0f;
            lastUnitX = unit.x;
            lastUnitY = unit.y;
            return;
        }

        // Если сейчас выполняется плавное смещение Анти-АФК
        if (pulseActive) {
            runPulse(unit);
            return;
        }

        // Проверяем смещение юнита
        if (Float.isNaN(lastUnitX) || Float.isNaN(lastUnitY)) {
            lastUnitX = unit.x;
            lastUnitY = unit.y;
            return;
        }

        if (Mathf.dst2(unit.x, unit.y, lastUnitX, lastUnitY) > 6f) {
            idleSeconds = 0f;
            lastUnitX = unit.x;
            lastUnitY = unit.y;
            return;
        }

        idleSeconds += Time.delta / 60f;
        if (idleSeconds >= ArfSettings.antiAfkSeconds()) {
            startPulse(unit);
        }
    }

    private static void startPulse(Unit unit) {
        pulseActive = true;
        returning = false;
        phaseTicks = 0f;
        originX = unit.x;
        originY = unit.y;
        targetDist = Math.max(10f, ArfSettings.antiAfkStepTiles() * Vars.tilesize);
        pulseAngle = pickClearDirection(unit, (pulseAngle + 115f + Mathf.random(-20f, 20f)) % 360f);
        idleSeconds = 0f;
        ArfUtils.toast("[#7dd3fc]Анти-АФК: [lightgray]смещение юнита");
    }

    /** Подбирает свободное направление без стен (для наземных юнитов) и в пределах карты. */
    private static float pickClearDirection(Unit unit, float baseDeg) {
        boolean flying = unit.isFlying();
        for (int i = 0; i < 8; i++) {
            float deg = (baseDeg + i * 45f) % 360f;
            if (isDirectionClear(unit, deg, flying)) {
                return deg;
            }
        }
        return baseDeg;
    }

    private static boolean isDirectionClear(Unit unit, float deg, boolean flying) {
        if (Vars.world == null) return true;
        float cos = Mathf.cosDeg(deg);
        float sin = Mathf.sinDeg(deg);
        int steps = Math.max(2, ArfSettings.antiAfkStepTiles() + 1);
        for (int s = 1; s <= steps; s++) {
            float wx = unit.x + cos * (s * Vars.tilesize);
            float wy = unit.y + sin * (s * Vars.tilesize);
            int tx = Mathf.round(wx / Vars.tilesize);
            int ty = Mathf.round(wy / Vars.tilesize);
            if (tx < 1 || ty < 1 || tx >= Vars.world.width() - 1 || ty >= Vars.world.height() - 1) {
                return false;
            }
            if (!flying) {
                Tile t = Vars.world.tile(tx, ty);
                if (t == null || t.solid()) return false;
            }
        }
        return true;
    }

    private static void runPulse(Unit unit) {
        phaseTicks += Time.delta;
        float spd = Math.max(0.6f, unit.speed() * 0.72f);

        if (!returning) {
            // Фаза 1: плавный шаг в выбранную свободную сторону
            Tmp.v1.trns(pulseAngle, spd);
            unit.moveAt(Tmp.v1);
            float moved = Mathf.dst(originX, originY, unit.x, unit.y);
            if (moved >= targetDist || phaseTicks >= MAX_PHASE_TICKS) {
                returning = true;
                phaseTicks = 0f;
            }
        } else {
            // Фаза 2: плавное возвращение на исходную точку
            float dx = originX - unit.x;
            float dy = originY - unit.y;
            float dist = Mathf.len(dx, dy);
            if (dist <= 3f || phaseTicks >= MAX_PHASE_TICKS) {
                finishPulse(unit);
                lastUnitX = unit.x;
                lastUnitY = unit.y;
                return;
            }
            Tmp.v1.set(dx, dy).nor().scl(Math.min(spd, Math.max(0.4f, dist * 0.35f)));
            unit.moveAt(Tmp.v1);
        }
    }

    private static void finishPulse(Unit unit) {
        pulseActive = false;
        returning = false;
        phaseTicks = 0f;
        if (unit != null && !unit.dead()) {
            unit.vel.setZero();
        }
    }
}
