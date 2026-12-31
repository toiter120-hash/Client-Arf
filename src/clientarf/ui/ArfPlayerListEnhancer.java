package clientarf.ui;

import arc.Core;
import arc.scene.Element;
import arc.scene.Group;
import arc.scene.event.Touchable;
import arc.scene.ui.TextField;
import arc.scene.ui.layout.Cell;
import arc.scene.ui.layout.Table;
import arc.struct.Seq;
import arc.util.Reflect;
import arc.util.Strings;
import clientarf.core.ArfCamera;
import clientarf.core.ArfSettings;
import clientarf.core.ArfUtils;
import clientarf.features.ArfAntiGrief;
import clientarf.features.ArfAutoPilot;
import mindustry.Vars;
import mindustry.gen.Call;
import mindustry.gen.Icon;
import mindustry.gen.Player;
import mindustry.ui.Styles;
import mindustry.ui.fragments.PlayerListFragment;

/**
 * Расширение списка игроков на Tab (PlayerListFragment):
 * - Для каждого игрока добавляет компактную строку:
 *   1) Кликабельные счётчики: +построено / -сломано / *изменено (клик включает оверлей истории только этого игрока!)
 *   2) Кнопка «Ассист» (лететь за игроком в настраиваемом радиусе и помогать ему строить)
 *   3) Кнопка «Мешать» (лететь за игроком и делать противоположное: ломать его стройку, чинить его снос)
 *   4) Кнопка быстрого кика (пишет настраиваемую команду + ник игрока в чат)
 * - Также показывает компактный баннер сброса фильтра, когда включён оверлей одного игрока.
 */
public final class ArfPlayerListEnhancer {
    private static final String ROW_TAG = "arf-player-row";
    private static long lastRosterHash = 0L;
    private static String lastSearchText = "";
    private static boolean wasVisible = false;

    private ArfPlayerListEnhancer() {}

    public static void build(Group parent) {
        if (parent == null) return;

        // Плашка активного фильтра оверлея по одному игроку (чтобы легко сбросить в 1 клик)
        parent.fill(root -> {
            root.name = "client-arf-player-filter-bar";
            root.bottom();
            root.touchable = Touchable.childrenOnly;
            root.visible(() -> Vars.state.isGame()
                && Vars.ui.hudfrag.shown
                && ArfSettings.showHistoryOverlay
                && ArfAntiGrief.hasOverlayPlayerFilter());

            root.table(Styles.black6, bar -> {
                bar.margin(4f, 10f, 4f, 6f);
                bar.label(() -> {
                    String disp = ArfAntiGrief.getOverlayPlayerFilterDisplay();
                    return "[#7dd3fc]Оверлей истории: [white]" + (disp != null ? disp : "") + " [lightgray](только этот игрок)";
                }).padRight(8f);
                bar.button("Все игроки", ArfUtils.fitIcon(Icon.cancel), Styles.flatt, 14f, () -> {
                    ArfAntiGrief.clearOverlayPlayerFilter();
                    ArfUtils.toast("[lightgray]Оверлей истории: показаны все игроки");
                }).height(28f).width(126f);
            }).padBottom(12f);
        });
    }

    /**
     * Вызывается в Trigger.update (ДО Core.scene.act):
     * Пока состав игроков, команды и поиск не изменились, удерживает 20-тиковый таймер PlayerListFragment,
     * чтобы ванильный Tab не пересоздавал таблицу 3 раза в секунду (убирает моргание и сброс кнопок).
     */
    public static void update() {
        if (!Vars.state.isGame() || Vars.ui == null || Vars.ui.listfrag == null) {
            wasVisible = false;
            return;
        }

        PlayerListFragment lf = Vars.ui.listfrag;
        try {
            boolean visible = Reflect.get(lf, "visible");
            if (!visible) {
                wasVisible = false;
                return;
            }

            long hash = computeRosterHash();
            TextField searchField = Reflect.get(lf, "search");
            String searchText = searchField != null ? searchField.getText() : "";
            boolean alreadyEnhanced = isAlreadyEnhanced(lf.content);

            if (wasVisible && alreadyEnhanced && hash == lastRosterHash && searchText.equals(lastSearchText)) {
                arc.util.Interval timer = Reflect.get(lf, "timer");
                if (timer != null) {
                    timer.reset(0, 0f);
                }
            } else {
                lastRosterHash = hash;
                lastSearchText = searchText;
            }
            wasVisible = true;
        } catch (Throwable ignored) {}
    }

