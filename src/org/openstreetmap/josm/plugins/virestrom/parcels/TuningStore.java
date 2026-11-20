package org.openstreetmap.josm.plugins.virestrom.parcels;

import org.openstreetmap.josm.spi.preferences.Config;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/** Persists presets and the last-used values of a schema in the JOSM preferences. */
public final class TuningStore {
    private TuningStore() {}
    public static List<Tuning> loadPresets(Tuning.Schema s, Supplier<List<Tuning>> defaults) {
        List<Tuning> out = new ArrayList<>();
        List<String> raw = Config.getPref().getList("virestrom.tuning." + s.id, null);
        if (raw != null) for (String l : raw) try { out.add(Tuning.parse(s, l)); } catch (RuntimeException ignored) { }
        // Add new built-ins once, preserving user edits and subsequent deletions.
        String knownKey = "virestrom.tuning." + s.id + ".knownBuiltins";
        List<String> known = Config.getPref().getList(knownKey, new ArrayList<>());
        List<Tuning> builtins = defaults.get();
        if (out.isEmpty()) out.addAll(builtins);
        else for (Tuning builtin : builtins) {
            if (!known.contains(builtin.name)
                    && out.stream().noneMatch(saved -> saved.name.equals(builtin.name))) out.add(builtin);
        }
        List<String> names = new ArrayList<>();
        for (Tuning builtin : builtins) names.add(builtin.name);
        Config.getPref().putList(knownKey, names);
        return out;
    }
    public static void savePresets(Tuning.Schema s, List<Tuning> list) {
        List<String> raw = new ArrayList<>(); for (Tuning t : list) raw.add(t.serialize());
        Config.getPref().putList("virestrom.tuning." + s.id, raw);
    }
    public static Tuning loadLast(Tuning.Schema s, Tuning fallback) {
        String l = Config.getPref().get("virestrom.tuning." + s.id + ".last", "");
        if (l.isEmpty()) return fallback.copy();
        try { return Tuning.parse(s, l); } catch (RuntimeException e) { return fallback.copy(); }
    }
    public static void saveLast(Tuning t) { Config.getPref().put("virestrom.tuning." + t.schema.id + ".last", t.serialize()); }
}
