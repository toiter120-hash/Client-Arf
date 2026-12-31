package clientarf.ui;

import arc.Core;
import arc.input.KeyCode;
import arc.math.Mathf;
import arc.math.geom.Point2;
import arc.scene.Group;
import arc.scene.event.InputEvent;
import arc.scene.event.InputListener;
import arc.scene.event.Touchable;
import arc.scene.ui.Image;
import arc.scene.ui.layout.Table;
import arc.struct.IntSet;
import arc.struct.Queue;
import arc.util.Scaling;
import arc.util.Time;
import clientarf.core.ArfSettings;
import clientarf.core.ArfUtils;
import mindustry.Vars;
import mindustry.core.UI;
import mindustry.entities.units.BuildPlan;
import mindustry.game.Team;
import mindustry.game.Teams;
import mindustry.gen.Building;
import mindustry.gen.Groups;
import mindustry.gen.Icon;
import mindustry.gen.Player;
import mindustry.gen.Unit;
import mindustry.type.Item;
import mindustry.type.ItemStack;
import mindustry.ui.Styles;
import mindustry.world.Block;
import mindustry.world.blocks.ConstructBlock;
import mindustry.world.blocks.storage.CoreBlock;

/**
 * Перетаскиваемое HUD-окно (включается в настройках Client-Arf):
 * показывает, какие ресурсы нужны для постройки призраков конструкций
 * (очереди стройки, разрушенных призраков команды и незавершённых строек)
 * и сколько времени уйдёт на их постройку вашим юнитом и всеми строителями команды.
 */
public class ArfGhostCostHud {
    private static final int MODE_ALL = 0;      // Все призраки (очередь + снесённые + строятся)
    private static final int MODE_OWN = 1;      // Только очередь игрока + строящиеся
    private static final int MODE_BROKEN = 2;   // Только призраки разрушенных построек команды

    private Table window;
    private Table content;
    private arc.scene.ui.Label titleLabel;

    private boolean positioned = false;
    private float refreshTimer = 999f;
    private int mode = MODE_ALL;

    private final IntSet seenTiles = new IntSet();
    private int[] neededItems = new int[0];

    public void build(Group parent) {
        mode = Mathf.clamp(ArfSettings.getInt("ghosthud-mode", MODE_ALL), MODE_ALL, MODE_BROKEN);

        window = new Table(Styles.black6);
        window.name = "client-arf-ghost-cost-hud";
        window.touchable = Touchable.enabled;
        window.margin(6f);
        window.visible(() -> Vars.state.isGame() && Vars.ui.hudfrag.shown && ArfSettings.showGhostCostHud);

        // Перетаскиваемая шапка окна
        window.table(hdr -> {
            hdr.touchable = Touchable.enabled;
            titleLabel = hdr.add("[#7dd3fc]≡ Призраки (0)").left().growX().padRight(8f).get();

            hdr.button(ArfUtils.fitIcon(Icon.refresh), Styles.cleari, 14f, this::resetPosition)
                .size(24f).padLeft(2f).tooltip("Сбросить позицию окна");

            hdr.button(ArfUtils.fitIcon(Icon.cancel), Styles.cleari, 14f, () -> {
                ArfSettings.showGhostCostHud = false;
                ArfSettings.saveToggles();
            }).size(24f).padLeft(2f).tooltip("Скрыть окно призраков (включается на панели или в настройках)");

            hdr.addListener(new InputListener() {
                float dragX, dragY;

                @Override
                public boolean touchDown(InputEvent event, float x, float y, int pointer, KeyCode button) {
                    dragX = x;
                    dragY = y;
                    return true;
                }

                @Override
                public void touchDragged(InputEvent event, float x, float y, int pointer) {
                    window.moveBy(x - dragX, y - dragY);
                    clampToScreen();
                    savePos();
                }
            });
        }).growX().padBottom(4f).row();

        // Компактный переключатель фильтра источников призраков
        window.table(tabs -> {
            addModeBtn(tabs, "Все", MODE_ALL, "Очередь стройки + снесённые призраки + недостроенные блоки");
            addModeBtn(tabs, "Мои", MODE_OWN, "Только ваша очередь постройки и строящиеся блоки");
            addModeBtn(tabs, "Снес.", MODE_BROKEN, "Только призраки разрушенных построек команды");
        }).left().padBottom(4f).row();

        content = new Table();
        window.add(content).left();

        window.update(() -> {
            if (!Vars.state.isGame() || !ArfSettings.showGhostCostHud) return;
            refreshTimer += Time.delta;
            if (refreshTimer >= 15f) { // обновление ~4 раза в секунду + мгновенно при открытии
                refreshTimer = 0f;
                rebuildContent();
            }
            if (!positioned) {
                applySavedOrDefaultPos();
                positioned = true;
            } else {
                clampToScreen();
            }
        });

        parent.addChild(window);
    }

