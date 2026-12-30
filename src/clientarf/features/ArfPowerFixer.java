package clientarf.features;

import arc.struct.IntSet;
import arc.struct.Seq;
import arc.util.Nullable;
import arc.util.Time;
import clientarf.core.ArfSettings;
import clientarf.core.ArfUtils;
import mindustry.Vars;
import mindustry.gen.Building;
import mindustry.gen.Call;
import mindustry.gen.Groups;
import mindustry.world.blocks.power.PowerDiode;
import mindustry.world.blocks.power.PowerGraph;
import mindustry.world.blocks.power.PowerNode;

/**
 * Power network monitor (PowerInfo) and automatic disconnected-grid connector (PowerFixer / !fixpower).
 */
public final class ArfPowerFixer {
    private static @Nullable PowerGraph mainGraph = null;
    private static float loopTimer = 0f;

    private ArfPowerFixer() {}

    public static @Nullable PowerGraph getMainGraph() {
        return mainGraph;
    }

    public static void reset() {
        mainGraph = null;
        loopTimer = 0f;
    }

    public static void update() {
        if (!Vars.state.isGame() || Vars.player == null) {
            mainGraph = null;
            return;
        }

        // Track largest allied power graph for HUD power bars
        PowerGraph largest = null;
        int largestSize = 0;
        for (var upd : Groups.powerGraph) {
            PowerGraph g = upd.graph();
            if (g != null && g.all.size > largestSize && g.all.first().team == Vars.player.team()) {
                largest = g;
                largestSize = g.all.size;
            }
        }
        mainGraph = largest;

        // Continuous auto-power-fixer loop (every 2 seconds)
        if (ArfSettings.powerFixerContinuous && !Vars.state.isPaused()) {
            loopTimer += Time.delta;
            if (loopTimer >= 120f) {
                loopTimer = 0f;
                fixPower(false);
            }
        }
    }

    /**
     * Scans allied PowerNodes and links disconnected grids (skipping nodes adjacent to PowerDiodes).
     * @param notify whether to post summary in local chat
     * @return number of link configs sent
     */
    public static int fixPower(boolean notify) {
        if (!Vars.state.isGame() || Vars.player == null) return 0;

        Seq<PowerNode.PowerNodeBuild> nodes = new Seq<>();
        Seq<Building> builds = Vars.player.team().data().buildings;
        for (int i = 0; i < builds.size; i++) {
            if (builds.get(i) instanceof PowerNode.PowerNodeBuild pn && pn.power != null) {
                if (!touchesDiode(pn)) {
                    nodes.add(pn);
                }
            }
        }

        if (nodes.size < 2) {
            if (notify) ArfUtils.chat("[lightgray]No disconnected power nodes found.");
            return 0;
        }

        int linked = 0;
        IntSet pairedGraphs = new IntSet();

        for (int i = 0; i < nodes.size; i++) {
            if (!ArfUtils.canSendAction()) break;
            PowerNode.PowerNodeBuild a = nodes.get(i);
            PowerNode blockA = (PowerNode) a.block;
            if (a.power.links.size >= blockA.maxNodes) continue;

            PowerGraph graphA = a.power.graph;
            for (int j = i + 1; j < nodes.size; j++) {
                PowerNode.PowerNodeBuild b = nodes.get(j);
                if (b.power.graph == graphA) continue;

                // Prioritize connecting grids where at least one has a deficit or no producers
                PowerGraph graphB = b.power.graph;
                int pairKey = Math.min(graphA.getID(), graphB.getID()) * 31 + Math.max(graphA.getID(), graphB.getID());
                if (pairedGraphs.contains(pairKey)) continue;

                if (blockA.linkValid(a, b) && !a.power.links.contains(b.pos())) {
                    if (ArfUtils.consumeAction()) {
                        Call.tileConfig(Vars.player, a, b.pos());
                        pairedGraphs.add(pairKey);
                        linked++;
                        break;
                    }
                }
            }
        }

        if (notify) {
            if (linked > 0) ArfUtils.chat("[lime]PowerFixer linked [accent]" + linked + "[] disconnected grid(s).");
            else ArfUtils.chat("[lightgray]All reachable power grids are already connected.");
        }
        return linked;
    }

    private static boolean touchesDiode(PowerNode.PowerNodeBuild node) {
        if (node.proximity == null) return false;
        for (int i = 0; i < node.proximity.size; i++) {
            if (node.proximity.get(i) instanceof PowerDiode.PowerDiodeBuild) return true;
        }
        return false;
    }
}
