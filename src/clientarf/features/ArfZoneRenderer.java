package clientarf.features;

import arc.Core;
import arc.files.Fi;
import arc.graphics.Color;
import arc.graphics.g2d.Draw;
import arc.graphics.g2d.Fill;
import arc.graphics.g2d.Lines;
import arc.graphics.gl.Shader;
import arc.math.Mathf;
import arc.scene.ui.layout.Scl;
import arc.util.Log;
import arc.util.Time;
import clientarf.core.ArfSettings;
import mindustry.Vars;

/**
 * Рендерер зон радиуса в стиле MI2-Utilities:
 * Объединяет пересекающиеся круги в единую ровную полупрозрачную зону с чётким внешним контуром
 * через Vars.renderer.effectBuffer + arfzone.frag (с безопасным фоллбэком без шейдеров).
 */
public final class ArfZoneRenderer {
    public static final float LAYER_OVERDRIVE = 91.10f;
    public static final float LAYER_MENDER = 91.14f;
    public static final float LAYER_REGEN = 91.16f;
    public static final float LAYER_ENEMY_TURRET = 91.20f;
    public static final float LAYER_INV_TURRET = 91.24f;
    public static final float LAYER_ALLY_TURRET = 91.28f;
    public static final float LAYER_FORCE_SHIELD = 91.32f;

    // Контрастная палитра: ускорители — золотисто-фазовые, хилки/регенераторы — зелёные, турели — отдельными цветами
    public static final Color COLOR_ENEMY_TURRET = Color.valueOf("ff2e55"); // ало-малиновый
    public static final Color COLOR_INV_TURRET = Color.valueOf("a855f7");   // фиолетовый
    public static final Color COLOR_ALLY_TURRET = Color.valueOf("00d4ff");  // бирюзово-голубой
    public static final Color COLOR_FORCE_SHIELD = Color.valueOf("60a5fa"); // синий

    private static ZoneShader shader;
    private static boolean initialized = false;

    private ArfZoneRenderer() {}

    public static void load() {
        if (initialized) return;
        initialized = true;
        try {
            Fi frag = Vars.tree.get("shaders/arfzone.frag");
            Fi vert = Core.files.internal("shaders/screenspace.vert");
            if (frag != null && frag.exists()) {
                shader = new ZoneShader(vert, frag);
            }
        } catch (Throwable t) {
            Log.warn("[Client-Arf] Zone shader unavailable, using fallback rendering: " + t.getMessage());
            shader = null;
        }
    }

    public static boolean hasShader() {
        return shader != null && Vars.renderer != null && Vars.renderer.effectBuffer != null;
    }

    /** Подключает шейдерный проход для слоя зон, если на этом кадре на нём были нарисованы фигуры. */
    public static void applyZonePass(float layer, float fillAlpha, float borderAlpha, boolean shimmer) {
        if (!hasShader()) return;
        Draw.drawRange(layer, 0.01f,
            () -> Vars.renderer.effectBuffer.begin(Color.clear),
            () -> {
                Vars.renderer.effectBuffer.end();
                shader.fillAlpha = fillAlpha;
                shader.borderAlpha = borderAlpha;
                shader.shimmer = shimmer ? 1f : 0f;
                Vars.renderer.effectBuffer.blit(shader);
            }
        );
    }

    /** Рисует круг зоны на указанном слое (через эффект-буфер MI2 или мягкий фоллбэк). */
    public static void drawZoneCircle(float layer, float x, float y, float range, Color color) {
        int segs = Mathf.clamp((int) (range / 3f), 28, 120);
        float prevZ = Draw.z();
        Draw.z(layer);

        if (hasShader()) {
            Draw.color(color, 1f);
            Fill.poly(x, y, segs, range);
        } else {
            float alpha = ArfSettings.zoneOpacity() / 100f;
            Draw.color(color, alpha * 0.4f);
            Fill.poly(x, y, segs, range);
            Lines.stroke(1.6f, color);
            Draw.alpha(Mathf.clamp(alpha * 2.5f, 0.35f, 0.9f));
            Lines.circle(x, y, range);
        }

        Draw.color();
        Draw.z(prevZ);
    }

    /** Рисует квадратную зону (для RegenProjector на Эрекире) через шейдер MI2 или фоллбэк. */
    public static void drawZoneRect(float layer, float x, float y, float size, Color color) {
        float prevZ = Draw.z();
        Draw.z(layer);

        if (hasShader()) {
            Draw.color(color, 1f);
            Fill.rect(x, y, size, size);
        } else {
            float alpha = ArfSettings.zoneOpacity() / 100f;
            Draw.color(color, alpha * 0.4f);
            Fill.rect(x, y, size, size);
            Lines.stroke(1.6f, color);
            Draw.alpha(Mathf.clamp(alpha * 2.5f, 0.35f, 0.9f));
            Lines.rect(x - size / 2f, y - size / 2f, size, size);
        }

        Draw.color();
        Draw.z(prevZ);
    }

    private static class ZoneShader extends Shader {
        float fillAlpha = 0.14f;
        float borderAlpha = 0.85f;
        float shimmer = 0f;

        ZoneShader(Fi vert, Fi frag) {
            super(vert, frag);
        }

        @Override
        public void apply() {
            setUniformf("u_time", Time.time / Scl.scl(1f));
            setUniformf("u_offset",
                Core.camera.position.x - Core.camera.width / 2f,
                Core.camera.position.y - Core.camera.height / 2f);
            setUniformf("u_texsize", Core.camera.width, Core.camera.height);
            setUniformf("u_invsize", 1f / Math.max(1f, Core.camera.width), 1f / Math.max(1f, Core.camera.height));
            setUniformf("u_fillAlpha", fillAlpha);
            setUniformf("u_borderAlpha", borderAlpha);
            setUniformf("u_shimmer", shimmer);
        }
    }
}
