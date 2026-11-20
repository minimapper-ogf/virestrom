package org.openstreetmap.josm.plugins.virestrom.parcels;

import java.io.UnsupportedEncodingException;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.util.*;

/**
 * A named bag of parameters described by a Schema. Same idea as the building HouseStyle: add a parameter in one
 * line and the dialog, presets, import/export and persistence all pick it up. Everything is stored in metric
 * (m, m2, degrees); the dialog converts for display.
 */
public final class Tuning {

    public enum Type { LAND, LENGTH, FARLEN, PERCENT, NUMBER, BOOL, TEXT, CHOICE }

    public static final class Param {
        public final String group, key, label, def, tip; public final Type type; public final String[] choices;
        Param(String group, String key, String label, Type type, String def, String tip, String[] choices) {
            this.group = group; this.key = key; this.label = label; this.type = type; this.def = def; this.tip = tip; this.choices = choices;
        }
    }

    public static final class Schema {
        public final String id; public final List<Param> params = new ArrayList<>(); private final Map<String, Param> byKey = new HashMap<>();
        public Schema(String id) { this.id = id; }
        public Schema add(String group, String key, String label, Type type, String def, String tip, String... choices) {
            Param p = new Param(group, key, label, type, def, tip, choices); params.add(p); byKey.put(key, p); return this;
        }
        public Param get(String key) { return byKey.get(key); }
    }

    public final Schema schema;
    public String name, description = "";
    public final Map<String, String> values = new LinkedHashMap<>();

    public Tuning(Schema schema, String name) { this.schema = schema; this.name = name; }

    public Tuning set(String key, String val) { values.put(key, val); return this; }
    public Tuning set(String key, double val) { values.put(key, String.valueOf(val)); return this; }
    public String str(String key) { String v = values.get(key); if (v != null) return v; Param p = schema.get(key); return p == null ? "" : p.def; }
    public double num(String key) { try { return Double.parseDouble(str(key).trim()); } catch (NumberFormatException e) { return 0; } }
    public boolean bool(String key) { return "true".equalsIgnoreCase(str(key)); }
    public Tuning copy() { Tuning t = new Tuning(schema, name); t.description = description; t.values.putAll(values); return t; }

    private static String enc(String s) { try { return URLEncoder.encode(s, "UTF-8"); } catch (UnsupportedEncodingException e) { return s; } }
    private static String dec(String s) { try { return URLDecoder.decode(s, "UTF-8"); } catch (UnsupportedEncodingException e) { return s; } }

    public String serialize() {
        StringBuilder sb = new StringBuilder("name=" + enc(name) + "&desc=" + enc(description));
        for (Map.Entry<String, String> e : values.entrySet()) sb.append("&p.").append(enc(e.getKey())).append('=').append(enc(e.getValue()));
        return sb.toString();
    }
    public static Tuning parse(Schema schema, String line) {
        Tuning t = new Tuning(schema, "Preset");
        for (String kv : line.trim().split("&")) {
            int i = kv.indexOf('='); if (i < 0) continue;
            String k = dec(kv.substring(0, i)), v = dec(kv.substring(i + 1));
            if (k.equals("name")) t.name = v; else if (k.equals("desc")) t.description = v; else if (k.startsWith("p.")) t.values.put(k.substring(2), v);
        }
        return t;
    }
    /** "k=v;k=v" -> ordered map */
    public static Map<String, String> tags(String s) {
        Map<String, String> m = new LinkedHashMap<>();
        for (String part : s.split(";")) { int i = part.indexOf('='); if (i > 0) m.put(part.substring(0, i).trim(), part.substring(i + 1).trim()); }
        return m;
    }
    /** "1/2, 1/4, 0.1" -> fractions */
    public static double[] fractions(String s) {
        List<Double> l = new ArrayList<>();
        for (String part : s.split("[,; ]+")) {
            try {
                if (part.contains("/")) { String[] q = part.split("/"); double v = Double.parseDouble(q[0]) / Double.parseDouble(q[1]); if (v > 0) l.add(v); }
                else { double v = Double.parseDouble(part); if (v > 0) l.add(v); }
            } catch (RuntimeException ignored) { }
        }
        double[] r = new double[l.size()]; for (int i = 0; i < r.length; i++) r[i] = l.get(i); return r;
    }
}
