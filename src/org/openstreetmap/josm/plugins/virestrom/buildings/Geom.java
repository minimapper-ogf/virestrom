package org.openstreetmap.josm.plugins.virestrom.buildings;

import java.util.ArrayList;
import java.util.List;

/** Small, dependency-free planar geometry toolbox. */
public final class Geom {
    private Geom() {}

    public static final class Hit {
        public final int seg; public final double t, dist; public final Vec2 pt;
        Hit(int seg, double t, double dist, Vec2 pt) { this.seg = seg; this.t = t; this.dist = dist; this.pt = pt; }
    }

    public static double signedArea(List<Vec2> p) {
        double a = 0;
        for (int i = 0; i < p.size(); i++) { Vec2 q = p.get(i), r = p.get((i + 1) % p.size()); a += q.cross(r); }
        return a / 2;
    }
    public static List<Vec2> ccw(List<Vec2> p) {
        List<Vec2> c = new ArrayList<>(p);
        if (signedArea(c) < 0) java.util.Collections.reverse(c);
        return c;
    }
    public static Vec2 centroid(List<Vec2> p) {
        double x = 0, y = 0; for (Vec2 q : p) { x += q.x; y += q.y; }
        return new Vec2(x / p.size(), y / p.size());
    }

    /** Remove duplicate and (near) collinear vertices. */
    public static List<Vec2> clean(List<Vec2> in, double eps) {
        List<Vec2> a = new ArrayList<>();
        for (Vec2 p : in) if (a.isEmpty() || a.get(a.size() - 1).dist(p) > eps) a.add(p);
        while (a.size() > 1 && a.get(0).dist(a.get(a.size() - 1)) <= eps) a.remove(a.size() - 1);
        boolean changed = true;
        while (changed && a.size() > 3) {
            changed = false;
            for (int i = 0; i < a.size(); i++) {
                Vec2 p = a.get((i + a.size() - 1) % a.size()), q = a.get(i), r = a.get((i + 1) % a.size());
                Vec2 d1 = q.sub(p), d2 = r.sub(q);
                if (Math.abs(d1.cross(d2)) < 0.005 * d1.len() * d2.len() && d1.dot(d2) > 0) { a.remove(i); changed = true; break; }
            }
        }
        return a;
    }

    public static boolean contains(List<Vec2> poly, Vec2 p) {
        boolean in = false;
        for (int i = 0, j = poly.size() - 1; i < poly.size(); j = i++) {
            Vec2 a = poly.get(i), b = poly.get(j);
            if ((a.y > p.y) != (b.y > p.y) && p.x < (b.x - a.x) * (p.y - a.y) / (b.y - a.y) + a.x) in = !in;
        }
        return in;
    }

    public static double pointSeg(Vec2 p, Vec2 a, Vec2 b) {
        Vec2 ab = b.sub(a); double l2 = ab.dot(ab);
        double t = l2 < 1e-12 ? 0 : Math.max(0, Math.min(1, p.sub(a).dot(ab) / l2));
        return p.dist(a.add(ab.mul(t)));
    }
    private static boolean crosses(Vec2 a, Vec2 b, Vec2 c, Vec2 d) {
        double o1 = b.sub(a).cross(c.sub(a)), o2 = b.sub(a).cross(d.sub(a));
        double o3 = d.sub(c).cross(a.sub(c)), o4 = d.sub(c).cross(b.sub(c));
        return o1 * o2 < 0 && o3 * o4 < 0;
    }
    public static double segSeg(Vec2 a, Vec2 b, Vec2 c, Vec2 d) {
        if (crosses(a, b, c, d)) return 0;
        return Math.min(Math.min(pointSeg(a, c, d), pointSeg(b, c, d)), Math.min(pointSeg(c, a, b), pointSeg(d, a, b)));
    }

    /** Minimum distance between two shapes (polygons if closed, polylines otherwise); 0 if they overlap. */
    public static double distance(List<Vec2> a, boolean aClosed, List<Vec2> b, boolean bClosed) {
        double best = Double.MAX_VALUE;
        int na = aClosed ? a.size() : a.size() - 1, nb = bClosed ? b.size() : b.size() - 1;
        for (int i = 0; i < na; i++) {
            Vec2 p = a.get(i), q = a.get((i + 1) % a.size());
            for (int j = 0; j < nb; j++) {
                best = Math.min(best, segSeg(p, q, b.get(j), b.get((j + 1) % b.size())));
                if (best == 0) return 0;
            }
        }
        if (bClosed && contains(b, a.get(0))) return 0;
        if (aClosed && contains(a, b.get(0))) return 0;
        return best;
    }

