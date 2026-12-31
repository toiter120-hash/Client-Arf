package clientarf.ui;

import arc.Core;
import arc.scene.ui.layout.Table;
import clientarf.core.ArfSettings;
import clientarf.features.ArfChatTranslator;
import mindustry.ui.Styles;
import mindustry.ui.dialogs.BaseDialog;

/**
 * Полноценное окно настроек Client-Arf с вкладками и справкой по клавишам.
 */
public class ArfSettingsDialog extends BaseDialog {
    private int tab = 0;
    private final Table body = new Table();
    private final Runnable openAutoTransfer;
    private final Runnable openRenderFilter;

    public ArfSettingsDialog(Runnable openAutoTransfer, Runnable openRenderFilter) {
        super(Core.bundle.get("arf.settings.title", "Настройки Client-Arf"));
        this.openAutoTransfer = openAutoTransfer;
        this.openRenderFilter = openRenderFilter;
        addCloseButton();

        cont.table(tabs -> {
            tabs.button(Core.bundle.get("arf.tab.overlays", "Оверлеи"), Styles.togglet, () -> { tab = 0; rebuild(); })
                .checked(b -> tab == 0).width(135f).height(40f);
            tabs.button(Core.bundle.get("arf.tab.automation", "Автоматизация"), Styles.togglet, () -> { tab = 1; rebuild(); })
                .checked(b -> tab == 1).width(150f).height(40f);
            tabs.button(Core.bundle.get("arf.tab.chat", "Антигриф и чат"), Styles.togglet, () -> { tab = 2; rebuild(); })
                .checked(b -> tab == 2).width(155f).height(40f);
            tabs.button(Core.bundle.get("arf.tab.keys", "Клавиши"), Styles.togglet, () -> { tab = 3; rebuild(); })
                .checked(b -> tab == 3).width(120f).height(40f);
        }).padBottom(10f).row();

        cont.pane(body).width(580f).maxHeight(500f);
        shown(this::rebuild);
    }

    private void rebuild() {
        body.clear();
        switch (tab) {
            case 0 -> buildOverlaysTab();
            case 1 -> buildAutomationTab();
            case 2 -> buildAntiGriefChatTab();
            case 3 -> buildHotkeysTab();
        }
    }

    private void buildOverlaysTab() {
        if (openRenderFilter != null) {
            body.button("Фильтр отрисовки и FPS (отключение юнитов, выстрелов, эффектов)", () -> {
                hide();
                openRenderFilter.run();
            }).growX().height(38f).padBottom(8f).row();
        }
        addToggle("Скрыть всех юнитов (FPS)", ArfSettings.hideAllUnits, v -> ArfSettings.hideAllUnits = v);
        addToggle("Скрыть выстрелы с пушек и пули (FPS)", ArfSettings.hideBullets, v -> ArfSettings.hideBullets = v);
        addToggle("Скрыть эффекты взрывов и дыма Fx (FPS)", ArfSettings.hideEffects, v -> ArfSettings.hideEffects = v);
        addToggle("Радиус вражеских турелей", ArfSettings.showEnemyTurrets, v -> ArfSettings.showEnemyTurrets = v);
        addToggle("Радиус союзных турелей", ArfSettings.showAllyTurrets, v -> ArfSettings.showAllyTurrets = v);
        addToggle("Инвертированный радиус (воздух/земля)", ArfSettings.showInvertedTurrets, v -> ArfSettings.showInvertedTurrets = v);
        addToggle("Показывать радиус вражеских юнитов", ArfSettings.enemyUnitRanges(), v -> ArfSettings.put("enemy-unit-ranges", v));
        addToggle("Показывать радиус союзных юнитов", ArfSettings.allyUnitRanges(), v -> ArfSettings.put("ally-unit-ranges", v));
        addToggle("Показывать турели сквозь туман войны", ArfSettings.ignoreFogForTurrets(), v -> ArfSettings.put("turrets-ignore-fog", v));
        addToggle("Зоны ускорителей MI2", ArfSettings.showOverdrives, v -> ArfSettings.showOverdrives = v);
        addToggle("Зоны хилок и регенераторов MI2 (Alt+E)", ArfSettings.showMenderZones, v -> ArfSettings.showMenderZones = v);
        addToggle("Линии от процессоров к юнитам (Alt+V)", ArfSettings.showLogicUnitLines, v -> ArfSettings.showLogicUnitLines = v);
        addToggle("Пути катапульт / массовых драйверов (Alt+J)", ArfSettings.showMassDrivers, v -> ArfSettings.showMassDrivers = v);
        addToggle("Пути вражеских волн и зоны высадки", ArfSettings.showSpawnPaths, v -> ArfSettings.showSpawnPaths = v);
        addToggle("Проценты эффективности блоков (%)", ArfSettings.showBlockEfficiency, v -> ArfSettings.showBlockEfficiency = v);
        addToggle("Полосы здоровья и щитов над юнитами", ArfSettings.showUnitBars, v -> ArfSettings.showUnitBars = v);
        addToggle("Карточка HP и щита юнита справа при наведении", ArfSettings.showUnitHoverHud, v -> ArfSettings.showUnitHoverHud = v);
        addToggle("Просмотр ресурсов во вражеских ядрах, хранилищах и турелях", ArfSettings.showEnemyInspectHud, v -> ArfSettings.showEnemyInspectHud = v);
        addToggle("Окно ресурсов ядра вверху экрана", ArfSettings.showCoreHud, v -> ArfSettings.showCoreHud = v);
        addToggle("Окно ресурсов и времени постройки призраков", ArfSettings.showGhostCostHud, v -> ArfSettings.showGhostCostHud = v);
        addToggle("Скан лент и труб при наведении (Alt+L)", ArfSettings.showTransportScan, v -> ArfSettings.showTransportScan = v);
        addToggle("Панель быстрых схем (Alt+Z)", ArfSettings.showQuickSchems, v -> ArfSettings.showQuickSchems = v);
        addToggle("Тревоги урона и разрушений базы", ArfSettings.showBaseAlerts, v -> ArfSettings.showBaseAlerts = v);
        addToggle("Рисовать линию маршрута автопилота", ArfSettings.drawAutopilotPath(), v -> ArfSettings.put("draw-path", v));
        addToggle("Плавное перемещение камеры", ArfSettings.smoothCamera(), v -> ArfSettings.put("smooth-camera", v));
        addToggle("Увеличенный обзор камеры (отдаление на всю карту)", ArfSettings.extendedZoom, v -> ArfSettings.extendedZoom = v);
        addSlider("Множитель отдаления камеры (x)", ArfSettings.maxZoomOutFactor(), 2, 12, 1, v -> {
            ArfSettings.put("zoom-out-factor", v);
            ArfSettings.applyZoomLimits();
        });

        addSlider("Прозрачность кольца передачи (%)", ArfSettings.transferRingOpacity(), 0, 100, 5, v -> ArfSettings.put("transfer-ring-opacity", v));
        addSlider("Прозрачность зон MI2 (турели/хилки/ускорители, %)", ArfSettings.zoneOpacity(), 5, 70, 5, v -> ArfSettings.put("zone-opacity", v));
    }