    /**
     * Вызывается в Trigger.uiDrawBegin (ПОСЛЕ Core.scene.act и СТРОГО ДО отрисовки UI):
     * Если PlayerListFragment только что пересобрал таблицу, синхронно достраивает строки и валидирует
     * layout до вывода кадра на экран — гарантированно 0 морганий.
     */
    @SuppressWarnings("unchecked")
    public static void onUiDrawBegin() {
        if (!Vars.state.isGame() || Vars.ui == null || Vars.ui.listfrag == null) return;

        PlayerListFragment lf = Vars.ui.listfrag;
        Table content = lf.content;
        if (content == null) return;

        try {
            boolean visible = Reflect.get(lf, "visible");
            if (!visible) return;
            if (isAlreadyEnhanced(content)) return;

            Seq<Player> players = Reflect.get(lf, "players");
            if (players == null || players.isEmpty()) return;

            var children = content.getChildren();
            if (children == null || children.isEmpty()) return;

            int count = Math.min(players.size, children.size);
            for (int i = 0; i < count; i++) {
                Element el = children.get(i);
                if (!(el instanceof Table rowTable)) continue;
                Player player = players.get(i);
                if (player == null) continue;

                enhanceRow(content, rowTable, player);
            }

            content.invalidateHierarchy();
            content.pack();
            // Синхронно пересчитываем layout контейнера Tab до отрисовки текущего кадра
            Element cur = content;
            for (int depth = 0; depth < 5 && cur != null; depth++) {
                if (cur instanceof arc.scene.ui.layout.WidgetGroup wg) {
                    wg.validate();
                }
                cur = cur.parent;
            }
        } catch (Throwable ignored) {}
    }

    private static boolean isAlreadyEnhanced(Table content) {
        if (content == null) return false;
        var children = content.getChildren();
        return children != null && !children.isEmpty() && ROW_TAG.equals(children.first().name);
    }

    private static long computeRosterHash() {
        long h = 1469598103934665603L;
        int n = 0;
        for (Player p : mindustry.gen.Groups.player) {
            if (p == null) continue;
            n++;
            h = (h ^ p.id) * 1099511628211L;
            h = (h ^ p.team().id) * 1099511628211L;
            h = (h ^ (p.admin ? 1 : 0)) * 1099511628211L;
            if (p.name != null) h = (h ^ p.name.hashCode()) * 1099511628211L;
        }
        return h ^ ((long) n << 32);
    }

    private static void enhanceRow(Table content, Table rowTable, Player player) {
        rowTable.name = ROW_TAG;

        Cell<?> outerCell = content.getCell(rowTable);
        if (outerCell != null) {
            outerCell.height(94f);
        }

        int cols = Math.max(1, rowTable.getCells().size);
        rowTable.row();
        rowTable.table(Styles.black5, bar -> {
            bar.margin(2f, 6f, 2f, 4f);
            bar.left();

            // Живые обновляемые счётчики (+построено / -сломано / *изменено) без пересборки таблицы
            bar.button(b -> {
                b.left();
                b.label(() -> {
                    ArfAntiGrief.PlayerStats st = ArfAntiGrief.getPlayerStats(player);
                    return "[lime]+" + st.built + "  [orange]-" + st.broken + "  [sky]*" + st.configured;
                }).left();
            }, Styles.togglet, () -> {
                ArfAntiGrief.toggleOverlayPlayerFilter(player);
                if (Core.input.shift()) {
                    var last = ArfAntiGrief.findLatestActionByPlayer(ArfAntiGrief.normalizeActorKey(player.name));
                    if (last != null) {
                        ArfCamera.lookAtTile(last.tileX, last.tileY);
                    }
                }
            }).checked(b -> ArfAntiGrief.isFilteringPlayer(player))
              .height(26f).growX().left().padRight(4f)
              .tooltip("Построено (+) / Сломано (-) / Изменено (*)\nЛКМ — оверлей истории только этого игрока\nShift+ЛКМ — ещё и перевести камеру");

            if (player != Vars.player) {
                bar.button(ArfUtils.fitIcon(Icon.hammer), Styles.clearNoneTogglei, 15f, () -> ArfAutoPilot.toggleAssistPlayer(player))
                    .checked(b -> ArfAutoPilot.isAssisting(player))
                    .size(28f, 26f).padLeft(2f)
                    .tooltip("Ассист: лететь за игроком (радиус " + ArfSettings.assistFollowRadius() + " кл.) и помогать строить");

                bar.button(ArfUtils.fitIcon(Icon.rotate), Styles.clearNoneTogglei, 15f, () -> ArfAutoPilot.toggleCounterPlayer(player))
                    .checked(b -> ArfAutoPilot.isCountering(player))
                    .size(28f, 26f).padLeft(2f)
                    .tooltip("Мешать игроку: ломать его постройки и восстанавливать сломанное");

                bar.button(ArfUtils.fitIcon(Icon.exit), Styles.cleari, 15f, () -> quickKick(player, Core.input.shift()))
                    .size(28f, 26f).padLeft(2f)
                    .tooltip("Быстрый кик: " + formatKickCommand(player) + "\nShift+ЛКМ — вставить в чат без отправки");
            }
        }).colspan(cols).growX().height(30f).padTop(2f);
    }

