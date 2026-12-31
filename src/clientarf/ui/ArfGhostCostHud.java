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
import arc.scene.ui.Label;
import arc.scene.ui.layout.Table;
import arc.struct.IntSet;
import arc.struct.Queue;
import arc.util.Reflect;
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
import mindustry.world.Tile;
import mindustry.world.blocks.ConstructBlock;
import mindustry.world.blocks.storage.CoreBlock;

import java.util.Arrays;

/**
 * Перетаскиваемое HUD-окно стоимости и времени постройки схем и призраков конструкций:
 * - отдельно и точно считает схему в руке (selectPlans / linePlans — без конфликта с относительными координатами!);
 * - для уже поставленных призраков читает точный остаток itemsLeft у ConstructBuild, пропускает уже готовые
 *   и просто поворачиваемые блоки, использует ванильное округление Math.round(amount * buildCostMultiplier)
 *   и полную скорость строительства (type.buildSpeed * unit.buildSpeedMultiplier * rules.buildSpeed);
 * - перестраивает UI ТОЛЬКО при реальном изменении цифр (никакого моргания и прыжков окна!).
 */
public class ArfGhostCostHud {
    private static final int MODE_ALL = 0;      // Все призраки на карте (очередь + снесённые + строятся)
    private static final int MODE_OWN = 1;      // Только свои (очередь + строящиеся)
    private static final int MODE_BROKEN = 2;   // Только призраки разрушенных построек команды

    private Table window;
    private Table content;
    private Label titleLabel;

    private boolean positioned = false;
    private float refreshTimer = 999f;
    private int mode = MODE_ALL;
    private long lastRenderSignature = Long.MIN_VALUE;

    private final IntSet seenTiles = new IntSet();
    private int[] neededMap = new int[0];
    private int[] neededHand = new int[0];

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
            titleLabel = hdr.add("[#7dd3fc]≡ Призраки и схемы").left().growX().padRight(8f).get();

            hdr.button(ArfUtils.fitIcon(Icon.refresh), Styles.cleari, 14f, this::resetPosition)
                .size(24f).padLeft(2f).tooltip("Сбросить позицию окна");

            hdr.button(ArfUtils.fitIcon(Icon.cancel), Styles.cleari, 14f, () -> {
                ArfSettings.showGhostCostHud = false;
                ArfSettings.saveToggles();
            }).size(24f).padLeft(2f).tooltip("Скрыть окно (включается на панели или в настройках)");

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

        // Фильтр поставленных призраков
        window.table(tabs -> {
            addModeBtn(tabs, "Все", MODE_ALL, "Все призраки команды: очереди + снесённые + недостроенные");
            addModeBtn(tabs, "Мои", MODE_OWN, "Только ваша очередь постройки и строящиеся блоки");
            addModeBtn(tabs, "Снес.", MODE_BROKEN, "Только призраки разрушенных построек команды");
        }).left().padBottom(4f).row();

        content = new Table();
        window.add(content).left();

        window.update(() -> {
            if (!Vars.state.isGame() || !ArfSettings.showGhostCostHud) return;
            refreshTimer += Time.delta;
            if (refreshTimer >= 12f) { // опрос ~5 раз в секунду, но перерисовка UI только при изменении данных!
                refreshTimer = 0f;
                refreshData(false);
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
            refreshData(true);
        }).checked(b -> mode == targetMode).height(24f).padRight(3f).minWidth(54f).tooltip(tip);
    }

    public void reset() {
        refreshTimer = 999f;
        lastRenderSignature = Long.MIN_VALUE;
    }