    private void buildAutomationTab() {
        body.add("[accent]Умное автозаполнение").left().padBottom(4f).row();
        if (openAutoTransfer != null) {
            body.button("Открыть окно настроек автозаполнения (категории, карта, TD)", () -> {
                hide();
                openAutoTransfer.run();
            }).growX().height(38f).padBottom(6f).row();
        }
        addToggle("Включить автозаполнение", ArfSettings.autoTransfer, v -> ArfSettings.autoTransfer = v);
        addToggle("Режим Tower Defense (Хранилище → Ядро)", ArfSettings.transferTowerDefense(), v -> ArfSettings.put("transfer-td-mode", v));
        addSlider("Взаимодействий за цикл", ArfSettings.transferActionsPerCycle(), 1, 10, 1, v -> ArfSettings.put("transfer-actions-cycle", v));
        addSlider("Задержка переноса (тики)", ArfSettings.transferDelayTicks(), 5, 120, 5, v -> ArfSettings.put("transfer-delay", v));

        body.add("[accent]Система Анти-АФК").left().padTop(10f).padBottom(4f).row();
        addToggle("Включить Анти-АФК (плавное смещение персонажа без стрельбы)", ArfSettings.antiAfk, v -> ArfSettings.antiAfk = v);
        addSlider("Порог простоя Анти-АФК (сек)", ArfSettings.antiAfkSeconds(), 15, 180, 5, v -> ArfSettings.put("anti-afk-sec", v));
        addSlider("Дистанция смещения Анти-АФК (тайлы)", ArfSettings.antiAfkStepTiles(), 1, 6, 1, v -> ArfSettings.put("anti-afk-step", v));

        body.add("[accent]Умная автострельба").left().padTop(10f).padBottom(4f).row();
        addToggle("Включить автострельбу (Space+ЛКМ = захват цели)", ArfSettings.autoShoot, v -> ArfSettings.autoShoot = v);
        addToggle("Показывать прицел и радиус оружия", ArfSettings.autoShootShowAim(), v -> ArfSettings.put("autoshoot-show-aim", v));
        addToggle("Игнорировать вражеских юнитов", ArfSettings.autoShootIgnoreUnits(), v -> ArfSettings.put("autoshoot-ignore-units", v));
        addToggle("Игнорировать ремонт союзных зданий", ArfSettings.autoShootIgnoreHeal(), v -> ArfSettings.put("autoshoot-ignore-heal", v));
        addToggle("Игнорировать вражеские здания", ArfSettings.autoShootIgnoreBlocks(), v -> ArfSettings.put("autoshoot-ignore-blocks", v));
        addSlider("Модификатор дальности (%)", ArfSettings.autoShootOverrange(), -30, 30, 5, v -> ArfSettings.put("autoshoot-overrange", v));

        body.add("[accent]Автобуры (Auto Drill, Alt+D)").left().padTop(10f).padBottom(4f).row();
        addToggle("Сетка с мостами для буров 2x2 (как в Auto Drill)", ArfSettings.autoDrillUseBridges(), v -> ArfSettings.put("autodrill-use-bridges", v));
        addToggle("Ставить водокачки и энергоузлы у лаз./взрыв. буров", ArfSettings.autoDrillPlaceSupport(), v -> ArfSettings.put("autodrill-support", v));
        addSlider("Качество оптимизации буров", ArfSettings.autoDrillQuality(), 1, 5, 1, v -> ArfSettings.put("autodrill-quality", v));

        body.add("[accent]Умная постройка логистики").left().padTop(10f).padBottom(4f).row();
        addToggle("Shift+ЛКМ мосты в ряд (плетёная цепочка с сведением в последний)", ArfSettings.bridgeWeave, v -> ArfSettings.bridgeWeave = v);
        addToggle("Угловой перекрёсток → инвертированный избыточный шлюз при повороте", ArfSettings.junctionCornerGate, v -> ArfSettings.junctionCornerGate = v);

        body.add("[accent]Прочая автоматизация и клиент").left().padTop(10f).padBottom(4f).row();
        addToggle("Снять лимит размера копирования схем (до 1000×1000)", ArfSettings.unlimitedSchematics, v -> ArfSettings.unlimitedSchematics = v);
        addToggle("Сохранять поставленные схемы и схему в руке при возрождении через ядро", ArfSettings.keepPlansOnRespawn, v -> ArfSettings.keepPlansOnRespawn = v);
        addSlider("Радиус полёта за игроком (тайлы)", ArfSettings.assistFollowRadius(), 2, 30, 1, v -> ArfSettings.put("assist-follow-radius", v));
        addToggle("Автоперезапуск игры после изменения модов", ArfSettings.autoRestartOnModChange, v -> ArfSettings.autoRestartOnModChange = v);
        addToggle("Отключить скольжение юнита после остановки (Alt+S)", ArfSettings.noUnitSlide, v -> ArfSettings.noUnitSlide = v);
        addToggle("Авто-Мега (пересадка в свободную Мегу каждые 30с)", ArfSettings.autoMega, v -> ArfSettings.autoMega = v);
        addToggle("Постоянная автопочинка энергосетей", ArfSettings.powerFixerContinuous, v -> ArfSettings.powerFixerContinuous = v);
    }

