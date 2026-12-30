package clientarf.features;

import arc.graphics.Color;
import arc.graphics.g2d.Draw;
import arc.graphics.g2d.Font;
import arc.graphics.g2d.Lines;
import arc.math.Mathf;
import arc.struct.Seq;
import arc.util.Align;
import mindustry.Vars;
import mindustry.graphics.Layer;
import mindustry.ui.Fonts;

/**
 * Named client-side map markers drawn in world space (inspired by Foo's Client Markers).
 */
public final class ArfMarkers {
    public static class Marker {
        public final int tileX;
        public final int tileY;
        public final String name;
        public final Color color;

        public Marker(int tileX, int tileY, String name, Color color) {
            this.tileX = tileX;
            this.tileY = tileY;
            this.name = name;
            this.color = color.cpy();
        }

        public float worldX() { return tileX * Vars.tilesize; }
        public float worldY() { return tileY * Vars.tilesize; }
    }

    private static final Seq<Marker> markers = new Seq<>();

    private ArfMarkers() {}

    public static Seq<Marker> all() {
        return markers;
    }

    public static Marker add(int tileX, int tileY, String name) {
        Color c = Color.HSVtoRGB(Mathf.random(360f), 75f, 90f);
        Marker m = new Marker(tileX, tileY, name, c);
        markers.add(m);
        return m;
    }

    public static void remove(Marker m) {
        markers.remove(m);
    }

    public static void clear() {
        markers.clear();
    }

    public static void draw() {
        if (markers.isEmpty() || !Vars.state.isGame()) return;

        Draw.z(Layer.overlayUI);
        Font font = Fonts.outline;
        boolean prevInt = font.usesIntegerPositions();
        font.setUseIntegerPositions(false);
        float prevScaleX = font.getData().scaleX;
        float prevScaleY = font.getData().scaleY;
        float scale = 0.22f;
        font.getData().setScale(scale);

        for (int i = 0; i < markers.size; i++) {
            Marker m = markers.get(i);
            float wx = m.worldX();
            float wy = m.worldY();
            float pulse = 6f + Mathf.absin(6f, 2.5f);

            Lines.stroke(1.6f, m.color);
            Lines.poly(wx, wy, 4, pulse, 45f);
            Lines.line(wx - 4f, wy, wx + 4f, wy);
            Lines.line(wx, wy - 4f, wx, wy + 4f);

            font.setColor(m.color);
            String label = m.name + " (" + m.tileX + ", " + m.tileY + ")";
            font.draw(label, wx, wy + pulse + 7f, 0f, Align.center, false);
        }

        font.setColor(Color.white);
        font.getData().setScale(prevScaleX, prevScaleY);
        font.setUseIntegerPositions(prevInt);
        Draw.reset();
    }
}