    private void refreshData(boolean forceRebuild) {
        if (content == null || Vars.player == null || Vars.content == null || Vars.world == null) return;

        int itemCount = Vars.content.items().size;
        if (neededMap.length != itemCount) {
            neededMap = new int[itemCount];
            neededHand = new int[itemCount];
        } else {
            Arrays.fill(neededMap, 0);
            Arrays.fill(neededHand, 0);
        }
        seenTiles.clear();

        Team team = Vars.player.team();
        boolean infinite = Vars.state.rules.infiniteResources || team.rules().infiniteResources;
        float costMult = Math.max(0f, Vars.state.rules.buildCostMultiplier);

        int countConstruct = 0;
        int countQueued = 0;
        int countBroken = 0;
        float mapBuildTicks = 0f;

        // 1. Незавершённые постройки команды (ConstructBuild) — читаем ТОЧНЫЙ остаток itemsLeft!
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
                    mapBuildTicks += blockTicks * rem;
                    addConstructRemainingCost(cb, costMult, rem, infinite, neededMap);
                }
            }
        }

        // 2. Поставленная очередь постройки игрока (unit.plans + lastPlans если игрок пересел в не-строителя)
        if (mode == MODE_ALL || mode == MODE_OWN) {
            Unit myUnit = Vars.player.unit();
            boolean hadUnitPlans = false;
            if (myUnit != null && myUnit.plans != null && !myUnit.plans.isEmpty()) {
                hadUnitPlans = true;
                for (BuildPlan p : myUnit.plans) {
                    if (!isCountableMapPlan(p, team)) continue;
                    int key = Point2.pack(p.x, p.y);
                    if (!seenTiles.add(key)) continue;

                    countQueued++;
                    mapBuildTicks += p.block.buildTime * costMult;
                    addFullBlockCost(p.block, costMult, infinite, neededMap);
                }
            } else if (!hadUnitPlans && Vars.control != null && Vars.control.input != null && Vars.control.input.lastPlans != null) {
                for (BuildPlan p : Vars.control.input.lastPlans) {
                    if (!isCountableMapPlan(p, team)) continue;
                    int key = Point2.pack(p.x, p.y);
                    if (!seenTiles.add(key)) continue;

                    countQueued++;
                    mapBuildTicks += p.block.buildTime * costMult;
                    addFullBlockCost(p.block, costMult, infinite, neededMap);
                }
            }

            // В режиме «Все» добавляем также очереди союзных игроков и союзных ИИ-строителей (Poly/Mega)
            if (mode == MODE_ALL) {
                for (Player pl : Groups.player) {
                    if (pl == null || pl == Vars.player || pl.team() != team) continue;
                    Unit u = pl.unit();
                    if (u == null || u.plans == null) continue;
                    for (BuildPlan p : u.plans) {
                        if (!isCountableMapPlan(p, team)) continue;
                        int key = Point2.pack(p.x, p.y);
                        if (!seenTiles.add(key)) continue;

                        countQueued++;
                        mapBuildTicks += p.block.buildTime * costMult;
                        addFullBlockCost(p.block, costMult, infinite, neededMap);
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
                    Tile tile = Vars.world.tile(bp.x, bp.y);
                    if (tile != null && tile.block() == bp.block && tile.build != null && tile.build.team == team) continue;
                    int key = Point2.pack(bp.x, bp.y);
                    if (!seenTiles.add(key)) continue;

                    countBroken++;
                    mapBuildTicks += bp.block.buildTime * costMult;
                    addFullBlockCost(bp.block, costMult, infinite, neededMap);
                }
            }
        }

        // 4. ОТДЕЛЬНО считаем схему / линию, которую игрок держит в руке (selectPlans имеют ОТНОСИТЕЛЬНЫЕ координаты!)
        int countHand = 0;
        float handBuildTicks = 0f;
        if (Vars.control != null && Vars.control.input != null) {
            if (Vars.control.input.selectPlans != null && !Vars.control.input.selectPlans.isEmpty()) {
                for (int i = 0; i < Vars.control.input.selectPlans.size; i++) {
                    BuildPlan p = Vars.control.input.selectPlans.get(i);
                    if (p == null || p.breaking || p.block == null) continue;
                    countHand++;
                    handBuildTicks += p.block.buildTime * costMult;
                    addFullBlockCost(p.block, costMult, infinite, neededHand);
                }
            } else if (Vars.control.input.linePlans != null && !Vars.control.input.linePlans.isEmpty()) {
                for (int i = 0; i < Vars.control.input.linePlans.size; i++) {
                    BuildPlan p = Vars.control.input.linePlans.get(i);
                    if (p == null || p.breaking || p.block == null) continue;
                    countHand++;
                    handBuildTicks += p.block.buildTime * costMult;
                    addFullBlockCost(p.block, costMult, infinite, neededHand);
                }
            }
        }

        // Вычисляем скорости строительства (с учётом buildSpeedMultiplier от овердрайва/статусов и правил карты!)
        float ruleBuildSpeed = Math.max(0.01f, Vars.state.rules.buildSpeed(team));
        Unit myUnit = Vars.player.unit();
        boolean playerCanBuild = myUnit != null && !myUnit.dead() && myUnit.type != null && myUnit.type.buildSpeed > 0.001f;
        float playerSpeed = playerCanBuild ? (myUnit.type.buildSpeed * Math.max(0.01f, myUnit.buildSpeedMultiplier)) : 1f;

        float totalTeamBuildSpeed = 0f;
        int teamBuilders = 0;
        for (Unit u : Groups.unit) {
            if (u.team == team && !u.dead() && u.type != null && u.type.buildSpeed > 0.001f) {
                totalTeamBuildSpeed += u.type.buildSpeed * Math.max(0.01f, u.buildSpeedMultiplier);
                teamBuilders++;
            }
        }

        CoreBlock.CoreBuild core = team.core();

        // Считаем сигнатуру текущего состояния — НЕ пересобираем таблицу, если ничего не поменялось!
        long sig = 17L;
        sig = sig * 31L + mode;
        sig = sig * 31L + countConstruct;
        sig = sig * 31L + countQueued;
        sig = sig * 31L + countBroken;
        sig = sig * 31L + countHand;
        sig = sig * 31L + teamBuilders;
        sig = sig * 31L + Math.round(mapBuildTicks * 0.2f);
        sig = sig * 31L + Math.round(handBuildTicks * 0.2f);
        sig = sig * 31L + Math.round(playerSpeed * 20f);
        sig = sig * 31L + Math.round(totalTeamBuildSpeed * 20f);
        for (int i = 0; i < itemCount; i++) {
            int nm = neededMap[i];
            int nh = neededHand[i];
            if (nm > 0 || nh > 0) {
                int have = (core != null && core.items != null) ? core.items.get(i) : 0;
                sig = sig * 31L + nm;
                sig = sig * 31L + nh * 7L;
                sig = sig * 31L + (have / 5); // сглаживаем мелкий шум ядра на ±1-4, при этом точно обновляя границу хватки
                sig = sig * 31L + ((have >= nm ? 1 : 0) + (have >= nh ? 2 : 0));
            }
        }

        if (!forceRebuild && sig == lastRenderSignature) {
            return;
        }
        lastRenderSignature = sig;

        // Перерисовываем содержимое окна
        int totalMapGhosts = countConstruct + countQueued + countBroken;
        if (titleLabel != null) {
            String title = countHand > 0
                ? "[#7dd3fc]≡ Схема (" + countHand + ") • Карта (" + totalMapGhosts + ")"
                : "[#7dd3fc]≡ Призраки (" + totalMapGhosts + ")";
            titleLabel.setText(title);
        }

        content.clear();
        content.defaults().left();

        final int fCountHand = countHand;
        final float fHandTicks = handBuildTicks;
        final int fCountQueued = countQueued;
        final int fCountBroken = countBroken;
        final int fCountConstruct = countConstruct;
        final float fMapTicks = mapBuildTicks;
        final int fTeamBuilders = teamBuilders;
        final float fTeamSpeed = totalTeamBuildSpeed;

        // Секция А: Схема / линия в руке (если игрок держит схему прямо сейчас)
        if (fCountHand > 0) {
            content.table(Styles.black5, sec -> {
                sec.margin(5f);
                sec.defaults().left();
                sec.add("[accent]Схема в руке (" + fCountHand + " бл.)").left().padBottom(3f).row();
                addTimeLines(sec, fHandTicks, playerCanBuild, playerSpeed, ruleBuildSpeed, fTeamBuilders, fTeamSpeed);
                addItemsGrid(sec, neededHand, core, infinite);
            }).growX().padBottom(totalMapGhosts > 0 ? 5f : 0f).row();
        }

        // Секция Б: Поставленные призраки на карте
        if (totalMapGhosts > 0) {
            content.table(Styles.black5, sec -> {
                sec.margin(5f);
                sec.defaults().left();

                StringBuilder breakdown = new StringBuilder("[#7dd3fc]На карте (" + totalMapGhosts + "): [lightgray]");
                if (fCountQueued > 0) breakdown.append("очередь [white]").append(fCountQueued).append("[lightgray]  ");
                if (fCountBroken > 0) breakdown.append("снес. [white]").append(fCountBroken).append("[lightgray]  ");
                if (fCountConstruct > 0) breakdown.append("строятся [white]").append(fCountConstruct);
                sec.add(breakdown.toString().trim()).left().padBottom(3f).row();

                addTimeLines(sec, fMapTicks, playerCanBuild, playerSpeed, ruleBuildSpeed, fTeamBuilders, fTeamSpeed);
                addItemsGrid(sec, neededMap, core, infinite);
            }).growX().row();
        } else if (fCountHand == 0) {
            content.add("[lightgray]Призраков и выбранных схем нет").left().pad(3f).row();
        }

        repackPreservingTopLeft();
    }

    /** Проверяет, действительно ли план требует постройки (отсеивает снос, уже построенные и чистый поворот блока). */
    private static boolean isCountableMapPlan(BuildPlan p, Team team) {
        if (p == null || p.breaking || p.block == null) return false;
        if (p.isDone()) return false;
        if (p.isRotation(team)) return false;
        Tile t = Vars.world.tile(p.x, p.y);
        if (t == null) return false;
        if (t.block() == p.block && t.build != null && t.build.team == team) return false;
        return true;
    }

    /** Ванильная формула стоимости блока: Math.round(stack.amount * buildCostMultiplier). */
    private static void addFullBlockCost(Block block, float costMult, boolean infinite, int[] out) {
        if (block == null || block.requirements == null) return;
        for (ItemStack stack : block.requirements) {
            if (stack == null || stack.item == null || stack.amount <= 0) continue;
            int amount = infinite ? stack.amount : Math.round(stack.amount * costMult);
            if (amount > 0 && stack.item.id < out.length) {
                out[stack.item.id] += amount;
            }
        }
    }

    /** Для строящегося ConstructBuild берёт ТОЧНЫЙ остаток itemsLeft[] (как в движке Mindustry). */
    private static void addConstructRemainingCost(ConstructBlock.ConstructBuild cb, float costMult, float remFraction, boolean infinite, int[] out) {
        if (cb == null || cb.current == null || cb.current.requirements == null) return;
        ItemStack[] reqs = cb.current.requirements;

        if (!infinite) {
            try {
                int[] itemsLeft = Reflect.get(ConstructBlock.ConstructBuild.class, cb, "itemsLeft");
                if (itemsLeft != null && itemsLeft.length == reqs.length) {
                    for (int i = 0; i < reqs.length; i++) {
                        ItemStack stack = reqs[i];
                        int left = itemsLeft[i];
                        if (stack != null && stack.item != null && left > 0 && stack.item.id < out.length) {
                            out[stack.item.id] += left;
                        }
                    }
                    return;
                }
            } catch (Throwable ignored) {}
        }

        for (ItemStack stack : reqs) {
            if (stack == null || stack.item == null || stack.amount <= 0) continue;
            int total = infinite ? stack.amount : Math.round(stack.amount * costMult);
            int left = Math.round(total * remFraction);
            if (left > 0 && stack.item.id < out.length) {
                out[stack.item.id] += left;
            }
        }
    }

    private static void addTimeLines(Table parent, float buildTicks, boolean playerCanBuild, float playerSpeed, float ruleBuildSpeed, int teamBuilders, float totalTeamBuildSpeed) {
        float mySeconds = (buildTicks / 60f) / Math.max(0.01f, playerSpeed * ruleBuildSpeed);
        String speedNote = playerCanBuild
            ? String.format(java.util.Locale.US, "%.1fx", playerSpeed * ruleBuildSpeed)
            : "баз. 1.0x";
        parent.add("[lightgray]Время (вы, " + speedNote + "): [accent]" + formatDuration(mySeconds)).left().row();

        if (teamBuilders > 1 && totalTeamBuildSpeed > playerSpeed + 0.01f) {
            float teamSeconds = (buildTicks / 60f) / Math.max(0.01f, totalTeamBuildSpeed * ruleBuildSpeed);
            parent.add("[lightgray]Все строители (" + teamBuilders + "): [lime]" + formatDuration(teamSeconds)).left().row();
        }
    }

    private static void addItemsGrid(Table parent, int[] needed, CoreBlock.CoreBuild core, boolean infinite) {
        Table grid = new Table();
        grid.left();

        boolean anyMissing = false;
        int shown = 0;

        for (Item item : Vars.content.items()) {
            int need = needed[item.id];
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

            shown++;
            if (shown % 2 == 0) grid.row();
        }

        if (shown > 0) {
            parent.add(grid).left().padTop(3f).padBottom(2f).row();
            if (!infinite) {
                parent.add(anyMissing
                    ? "[coral]Не хватает ресурсов в ядре"
                    : "[lime]Ресурсов в ядре достаточно").left();
            }
        } else {
            parent.add("[lightgray]Ресурсы не требуются").left().padTop(2f);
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
