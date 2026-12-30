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

    /** Вызывается каждый кадр: как только PlayerListFragment пересобрал список на Tab, достраивает наши панели. */
    @SuppressWarnings("unchecked")
    public static void update() {
        if (!Vars.state.isGame() || Vars.ui == null || Vars.ui.listfrag == null) return;

        PlayerListFragment lf = Vars.ui.listfrag;
        Table content = lf.content;
        if (content == null) return;

        try {
            boolean visible = Reflect.get(lf, "visible");
            if (!visible) return;

            Seq<Player> players = Reflect.get(lf, "players");
            if (players == null || players.isEmpty()) return;

            var children = content.getChildren();
            if (children == null || children.isEmpty()) return;

            // Уже достроено после последнего rebuild()?
            if (ROW_TAG.equals(children.first().name)) return;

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
        } catch (Throwable ignored) {}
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

            ArfAntiGrief.PlayerStats st = ArfAntiGrief.getPlayerStats(player);
            String statsLabel = "[lime]+" + st.built + "  [orange]-" + st.broken + "  [sky]*" + st.configured;

            bar.button(statsLabel, Styles.togglet, () -> {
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

    public static String formatKickCommand(Player player) {
        String template = ArfSettings.quickKickCommand();
        String cleanName = Strings.stripColors(player.name).trim();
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
