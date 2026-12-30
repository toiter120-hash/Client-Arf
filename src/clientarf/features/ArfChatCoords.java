package clientarf.features;

import arc.graphics.Color;
import arc.graphics.g2d.Draw;
import arc.graphics.g2d.Font;
import arc.graphics.g2d.Lines;
import arc.math.Mathf;
import arc.struct.Seq;
import arc.util.Align;
import arc.util.Reflect;
import arc.util.Strings;
import arc.util.Time;
import clientarf.core.ArfCamera;
import clientarf.core.ArfUtils;
import mindustry.Vars;
import mindustry.graphics.Layer;
import mindustry.ui.Fonts;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Автоматически извлекает координаты из всех сообщений чата (игроков, серверов и плагинов)
 * и позволяет мгновенно перемещать камеру игрока к ним (Alt+G, клик по списку в чате или на панели).
 */
public final class ArfChatCoords {
    public static class CoordEntry {
        public final int tileX;
        public final int tileY;
        public final String preview;
        public final long timeMs;

        public CoordEntry(int tileX, int tileY, String preview) {
            this.tileX = tileX;
            this.tileY = tileY;
            this.preview = preview;
            this.timeMs = Time.millis();
        }
    }

    // Поддерживает форматы:
    // (123, 45), [123 45], x:123 y:45, 123, 45, 123;45, 123/45, а также «123 45» через пробел
    private static final Pattern COORD_BRACKETS = Pattern.compile("[(\\[{]\\s*(\\d{1,4})\\s*[,;:/\\s]+\\s*(\\d{1,4})\\s*[)\\]}]");
    private static final Pattern COORD_XY = Pattern.compile("(?i)\\bx\\s*[:=]?\\s*(\\d{1,4})\\s*[,;\\s]+y\\s*[:=]?\\s*(\\d{1,4})\\b");
    private static final Pattern COORD_DELIM = Pattern.compile("(?<![\\d:#])(\\d{1,4})\\s*[,;/]\\s*(\\d{1,4})(?![\\d:])");
    private static final Pattern COORD_SPACE = Pattern.compile("(?<![\\d:#.])(\\d{1,4})\\s+(\\d{1,4})(?![\\d:.])");

    private static final int MAX_ENTRIES = 40;
    private static final Seq<CoordEntry> entries = new Seq<>();

    private static String lastSeenTopMessage = null;
    private static int lastSeenCount = 0;
    private static float pollTimer = 0f;
    private static int cycleIndex = 0;

    // Визуальный маяк в мире при перелёте камеры на координаты
    private static float beaconWorldX = -1f;
    private static float beaconWorldY = -1f;
    private static int beaconTileX = -1;
    private static int beaconTileY = -1;
    private static long beaconUntilMs = 0L;

    private ArfChatCoords() {}

    public static Seq<CoordEntry> all() {
        return entries;
    }

    public static CoordEntry latest() {
        return entries.isEmpty() ? null : entries.peek();
    }

    public static void clear() {
        entries.clear();
        lastSeenTopMessage = null;
        lastSeenCount = 0;
        cycleIndex = 0;
        beaconUntilMs = 0L;
    }

    /** Периодически проверяет список сообщений ванильного ChatFragment (ловит серверные плагины и системный чат). */
    public static void update() {
        if (!Vars.state.isGame() || Vars.ui == null || Vars.ui.chatfrag == null) return;
        pollTimer += Time.delta;
        if (pollTimer < 5f) return;
        pollTimer = 0f;

        Seq<String> messages = getChatMessages();
        if (messages == null || messages.isEmpty()) return;

        String top = messages.first();
        if (top == null) return;
        if (messages.size == lastSeenCount && top.equals(lastSeenTopMessage)) return;

        // Новые сообщения в ChatFragment.addMessage вставляются в начало списка (индекс 0)
        int stopIdx = Math.min(messages.size, 30);
        if (lastSeenTopMessage != null) {
            for (int i = 0; i < stopIdx; i++) {
                String msg = messages.get(i);
                if (msg != null && msg.equals(lastSeenTopMessage)) {
                    stopIdx = i;
                    break;
                }
            }
        }
        for (int i = stopIdx - 1; i >= 0; i--) {
            scanMessage(messages.get(i));
        }

        lastSeenTopMessage = top;
        lastSeenCount = messages.size;
    }

    /** Принудительно пересканирует все сообщения, находящиеся сейчас в чате. */
    public static void rescanAllChat() {
        Seq<String> messages = getChatMessages();
        if (messages == null || messages.isEmpty()) return;
        for (int i = Math.min(messages.size - 1, 60); i >= 0; i--) {
            scanMessage(messages.get(i));
        }
        lastSeenTopMessage = messages.first();
        lastSeenCount = messages.size;
    }