    private void buildAntiGriefChatTab() {
        body.add("[accent]Антигриф и оповещения").left().padBottom(4f).row();
        addToggle("Уведомления в чат о сносе важных блоков и вредоносной логике", ArfSettings.griefChatAlerts(), v -> ArfSettings.put("grief-chat-alerts", v));
        addToggle("Автопроверка процессоров (Анти-Attem) при загрузке карты", ArfSettings.autoScanAttemOnJoin(), v -> ArfSettings.put("auto-scan-attem", v));
        addToggle("Оверлей истории действий на карте", ArfSettings.showHistoryOverlay, v -> ArfSettings.showHistoryOverlay = v);
        addToggle("Метки мест смертей юнитов на карте", ArfSettings.showDeathMarkers, v -> ArfSettings.showDeathMarkers = v);
        addSlider("Длительность тревоги базы (сек)", ArfSettings.baseAlertDurationSec(), 5, 60, 5, v -> ArfSettings.put("base-alert-sec", v));

        body.add("[accent]Быстрый кик в списке игроков (Tab)").left().padTop(10f).padBottom(4f).row();
        body.table(kickRow -> {
            kickRow.add("Команда кика:").left().padRight(8f);
            arc.scene.ui.TextField cmdField = new arc.scene.ui.TextField(ArfSettings.quickKickCommand());
            cmdField.setMessageText("/votekick (или /kick {name} / #{id})");
            cmdField.changed(() -> ArfSettings.put("quick-kick-cmd", cmdField.getText()));
            kickRow.add(cmdField).width(280f).left();
        }).left().padBottom(4f).row();
        addToggle("Отправлять команду кика сразу (выкл = вставить в чат)", ArfSettings.quickKickAutoSend(), v -> ArfSettings.put("quick-kick-autosend", v));

        body.add("[accent]Переводчик чата (Google Translate, без ключей)").left().padTop(12f).padBottom(4f).row();
        addToggle("Автоперевод входящих сообщений чата", ArfSettings.translateIncoming(), v -> ArfSettings.put("chat-trans-in", v));

        body.table(langRow -> {
            langRow.add("[lightgray]Язык перевода: [accent]" + ArfSettings.translateTargetLang()).left().padRight(10f);
            langRow.table(grid -> {
                int c = 0;
                for (String lang : ArfChatTranslator.LANGUAGES) {
                    grid.button(lang, Styles.togglet, () -> {
                        ArfSettings.put("chat-trans-lang", lang);
                        rebuild();
                    }).checked(b -> ArfSettings.translateTargetLang().equals(lang)).size(54f, 30f).pad(2f);
                    if (++c % 6 == 0) grid.row();
                }
            }).left();
        }).left().padTop(6f).row();
    }

