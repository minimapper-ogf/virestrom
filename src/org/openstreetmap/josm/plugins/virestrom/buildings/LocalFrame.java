package org.openstreetmap.josm.plugins.virestrom.buildings;

/**
 * Local tangent plane in true metres. ALL geometry is done here and only converted back to
 * lat/lon at the very end, so rotated rectangles stay rectangles at any latitude.
 */
public final class LocalFrame {
    private final double lat0, lon0, mLat, mLon;

    public LocalFrame(double lat0, double lon0) {
        this.lat0 = lat0; this.lon0 = lon0;
        double p = Math.toRadians(lat0);
        mLat = 111132.92 - 559.82 * Math.cos(2 * p) + 1.175 * Math.cos(4 * p);
        mLon = 111412.84 * Math.cos(p) - 93.5 * Math.cos(3 * p);
    }
    public Vec2 toLocal(double lat, double lon) { return new Vec2((lon - lon0) * mLon, (lat - lat0) * mLat); }
    public double lat(Vec2 p) { return lat0 + p.y / mLat; }
    public double lon(Vec2 p) { return lon0 + p.x / mLon; }
    public double metresPerDegLat() { return mLat; }
}