    private void addModeBtn(Table tabs, String label, int targetMode, String tip) {
        tabs.button(label, Styles.togglet, () -> {
            mode = targetMode;
            ArfSettings.put("ghosthud-mode", mode);
            refreshTimer = 999f;
            rebuildContent();
        }).checked(b -> mode == targetMode).height(24f).padRight(3f).minWidth(54f).tooltip(tip);
    }

    public void reset() {
        refreshTimer = 999f;
    }

    private void rebuildContent() {
        if (content == null || Vars.player == null || Vars.content == null) return;

        int itemCount = Vars.content.items().size;
        if (neededItems.length != itemCount) {
            neededItems = new int[itemCount];
        } else {
            for (int i = 0; i < itemCount; i++) neededItems[i] = 0;
        }
        seenTiles.clear();

        Team team = Vars.player.team();
        boolean infinite = Vars.state.rules.infiniteResources;
        float costMult = Math.max(0f, Vars.state.rules.buildCostMultiplier);

        int countConstruct = 0;
        int countQueued = 0;
        int countBroken = 0;
        float totalBuildTicks = 0f;

        // 1. Незавершённые постройки команды (ConstructBuild) — учитываем только ОСТАТОК ресурсов и времени
        if (mode == MODE_ALL || mode == MODE_OWN) {
            for (Building b : Groups.build) {
                if (b.team != team) continue;
                if (b instanceof ConstructBlock.ConstructBuild cb) {
                    if (cb.activeDeconstruct || cb.current == null) continue;
                    int key = Point2.pack(cb.tileX(), cb.tileY());
                    if (!seenTiles.add(key)) continue;

                    float rem = Mathf.clamp(1f - cb.progress, 0f, 1f);
                    if (rem <= 0.001f) continue;

                    countConstruct++;
                    float blockTicks = cb.buildCost > 0f ? cb.buildCost : (cb.current.buildTime * costMult);
                    totalBuildTicks += blockTicks * rem;
                    addBlockCost(cb.current, costMult, rem, infinite);
                }
            }
        }

        // 2. Очередь постройки игрока (+ предпросмотр схемы/линии в руке и очереди союзников в режиме «Все»)
        if (mode == MODE_ALL || mode == MODE_OWN) {
            Unit myUnit = Vars.player.unit();
            if (myUnit != null && myUnit.plans != null) {
                for (BuildPlan p : myUnit.plans) {
                    if (p == null || p.breaking || p.block == null) continue;
                    int key = Point2.pack(p.x, p.y);
                    if (!seenTiles.add(key)) continue;

                    countQueued++;
                    totalBuildTicks += p.block.buildTime * costMult;
                    addBlockCost(p.block, costMult, 1f, infinite);
                }
            }

            if (Vars.control != null && Vars.control.input != null) {
                if (Vars.control.input.selectPlans != null) {
                    for (int i = 0; i < Vars.control.input.selectPlans.size; i++) {
                        BuildPlan p = Vars.control.input.selectPlans.get(i);
                        if (p == null || p.breaking || p.block == null) continue;
                        int key = Point2.pack(p.x, p.y);
                        if (!seenTiles.add(key)) continue;

                        countQueued++;
                        totalBuildTicks += p.block.buildTime * costMult;
                        addBlockCost(p.block, costMult, 1f, infinite);
                    }
                }
                if (Vars.control.input.linePlans != null) {
                    for (int i = 0; i < Vars.control.input.linePlans.size; i++) {
                        BuildPlan p = Vars.control.input.linePlans.get(i);
                        if (p == null || p.breaking || p.block == null) continue;
                        int key = Point2.pack(p.x, p.y);
                        if (!seenTiles.add(key)) continue;

                        countQueued++;
                        totalBuildTicks += p.block.buildTime * costMult;
                        addBlockCost(p.block, costMult, 1f, infinite);
                    }
                }
            }

            if (mode == MODE_ALL) {
                for (Player pl : Groups.player) {
                    if (pl == null || pl == Vars.player || pl.team() != team) continue;
                    Unit u = pl.unit();
                    if (u == null || u.plans == null) continue;
                    for (BuildPlan p : u.plans) {
                        if (p == null || p.breaking || p.block == null) continue;
                        int key = Point2.pack(p.x, p.y);
                        if (!seenTiles.add(key)) continue;

                        countQueued++;
                        totalBuildTicks += p.block.buildTime * costMult;
                        addBlockCost(p.block, costMult, 1f, infinite);
                    }
                }
            }
        }

        // 3. Призраки разрушенных построек команды (TeamData.plans)
        if (mode == MODE_ALL || mode == MODE_BROKEN) {
            Teams.TeamData td = team.data();
            if (td != null && td.plans != null) {
                Queue<Teams.BlockPlan> teamPlans = td.plans;
                for (int i = 0; i < teamPlans.size; i++) {
                    Teams.BlockPlan bp = teamPlans.get(i);
                    if (bp == null || bp.removed || bp.block == null) continue;
                    int key = Point2.pack(bp.x, bp.y);
                    if (!seenTiles.add(key)) continue;

                    countBroken++;
                    totalBuildTicks += bp.block.buildTime * costMult;
                    addBlockCost(bp.block, costMult, 1f, infinite);
                }
            }
        }

        int totalGhosts = countConstruct + countQueued + countBroken;
        if (titleLabel != null) {
            titleLabel.setText("[#7dd3fc]≡ Призраки (" + totalGhosts + ")");
        }

        content.clear();
        if (totalGhosts == 0) {
            content.add("[lightgray]Призраков конструкций нет").left().pad(2f).row();
            repackPreservingTopLeft();
            return;
        }

        // Краткая разбивка по типам
        StringBuilder breakdown = new StringBuilder("[lightgray]");
        if (countQueued > 0) breakdown.append("Очередь: [white]").append(countQueued).append("[lightgray]  ");
        if (countBroken > 0) breakdown.append("Снес.: [white]").append(countBroken).append("[lightgray]  ");
        if (countConstruct > 0) breakdown.append("Строятся: [white]").append(countConstruct);
        content.add(breakdown.toString().trim()).left().padBottom(4f).row();

        // Расчёт времени постройки
        float ruleBuildSpeed = Math.max(0.01f, Vars.state.rules.buildSpeed(team));
        Unit myUnit = Vars.player.unit();
        boolean playerCanBuild = myUnit != null && myUnit.type != null && myUnit.type.buildSpeed > 0.001f;
        float playerSpeed = playerCanBuild ? myUnit.type.buildSpeed : 1f;

        float totalTeamBuildSpeed = 0f;
        int teamBuilders = 0;
        for (Unit u : Groups.unit) {
            if (u.team == team && !u.dead() && u.type != null && u.type.buildSpeed > 0.001f) {
                totalTeamBuildSpeed += u.type.buildSpeed;
                teamBuilders++;
            }
        }

        final float mySeconds = (totalBuildTicks / 60f) / (playerSpeed * ruleBuildSpeed);
        final int fTeamBuilders = teamBuilders;
        final boolean fShowTeam = teamBuilders > 1 && totalTeamBuildSpeed > playerSpeed + 0.01f;
        final float fTeamSeconds = fShowTeam ? (totalBuildTicks / 60f) / (totalTeamBuildSpeed * ruleBuildSpeed) : 0f;

        content.table(timeBox -> {
            timeBox.left();
            String speedNote = playerCanBuild
                ? String.format(java.util.Locale.US, "%.1fx", playerSpeed * ruleBuildSpeed)
                : "баз. 1.0x";
            timeBox.add("[lightgray]Время (вы, " + speedNote + "): [accent]" + formatDuration(mySeconds)).left().row();

            if (fShowTeam) {
                timeBox.add("[lightgray]Все строители (" + fTeamBuilders + "): [lime]" + formatDuration(fTeamSeconds)).left().row();
            }
        }).left().padBottom(5f).row();

        // Таблица требуемых ресурсов (2 колонки, иконка + нужно / в ядре + нехватка)
        CoreBlock.CoreBuild core = team.core();
        boolean anyMissing = false;
        int shownItems = 0;

        Table grid = new Table();
        grid.left();
        for (Item item : Vars.content.items()) {
            int need = neededItems[item.id];
            if (need <= 0) continue;

            int have = (core != null && core.items != null) ? core.items.get(item) : 0;
            boolean ok = infinite || have >= need;
            if (!ok) anyMissing = true;

            grid.table(cell -> {
                Image img = new Image(item.uiIcon);
                img.setScaling(Scaling.fit);
                cell.add(img).size(16f).padRight(4f);

                String text;
                if (infinite) {
                    text = "[#7dd3fc]" + UI.formatAmount(need) + " [lightgray](∞)";
                } else if (ok) {
                    text = "[lime]" + UI.formatAmount(need) + " [lightgray]/ " + UI.formatAmount(have);
                } else {
                    int deficit = need - have;
                    text = "[scarlet]" + UI.formatAmount(need) + " [lightgray]/ " + UI.formatAmount(have)
                        + " [coral](-" + UI.formatAmount(deficit) + ")";
                }
                cell.add(text).left();
            }).left().padRight(10f).padBottom(2f);

            shownItems++;
            if (shownItems % 2 == 0) grid.row();
        }

        if (shownItems > 0) {
            content.add(grid).left().padBottom(3f).row();
            if (!infinite) {
                content.add(anyMissing
                    ? "[coral]Не хватает ресурсов в ядре"
                    : "[lime]Ресурсов в ядре достаточно").left();
            }
        } else {
            content.add("[lightgray]Ресурсы не требуются").left();
        }

        repackPreservingTopLeft();
    }

