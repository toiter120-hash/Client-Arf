package clientarf.core;

import arc.Core;
import arc.math.Mathf;
import arc.math.geom.Position;
import arc.math.geom.Vec2;
import arc.util.Nullable;
import arc.util.Time;
import clientarf.features.ArfAutoPilot;
import mindustry.Vars;
import mindustry.gen.BlockUnitUnit;
import mindustry.gen.Player;
import mindustry.gen.Unit;
import mindustry.input.Binding;
import mindustry.input.DesktopInput;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Управление камерой Client-Arf:
 * - Плавный перелёт к координатам и слежение за объектом;
 * - Режим «Свободная камера» (Alt+F): оставляет юнита на месте, WASD двигает камеру;
 *   при зажатом Shift камера ускоряется, а юнит летит к камере;
 * - Во время работы скриптов автопилота (Ассист, Автостройка, Копание, Противодействие и т.д.):
 *   зажатый Shift + WASD двигает камеру, а юнит не дёргается от клавиш игрока.
 *
 * Финальная позиция камеры фиксируется в Trigger.preDraw (после DesktopInput.update() и до Core.camera.update()),
 * благодаря чему ванильное притягивание камеры к юниту никогда не вызывает тряску.
 */
public final class ArfCamera {
    private static final Pattern COORD_PATTERN = Pattern.compile("\\(?\\s*(\\d{1,4})\\s*[,; ]\\s*(\\d{1,4})\\s*\\)?");

    private static @Nullable Position targetPos = null;
    private static boolean followCursor = false;
    private static final Vec2 staticTarget = new Vec2();
    private static final Vec2 spectatePos = new Vec2();
    private static final Vec2 tmp = new Vec2();

    // Свободная камера (отвязанная от юнита)
    private static boolean freeCamera = false;
    private static final Vec2 freeCamPos = new Vec2();

    // Свободный осмотр камеры с Shift во время активного автопилота
    private static boolean autopilotPanning = false;
    private static final Vec2 autopilotCamPos = new Vec2();

    // Запомненная позиция юнита в режиме свободной камеры (чтобы DesktopInput.updateMovement не сдвигал его ни на пиксель)
    private static boolean lockUnitPos = false;
    private static float lockedUnitX = 0f;
    private static float lockedUnitY = 0f;

    /** Last coordinates seen in chat or set by find/commands (in tile coords). */
    public static final Vec2 lastTileCoords = new Vec2(-1f, -1f);

    private ArfCamera() {}

    public static void reset() {
        targetPos = null;
        followCursor = false;
        freeCamera = false;
        autopilotPanning = false;
        lockUnitPos = false;
        if (Vars.control != null && Vars.control.input instanceof DesktopInput di) {
            di.panning = false;
        }
    }

    public static boolean isFreeCamera() {
        return freeCamera;
    }

    public static void toggleFreeCamera() {
        setFreeCamera(!freeCamera);
    }

    public static void setFreeCamera(boolean enabled) {
        freeCamera = enabled;
        lockUnitPos = false;
        if (enabled) {
            targetPos = null;
            autopilotPanning = false;
            freeCamPos.set(Core.camera.position);
            if (Vars.control != null && Vars.control.input instanceof DesktopInput di) {
                di.panning = true;
                di.movement.setZero();
            }
            if (Vars.player != null && !Vars.player.dead() && Vars.player.unit() != null) {
                lockedUnitX = Vars.player.unit().x;
                lockedUnitY = Vars.player.unit().y;
                lockUnitPos = true;
            }
            ArfUtils.toast("[#7dd3fc]Свободная камера: [lime]ВКЛ[] [lightgray](WASD — камера, Shift — быстрее + полёт юнита)");
        } else {
            if (Vars.control != null && Vars.control.input instanceof DesktopInput di) {
                di.panning = false;
            }
            ArfUtils.toast("[#7dd3fc]Свободная камера: [scarlet]ВЫКЛ");
        }
    }

    public static boolean isSpectating() {
        return targetPos != null;
    }

    /** Smoothly pans camera to tile coordinates (tileX, tileY). */
    public static void lookAtTile(float tileX, float tileY) {
        if (Vars.world == null) return;
        float wx = Mathf.clamp(tileX, 0, Math.max(1, Vars.world.width() - 1)) * Vars.tilesize;
        float wy = Mathf.clamp(tileY, 0, Math.max(1, Vars.world.height() - 1)) * Vars.tilesize;
        lastTileCoords.set(tileX, tileY);
        lookAtWorld(wx, wy);
    }

    /** Smoothly pans camera to world coordinates (worldX, worldY). */
    public static void lookAtWorld(float worldX, float worldY) {
        if (!inBounds(worldX, worldY)) return;
        if (freeCamera) {
            freeCamPos.set(worldX, worldY);
        }
        if (autopilotPanning) {
            autopilotCamPos.set(worldX, worldY);
        }
        staticTarget.set(worldX, worldY);
        spectate(staticTarget, false);
    }