    @SuppressWarnings("unchecked")
    private static Seq<String> getChatMessages() {
        try {
            return Reflect.get(Vars.ui.chatfrag, "messages");
        } catch (Throwable ignored) {
            return null;
        }
    }

    /**
     * Извлекает первые валидные координаты карты из строки сообщения чата (или null, если их нет).
     * Используется для прямого клика по строкам игрового чата.
     */
    public static arc.math.geom.Point2 extractFirstCoord(String rawMessage) {
        if (rawMessage == null || Vars.world == null || Vars.world.width() <= 0) return null;
        String clean = Strings.stripColors(rawMessage).trim();
        if (clean.isEmpty()) return null;

        String body = stripSenderPrefix(clean);
        int maxW = Vars.world.width();
        int maxH = Vars.world.height();

        // Сначала ищем явные скобки (x, y) / [x, y] и x:.. y:.. — сначала после префикса, затем по всей строке
        arc.math.geom.Point2 p = findFirstWithPattern(COORD_BRACKETS, body, maxW, maxH);
        if (p != null) return p;
        if (!body.equals(clean)) {
            p = findFirstWithPattern(COORD_BRACKETS, clean, maxW, maxH);
            if (p != null) return p;
        }
        p = findFirstWithPattern(COORD_XY, body, maxW, maxH);
        if (p != null) return p;
        if (!body.equals(clean)) {
            p = findFirstWithPattern(COORD_XY, clean, maxW, maxH);
            if (p != null) return p;
        }
        p = findFirstWithPattern(COORD_DELIM, body, maxW, maxH);
        if (p != null) return p;
        p = findFirstWithPattern(COORD_SPACE, body, maxW, maxH);
        if (p != null) return p;
        if (!body.equals(clean)) {
            p = findFirstWithPattern(COORD_DELIM, clean, maxW, maxH);
            if (p != null) return p;
        }
        return null;
    }

    private static arc.math.geom.Point2 findFirstWithPattern(Pattern pattern, String body, int maxW, int maxH) {
        Matcher m = pattern.matcher(body);
        while (m.find()) {
            try {
                int x = Integer.parseInt(m.group(1));
                int y = Integer.parseInt(m.group(2));
                if (x >= 0 && y >= 0 && x < maxW && y < maxH) {
                    return new arc.math.geom.Point2(x, y);
                }
            } catch (NumberFormatException ignored) {}
        }
        return null;
    }

    private static String stripSenderPrefix(String clean) {
        String body = clean;
        int colonIdx = clean.indexOf(':');
        if (colonIdx > 0 && colonIdx < 36 && colonIdx + 1 < clean.length()) {
            String before = clean.substring(0, colonIdx).trim();
            if (!before.equalsIgnoreCase("x") && !Strings.canParsePositiveInt(before)) {
                body = clean.substring(colonIdx + 1).trim();
            }
        }
        return body;
    }

    /** Разбирает одно сообщение чата и сохраняет найденные валидные координаты карты. */
    public static void scanMessage(String rawMessage) {
        if (rawMessage == null || Vars.world == null || Vars.world.width() <= 0) return;
        String clean = Strings.stripColors(rawMessage).trim();
        if (clean.isEmpty()) return;

        // Пропускаем собственные системные тосты перелёта
        if (clean.startsWith("[Arf] Камера →")) return;

        // Отделяем текст сообщения от имени отправителя (чтобы цифры в нике типа Player120: не путали парсер)
        String body = stripSenderPrefix(clean);

        int maxW = Vars.world.width();
        int maxH = Vars.world.height();
        boolean matched = false;

        matched |= extractWithPattern(COORD_BRACKETS, body, clean, maxW, maxH);
        if (!matched && !body.equals(clean)) {
            matched |= extractWithPattern(COORD_BRACKETS, clean, clean, maxW, maxH);
        }
        matched |= extractWithPattern(COORD_XY, body, clean, maxW, maxH);
        if (!matched && !body.equals(clean)) {
            matched |= extractWithPattern(COORD_XY, clean, clean, maxW, maxH);
        }
        if (!matched) {
            matched |= extractWithPattern(COORD_DELIM, body, clean, maxW, maxH);
        }
        if (!matched) {
            matched |= extractWithPattern(COORD_SPACE, body, clean, maxW, maxH);
        }
        if (!matched && !body.equals(clean)) {
            extractWithPattern(COORD_DELIM, clean, clean, maxW, maxH);
        }
    }

