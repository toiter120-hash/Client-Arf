package clientarf.features;

import arc.Core;
import arc.math.Mathf;
import arc.struct.OrderedMap;
import arc.struct.Seq;
import arc.util.Strings;
import clientarf.core.ArfCamera;
import clientarf.core.ArfSettings;
import clientarf.core.ArfUtils;
import mindustry.Vars;
import mindustry.ai.types.LogicAI;
import mindustry.entities.Units;
import mindustry.game.Team;
import mindustry.gen.Call;
import mindustry.gen.Groups;
import mindustry.gen.Player;
import mindustry.gen.Unit;
import mindustry.type.Item;
import mindustry.type.UnitType;
import mindustry.world.Block;
import mindustry.world.Tile;

/**
 * Клиентские команды Client-Arf (по мотивам Foo's Client / FD).
 * Доступны через командную строку (Ctrl+K) или кнопку в HUD-панели.
 */
public final class ArfCommands {
    @FunctionalInterface
    public interface Handler {
        void run(String[] args);
    }

    public static class CommandDef {
        public final String name;
        public final String params;
        public final String description;
        public final Handler handler;

        public CommandDef(String name, String params, String description, Handler handler) {
            this.name = name;
            this.params = params;
            this.description = description;
            this.handler = handler;
        }
    }

    private static final OrderedMap<String, CommandDef> commands = new OrderedMap<>();
    private static boolean initialized = false;

    private ArfCommands() {}

    public static OrderedMap<String, CommandDef> all() {
        init();
        return commands;
    }