    private void addBlockCost(Block block, float costMult, float fraction, boolean infinite) {
        if (block == null || block.requirements == null) return;
        for (ItemStack stack : block.requirements) {
            if (stack == null || stack.item == null || stack.amount <= 0) continue;
            int amount = infinite
                ? Math.max(1, Mathf.ceil(stack.amount * fraction))
                : Math.max(1, Mathf.ceil(stack.amount * costMult * fraction));
            neededItems[stack.item.id] += amount;
        }
    }

    private static String formatDuration(float seconds) {
        if (seconds < 0.1f) return "< 0.1 сек";
        if (seconds < 60f) {
            return String.format(java.util.Locale.US, "%.1f сек", seconds);
        }
        int totalSec = Mathf.round(seconds);
        int mins = totalSec / 60;
        int secs = totalSec % 60;
        if (mins < 60) {
            return mins + " мин " + secs + " сек";
        }
        int hours = mins / 60;
        mins = mins % 60;
        return hours + " ч " + mins + " мин";
    }

    private void repackPreservingTopLeft() {
        float prevX = window.x;
        float prevTopY = window.y + window.getHeight();
        window.pack();
        if (positioned) {
            window.setPosition(prevX, prevTopY - window.getHeight());
            clampToScreen();
        }
    }

    private void applySavedOrDefaultPos() {
        window.pack();
        float savedX = ArfSettings.getFloat("ghosthud-x", -1f);
        float savedY = ArfSettings.getFloat("ghosthud-y", -1f);
        if (savedX >= 0f && savedY >= 0f) {
            window.setPosition(savedX, savedY);
            clampToScreen();
        } else {
            resetPosition();
        }
    }

    public void resetPosition() {
        if (window == null || Core.scene == null) return;
        window.pack();
        float x = 14f;
        float y = Math.max(140f, Core.scene.getHeight() * 0.62f - window.getHeight());
        window.setPosition(x, y);
        clampToScreen();
        savePos();
    }

    private void clampToScreen() {
        if (window == null || Core.scene == null) return;
        float maxX = Math.max(0f, Core.scene.getWidth() - window.getWidth());
        float maxY = Math.max(0f, Core.scene.getHeight() - window.getHeight());
        window.setPosition(Mathf.clamp(window.x, 0f, maxX), Mathf.clamp(window.y, 0f, maxY));
    }

    private void savePos() {
        ArfSettings.put("ghosthud-x", window.x);
        ArfSettings.put("ghosthud-y", window.y);
    }
}
