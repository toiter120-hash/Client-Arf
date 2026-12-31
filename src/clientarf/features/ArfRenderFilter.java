package clientarf.features;

import arc.func.Cons;
import arc.struct.ObjectSet;
import arc.struct.Seq;
import arc.util.Reflect;
import clientarf.core.ArfSettings;
import mindustry.Vars;
import mindustry.entities.EntityGroup;
import mindustry.entities.EntityIndexer;
import mindustry.gen.Bullet;
import mindustry.gen.Drawc;
import mindustry.gen.EffectState;
import mindustry.gen.Groups;
import mindustry.gen.Unit;
import mindustry.type.UnitType;

/**
 * Фильтр отрисовки для повышения FPS:
 * перехватывает отрисовку в Groups.draw и полностью пропускает draw() для:
 * - выстрелов с пушек и пуль (Bullet);
 * - эффектов взрывов/дыма (EffectState);
 * - всех юнитов (с возможностью оставить своего юнита видимым);
 * - выбранных конкретных видов юнитов (UnitType).
 *
 * Логика, столкновения, урон и сетевая синхронизация никак не затрагиваются — экономится только GPU/CPU рендер.
 */
public final class ArfRenderFilter {
    private static boolean[] hiddenUnitIds = new boolean[0];
    private static int hiddenUnitTypeCount = 0;

    private ArfRenderFilter() {}

    /** Загружает сохранённый список скрытых видов юнитов и устанавливает перехватчик Groups.draw. */
    public static void init() {
        loadHiddenUnits();
        installDrawGroup();
    }

    /** Гарантирует, что Groups.draw обёрнут в FilteredDrawGroup. */
    public static void installDrawGroup() {
        if (Groups.draw instanceof FilteredDrawGroup) return;

        EntityGroup<Drawc> prev = Groups.draw;
        EntityIndexer indexer = null;
        if (prev != null) {
            try {
                indexer = Reflect.get(EntityGroup.class, prev, "indexer");
            } catch (Throwable ignored) {}
        }
        if (indexer == null) {
            indexer = (e, idx) -> {};
        }

        FilteredDrawGroup wrapped = new FilteredDrawGroup(indexer);
        if (prev != null && !prev.isEmpty()) {
            Seq<Drawc> existing = new Seq<>(prev.size());
            for (Drawc d : prev) {
                existing.add(d);
            }
            prev.clear();
            for (int i = 0; i < existing.size; i++) {
                wrapped.add(existing.get(i));
            }
        }
        Groups.draw = wrapped;
    }

    public static void loadHiddenUnits() {
        if (Vars.content == null || Vars.content.units() == null) return;
        int size = Vars.content.units().size;
        hiddenUnitIds = new boolean[size];
        hiddenUnitTypeCount = 0;

        String raw = ArfSettings.getString("hidden-units", "");
        if (raw == null || raw.isEmpty()) return;

        ObjectSet<String> names = new ObjectSet<>();
        for (String part : raw.split(",")) {
            String trimmed = part.trim();
            if (!trimmed.isEmpty()) names.add(trimmed);
        }

        for (UnitType ut : Vars.content.units()) {
            if (ut != null && names.contains(ut.name) && ut.id >= 0 && ut.id < hiddenUnitIds.length) {
                hiddenUnitIds[ut.id] = true;
                hiddenUnitTypeCount++;
            }
        }
    }

    private static void saveHiddenUnits() {
        if (Vars.content == null || Vars.content.units() == null) return;
        StringBuilder sb = new StringBuilder();
        for (UnitType ut : Vars.content.units()) {
            if (ut != null && isUnitTypeHidden(ut)) {
                if (sb.length() > 0) sb.append(',');
                sb.append(ut.name);
            }
        }
        ArfSettings.put("hidden-units", sb.toString());
    }

    private static void ensureCapacity() {
        if (Vars.content == null || Vars.content.units() == null) return;
        int needed = Vars.content.units().size;
        if (hiddenUnitIds.length < needed) {
            boolean[] next = new boolean[needed];
            System.arraycopy(hiddenUnitIds, 0, next, 0, hiddenUnitIds.length);
            hiddenUnitIds = next;
        }
    }