    public static void init() {
        if (initialized) return;
        initialized = true;

        register("help", "[команда]", "Показать список команд Client-Arf или справку по команде", args -> {
            String p = ArfSettings.commandPrefix();
            if (args.length > 0) {
                CommandDef def = commands.get(args[0].toLowerCase());
                if (def != null) {
                    ArfUtils.chat("[accent]" + p + def.name + " [white]" + def.params + " [lightgray]— " + def.description);
                    return;
                }
            }
            StringBuilder sb = new StringBuilder("[accent]Команды Client-Arf:[]\n");
            for (CommandDef c : commands.values()) {
                sb.append("[orange]").append(p).append(c.name);
                if (!c.params.isEmpty()) sb.append(" [white]").append(c.params);
                sb.append(" [lightgray]— ").append(c.description).append("\n");
            }
            ArfUtils.chat(sb.toString().trim());
        });

        register("go", "[x] [y]", "Полёт автопилота к координатам (или последним из чата)", args -> {
            float tx, ty;
            if (args.length >= 2 && Strings.canParseFloat(args[0]) && Strings.canParseFloat(args[1])) {
                tx = Strings.parseFloat(args[0]);
                ty = Strings.parseFloat(args[1]);
            } else if (ArfCamera.lastTileCoords.x >= 0) {
                tx = ArfCamera.lastTileCoords.x;
                ty = ArfCamera.lastTileCoords.y;
            } else {
                ArfUtils.chat("[scarlet]Использование: go <x> <y>");
                return;
            }
            ArfAutoPilot.goToTile(tx, ty);
        });

        register("lookat", "[x] [y]", "Навести камеру на координаты (или последние из чата)", args -> {
            if (args.length >= 2 && Strings.canParseFloat(args[0]) && Strings.canParseFloat(args[1])) {
                ArfCamera.lookAtTile(Strings.parseFloat(args[0]), Strings.parseFloat(args[1]));
            } else if (ArfCamera.lastTileCoords.x >= 0) {
                ArfCamera.lookAtTile(ArfCamera.lastTileCoords.x, ArfCamera.lastTileCoords.y);
            } else {
                ArfUtils.chat("[scarlet]Координаты не указаны и не найдены в чате.");
            }
        });

        register("here", "[сообщение...]", "Отправить свои координаты в игровой чат", args -> {
            String msg = args.length > 0 ? String.join(" ", args) + " " : "";
            Call.sendChatMessage(msg + "(" + Vars.player.tileX() + ", " + Vars.player.tileY() + ")");
        });

        register("cursor", "[сообщение...]", "Отправить координаты курсора в игровой чат", args -> {
            String msg = args.length > 0 ? String.join(" ", args) + " " : "";
            int cx = Mathf.round(Core.input.mouseWorldX() / Vars.tilesize);
            int cy = Mathf.round(Core.input.mouseWorldY() / Vars.tilesize);
            Call.sendChatMessage(msg + "(" + cx + ", " + cy + ")");
        });

        register("shrug", "[сообщение...]", "Отправить ¯\\_(ツ)_/¯ в чат", args -> {
            String msg = args.length > 0 ? " " + String.join(" ", args) : "";
            Call.sendChatMessage("¯\\_(ツ)_/¯" + msg);
        });

        register("unit", "<тип>", "Пересесть в ближайшего свободного юнита", args -> {
            if (args.length == 0) { ArfUtils.chat("[scarlet]Использование: unit <тип>"); return; }
            UnitType type = ArfUtils.findUnit(args[0]);
            if (type == null) { ArfUtils.chat("[scarlet]Тип юнита не найден."); return; }
            Unit u = ArfAutoPilot.findFreeUnit(type, Vars.player.x, Vars.player.y);
            if (u == null) {
                ArfUtils.chat("[scarlet]Свободных юнитов типа " + type.localizedName + " нет.");
            } else if (ArfUtils.consumeAction()) {
                Call.unitControl(Vars.player, u);
                ArfUtils.chat("[lime]Выбран юнит " + type.localizedName + " на (" + u.tileX() + ", " + u.tileY() + ")");
            }
        });

        register("uc", "<тип>", "Пересесть в свободного юнита ближе к курсору", args -> {
            if (args.length == 0) { ArfUtils.chat("[scarlet]Использование: uc <тип>"); return; }
            UnitType type = ArfUtils.findUnit(args[0]);
            if (type == null) { ArfUtils.chat("[scarlet]Тип юнита не найден."); return; }
            Unit u = ArfAutoPilot.findFreeUnit(type, Core.input.mouseWorldX(), Core.input.mouseWorldY());
            if (u == null) {
                ArfUtils.chat("[scarlet]Свободных юнитов типа " + type.localizedName + " нет.");
            } else if (ArfUtils.consumeAction()) {
                Call.unitControl(Vars.player, u);
                ArfUtils.chat("[lime]Выбран юнит " + type.localizedName + " рядом с курсором.");
            }
        });

        register("count", "<тип>", "Подсчёт юнитов команды (свободные/игроки/логика/флаг)", args -> {
            if (args.length == 0) { ArfUtils.chat("[scarlet]Использование: count <тип>"); return; }
            UnitType type = ArfUtils.findUnit(args[0]);
            if (type == null) { ArfUtils.chat("[scarlet]Тип юнита не найден."); return; }
            Seq<Unit> list = Vars.player.team().data().unitCache(type);
            int total = 0, players = 0, logic = 0, free = 0, flagged = 0;
            if (list != null) {
                for (Unit u : list) {
                    total++;
                    if (u.flag != 0) flagged++;
                    if (u.isPlayer()) players++;
                    else if (u.controller() instanceof LogicAI) logic++;
                    else free++;
                }
            }
            int cap = Units.getCap(Vars.player.team());
            ArfUtils.chat("[accent]" + type.localizedName + "[white]: " + total + "/" + cap
                + " | своб.=" + free + " игроки=" + players + " логика=" + logic + " с флагом=" + flagged);
        });

        register("find", "<блок>", "Найти ближайший блок или руду и навести камеру", args -> {
            if (args.length == 0) { ArfUtils.chat("[scarlet]Использование: find <блок>"); return; }
            Block block = ArfUtils.findBlock(String.join(" ", args));
            if (block == null) { ArfUtils.chat("[scarlet]Блок не найден."); return; }
            Tile closest = null;
            float bestDst = Float.MAX_VALUE;
            int count = 0;
            for (Tile t : Vars.world.tiles) {
                if (!t.isCenter()) continue;
                if (t.block() != block && t.floor() != block && t.overlay() != block) continue;
                count++;
                float d = t.dst2(Vars.player);
                if (d < bestDst) {
                    bestDst = d;
                    closest = t;
                }
            }
            if (closest == null) {
                ArfUtils.chat("[scarlet]Блок " + block.localizedName + " на карте не найден.");
            } else {
                ArfCamera.lookAtTile(closest.x, closest.y);
                ArfUtils.chat("[lime]Найдено " + count + " шт. [accent]" + block.localizedName
                    + "[] — ближайший на (" + closest.x + ", " + closest.y + ")");
            }
        });

        register("marker", "<имя> [x] [y]", "Поставить именованную метку на карте", args -> {
            if (args.length == 0) { ArfUtils.chat("[scarlet]Использование: marker <имя> [x] [y]"); return; }
            int x = args.length >= 3 && Strings.canParseInt(args[1]) ? Strings.parseInt(args[1]) : Vars.player.tileX();
            int y = args.length >= 3 && Strings.canParseInt(args[2]) ? Strings.parseInt(args[2]) : Vars.player.tileY();
            ArfMarkers.add(x, y, args[0]);
            ArfUtils.chat("[lime]Добавлена метка [accent]" + args[0] + "[] на (" + x + ", " + y + ")");
        });

        register("builder", "", "Включить автопилот стройки", args -> ArfAutoPilot.setMode(ArfAutoPilot.Mode.BUILD));

        register("miner", "[руды...]", "Включить автопилот копания (опционально фильтр руд)", args -> {
            if (args.length > 0) {
                ArfAutoPilot.getMineFilter().clear();
                for (String a : args) {
                    Item it = ArfUtils.findItem(a);
                    if (it != null) ArfAutoPilot.getMineFilter().add(it);
                }
            }
            ArfAutoPilot.setMode(ArfAutoPilot.Mode.MINE);
        });

        register("buildmine", "", "Режим Стройка + Копание", args -> ArfAutoPilot.setMode(ArfAutoPilot.Mode.BUILD_MINE));
        register("repair", "", "Включить автопилот ремонта", args -> ArfAutoPilot.setMode(ArfAutoPilot.Mode.REPAIR));

        register("assist", "<игрок>", "Помогать указанному игроку в стройке", args -> {
            if (args.length == 0) { ArfUtils.chat("[scarlet]Использование: assist <игрок>"); return; }
            String q = String.join(" ", args);
            Player best = null;
            float bestScore = Float.MAX_VALUE;
            for (Player p : Groups.player) {
                if (p == Vars.player) continue;
                float s = ArfUtils.fuzzyScore(p.name, q);
                if (s < bestScore) {
                    bestScore = s;
                    best = p;
                }
            }
            if (best == null) {
                ArfUtils.chat("[scarlet]Игрок не найден.");
            } else {
                ArfAutoPilot.assistPlayer(best);
            }
        });

        register("counter", "<игрок>", "Противодействовать игроку (ломать его стройку, чинить снос)", args -> {
            if (args.length == 0) { ArfUtils.chat("[scarlet]Использование: counter <игрок>"); return; }
            String q = String.join(" ", args);
            Player best = null;
            float bestScore = Float.MAX_VALUE;
            for (Player p : Groups.player) {
                if (p == Vars.player) continue;
                float s = ArfUtils.fuzzyScore(p.name, q);
                if (s < bestScore) {
                    bestScore = s;
                    best = p;
                }
            }
            if (best == null) {
                ArfUtils.chat("[scarlet]Игрок не найден.");
            } else {
                ArfAutoPilot.counterPlayer(best);
            }
        });

        register("stop", "", "Остановить автопилот и сбросить камеру", args -> {
            ArfAutoPilot.stop();
            ArfCamera.reset();
        });

        register("fixpower", "", "Соединить разорванные союзные энергосети", args -> ArfPowerFixer.fixPower(true));

        register("scanprocs", "[patch]", "Проверить процессоры на вредоносный код (Анти-Attem)", args -> {
            Seq<ArfAntiGrief.SuspiciousProc> found = ArfAntiGrief.scanProcessors();
            if (found.isEmpty()) {
                ArfUtils.chat("[lime]Подозрительных процессоров не обнаружено.");
                return;
            }
            boolean doPatch = args.length > 0 && (args[0].equalsIgnoreCase("patch") || args[0].equalsIgnoreCase("патч"));
            int patched = 0;
            for (ArfAntiGrief.SuspiciousProc sp : found) {
                ArfUtils.chat("[scarlet]! (" + sp.build.tileX() + ", " + sp.build.tileY() + ") [white]" + sp.reason);
                if (doPatch && ArfAntiGrief.patchProcessor(sp.build)) patched++;
            }
            if (doPatch) ArfUtils.chat("[lime]Пропатчено процессоров: " + patched + "/" + found.size);
        });

        register("clearghosts", "", "Удалить призраки построек команды в зоне вражеских турелей", args -> {
            if (Vars.player == null) return;
            var plans = Vars.player.team().data().plans;
            int removed = 0;
            for (int i = plans.size - 1; i >= 0; i--) {
                var bp = plans.get(i);
                if (ArfAutoPilot.isInEnemyTurretRange(bp.x * Vars.tilesize, bp.y * Vars.tilesize, true)) {
                    plans.removeIndex(i);
                    removed++;
                }
            }
            ArfUtils.chat("[lime]Удалено опасных призраков построек: " + removed);
        });

        register("mapinfo", "[команда]", "Показать краткую сводку по карте и правилам", args -> {
            Team t = args.length > 0 ? ArfUtils.findTeam(args[0]) : Vars.player.team();
            ArfUtils.chat("[accent]" + Vars.state.map.name() + " [lightgray](" + Vars.world.width() + "x" + Vars.world.height() + ")"
                + " | Волна " + Vars.state.wave
                + " | Команда " + t.name + ": построек " + t.data().buildings.size + ", юнитов " + t.data().units.size
                + " | Скор. стройки=" + Strings.fixed(Vars.state.rules.buildSpeedMultiplier, 2) + "x"
                + " | Урон юнитов=" + Strings.fixed(Vars.state.rules.unitDamageMultiplier, 2) + "x");
        });

        register("tr", "<язык> <текст...>", "Перевести текст через Google Translate", args -> {
            if (args.length < 2) { ArfUtils.chat("[scarlet]Использование: tr <язык> <текст>"); return; }
            String lang = args[0];
            StringBuilder text = new StringBuilder();
            for (int i = 1; i < args.length; i++) {
                if (i > 1) text.append(' ');
                text.append(args[i]);
            }
            ArfChatTranslator.translate(text.toString(), lang, res ->
                Core.app.post(() -> ArfUtils.chat("[#93c5fd][Перевод→" + lang + "][white] " + res)));
        });

        register("restart", "", "Перезапустить Mindustry автоматически", args -> ArfAutoRestart.restartNow(true));

        register("js", "<код...>", "Выполнить локальный JavaScript-код", args -> {
            if (args.length == 0) return;
            String code = String.join(" ", args);
            try {
                String out = Vars.mods.getScripts().runConsole(code);
                ArfUtils.chat("[accent]> " + out);
            } catch (Throwable t) {
                ArfUtils.chat("[scarlet]Ошибка JS: " + t.getMessage());
            }
        });
    }

    private static void register(String name, String params, String description, Handler handler) {
        commands.put(name, new CommandDef(name, params, description, handler));
    }

    /** Выполняет строку команды (с префиксом или без). Возвращает true, если команда распознана. */
    public static boolean execute(String rawInput) {
        init();
        if (rawInput == null) return false;
        String trimmed = rawInput.trim();
        if (trimmed.isEmpty()) return false;

        String prefix = ArfSettings.commandPrefix();
        if (trimmed.startsWith(prefix)) {
            trimmed = trimmed.substring(prefix.length()).trim();
        }
        if (trimmed.isEmpty()) return false;

        String[] parts = trimmed.split("\\s+");
        String cmd = parts[0].toLowerCase();
        CommandDef def = commands.get(cmd);
        if (def == null) {
            ArfUtils.chat("[scarlet]Неизвестная команда: " + cmd + ". Введите [accent]" + prefix + "help");
            return false;
        }

        String[] args = new String[parts.length - 1];
        System.arraycopy(parts, 1, args, 0, args.length);
        try {
            def.handler.run(args);
        } catch (Throwable t) {
            ArfUtils.chat("[scarlet]Ошибка выполнения команды: " + t.getMessage());
        }
        return true;
    }
}
