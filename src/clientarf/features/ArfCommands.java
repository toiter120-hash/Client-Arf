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
 * Client-side command handler inspired by Foo's Client Commands.kt.
 * Executable via the Client-Arf Command Prompt (Ctrl+K) or panel button.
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

        register("help", "[cmd]", "List Client-Arf commands or inspect one", args -> {
            String p = ArfSettings.commandPrefix();
            if (args.length > 0) {
                CommandDef def = commands.get(args[0].toLowerCase());
                if (def != null) {
                    ArfUtils.chat("[accent]" + p + def.name + " [white]" + def.params + " [lightgray]- " + def.description);
                    return;
                }
            }
            StringBuilder sb = new StringBuilder("[accent]Client-Arf Commands:[]\n");
            for (CommandDef c : commands.values()) {
                sb.append("[orange]").append(p).append(c.name);
                if (!c.params.isEmpty()) sb.append(" [white]").append(c.params);
                sb.append(" [lightgray]- ").append(c.description).append("\n");
            }
            ArfUtils.chat(sb.toString().trim());
        });

        register("go", "[x] [y]", "Autopilot to tile coordinates (or last chat coords)", args -> {
            float tx, ty;
            if (args.length >= 2 && Strings.canParseFloat(args[0]) && Strings.canParseFloat(args[1])) {
                tx = Strings.parseFloat(args[0]);
                ty = Strings.parseFloat(args[1]);
            } else if (ArfCamera.lastTileCoords.x >= 0) {
                tx = ArfCamera.lastTileCoords.x;
                ty = ArfCamera.lastTileCoords.y;
            } else {
                ArfUtils.chat("[scarlet]Usage: go <x> <y>");
                return;
            }
            ArfAutoPilot.goToTile(tx, ty);
        });

        register("lookat", "[x] [y]", "Pan camera to tile coordinates (or last chat coords)", args -> {
            if (args.length >= 2 && Strings.canParseFloat(args[0]) && Strings.canParseFloat(args[1])) {
                ArfCamera.lookAtTile(Strings.parseFloat(args[0]), Strings.parseFloat(args[1]));
            } else if (ArfCamera.lastTileCoords.x >= 0) {
                ArfCamera.lookAtTile(ArfCamera.lastTileCoords.x, ArfCamera.lastTileCoords.y);
            } else {
                ArfUtils.chat("[scarlet]No coordinates provided or recorded yet.");
            }
        });

        register("here", "[msg...]", "Send your current coordinates in game chat", args -> {
            String msg = args.length > 0 ? String.join(" ", args) + " " : "";
            Call.sendChatMessage(msg + "(" + Vars.player.tileX() + ", " + Vars.player.tileY() + ")");
        });

        register("cursor", "[msg...]", "Send your cursor coordinates in game chat", args -> {
            String msg = args.length > 0 ? String.join(" ", args) + " " : "";
            int cx = Mathf.round(Core.input.mouseWorldX() / Vars.tilesize);
            int cy = Mathf.round(Core.input.mouseWorldY() / Vars.tilesize);
            Call.sendChatMessage(msg + "(" + cx + ", " + cy + ")");
        });

        register("shrug", "[msg...]", "Send ¯\\_(ツ)_/¯ in game chat", args -> {
            String msg = args.length > 0 ? " " + String.join(" ", args) : "";
            Call.sendChatMessage("¯\\_(ツ)_/¯" + msg);
        });

        register("unit", "<type>", "Control closest free unit of given type", args -> {
            if (args.length == 0) { ArfUtils.chat("[scarlet]Usage: unit <type>"); return; }
            UnitType type = ArfUtils.findUnit(args[0]);
            if (type == null) { ArfUtils.chat("[scarlet]Unit type not found."); return; }
            Unit u = ArfAutoPilot.findFreeUnit(type, Vars.player.x, Vars.player.y);
            if (u == null) {
                ArfUtils.chat("[scarlet]No free " + type.localizedName + " found.");
            } else if (ArfUtils.consumeAction()) {
                Call.unitControl(Vars.player, u);
                ArfUtils.chat("[lime]Controlled " + type.localizedName + " at (" + u.tileX() + ", " + u.tileY() + ")");
            }
        });

        register("uc", "<type>", "Control free unit closest to cursor", args -> {
            if (args.length == 0) { ArfUtils.chat("[scarlet]Usage: uc <type>"); return; }
            UnitType type = ArfUtils.findUnit(args[0]);
            if (type == null) { ArfUtils.chat("[scarlet]Unit type not found."); return; }
            Unit u = ArfAutoPilot.findFreeUnit(type, Core.input.mouseWorldX(), Core.input.mouseWorldY());
            if (u == null) {
                ArfUtils.chat("[scarlet]No free " + type.localizedName + " found.");
            } else if (ArfUtils.consumeAction()) {
                Call.unitControl(Vars.player, u);
                ArfUtils.chat("[lime]Controlled " + type.localizedName + " near cursor.");
            }
        });

        register("count", "<type>", "Count team units (free/players/logic/flagged)", args -> {
            if (args.length == 0) { ArfUtils.chat("[scarlet]Usage: count <type>"); return; }
            UnitType type = ArfUtils.findUnit(args[0]);
            if (type == null) { ArfUtils.chat("[scarlet]Unit type not found."); return; }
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
                + " | free=" + free + " players=" + players + " logic=" + logic + " flagged=" + flagged);
        });

        register("find", "<block>", "Find nearest block or ore and pan to it", args -> {
            if (args.length == 0) { ArfUtils.chat("[scarlet]Usage: find <block>"); return; }
            Block block = ArfUtils.findBlock(String.join(" ", args));
            if (block == null) { ArfUtils.chat("[scarlet]Block not found."); return; }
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
                ArfUtils.chat("[scarlet]No " + block.localizedName + " found on map.");
            } else {
                ArfCamera.lookAtTile(closest.x, closest.y);
                ArfUtils.chat("[lime]Found " + count + "x [accent]" + block.localizedName
                    + "[] — nearest at (" + closest.x + ", " + closest.y + ")");
            }
        });

        register("marker", "<name> [x] [y]", "Place a named map marker", args -> {
            if (args.length == 0) { ArfUtils.chat("[scarlet]Usage: marker <name> [x] [y]"); return; }
            int x = args.length >= 3 && Strings.canParseInt(args[1]) ? Strings.parseInt(args[1]) : Vars.player.tileX();
            int y = args.length >= 3 && Strings.canParseInt(args[2]) ? Strings.parseInt(args[2]) : Vars.player.tileY();
            ArfMarkers.add(x, y, args[0]);
            ArfUtils.chat("[lime]Added marker [accent]" + args[0] + "[] at (" + x + ", " + y + ")");
        });

        register("builder", "", "Start Auto-Build autopilot", args -> ArfAutoPilot.setMode(ArfAutoPilot.Mode.BUILD));

        register("miner", "[items...]", "Start Auto-Mine (optionally setting ore filter)", args -> {
            if (args.length > 0) {
                ArfAutoPilot.getMineFilter().clear();
                for (String a : args) {
                    Item it = ArfUtils.findItem(a);
                    if (it != null) ArfAutoPilot.getMineFilter().add(it);
                }
            }
            ArfAutoPilot.setMode(ArfAutoPilot.Mode.MINE);
        });

        register("buildmine", "", "Start hybrid Build + Mine autopilot", args -> ArfAutoPilot.setMode(ArfAutoPilot.Mode.BUILD_MINE));
        register("repair", "", "Start Auto-Repair autopilot", args -> ArfAutoPilot.setMode(ArfAutoPilot.Mode.REPAIR));

        register("assist", "<player>", "Assist a teammate's building", args -> {
            if (args.length == 0) { ArfUtils.chat("[scarlet]Usage: assist <player>"); return; }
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
                ArfUtils.chat("[scarlet]Player not found.");
            } else {
                ArfAutoPilot.assistPlayer(best);
            }
        });

        register("stop", "", "Stop autopilot and camera spectating", args -> {
            ArfAutoPilot.stop();
            ArfCamera.reset();
        });

        register("fixpower", "", "Connect disconnected allied power grids", args -> ArfPowerFixer.fixPower(true));

        register("scanprocs", "[patch]", "Scan allied processors for attem/grief logic", args -> {
            Seq<ArfAntiGrief.SuspiciousProc> found = ArfAntiGrief.scanProcessors();
            if (found.isEmpty()) {
                ArfUtils.chat("[lime]No suspicious processors detected.");
                return;
            }
            boolean doPatch = args.length > 0 && args[0].equalsIgnoreCase("patch");
            int patched = 0;
            for (ArfAntiGrief.SuspiciousProc sp : found) {
                ArfUtils.chat("[scarlet]! (" + sp.build.tileX() + ", " + sp.build.tileY() + ") [white]" + sp.reason);
                if (doPatch && ArfAntiGrief.patchProcessor(sp.build)) patched++;
            }
            if (doPatch) ArfUtils.chat("[lime]Patched " + patched + "/" + found.size + " processor(s).");
        });

        register("clearghosts", "", "Remove team block ghosts inside enemy turret range", args -> {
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
            ArfUtils.chat("[lime]Cleared " + removed + " unsafe ghost plan(s).");
        });

        register("mapinfo", "[team]", "Print map name, size, rules, and team stats", args -> {
            Team t = args.length > 0 ? ArfUtils.findTeam(args[0]) : Vars.player.team();
            ArfUtils.chat("[accent]" + Vars.state.map.name() + " [lightgray](" + Vars.world.width() + "x" + Vars.world.height() + ")"
                + " | Wave " + Vars.state.wave
                + " | Team " + t.name + ": " + t.data().buildings.size + " builds, " + t.data().units.size + " units"
                + " | BuildSpeed=" + Strings.fixed(Vars.state.rules.buildSpeedMultiplier, 2) + "x"
                + " | UnitDmg=" + Strings.fixed(Vars.state.rules.unitDamageMultiplier, 2) + "x");
        });

        register("tr", "<lang> <text...>", "Translate text via Google Translate", args -> {
            if (args.length < 2) { ArfUtils.chat("[scarlet]Usage: tr <lang> <text>"); return; }
            String lang = args[0];
            StringBuilder text = new StringBuilder();
            for (int i = 1; i < args.length; i++) {
                if (i > 1) text.append(' ');
                text.append(args[i]);
            }
            ArfChatTranslator.translate(text.toString(), lang, res ->
                Core.app.post(() -> ArfUtils.chat("[#93c5fd][TR→" + lang + "][white] " + res)));
        });

        register("js", "<code...>", "Evaluate local JavaScript snippet", args -> {
            if (args.length == 0) return;
            String code = String.join(" ", args);
            try {
                String out = Vars.mods.getScripts().runConsole(code);
                ArfUtils.chat("[accent]> " + out);
            } catch (Throwable t) {
                ArfUtils.chat("[scarlet]JS error: " + t.getMessage());
            }
        });
    }

    private static void register(String name, String params, String description, Handler handler) {
        commands.put(name, new CommandDef(name, params, description, handler));
    }

    /** Executes a command line (with or without leading prefix). Returns true if handled. */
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
            ArfUtils.chat("[scarlet]Unknown command: " + cmd + ". Type [accent]" + prefix + "help");
            return false;
        }

        String[] args = new String[parts.length - 1];
        System.arraycopy(parts, 1, args, 0, args.length);
        try {
            def.handler.run(args);
        } catch (Throwable t) {
            ArfUtils.chat("[scarlet]Command failed: " + t.getMessage());
        }
        return true;
    }
}
