package clientarf.ui;

import arc.Core;
import arc.scene.ui.layout.Table;
import arc.struct.IntSeq;
import arc.struct.ObjectIntMap;
import arc.struct.ObjectMap;
import arc.util.Strings;
import clientarf.core.ArfCamera;
import clientarf.core.ArfUtils;
import mindustry.Vars;
import mindustry.game.Team;
import mindustry.gen.Tex;
import mindustry.type.Item;
import mindustry.ui.Styles;
import mindustry.ui.dialogs.BaseDialog;
import mindustry.world.Tile;

/**
 * Map & rules overview with team statistics and clickable ore deposit jumpers.
 * Inspired by AbyssOfStarlight MapInfoFrag.
 */
public class ArfMapInfoDialog extends BaseDialog {
    private final Table body = new Table();
    private final ObjectMap<Item, IntSeq> oreTiles = new ObjectMap<>();
    private final ObjectIntMap<Item> oreCycle = new ObjectIntMap<>();

    public ArfMapInfoDialog() {
        super(Core.bundle.get("arf.mapinfo.title", "Map Info"));
        addCloseButton();
        shown(this::rebuild);
        cont.pane(body).width(540f).maxHeight(540f);
    }

    private void rebuild() {
        body.clear();
        oreTiles.clear();
        if (!Vars.state.isGame()) {
            body.add("[lightgray]Not in a game.").pad(12f);
            return;
        }

        // Map header
        body.table(Tex.button, t -> {
            t.margin(8f);
            t.add("[accent]" + Vars.state.map.name()).left().row();
            t.add("[lightgray]Author: [white]" + Vars.state.map.author()
                + "  [lightgray]| Size: [white]" + Vars.world.width() + "x" + Vars.world.height()
                + "  [lightgray]| Wave: [white]" + Vars.state.wave).left().padTop(4f);
        }).growX().padBottom(8f).row();

        // Key rules / multipliers
        var r = Vars.state.rules;
        body.table(Styles.black5, t -> {
            t.margin(8f);
            t.add("[accent]Rules & Multipliers").left().colspan(2).padBottom(4f).row();
            addRule(t, "Build Speed", Strings.fixed(r.buildSpeedMultiplier, 2) + "x");
            addRule(t, "Unit Damage", Strings.fixed(r.unitDamageMultiplier, 2) + "x");
            addRule(t, "Unit Health", Strings.fixed(r.unitHealthMultiplier, 2) + "x");
            addRule(t, "Block Health", Strings.fixed(r.blockHealthMultiplier, 2) + "x");
            addRule(t, "Block Damage", Strings.fixed(r.blockDamageMultiplier, 2) + "x");
            addRule(t, "Solar Multiplier", Strings.fixed(r.solarMultiplier, 2) + "x");
            addRule(t, "PvP / Attack", r.pvp ? "PvP" : (r.attackMode ? "Attack" : "Survival"));
            addRule(t, "Schematics", r.schematicsAllowed ? "[lime]Allowed" : "[scarlet]Disabled");
            addRule(t, "Banned Blocks", String.valueOf(r.bannedBlocks.size));
            addRule(t, "Banned Units", String.valueOf(r.bannedUnits.size));
        }).growX().padBottom(8f).row();

        // Active teams
        body.table(Styles.black5, t -> {
            t.margin(8f);
            t.add("[accent]Active Teams").left().colspan(4).padBottom(4f).row();
            for (Team team : Team.all) {
                if (!team.active()) continue;
                var d = team.data();
                if (d.buildings.isEmpty() && d.units.isEmpty()) continue;
                t.add("[#" + team.color + "]" + team.name).left().width(110f);
                t.add("Cores: " + d.cores.size).left().width(90f);
                t.add("Builds: " + d.buildings.size).left().width(120f);
                t.add("Units: " + d.units.size).left().width(110f).row();
            }
        }).growX().padBottom(8f).row();

        // Scan ore deposits (sampled step for speed on huge maps)
        for (Tile tile : Vars.world.tiles) {
            Item drop = tile.drop();
            if (drop != null) {
                IntSeq seq = oreTiles.get(drop, IntSeq::new);
                if (seq.size < 2000) seq.add(tile.pos());
            }
        }

        body.table(Styles.black5, t -> {
            t.margin(8f);
            t.add("[accent]Resources (click to pan camera)").left().colspan(3).padBottom(6f).row();
            int col = 0;
            for (var entry : oreTiles.entries()) {
                Item item = entry.key;
                IntSeq positions = entry.value;
                t.button(b -> {
                    b.image(item.uiIcon).size(22f).padRight(6f);
                    b.add(item.localizedName + " (" + positions.size + ")").left();
                }, Styles.flatt, () -> {
                    if (positions.isEmpty()) return;
                    int idx = oreCycle.get(item, 0) % positions.size;
                    oreCycle.put(item, idx + 1);
                    Tile target = Vars.world.tile(positions.get(idx));
                    if (target != null) {
                        ArfCamera.lookAtTile(target.x, target.y);
                        hide();
                        ArfUtils.toast("[accent]" + item.localizedName + " (" + target.x + ", " + target.y + ")");
                    }
                }).width(165f).height(36f).pad(2f);
                if (++col % 3 == 0) t.row();
            }
        }).growX().row();
    }

    private static void addRule(Table t, String key, String val) {
        t.add("[lightgray]" + key + ":").left().width(210f);
        t.add("[white]" + val).left().row();
    }
}