    public static double distToRing(List<Vec2> ring, Vec2 p) {
        double d = Double.MAX_VALUE;
        for (int i = 0; i < ring.size(); i++) d = Math.min(d, pointSeg(p, ring.get(i), ring.get((i + 1) % ring.size())));
        return d;
    }
    /** All vertices of inner lie inside (or within tol of the boundary of) container. */
    public static boolean insideTol(List<Vec2> inner, List<Vec2> container, double tol) {
        try {
            org.locationtech.jts.geom.Polygon a = BuildingPolygon.polygon(inner), b = BuildingPolygon.polygon(container);
            return a.isValid() && b.isValid() && b.buffer(Math.max(0,tol)).covers(a);
        } catch (IllegalArgumentException | org.locationtech.jts.geom.TopologyException e) { return false; }
    }
    public static boolean isSimple(List<Vec2> p) {
        int n = p.size();
        if (n < 3 || Math.abs(signedArea(p)) < 1e-6) return false;
        for (int i = 0; i < n; i++)
            for (int j = i + 1; j < n; j++) {
                if (j == i + 1 || (i == 0 && j == n - 1)) continue;
                if (crosses(p.get(i), p.get((i + 1) % n), p.get(j), p.get((j + 1) % n))) return false;
            }
        return true;
    }

    /** Sutherland-Hodgman: keep points where (pt - p0).normal >= offset. */
    public static List<Vec2> clipHalfPlane(List<Vec2> poly, Vec2 p0, Vec2 normal, double offset) {
        List<Vec2> out = new ArrayList<>();
        int n = poly.size();
        for (int i = 0; i < n; i++) {
            Vec2 c = poly.get(i), nx = poly.get((i + 1) % n);
            double dc = c.sub(p0).dot(normal) - offset, dn = nx.sub(p0).dot(normal) - offset;
            if (dc >= 0) out.add(c);
            if ((dc >= 0) != (dn >= 0)) out.add(c.add(nx.sub(c).mul(dc / (dc - dn))));
        }
        return out;
    }

    /** [min,max] of the polygon's intersection with the horizontal line y=level, or null. */
    public static double[] chordX(List<Vec2> poly, double level) { return chord(poly, level, false); }
    /** [min,max] of the polygon's intersection with the vertical line x=level, or null. */
    public static double[] chordY(List<Vec2> poly, double level) { return chord(poly, level, true); }
    private static double[] chord(List<Vec2> poly, double lv, boolean vertical) {
        double lo = Double.MAX_VALUE, hi = -Double.MAX_VALUE; int n = poly.size();
        for (int i = 0; i < n; i++) {
            Vec2 a = poly.get(i), b = poly.get((i + 1) % n);
            double a1 = vertical ? a.x : a.y, b1 = vertical ? b.x : b.y, a2 = vertical ? a.y : a.x, b2 = vertical ? b.y : b.x;
            if (Math.abs(a1 - lv) < 1e-9) { lo = Math.min(lo, a2); hi = Math.max(hi, a2); }
            if ((a1 < lv) != (b1 < lv) && Math.abs(a1 - b1) > 1e-12) {
                double v = a2 + (b2 - a2) * (lv - a1) / (b1 - a1); lo = Math.min(lo, v); hi = Math.max(hi, v);
            }
        }
        return lo > hi ? null : new double[]{lo, hi};
    }

    public static Hit nearestOnPolyline(List<Vec2> line, Vec2 p) {
        Hit best = null;
        for (int i = 0; i + 1 < line.size(); i++) {
            Vec2 a = line.get(i), ab = line.get(i + 1).sub(a); double l2 = ab.dot(ab);
            double t = l2 < 1e-12 ? 0 : Math.max(0, Math.min(1, p.sub(a).dot(ab) / l2));
            Vec2 q = a.add(ab.mul(t)); double d = p.dist(q);
            if (best == null || d < best.dist) best = new Hit(i, t, d, q);
        }
        return best;
    }
    public static List<Vec2> rotateAbout(List<Vec2> poly, Vec2 c, double ang) {
        List<Vec2> r = new ArrayList<>();
        for (Vec2 p : poly) r.add(c.add(p.sub(c).rotate(ang)));
        return r;
    }
}