    /** Follows a dynamic Position (such as a Player or Unit) until cancelled. */
    public static void spectate(Position pos, boolean cursor) {
        if (pos == null || !inBounds(pos.getX(), pos.getY())) return;
        if (Vars.control != null && Vars.control.input instanceof DesktopInput di) {
            di.panning = true;
        }
        spectatePos.set(Core.camera.position);
        targetPos = pos;
        followCursor = cursor;
    }

    public static void stopSpectate() {
        targetPos = null;
        followCursor = false;
    }

    /**
     * Вызывается в Trigger.update (ДО ArfAutoPilot.update() и Groups.unit.update()).
     * Вычисляет новую позицию камеры и управляет юнитом без рывков от ручного WASD.
     */
    public static void update() {
        if (!Vars.state.isGame()) return;

        boolean typing = ArfUtils.isTyping();
        boolean shift = !typing && Core.input.shift();
        float mx = typing ? 0f : Core.input.axis(Binding.moveX);
        float my = typing ? 0f : Core.input.axis(Binding.moveY);
        boolean hasWasd = Math.abs(mx) > 0.01f || Math.abs(my) > 0.01f;

        // Нормализуем вектор движения, чтобы диагональ не была быстрее в 1.41x
        float dirX = 0f, dirY = 0f;
        if (hasWasd) {
            tmp.set(mx, my).nor();
            dirX = tmp.x;
            dirY = tmp.y;
        }

        float dt = Math.min(Time.delta, 3f);
        DesktopInput di = (Vars.control != null && Vars.control.input instanceof DesktopInput d) ? d : null;
        Unit unit = (Vars.player != null && !Vars.player.dead()) ? Vars.player.unit() : null;
        boolean autopilotOn = ArfAutoPilot.isActive();

        // 1. Свободная камера (юнит стоит на месте; Shift — ускоренная камера + юнит летит к камере)
        if (freeCamera) {
            if (di != null) {
                di.panning = true;
                di.movement.setZero();
            }

            if (hasWasd && targetPos == staticTarget) {
                targetPos = null;
            }

            if (targetPos == null) {
                if (hasWasd) {
                    float zoomScale = Math.max(0.5f, Core.camera.width / Math.max(1f, Core.graphics.getWidth()));
                    float speed = (shift ? 15f : 6.5f) * zoomScale;
                    freeCamPos.add(dirX * speed * dt, dirY * speed * dt);
                    clampToWorld(freeCamPos);
                }
            } else {
                updateSpectateStep();
                freeCamPos.set(spectatePos);
            }

            // Поведение юнита в свободной камере (если не активен автопилот или прямое движение по Z)
            if (!autopilotOn && !clientarf.features.ArfDirectMove.isActive() && unit != null && !(unit instanceof BlockUnitUnit)) {
                if (shift) {
                    lockUnitPos = false;
                    float dst = unit.dst(freeCamPos.x, freeCamPos.y);
                    if (dst > 10f) {
                        Vec2 dir = tmp.set(freeCamPos.x - unit.x, freeCamPos.y - unit.y).nor();
                        unit.moveAt(dir.scl(unit.speed()));
                        unit.lookAt(freeCamPos.x, freeCamPos.y);
                    } else {
                        unit.vel.setZero();
                    }
                } else {
                    unit.vel.setZero();
                    if (!lockUnitPos) {
                        lockedUnitX = unit.x;
                        lockedUnitY = unit.y;
                        lockUnitPos = true;
                    }
                }
            }
            return;
        }

        lockUnitPos = false;

        // 2. Во время работы любого скрипта автопилота (Ассист / Автостройка / Копание / Противодействие):
        //    гасим ручной ввод WASD в юнита, а при зажатом Shift свободно двигаем камеру без тряски!
        if (autopilotOn) {
            if (di != null) {
                di.movement.setZero();
            }
            if (!clientarf.features.ArfDirectMove.isActive() && unit != null && !(unit instanceof BlockUnitUnit) && hasWasd) {
                unit.vel.setZero();
            }

            if (shift) {
                if (!autopilotPanning) {
                    autopilotPanning = true;
                    autopilotCamPos.set(Core.camera.position);
                }
                targetPos = null;
                if (di != null) di.panning = true;
                if (hasWasd) {
                    float zoomScale = Math.max(0.5f, Core.camera.width / Math.max(1f, Core.graphics.getWidth()));
                    float speed = 13f * zoomScale;
                    autopilotCamPos.add(dirX * speed * dt, dirY * speed * dt);
                    clampToWorld(autopilotCamPos);
                }
                return;
            } else if (autopilotPanning) {
                if (di != null) di.panning = true;
                if (targetPos == null) {
                    return;
                }
            }
        } else if (autopilotPanning) {
            autopilotPanning = false;
            if (di != null && targetPos == null) {
                di.panning = false;
            }
        }

        // 3. Обычный перелёт камеры к координатам / объекту
        if (targetPos != null) {
            if (targetPos == staticTarget) {
                if (spectatePos.within(staticTarget, 4f)) {
                    spectatePos.set(staticTarget);
                    Core.camera.position.set(staticTarget);
                    targetPos = null;
                    return;
                }
                if (hasWasd) {
                    targetPos = null;
                    return;
                }
            }
            updateSpectateStep();
        }
    }

