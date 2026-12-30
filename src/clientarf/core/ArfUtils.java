package clientarf.core;

import arc.Core;
import arc.math.Mathf;
import arc.scene.style.Drawable;
import arc.scene.style.TextureRegionDrawable;
import arc.struct.ObjectMap;
import arc.struct.Seq;
import arc.util.Strings;
import arc.util.Time;
import mindustry.Vars;
import mindustry.game.Team;
import mindustry.type.Item;
import mindustry.type.UnitType;
import mindustry.world.Block;

/**
 * Shared client utilities: local chat feedback, fuzzy matching (biased Levenshtein),
 * scalable icon wrapper, and client-side packet rate-limit guard so automation never triggers server kicks.
 */
public final class ArfUtils {
    private static final int MAX_ACTIONS_PER_WINDOW = 22;
    private static final float WINDOW_SECONDS = 3f;

    private static int remainingActions = MAX_ACTIONS_PER_WINDOW;
    private static float windowTimer = 0f;
    private static final ObjectMap<Drawable, Drawable> scaledIconCache = new ObjectMap<>();

    private ArfUtils() {}

    /**
     * Оборачивает глиф-иконку Mindustry (Fonts$10) в чистый TextureRegionDrawable,
     * который честно масштабируется под заданный imageSize с сохранением пропорций (Scaling.fit)
     * и никогда не вылезает за границы кнопки.
     */
    public static Drawable fitIcon(Drawable icon) {
        if (icon == null) return null;
        Drawable cached = scaledIconCache.get(icon);
        if (cached != null) return cached;
        if (icon instanceof TextureRegionDrawable trd && trd.getRegion() != null) {
            TextureRegionDrawable copy = new TextureRegionDrawable(trd.getRegion());
            scaledIconCache.put(icon, copy);
            return copy;
        }
        return icon;
    }

    public static void updateRateLimit() {
        if (!Vars.net.client()) {
            remainingActions = MAX_ACTIONS_PER_WINDOW;
            return;
        }
        windowTimer += Time.delta;
        if (windowTimer >= WINDOW_SECONDS * 60f) {
            windowTimer = 0f;
            remainingActions = MAX_ACTIONS_PER_WINDOW;
        }
    }

    public static boolean canSendAction() {
        return !Vars.net.client() || remainingActions > 1;
    }

    public static boolean consumeAction() {
        if (!Vars.net.client()) return true;
        if (remainingActions <= 1) return false;
        remainingActions--;
        return true;
    }

    public static int getRemainingActions() {
        return remainingActions;
    }

    /** Prints a local client-only message in the chat overlay with Client-Arf tag. */
    public static void chat(String message) {
        if (Vars.ui != null && Vars.ui.chatfrag != null) {
            Vars.ui.chatfrag.addMessage("[#7dd3fc][Arf][] " + message);
        }
    }

    /** Prints a subtle toast/announcement on the HUD. */
    public static void toast(String message) {
        if (Vars.ui != null && Vars.ui.hudfrag != null) {
            Vars.ui.hudfrag.showToast(message);
        }
    }

    /** Returns true if a text field or dialog currently captures keyboard input. */
    public static boolean isTyping() {
        if (Core.scene == null) return false;
        if (Vars.ui != null && Vars.ui.chatfrag != null && Vars.ui.chatfrag.shown()) return true;
        if (Core.scene.getKeyboardFocus() instanceof arc.scene.ui.TextField) return true;
        return Core.scene.hasDialog();
    }

    /** Biased Levenshtein distance favoring prefix and substring matches (Foo's client style). */
    public static float fuzzyScore(String candidate, String query) {
        if (candidate == null || query == null) return 9999f;
        String a = Strings.stripColors(candidate).toLowerCase().trim();
        String b = Strings.stripColors(query).toLowerCase().trim();
        if (b.isEmpty()) return 0f;
        if (a.equals(b)) return -100f;
        if (a.startsWith(b)) return -50f + (a.length() - b.length()) * 0.1f;
        int idx = a.indexOf(b);
        if (idx >= 0) return -20f + idx * 0.25f + (a.length() - b.length()) * 0.05f;
        return levenshtein(a, b);
    }

    public static int levenshtein(String a, String b) {
        int m = a.length(), n = b.length();
        int[] prev = new int[n + 1];
        int[] curr = new int[n + 1];
        for (int j = 0; j <= n; j++) prev[j] = j;
        for (int i = 1; i <= m; i++) {
            curr[0] = i;
            char ca = a.charAt(i - 1);
            for (int j = 1; j <= n; j++) {
                int cost = ca == b.charAt(j - 1) ? 0 : 1;
                curr[j] = Math.min(Math.min(curr[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost);
            }
            int[] tmp = prev;
            prev = curr;
            curr = tmp;
        }
        return prev[n];
    }

    public static UnitType findUnit(String query) {
        if (query == null || query.isEmpty()) return null;
        return Vars.content.units().min(u -> Math.min(fuzzyScore(u.name, query), fuzzyScore(u.localizedName, query)));
    }

    public static Block findBlock(String query) {
        if (query == null || query.isEmpty()) return null;
        return Vars.content.blocks().min(b -> Math.min(fuzzyScore(b.name, query), fuzzyScore(b.localizedName, query)));
    }

    public static Item findItem(String query) {
        if (query == null || query.isEmpty()) return null;
        return Vars.content.items().min(i -> Math.min(fuzzyScore(i.name, query), fuzzyScore(i.localizedName, query)));
    }

    public static Team findTeam(String query) {
        if (query == null || query.isEmpty()) return Vars.player.team();
        if (Strings.canParsePositiveInt(query)) {
            int id = Strings.parseInt(query);
            if (id >= 0 && id < Team.all.length) return Team.all[id];
        }
        Team best = Vars.player.team();
        float bestScore = Float.MAX_VALUE;
        for (Team t : Team.baseTeams) {
            float s = fuzzyScore(t.name, query);
            if (s < bestScore) {
                bestScore = s;
                best = t;
            }
        }
        return best;
    }

    public static String formatTimeAgo(long timestampMs) {
        long sec = Math.max(0, (Time.millis() - timestampMs) / 1000L);
        if (sec < 60) return sec + "с";
        long min = sec / 60;
        long rem = sec % 60;
        return min + "м " + rem + "с";
    }

    public static String formatCompact(float value) {
        if (Math.abs(value) >= 1_000_000f) return Strings.fixed(value / 1_000_000f, 1) + "М";
        if (Math.abs(value) >= 1_000f) return Strings.fixed(value / 1_000f, 1) + "к";
        return String.valueOf(Mathf.round(value));
    }

    public static Seq<Block> sortedBlockMatches(String query, int limit) {
        Seq<Block> all = Vars.content.blocks().select(b -> b != mindustry.content.Blocks.air && b.uiIcon != null);
        all.sort(b -> Math.min(fuzzyScore(b.localizedName, query), fuzzyScore(b.name, query)));
        if (all.size > limit) all.truncate(limit);
        return all;
    }
}