    public static boolean isUnitTypeHidden(UnitType type) {
        if (type == null || type.id < 0 || type.id >= hiddenUnitIds.length) return false;
        return hiddenUnitIds[type.id];
    }

    public static void setUnitTypeHidden(UnitType type, boolean hidden) {
        if (type == null || type.id < 0) return;
        ensureCapacity();
        if (type.id >= hiddenUnitIds.length) return;
        if (hiddenUnitIds[type.id] == hidden) return;
        hiddenUnitIds[type.id] = hidden;
        hiddenUnitTypeCount += hidden ? 1 : -1;
        if (hiddenUnitTypeCount < 0) hiddenUnitTypeCount = 0;
        saveHiddenUnits();
    }

    public static void toggleUnitTypeHidden(UnitType type) {
        setUnitTypeHidden(type, !isUnitTypeHidden(type));
    }

    public static void clearHiddenUnits() {
        for (int i = 0; i < hiddenUnitIds.length; i++) {
            hiddenUnitIds[i] = false;
        }
        hiddenUnitTypeCount = 0;
        saveHiddenUnits();
    }

    public static void hideCategory(String category, boolean hidden) {
        if (Vars.content == null || Vars.content.units() == null) return;
        ensureCapacity();
        for (UnitType ut : Vars.content.units()) {
            if (ut == null || ut.internal) continue;
            boolean match = switch (category) {
                case "air" -> ut.flying;
                case "naval" -> ut.naval;
                case "ground" -> !ut.flying && !ut.naval;
                default -> true;
            };
            if (match && ut.id >= 0 && ut.id < hiddenUnitIds.length) {
                if (hiddenUnitIds[ut.id] != hidden) {
                    hiddenUnitIds[ut.id] = hidden;
                    hiddenUnitTypeCount += hidden ? 1 : -1;
                }
            }
        }
        if (hiddenUnitTypeCount < 0) hiddenUnitTypeCount = 0;
        saveHiddenUnits();
    }

    public static int getHiddenUnitTypeCount() {
        return hiddenUnitTypeCount;
    }

    public static boolean isAnyFilterActive() {
        return ArfSettings.hideAllUnits
            || ArfSettings.hideBullets
            || ArfSettings.hideEffects
            || hiddenUnitTypeCount > 0;
    }

    public static boolean isUnitHidden(Unit u) {
        if (u == null) return false;
        if (ArfSettings.keepOwnUnitVisible && Vars.player != null && u == Vars.player.unit()) {
            return false;
        }
        if (ArfSettings.hideAllUnits) return true;
        if (hiddenUnitTypeCount > 0 && u.type != null && u.type.id >= 0 && u.type.id < hiddenUnitIds.length) {
            return hiddenUnitIds[u.type.id];
        }
        return false;
    }

    public static boolean shouldDraw(Drawc d) {
        if (d == null) return false;
        if (d instanceof Bullet) {
            return !ArfSettings.hideBullets;
        }
        if (d instanceof EffectState) {
            return !ArfSettings.hideEffects;
        }
        if (d instanceof Unit u) {
            return !isUnitHidden(u);
        }
        return true;
    }

    private static class FilteredDrawGroup extends EntityGroup<Drawc> {
        private Cons<Drawc> activeDelegate;
        private final Cons<Drawc> filteredConsumer = d -> {
            if (shouldDraw(d) && activeDelegate != null) {
                activeDelegate.get(d);
            }
        };

        FilteredDrawGroup(EntityIndexer indexer) {
            super(Drawc.class, false, false, indexer);
        }

        @Override
        public void draw(Cons<Drawc> cons) {
            if (!isAnyFilterActive()) {
                super.draw(cons);
                return;
            }
            Cons<Drawc> prev = activeDelegate;
            activeDelegate = cons;
            try {
                super.draw(filteredConsumer);
            } finally {
                activeDelegate = prev;
            }
        }
    }
}
