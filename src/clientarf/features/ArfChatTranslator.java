package clientarf.features;

import arc.Core;
import arc.func.Cons;
import arc.util.Http;
import arc.util.Strings;
import arc.util.Time;
import arc.util.serialization.Jval;
import clientarf.core.ArfSettings;
import clientarf.core.ArfUtils;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

/**
 * Keyless chat translator via public Google Translate endpoints with automatic fallback & rate-limit cooldowns.
 * Inspired by AbyssOfStarlight ChatTranslator.
 */
public final class ArfChatTranslator {
    public static final String[] LANGUAGES = {
        "ru", "en", "uk", "de", "fr", "es", "pt", "pl", "tr", "zh-CN", "ja", "ko"
    };

    private static final String[] ENDPOINTS = {
        "https://translate.googleapis.com/translate_a/single?client=gtx&sl=auto&dt=t&tl=",
        "https://clients5.google.com/translate_a/t?client=dict-chrome-ex&sl=auto&tl="
    };

    private static final String USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Safari/537.36";

    private static final long[] endpointCooldownUntil = new long[ENDPOINTS.length];

    private ArfChatTranslator() {}

    /** Translates incoming multiplayer chat messages if enabled in settings. */
    public static void handleIncomingChat(String sender, String rawMessage) {
        if (!ArfSettings.translateIncoming()) return;
        if (rawMessage == null) return;
        String clean = Strings.stripColors(rawMessage).trim();
        if (clean.length() < 2 || clean.startsWith("/") || clean.startsWith(ArfSettings.commandPrefix())) return;

        String targetLang = ArfSettings.translateTargetLang();
        translate(clean, targetLang, translated -> {
            if (translated == null || translated.equalsIgnoreCase(clean)) return;
            Core.app.post(() -> ArfUtils.chat("[#93c5fd][Перевод→" + targetLang + "] " + sender + "[white]: " + translated));
        });
    }

    /** Translates arbitrary text asynchronously into targetLang and invokes onResult on completion. */
    public static void translate(String text, String targetLang, Cons<String> onResult) {
        if (text == null || text.isBlank()) return;
        tryEndpoint(0, text, targetLang, onResult);
    }

    private static void tryEndpoint(int index, String text, String targetLang, Cons<String> onResult) {
        if (index >= ENDPOINTS.length) return;

        long now = Time.millis();
        if (now < endpointCooldownUntil[index]) {
            tryEndpoint(index + 1, text, targetLang, onResult);
            return;
        }

        String encoded = URLEncoder.encode(text, StandardCharsets.UTF_8);
        String url = ENDPOINTS[index] + URLEncoder.encode(targetLang, StandardCharsets.UTF_8) + "&q=" + encoded;

        Http.get(url)
            .header("User-Agent", USER_AGENT)
            .timeout(5000)
            .error(err -> {
                endpointCooldownUntil[index] = Time.millis() + 30_000L;
                tryEndpoint(index + 1, text, targetLang, onResult);
            })
            .submit(res -> {
                if (res.getStatus() != Http.HttpStatus.OK) {
                    endpointCooldownUntil[index] = Time.millis() + 60_000L;
                    tryEndpoint(index + 1, text, targetLang, onResult);
                    return;
                }
                String parsed = parseResponse(res.getResultAsString(), index);
                if (parsed != null && !parsed.isBlank()) {
                    onResult.get(parsed);
                }
            });
    }

    private static String parseResponse(String body, int endpointIndex) {
        try {
            Jval json = Jval.read(body);
            if (!json.isArray() || json.asArray().isEmpty()) return null;

            if (endpointIndex == 0) {
                // translate_a/single format: [[["translated","orig",...], ...], ...]
                Jval outer = json.asArray().get(0);
                if (!outer.isArray()) return null;
                StringBuilder sb = new StringBuilder();
                for (Jval seg : outer.asArray()) {
                    if (seg.isArray() && !seg.asArray().isEmpty() && seg.asArray().get(0).isString()) {
                        sb.append(seg.asArray().get(0).asString());
                    }
                }
                return sb.toString().trim();
            } else {
                // clients5 format: [["translated", "srcLang"]] or ["translated"]
                Jval first = json.asArray().get(0);
                if (first.isString()) return first.asString().trim();
                if (first.isArray() && !first.asArray().isEmpty()) return first.asArray().get(0).asString().trim();
            }
        } catch (Throwable ignored) {}
        return null;
    }
}