    private static boolean extractWithPattern(Pattern pattern, String body, String fullPreview, int maxW, int maxH) {
        Matcher m = pattern.matcher(body);
        boolean any = false;
        while (m.find()) {
            try {
                int x = Integer.parseInt(m.group(1));
                int y = Integer.parseInt(m.group(2));
                if (x >= 0 && y >= 0 && x < maxW && y < maxH) {
                    recordCoord(x, y, fullPreview);
                    any = true;
                }
            } catch (NumberFormatException ignored) {}
        }
        return any;
    }

    private static void recordCoord(int x, int y, String preview) {
        ArfCamera.lastTileCoords.set(x, y);

        // Не дублируем подряд одинаковые координаты из того же сообщения
        for (int i = entries.size - 1; i >= Math.max(0, entries.size - 3); i--) {
            CoordEntry prev = entries.get(i);
            if (prev.tileX == x && prev.tileY == y && Time.millis() - prev.timeMs < 4000L) {
                return;
            }
        }

        String clipped = preview.length() > 56 ? preview.substring(0, 56) + "..." : preview;
        if (entries.size >= MAX_ENTRIES) entries.remove(0);
        entries.add(new CoordEntry(x, y, clipped));
        cycleIndex = entries.size - 1;
    }

    /** Перемещает камеру к последним координатам из чата. */
    public static void jumpToLatest() {
        rescanAllChat();
        if (entries.isEmpty()) {
            if (ArfCamera.lastTileCoords.x >= 0) {
                jumpTo((int) ArfCamera.lastTileCoords.x, (int) ArfCamera.lastTileCoords.y, null);
            } else {
                ArfUtils.toast("[lightgray]В чате пока нет координат");
            }
            return;
        }
        cycleIndex = entries.size - 1;
        CoordEntry e = entries.get(cycleIndex);
        jumpTo(e.tileX, e.tileY, e.preview);
    }

    /** Переключает камеру по предыдущим координатам из чата (Alt+Shift+G). */
    public static void jumpToPrevious() {
        rescanAllChat();
        if (entries.isEmpty()) {
            ArfUtils.toast("[lightgray]В чате пока нет координат");
            return;
        }
        cycleIndex--;
        if (cycleIndex < 0) cycleIndex = entries.size - 1;
        CoordEntry e = entries.get(cycleIndex);
        jumpTo(e.tileX, e.tileY, e.preview);
    }

    /** Плавно переводит камеру игрока к (tileX, tileY) и подсвечивает точку маяком на 6 секунд. */
    public static void jumpTo(int tileX, int tileY, String preview) {
        ArfCamera.lookAtTile(tileX, tileY);
        beaconTileX = tileX;
        beaconTileY = tileY;
        beaconWorldX = tileX * Vars.tilesize;
        beaconWorldY = tileY * Vars.tilesize;
        beaconUntilMs = Time.millis() + 6000L;

        String suffix = (preview != null && !preview.isEmpty()) ? " [lightgray](" + preview + ")" : "";
        ArfUtils.toast("[#7dd3fc]Камера → (" + tileX + ", " + tileY + ")" + suffix);
    }

    /** Рисует пульсирующий маяк на точке, куда переместили камеру по координатам из чата. */
    public static void draw() {
        if (!Vars.state.isGame() || Time.millis() > beaconUntilMs) return;

        Draw.z(Layer.overlayUI);
        float remaining = (beaconUntilMs - Time.millis()) / 6000f;
        float alpha = Mathf.clamp(remaining * 2f, 0f, 1f);
        float pulse = 10f + Mathf.absin(Time.globalTime, 5f, 5f);

        Color c = Color.valueOf("7dd3fc").a(alpha);
        Lines.stroke(2f, c);
        Lines.circle(beaconWorldX, beaconWorldY, pulse);
        Lines.line(beaconWorldX - 8f, beaconWorldY, beaconWorldX + 8f, beaconWorldY);
        Lines.line(beaconWorldX, beaconWorldY - 8f, beaconWorldX, beaconWorldY + 8f);

        Font font = Fonts.outline;
        boolean prevInt = font.usesIntegerPositions();
        font.setUseIntegerPositions(false);
        float prevSX = font.getData().scaleX;
        float prevSY = font.getData().scaleY;
        font.getData().setScale(0.22f);
        font.setColor(c);
        font.draw("(" + beaconTileX + ", " + beaconTileY + ")", beaconWorldX, beaconWorldY + pulse + 8f, 0f, Align.center, false);

        font.setColor(Color.white);
        font.getData().setScale(prevSX, prevSY);
        font.setUseIntegerPositions(prevInt);
        Draw.reset();
    }
}
