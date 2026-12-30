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

    public static class CoordMatch {
        public final int start;
        public final int end;
        public final int tileX;
        public final int tileY;

        public CoordMatch(int start, int end, int tileX, int tileY) {
            this.start = start;
            this.end = end;
            this.tileX = tileX;
            this.tileY = tileY;
        }
    }

    // Поддерживает форматы:
    // (123, 45), [123 45], {123:45}, x:123 y:45, 123, 45, 123;45, 123/45, 123:45, а также «123 45» через пробел
    private static final Pattern COORD_BRACKETS = Pattern.compile("[(\\[{]\\s*(\\d{1,4})\\s*[,;:/\\-\\s]+\\s*(\\d{1,4})\\s*[)\\]}]");
    private static final Pattern COORD_XY = Pattern.compile("(?i)\\bx\\s*[:=]?\\s*(\\d{1,4})\\s*[,;\\s]+y\\s*[:=]?\\s*(\\d{1,4})\\b");
    private static final Pattern COORD_DELIM = Pattern.compile("(?<![\\d:#.])(\\d{1,4})\\s*[,;/:]\\s*(\\d{1,4})(?![\\d:])");
    private static final Pattern COORD_SPACE = Pattern.compile("(?<![\\d:#.])(\\d{1,4})\\s+(\\d{1,4})(?![\\d:]|\\.\\d)");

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
            return Reflect.get(mindustry.ui.fragments.ChatFragment.class, Vars.ui.chatfrag, "messages");
        } catch (Throwable ignored) {
            try {
                return Reflect.get(Vars.ui.chatfrag, "messages");
            } catch (Throwable ignored2) {
                return null;
            }
        }
    }

    /**
     * Находит ВСЕ валидные пары координат карты в очищенной строке чата с точными индексами символов [start, end).
     * Используется для интерактивной подсветки самих цифр прямо внутри чата.
     */
    public static Seq<CoordMatch> findAllCoords(String plainText) {
        Seq<CoordMatch> result = new Seq<>();
        if (plainText == null || plainText.isEmpty() || Vars.world == null || Vars.world.width() <= 0) {
            return result;
        }

        int maxW = Vars.world.width();
        int maxH = Vars.world.height();
        int bodyStart = detectBodyStart(plainText);

        // 1. Явные скобки (x, y) / [x, y] и x:.. y:.. — ищем по всей строке (работают даже до двоеточия)
        collectMatches(COORD_BRACKETS, plainText, 0, maxW, maxH, result);
        collectMatches(COORD_XY, plainText, 0, maxW, maxH, result);

        // 2. Разделители (49, 145 / 49:145 / 49/145 / 49;145) и пробел (49 145) — сначала в теле после ника
        collectMatches(COORD_DELIM, plainText, bodyStart, maxW, maxH, result);
        collectMatches(COORD_SPACE, plainText, bodyStart, maxW, maxH, result);

        // Если после двоеточия ничего не нашлось (например, двоеточие стоит после координат), проверим всю строку на разделители
        if (result.isEmpty() && bodyStart > 0) {
            collectMatches(COORD_DELIM, plainText, 0, maxW, maxH, result);
        }

        result.sort((a, b) -> Integer.compare(a.start, b.start));
        return result;
    }

    private static void collectMatches(Pattern pattern, String text, int minStart, int maxW, int maxH, Seq<CoordMatch> out) {
        Matcher m = pattern.matcher(text);
        if (minStart > 0 && minStart < text.length()) {
            m.region(minStart, text.length());
        } else if (minStart >= text.length()) {
            return;
        }
        while (m.find()) {
            int s = m.start();
            int e = m.end();
            if (overlapsAny(out, s, e)) continue;
            try {
                int x = Integer.parseInt(m.group(1));
                int y = Integer.parseInt(m.group(2));
                if (x >= 0 && y >= 0 && x < maxW && y < maxH) {
                    out.add(new CoordMatch(s, e, x, y));
                }
            } catch (NumberFormatException ignored) {}
        }
    }

    private static boolean overlapsAny(Seq<CoordMatch> list, int start, int end) {
        for (int i = 0; i < list.size; i++) {
            CoordMatch c = list.get(i);
            if (start < c.end && end > c.start) return true;
        }
        return false;
    }

    /** Возвращает индекс начала текста сообщения после префикса отправителя вида «Ник: », либо 0. */
    private static int detectBodyStart(String plain) {
        int colonIdx = plain.indexOf(':');
        if (colonIdx > 0 && colonIdx < 36 && colonIdx + 1 < plain.length()) {
            // Если прямо перед и после ':' стоят цифры (например, «49:145»), это не ник, а координаты/время
            char prev = plain.charAt(colonIdx - 1);
            char next = plain.charAt(colonIdx + 1);
            if (Character.isDigit(prev) && Character.isDigit(next)) {
                return 0;
            }
            String before = plain.substring(0, colonIdx).trim();
            if (!before.equalsIgnoreCase("x") && !Strings.canParsePositiveInt(before)) {
                return colonIdx + 1;
            }
        }
        return 0;
    }

    /**
     * Извлекает первые валидные координаты карты из строки сообщения чата (или null, если их нет).
     */
    public static arc.math.geom.Point2 extractFirstCoord(String rawMessage) {
        if (rawMessage == null || Vars.world == null || Vars.world.width() <= 0) return null;
        String clean = Strings.stripColors(rawMessage).trim();
        if (clean.isEmpty()) return null;
        Seq<CoordMatch> matches = findAllCoords(clean);
        if (matches.isEmpty()) return null;
        CoordMatch first = matches.first();
        return new arc.math.geom.Point2(first.tileX, first.tileY);
    }

    /** Разбирает одно сообщение чата и сохраняет найденные валидные координаты карты. */
    public static void scanMessage(String rawMessage) {
        if (rawMessage == null || Vars.world == null || Vars.world.width() <= 0) return;
        String clean = Strings.stripColors(rawMessage).trim();
        if (clean.isEmpty()) return;

        // Пропускаем собственные системные тосты перелёта
        if (clean.startsWith("[Arf] Камера →")) return;

        Seq<CoordMatch> matches = findAllCoords(clean);
        for (int i = 0; i < matches.size; i++) {
            CoordMatch m = matches.get(i);
            recordCoord(m.tileX, m.tileY, clean);
        }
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