    /**
     * Вызывается в Trigger.preDraw — СРАЗУ ПОСЛЕ Control.update() / DesktopInput.update()
     * и ПРЯМО ПЕРЕД Core.camera.update() в Renderer.draw().
     * Полностью устраняет тряску камеры, которую вызывает DesktopInput при нажатых WASD.
     */
    public static void onPreDraw() {
        if (!Vars.state.isGame()) return;

        // Защита от нулевого масштаба в Pixelator при сильном отдалении камеры (< 1.0x)
        if (Vars.renderer != null) {
            if (Vars.renderer.getScale() < 1.05f) {
                if (Vars.renderer.pixelate) Vars.renderer.pixelate = false;
            } else {
                boolean wantPix = Core.settings.getBool("pixelate", false);
                if (Vars.renderer.pixelate != wantPix) Vars.renderer.pixelate = wantPix;
            }
        }

        DesktopInput di = (Vars.control != null && Vars.control.input instanceof DesktopInput d) ? d : null;
        Unit unit = (Vars.player != null && !Vars.player.dead()) ? Vars.player.unit() : null;
        boolean typing = ArfUtils.isTyping();
        boolean shift = !typing && Core.input.shift();

        if (freeCamera) {
            if (di != null) {
                di.panning = true;
                di.movement.setZero();
            }
            Core.camera.position.set(freeCamPos);
            // Гасим импульс, который DesktopInput.updateMovement() мог дать юниту в этом кадре
            if (!ArfAutoPilot.isActive() && !clientarf.features.ArfDirectMove.isActive() && !shift && unit != null && !(unit instanceof BlockUnitUnit)) {
                unit.vel.setZero();
            }
            clientarf.features.ArfDirectMove.onPreDraw();
            return;
        }

        if (ArfAutoPilot.isActive() && autopilotPanning && targetPos == null) {
            if (di != null) {
                di.panning = true;
                di.movement.setZero();
            }
            Core.camera.position.set(autopilotCamPos);
            clientarf.features.ArfDirectMove.onPreDraw();
            return;
        }

        if (targetPos != null) {
            if (di != null) {
                di.panning = true;
            }
            Core.camera.position.set(spectatePos);
        }

        clientarf.features.ArfDirectMove.onPreDraw();
    }

    private static void updateSpectateStep() {
        if (targetPos == null) return;
        if (followCursor && targetPos instanceof Player p) {
            tmp.set(p.mouseX, p.mouseY);
        } else {
            tmp.set(targetPos.getX(), targetPos.getY());
        }

        if (!inBounds(tmp.x, tmp.y)) {
            targetPos = null;
            return;
        }

        float alpha = ArfSettings.smoothCamera() ? 0.14f : 1f;
        spectatePos.lerpDelta(tmp, alpha);
    }

    /** Scans a chat message for tile coordinates like (123, 45) and stores them. */
    public static void captureCoordsFromText(String text) {
        if (text == null || Vars.world == null || Vars.world.width() <= 0) return;
        String clean = arc.util.Strings.stripColors(text);
        Matcher m = COORD_PATTERN.matcher(clean);
        while (m.find()) {
            try {
                int x = Integer.parseInt(m.group(1));
                int y = Integer.parseInt(m.group(2));
                if (x >= 0 && y >= 0 && x < Vars.world.width() && y < Vars.world.height()) {
                    lastTileCoords.set(x, y);
                }
            } catch (NumberFormatException ignored) {}
        }
    }

    private static void clampToWorld(Vec2 pos) {
        if (Vars.world == null) return;
        float pad = Vars.tilesize * 8f;
        pos.x = Mathf.clamp(pos.x, -pad, Vars.world.unitWidth() + pad);
        pos.y = Mathf.clamp(pos.y, -pad, Vars.world.unitHeight() + pad);
    }

    private static boolean inBounds(float wx, float wy) {
        if (Vars.world == null) return false;
        float pad = Vars.finalWorldBounds;
        return wx >= -pad && wy >= -pad && wx <= Vars.world.unitWidth() + pad && wy <= Vars.world.unitHeight() + pad;
    }
}
