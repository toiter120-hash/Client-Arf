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

/**
 * Система Анти-АФК:
 * отслеживает простой игрока (по умолчанию 50 секунд) и аккуратно выполняет короткое
 * движение (шаг туда-обратно) и/или выстрел в сторону, чтобы сервер не вешал статус АФК.
 */
public final class ArfAntiAfk {
    private static float idleSeconds = 0f;
    private static float lastUnitX = Float.NaN;
    private static float lastUnitY = Float.NaN;

    private static float pulseTicks = 0f;
    private static float pulseAngle = 0f;
    private static boolean pulseActive = false;
    private static boolean startedShooting = false;

    private static final float TOTAL_PULSE_TICKS = 28f;

    private ArfAntiAfk() {}

    public static void reset() {
        idleSeconds = 0f;
        lastUnitX = Float.NaN;
        lastUnitY = Float.NaN;
        pulseTicks = 0f;
        pulseActive = false;
        if (startedShooting && Vars.player != null) {
            Vars.player.shooting = false;
        }
        startedShooting = false;
    }

    public static float getIdleSeconds() {
        return idleSeconds;
    }

    public static void update() {
        if (!ArfSettings.antiAfk || !Vars.state.isGame() || Vars.state.isPaused()) {
            if (pulseActive) finishPulse();
            idleSeconds = 0f;
            return;
        }
        if (Vars.player == null || Vars.player.dead()) {
            if (pulseActive) finishPulse();
            idleSeconds = 0f;
            return;
        }

        Unit unit = Vars.player.unit();
        if (unit == null || unit.dead() || unit instanceof BlockUnitUnit) {
            if (pulseActive) finishPulse();
            idleSeconds = 0f;
            return;
        }

        // Если активен автопилот или свободная камера — игрок не АФК
        if (ArfAutoPilot.isActive() || ArfCamera.isFreeCamera()) {
            if (pulseActive) finishPulse();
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
            if (pulseActive) finishPulse();
            idleSeconds = 0f;
            lastUnitX = unit.x;
            lastUnitY = unit.y;
            return;
        }

        // Если сейчас выполняется короткий импульс Анти-АФК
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
        pulseTicks = 0f;
        pulseAngle = (pulseAngle + 110f + Mathf.random(-25f, 25f)) % 360f;
        idleSeconds = 0f;
        startedShooting = false;
        ArfUtils.toast("[#7dd3fc]Анти-АФК: [lightgray]имитация активности");
    }

    private static void runPulse(Unit unit) {
        pulseTicks += Time.delta;
        int mode = ArfSettings.antiAfkMode(); // 0=движение+выстрел, 1=движение, 2=выстрел
        boolean doMove = (mode == 0 || mode == 1);
        boolean doShoot = (mode == 0 || mode == 2);

        if (doMove) {
            float half = TOTAL_PULSE_TICKS * 0.5f;
            float moveAngle = pulseTicks < half ? pulseAngle : (pulseAngle + 180f);
            float spd = Math.max(0.5f, unit.speed() * 0.55f);
            Tmp.v1.trns(moveAngle, spd);
            unit.moveAt(Tmp.v1);
        }

        if (doShoot) {
            float aimDist = Math.max(80f, unit.range() * 0.5f);
            float ax = unit.x + AnglesCos(pulseAngle) * aimDist;
            float ay = unit.y + AnglesSin(pulseAngle) * aimDist;
            Vars.player.mouseX = ax;
            Vars.player.mouseY = ay;
            unit.aim(ax, ay);
            if (pulseTicks >= 4f && pulseTicks <= 12f) {
                Vars.player.shooting = true;
                startedShooting = true;
            } else if (startedShooting) {
                Vars.player.shooting = false;
                startedShooting = false;
            }
        }

        if (pulseTicks >= TOTAL_PULSE_TICKS) {
            finishPulse();
            lastUnitX = unit.x;
            lastUnitY = unit.y;
        }
    }

    private static void finishPulse() {
        pulseActive = false;
        pulseTicks = 0f;
        if (startedShooting && Vars.player != null) {
            Vars.player.shooting = false;
        }
        startedShooting = false;
    }

    private static float AnglesCos(float deg) {
        return Mathf.cosDeg(deg);
    }

    private static float AnglesSin(float deg) {
        return Mathf.sinDeg(deg);
    }
}