    private static final java.util.regex.Pattern LEADING_BRACKET_TAG =
        java.util.regex.Pattern.compile("^(?:\\[[^\\]]{1,32}\\]|\\([^)]{1,32}\\)|<[^>]{1,32}>|\\{[^}]{1,32}\\})\\s*");
    private static final java.util.regex.Pattern LEADING_LEVEL_WORD =
        java.util.regex.Pattern.compile("(?i)^(?:lvl|lv|level|ур|уровень|rank|ранг)\\.?\\s*\\d{1,5}\\s*[:|\\-–—•./]*\\s*");
    private static final java.util.regex.Pattern LEADING_LEVEL_NUM =
        java.util.regex.Pattern.compile("^\\d{1,5}\\s*(?:[|\\-–—/:•.]\\s*|\\s+(?=\\p{L}))");

    /**
     * Извлекает чистый ник игрока без цветовых тегов, уровней, рангов, приписок в скобках
     * ([15], [VIP], <Админ>, (42), LVL 12, 15 | ...) и иконок перед ником.
     */
    public static String extractCleanNick(String rawName) {
        if (rawName == null) return "";
        String fallback = Strings.stripColors(rawName).trim();
        if (fallback.isEmpty()) return "";

        String s = fallback;
        for (int iter = 0; iter < 12; iter++) {
            String before = s;

            // 1. Убираем ведущие пробелы, PUA-иконки Mindustry (\uE000-\uF8FF) и декоративные символы-разделители
            int start = 0;
            while (start < s.length()) {
                int cp = s.codePointAt(start);
                int charCount = Character.charCount(cp);
                boolean isPua = (cp >= 0xE000 && cp <= 0xF8FF);
                boolean isEmojiSym = (cp >= 0x1F300 && cp <= 0x1FAFF);
                boolean isDecor = (cp == '★' || cp == '☆' || cp == '♦' || cp == '♣' || cp == '♠' || cp == '♥'
                    || cp == '✦' || cp == '✧' || cp == '❖' || cp == '◆' || cp == '◇' || cp == '●' || cp == '○'
                    || cp == '•' || cp == '|' || cp == '/' || cp == ':' || cp == ';' || cp == '-' || cp == '–'
                    || cp == '—' || cp == '>' || cp == '»' || cp == '⚡');
                if (Character.isWhitespace(cp) || isPua || isEmojiSym || isDecor) {
                    start += charCount;
                } else {
                    break;
                }
            }
            if (start > 0 && start < s.length()) {
                s = s.substring(start).trim();
            }

            // 2. Убираем ведущие теги в скобках ([15], [VIP], (42), <Admin>, {PRO}), если после них есть ник
            java.util.regex.Matcher mBracket = LEADING_BRACKET_TAG.matcher(s);
            if (mBracket.find() && mBracket.end() < s.length()) {
                String rest = s.substring(mBracket.end()).trim();
                if (!rest.isEmpty()) s = rest;
            }

            // 3. Убираем ведущие уровни вида «LVL 42», «Ур. 15», «lv12»
            java.util.regex.Matcher mLvl = LEADING_LEVEL_WORD.matcher(s);
            if (mLvl.find() && mLvl.end() < s.length()) {
                String rest = s.substring(mLvl.end()).trim();
                if (!rest.isEmpty()) s = rest;
            }

            // 4. Убираем ведущий числовой уровень с разделителем («15 | Ник», «42. Ник», «15 Ник»)
            java.util.regex.Matcher mNum = LEADING_LEVEL_NUM.matcher(s);
            if (mNum.find() && mNum.end() < s.length()) {
                String rest = s.substring(mNum.end()).trim();
                if (!rest.isEmpty()) s = rest;
            }

            if (s.equals(before)) break;
        }

        return s.isEmpty() ? fallback : s;
    }

    public static String formatKickCommand(Player player) {
        String template = ArfSettings.quickKickCommand();
        String cleanName = extractCleanNick(player.name);
        if (template.contains("{name}") || template.contains("{id}")) {
            return template
                .replace("{name}", cleanName)
                .replace("{id}", String.valueOf(player.id));
        }
        return template + " " + cleanName;
    }

    public static void quickKick(Player player, boolean insertOnly) {
        if (player == null) return;
        String fullCmd = formatKickCommand(player);

        if (!insertOnly && ArfSettings.quickKickAutoSend()) {
            Call.sendChatMessage(fullCmd);
            ArfUtils.toast("[orange]Отправлено: " + fullCmd);
            return;
        }

        // Вставляем команду в поле чата, чтобы игрок мог дописать причину и нажать Enter
        try {
            if (Vars.ui != null && Vars.ui.listfrag != null) {
                boolean vis = Reflect.get(Vars.ui.listfrag, "visible");
                if (vis) Vars.ui.listfrag.toggle();
            }
            if (Vars.ui != null && Vars.ui.chatfrag != null) {
                if (!Vars.ui.chatfrag.shown()) {
                    Vars.ui.chatfrag.toggle();
                }
                TextField cf = Reflect.get(Vars.ui.chatfrag, "chatfield");
                if (cf != null) {
                    String text = fullCmd + " ";
                    cf.setText(text);
                    cf.setCursorPosition(text.length());
                    Core.scene.setKeyboardFocus(cf);
                }
            }
        } catch (Throwable t) {
            Call.sendChatMessage(fullCmd);
        }
    }
}