    private void buildHotkeysTab() {
        addHotkey("CapsLock", "Показать / скрыть HUD-панель Client-Arf");
        addHotkey("Alt + ЛКМ", "Показать всю историю выбранной координаты (логи с входа + кнопка /history)");
        addHotkey("Z", "Движение в точку курсора (наземный ищет путь A*, воздушный летит напрямую; игнорирует автопилоты)");
        addHotkey("Alt + F", "Свободная камера (юнит стоит; Shift — быстро + юнит летит к камере)");
        addHotkey("Shift + WASD", "Свободный обзор камерой во время Ассиста и автопилота (без дёрганья юнита)");
        addHotkey("Ctrl + K", "Открыть командную строку Client-Arf");
        addHotkey("Ctrl + F", "Быстрый поиск блока или руды");
        addHotkey("Ctrl + Shift + F", "Поиск по коду процессоров");
        addHotkey("Alt + D", "Авторасстановка буров и конвейеров");
        addHotkey("Alt + A", "Анализатор производства в области");
        addHotkey("Alt + L", "Вкл/выкл скан лент и труб при наведении");
        addHotkey("Alt + Z", "Показать / скрыть панель быстрых схем");
        addHotkey("Alt + R", "Вкл/выкл радиус вражеских турелей");
        addHotkey("Alt + Shift + R", "Вкл/выкл зоны ускорителей MI2");
        addHotkey("Alt + Ctrl + R", "Вкл/выкл инверт. радиус турелей");
        addHotkey("Alt + Y", "Вкл/выкл радиус союзных турелей");
        addHotkey("Alt + E", "Вкл/выкл зоны хилок и регенераторов MI2");
        addHotkey("Alt + V", "Вкл/выкл линии от процессоров к юнитам");
        addHotkey("Alt + J", "Вкл/выкл пути катапульт / массовых драйверов");
        addHotkey("Alt + B", "Вкл/выкл автопилот стройки (только свои, от ближних к дальним)");
        addHotkey("Alt + M", "Вкл/выкл автопилот копания");
        addHotkey("Alt + T", "Вкл/выкл умное автозаполнение");
        addHotkey("Alt + Q", "Вкл/выкл умную автострельбу");
        addHotkey("Alt + S", "Вкл/выкл остановку без скольжения юнита");
        addHotkey("Alt + G", "Камера → последние координаты из чата");
        addHotkey("Alt + Shift + G", "Камера → предыдущие координаты из чата");
        addHotkey("Space + ЛКМ", "Захватить / сбросить ручную цель автострельбы");
        addHotkey("Alt + X", "Остановить автопилот и сбросить камеру");
        addHotkey("Alt + U", "Открыть быстрый выбор юнита");
        addHotkey("Alt + P", "Открыть историю, тревоги и метки");
        addHotkey("Alt + H", "Вкл/выкл оверлей истории действий");
        addHotkey("Alt + Shift + H", "Вкл/выкл метки смертей юнитов");
        addHotkey("Alt + C", "Вернуть камеру к игроку");
    }

    private void addToggle(String label, boolean current, arc.func.Boolc setter) {
        body.check(label, current, v -> {
            setter.get(v);
            ArfSettings.saveToggles();
        }).left().padBottom(4f).row();
    }

    private void addSlider(String label, int current, int min, int max, int step, arc.func.Intc setter) {
        body.table(row -> {
            row.add(label).left().width(310f);
            var valLabel = row.add("[accent]" + current).width(55f).right().get();
            row.slider(min, max, step, current, f -> {
                int iv = Math.round(f);
                valLabel.setText("[accent]" + iv);
                setter.get(iv);
            }).width(180f).padLeft(8f);
        }).left().growX().padBottom(6f).row();
    }

    private void addHotkey(String key, String desc) {
        body.table(Styles.black5, row -> {
            row.margin(5f);
            row.add("[accent]" + key).left().width(160f);
            row.add("[white]" + desc).left().growX();
        }).growX().padBottom(3f).row();
    }
}
