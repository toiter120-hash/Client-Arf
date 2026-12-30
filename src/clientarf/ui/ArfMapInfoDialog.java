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
 * Окно информации о карте: правила, множители, статистика команд и переходы к залежам руд.
 */
public class ArfMapInfoDialog extends BaseDialog {
    private final Table body = new Table();
    private final ObjectMap<Item, IntSeq> oreTiles = new ObjectMap<>();
    private final ObjectIntMap<Item> oreCycle = new ObjectIntMap<>();

    public ArfMapInfoDialog() {
        super(Core.bundle.get("arf.mapinfo.title", "Информация о карте"));
        addCloseButton();
        shown(this::rebuild);
        cont.pane(body).width(560f).maxHeight(540f);
    }

    private void rebuild() {
        body.clear();
        oreTiles.clear();
        if (!Vars.state.isGame()) {
            body.add("[lightgray]Вы не в игре.").pad(12f);
            return;
        }

        // Заголовок карты
        body.table(Tex.button, t -> {
            t.margin(8f);
            t.add("[accent]" + Vars.state.map.name()).left().row();
            t.add("[lightgray]Автор: [white]" + Vars.state.map.author()
                + "  [lightgray]| Размер: [white]" + Vars.world.width() + "x" + Vars.world.height()
                + "  [lightgray]| Волна: [white]" + Vars.state.wave).left().padTop(4f);
        }).growX().padBottom(8f).row();

        // Правила и множители
        var r = Vars.state.rules;
        body.table(Styles.black5, t -> {
            t.margin(8f);
            t.add("[accent]Правила и множители").left().colspan(2).padBottom(4f).row();
            addRule(t, "Скорость постройки", Strings.fixed(r.buildSpeedMultiplier, 2) + "x");
            addRule(t, "Урон юнитов", Strings.fixed(r.unitDamageMultiplier, 2) + "x");
            addRule(t, "Здоровье юнитов", Strings.fixed(r.unitHealthMultiplier, 2) + "x");
            addRule(t, "Прочность блоков", Strings.fixed(r.blockHealthMultiplier, 2) + "x");
            addRule(t, "Урон блоков", Strings.fixed(r.blockDamageMultiplier, 2) + "x");
            addRule(t, "Солнечная энергия", Strings.fixed(r.solarMultiplier, 2) + "x");
            addRule(t, "Режим игры", r.pvp ? "PvP" : (r.attackMode ? "Атака" : "Выживание"));
            addRule(t, "Схемы", r.schematicsAllowed ? "[lime]Разрешены" : "[scarlet]Запрещены");
            addRule(t, "Запрещено блоков", String.valueOf(r.bannedBlocks.size));
            addRule(t, "Запрещено юнитов", String.valueOf(r.bannedUnits.size));
        }).growX().padBottom(8f).row();

        // Активные команды
        body.table(Styles.black5, t -> {
            t.margin(8f);
            t.add("[accent]Активные команды").left().colspan(4).padBottom(4f).row();
            for (Team team : Team.all) {
                if (!team.active()) continue;
                var d = team.data();
                if (d.buildings.isEmpty() && d.units.isEmpty()) continue;
                t.add("[#" + team.color + "]" + team.name).left().width(115f);
                t.add("Ядер: " + d.cores.size).left().width(90f);
                t.add("Блоков: " + d.buildings.size).left().width(125f);
                t.add("Юнитов: " + d.units.size).left().width(115f).row();
            }
        }).growX().padBottom(8f).row();

        // Залежи руд
        for (Tile tile : Vars.world.tiles) {
            Item drop = tile.drop();
            if (drop != null) {
                IntSeq seq = oreTiles.get(drop, IntSeq::new);
                if (seq.size < 2000) seq.add(tile.pos());
            }
        }

        body.table(Styles.black5, t -> {
            t.margin(8f);
            t.add("[accent]Ресурсы на карте (клик — навести камеру)").left().colspan(3).padBottom(6f).row();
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
                }).width(172f).height(36f).pad(2f);
                if (++col % 3 == 0) t.row();
            }
        }).growX().row();
    }

    private static void addRule(Table t, String key, String val) {
        t.add("[lightgray]" + key + ":").left().width(230f);
        t.add("[white]" + val).left().row();
    }
}
