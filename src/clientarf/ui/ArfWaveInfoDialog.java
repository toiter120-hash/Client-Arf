package clientarf.ui;

import arc.Core;
import arc.graphics.Color;
import arc.scene.ui.layout.Table;
import arc.struct.Seq;
import clientarf.core.ArfUtils;
import mindustry.Vars;
import mindustry.content.StatusEffects;
import mindustry.game.SpawnGroup;
import mindustry.gen.Icon;
import mindustry.gen.Tex;
import mindustry.graphics.Pal;
import mindustry.ui.Styles;
import mindustry.ui.dialogs.BaseDialog;

/**
 * Wave composition inspector showing unit counts, HP, shields, and status effects for current & upcoming waves.
 * Inspired by AbyssOfStarlight WaveInfoFrag.
 */
public class ArfWaveInfoDialog extends BaseDialog {
    private int waveOffset = 0;
    private boolean detailed = true;
    private final Table listTable = new Table();

    public ArfWaveInfoDialog() {
        super(Core.bundle.get("arf.waveinfo.title", "Wave Info"));
        addCloseButton();

        shown(() -> {
            waveOffset = 0;
            rebuild();
        });

        cont.table(controls -> {
            controls.button("-10", Styles.flatt, () -> { waveOffset = Math.max(-Vars.state.wave + 1, waveOffset - 10); rebuild(); }).size(56f, 36f);
            controls.button("-1", Styles.flatt, () -> { waveOffset = Math.max(-Vars.state.wave + 1, waveOffset - 1); rebuild(); }).size(48f, 36f);
            controls.button(Core.bundle.get("arf.waveinfo.now", "Now"), Styles.flatt, () -> { waveOffset = 0; rebuild(); }).size(72f, 36f);
            controls.button("+1", Styles.flatt, () -> { waveOffset += 1; rebuild(); }).size(48f, 36f);
            controls.button("+10", Styles.flatt, () -> { waveOffset += 10; rebuild(); }).size(56f, 36f);
            controls.button(Icon.list, Styles.clearNoneTogglei, () -> {
                detailed = !detailed;
                rebuild();
            }).checked(b -> detailed).size(40f, 36f).padLeft(8f).tooltip("Detailed HP/Shields");
        }).padBottom(8f).row();

        cont.pane(listTable).width(520f).maxHeight(520f);
    }

    private void rebuild() {
        listTable.clear();
        if (!Vars.state.isGame()) {
            listTable.add("[lightgray]Not in a game.").pad(12f);
            return;
        }

        int targetWave = Math.max(1, Vars.state.wave + waveOffset);
        int spawners = Math.max(1, Vars.spawner.countSpawns());

        listTable.table(Tex.button, hdr -> {
            hdr.add("[accent]Wave " + targetWave + " [lightgray](spawns: " + spawners + ")").left().growX();
        }).growX().padBottom(6f).row();

        Seq<SpawnGroup> spawns = Vars.state.rules.spawns;
        int totalUnits = 0;
        float totalHp = 0f;
        float totalShield = 0f;

        for (int i = 0; i < spawns.size; i++) {
            SpawnGroup g = spawns.get(i);
            int perSpawn = g.getSpawned(targetWave - 1);
            if (perSpawn <= 0 || g.type == null) continue;

            int count = g.spawn == -1 ? perSpawn * spawners : perSpawn;
            float shield = g.getShield(targetWave - 1);
            float hp = g.type.health * count;
            float sh = shield * count;

            totalUnits += count;
            totalHp += hp;
            totalShield += sh;

            final int finalCount = count;
            final float finalHp = hp;
            final float finalShield = sh;

            listTable.table(Styles.black5, row -> {
                row.margin(6f);
                row.image(g.type.uiIcon).size(28f).padRight(8f);
                row.add(g.type.localizedName).left().width(140f);
                row.add("[accent]x" + finalCount).left().width(64f);

                if (detailed) {
                    row.add("[#ff7b7b]HP " + ArfUtils.formatCompact(finalHp)).left().width(95f);
                    if (finalShield > 0f) {
                        row.add("[#7dd3fc]SH " + ArfUtils.formatCompact(finalShield)).left().width(90f);
                    }
                    if (g.effect != null && g.effect != StatusEffects.none) {
                        row.image(g.effect.uiIcon).size(20f).padLeft(4f);
                    }
                }
            }).growX().padBottom(4f).row();
        }

        if (totalUnits == 0) {
            listTable.add("[lightgray]No units scheduled for wave " + targetWave + ".").pad(16f).row();
        } else {
            final int tu = totalUnits;
            final float th = totalHp;
            final float ts = totalShield;
            listTable.table(Tex.button, sum -> {
                sum.margin(6f);
                sum.add("[accent]Total: [white]" + tu + " units").left().padRight(14f);
                sum.add("[#ff7b7b]HP: " + ArfUtils.formatCompact(th)).left().padRight(14f);
                if (ts > 0f) sum.add("[#7dd3fc]Shields: " + ArfUtils.formatCompact(ts)).left();
            }).growX().padTop(6f).row();
        }

        // Next 5 waves quick preview
        listTable.add("[lightgray]Upcoming waves:").left().padTop(10f).padBottom(4f).row();
        for (int w = targetWave + 1; w <= targetWave + 5; w++) {
            int waveNum = w;
            int cnt = 0;
            for (int i = 0; i < spawns.size; i++) {
                SpawnGroup g = spawns.get(i);
                int per = g.getSpawned(waveNum - 1);
                if (per > 0) cnt += (g.spawn == -1 ? per * spawners : per);
            }
            final int totalCnt = cnt;
            listTable.button("Wave " + waveNum + " — " + totalCnt + " units", Styles.flatt, () -> {
                waveOffset = waveNum - Vars.state.wave;
                rebuild();
            }).growX().height(32f).padBottom(2f).row();
        }
    }
}
