package clientarf.core;

import arc.Core;
import arc.math.Mathf;
import arc.math.geom.Position;
import arc.math.geom.Vec2;
import arc.util.Nullable;
import mindustry.Vars;
import mindustry.gen.Player;
import mindustry.input.DesktopInput;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Smooth camera spectate, pan-to-coordinates, and chat coordinate tracking.
 */
public final class ArfCamera {
    private static final Pattern COORD_PATTERN = Pattern.compile("\\(?\\s*(\\d{1,4})\\s*[,; ]\\s*(\\d{1,4})\\s*\\)?");

    private static @Nullable Position targetPos = null;
    private static boolean followCursor = false;
    private static final Vec2 staticTarget = new Vec2();
    private static final Vec2 tmp = new Vec2();

    /** Last coordinates seen in chat or set by find/commands (in tile coords). */
    public static final Vec2 lastTileCoords = new Vec2(-1f, -1f);

    private ArfCamera() {}

    public static void reset() {
        targetPos = null;
        followCursor = false;
        if (Vars.control != null && Vars.control.input instanceof DesktopInput di) {
            di.panning = false;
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
        staticTarget.set(worldX, worldY);
        spectate(staticTarget, false);
    }

    /** Follows a dynamic Position (such as a Player or Unit) until cancelled. */
    public static void spectate(Position pos, boolean cursor) {
        if (pos == null || !inBounds(pos.getX(), pos.getY())) return;
        if (Vars.control != null && Vars.control.input instanceof DesktopInput di) {
            di.panning = true;
        }
        targetPos = pos;
        followCursor = cursor;
    }

    public static void stopSpectate() {
        targetPos = null;
        followCursor = false;
    }

    public static void update() {
        if (targetPos == null || !Vars.state.isGame()) return;

        // Если игрок сам начал двигать камеру клавишами во время перелёта — сразу отдаём управление
        if (targetPos == staticTarget) {
            if (Core.camera.position.within(staticTarget, 4f)) {
                targetPos = null;
                return;
            }
            if (!ArfUtils.isTyping()
                && (Math.abs(Core.input.axis(mindustry.input.Binding.moveX)) > 0.01f
                    || Math.abs(Core.input.axis(mindustry.input.Binding.moveY)) > 0.01f)) {
                targetPos = null;
                return;
            }
        }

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
        Core.camera.position.lerpDelta(tmp, alpha);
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

    private static boolean inBounds(float wx, float wy) {
        if (Vars.world == null) return false;
        float pad = Vars.finalWorldBounds;
        return wx >= -pad && wy >= -pad && wx <= Vars.world.unitWidth() + pad && wy <= Vars.world.unitHeight() + pad;
    }
}
