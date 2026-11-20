package org.openstreetmap.josm.plugins.virestrom.buildings;

/** Display units only. Everything stored in styles is metric. */
public final class Units {
    public final boolean imperial;
    public Units(boolean imperial) { this.imperial = imperial; }
    public String len() { return imperial ? "ft" : "m"; }
    public String area() { return imperial ? "sq ft" : "m\u00b2"; }
    public double lenToDisplay(double m) { return imperial ? m / 0.3048 : m; }
    public double lenFromDisplay(double v) { return imperial ? v * 0.3048 : v; }
    public double areaToDisplay(double m2) { return imperial ? m2 / 0.09290304 : m2; }
    public double areaFromDisplay(double v) { return imperial ? v * 0.09290304 : v; }
    // Land-scale units (parcel tools): acres / miles when imperial, hectares / km when metric.
    public String land() { return imperial ? "acres" : "ha"; }
    public String far() { return imperial ? "mi" : "km"; }
    public double landToDisplay(double m2) { return imperial ? m2 / 4046.8564224 : m2 / 10000.0; }
    public double landFromDisplay(double v) { return imperial ? v * 4046.8564224 : v * 10000.0; }
    public double farToDisplay(double m) { return imperial ? m / 1609.344 : m / 1000.0; }
    public double farFromDisplay(double v) { return imperial ? v * 1609.344 : v * 1000.0; }
    /** Editable numbers must retain precision, including sub-centimetre tolerances. */
    public static String fmtEditable(double v) {
        return java.math.BigDecimal.valueOf(v).stripTrailingZeros().toPlainString();
    }
    public static String fmt(double v) { return v == Math.rint(v) ? String.valueOf((long) v) : String.format(java.util.Locale.ROOT, "%.2f", v); }
}
