package org.openstreetmap.josm.plugins.virestrom.buildings;

import org.openstreetmap.josm.spi.preferences.Config;

import java.util.ArrayList;
import java.util.List;

/** Persists styles in the JOSM preferences (one serialised line per style). */
public final class StyleStore {
    private static final String KEY = "virestrom.styles.v2";
    private StyleStore() {}

    public static List<HouseStyle> load() {
        List<HouseStyle> out = new ArrayList<>();
        List<String> raw = Config.getPref().getList(KEY, null);
        if (raw != null) for (String s : raw) try { out.add(HouseStyle.parse(s)); } catch (RuntimeException ex) { throw new IllegalArgumentException("Cannot load saved Virestrom style: " + ex.getMessage(),ex); }
        if (out.isEmpty()) out.addAll(StylePresets.all());
        else if(!Config.getPref().getBoolean(KEY+".compoundPresetsAdded",false)) {
            for(HouseStyle preset:StylePresets.compoundPresets()) {
                boolean exists=false;for(HouseStyle style:out)if(style.name.equals(preset.name))exists=true;
                if(!exists)out.add(preset);
            }
        }
        Config.getPref().putBoolean(KEY+".compoundPresetsAdded",true);
        save(out);
        return out;
    }
    public static void save(List<HouseStyle> styles) {
        List<String> raw = new ArrayList<>(); for (HouseStyle s : styles) raw.add(s.serialize());
        Config.getPref().putList(KEY, raw);
    }
    /** Re-adds built-in styles that are missing by name (so new presets shipped with updates can be pulled in). */
    public static int restoreBuiltIns(List<HouseStyle> styles) {
        int added = 0;
        outer:
        for (HouseStyle p : StylePresets.all()) {
            for (HouseStyle s : styles) if (s.name.equals(p.name)) continue outer;
            styles.add(p); added++;
        }
        return added;
    }
}
