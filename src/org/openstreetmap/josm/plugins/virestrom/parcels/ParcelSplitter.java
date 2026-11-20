package org.openstreetmap.josm.plugins.virestrom.parcels;

import org.locationtech.jts.algorithm.MinimumDiameter;
import org.locationtech.jts.geom.*;
import org.locationtech.jts.operation.buffer.BufferParameters;
import org.locationtech.jts.operation.distance.DistanceOp;
import org.locationtech.jts.operation.linemerge.LineMerger;
import org.locationtech.jts.triangulate.VoronoiDiagramBuilder;

import java.util.*;

/**
 * Parcel engine. Everything here runs in GRID SPACE: a metric plane rotated so the survey grid is axis aligned
 * (x = grid east, y = grid north, origin = a grid intersection). Cuts are therefore plain x=c / y=c lines (plus
 * optional tilt / dog-legs), "snap to the 1/4 mile line" really means the 1/4 mile line, and rotating the whole
 * grid is just a different rotation of the input.
 */
public final class ParcelSplitter {

    public enum Pattern { GRID, FREE, RIBBON, VORONOI, PATCHWORK }

    public static final class Cfg {
        public Pattern pattern = Pattern.GRID;
        public double mean1 = 161874, std1 = 60703, mean2 = 40469, std2 = 12141, weight1 = 0.7; public boolean bimodal;
        public double minArea = 1011, stopFactor = 1.2;
        public String axisMode = "Auto"; public double squareness = 0.8, roadBias = 0.85, minWidth = 24, maxAspect = 5;
        public double[] snapSteps = new double[0]; public double snapTol = 0.25;
        public double jitterDeg = 0.5, skewChance, skewMaxDeg = 10, dogChance, dogMax = 40;
        public double stripDepth; public boolean perpRoad = true; public int lloyd = 2; public double roadTol = 12;

        public static Cfg fromSubdivide(Tuning t) {
            Cfg c = new Cfg(); String p = t.str("pat.type");
            c.pattern = p.equals(TuningPresets.PATCHWORK) ? Pattern.PATCHWORK : p.equals(TuningPresets.FREE) ? Pattern.FREE : p.equals(TuningPresets.RIBBON) ? Pattern.RIBBON : p.equals(TuningPresets.VORONOI) ? Pattern.VORONOI : Pattern.GRID;
            c.mean1 = t.num("size.mean1"); c.std1 = t.num("size.std1"); c.bimodal = t.bool("size.bimodal");
            c.mean2 = t.num("size.mean2"); c.std2 = t.num("size.std2"); c.weight1 = t.num("size.weight1") / 100;
            c.minArea = Math.max(50, t.num("size.min")); c.axisMode = t.str("cut.axis"); c.squareness = t.num("cut.square") / 100;
            c.roadBias = t.num("road.bias") / 100; c.minWidth = t.num("lot.minWidth"); c.maxAspect = Math.max(1.5, t.num("lot.maxAspect"));
            c.stripDepth = t.num("strip.depth"); c.perpRoad = t.bool("strip.perp"); c.lloyd = (int) Math.max(0, Math.min(8, Math.round(t.num("vor.lloyd"))));
            c.jitterDeg = t.num("cut.jitter"); c.skewChance = t.num("skew.chance") / 100; c.skewMaxDeg = t.num("skew.max");
            c.dogChance = t.num("dog.chance") / 100; c.dogMax = t.num("dog.max"); c.roadTol = Math.max(1, t.num("road.tol")); c.snapTol = t.num("grid.tol") / 100;
            if (c.pattern == Pattern.GRID) {
                double base = t.num("grid.base"); double[] f = Tuning.fractions(t.str("grid.steps"));
                double[] s = new double[f.length]; for (int i = 0; i < f.length; i++) s[i] = f[i] * base;
                Arrays.sort(s); for (int i = 0; i < s.length / 2; i++) { double x = s[i]; s[i] = s[s.length - 1 - i]; s[s.length - 1 - i] = x; }
                c.snapSteps = s;
            }
            return c;
        }
        public static Cfg fromFinish(Tuning t) {
            Cfg c = new Cfg(); c.pattern = t.str("f.pattern").equals(TuningPresets.PATCHWORK) ? Pattern.PATCHWORK : t.str("f.pattern").equals(TuningPresets.VORONOI) ? Pattern.VORONOI : Pattern.FREE;
            c.mean1 = t.num("f.mean"); c.std1 = c.mean1 * t.num("f.var") / 100; c.minArea = c.mean1 * 0.12; c.minWidth = t.num("f.minWidth");
            c.skewChance = t.num("f.skew") / 100; c.skewMaxDeg = 10; c.dogChance = t.num("f.dog") / 100; c.dogMax = 30; c.jitterDeg = 1.0;
            c.roadBias = 0.7; c.roadTol = Math.max(5, t.num("o.road")); c.lloyd = 2; c.maxAspect = 4;
            return c;
        }
    }

    private final Cfg c; private final Random rnd; private final GeometryFactory gf = new GeometryFactory();
    private final Geometry roads, roadZone;

    /** roadsGrid may be null; must already be in grid space. */
    public ParcelSplitter(Cfg c, Random rnd, Geometry roadsGrid) {
        this.c = c; this.rnd = rnd;
        this.roads = roadsGrid == null || roadsGrid.isEmpty() ? null : roadsGrid;
        this.roadZone = roads == null ? null : roads.buffer(c.roadTol, 4, BufferParameters.CAP_FLAT);
    }

    // ------------------------------------------------------------------ safe JTS helpers (shared with other classes)
    public static Geometry inter(Geometry a, Geometry b) {
        try { return a.intersection(b); } catch (RuntimeException e) {
            try { return a.buffer(0).intersection(b.buffer(0)); } catch (RuntimeException e2) { return a.getFactory().createPolygon(); } }
    }
    public static Geometry diff(Geometry a, Geometry b) {
        try { return a.difference(b); } catch (RuntimeException e) {
            try { return a.buffer(0).difference(b.buffer(0)); } catch (RuntimeException e2) { return a; } }
    }
    public static List<Polygon> polys(Geometry g) {
        List<Polygon> l = new ArrayList<>(); if (g == null || g.isEmpty()) return l;
        for (int i = 0; i < g.getNumGeometries(); i++) { Geometry p = g.getGeometryN(i); if (p instanceof Polygon && p.getArea() > 0.05) l.add((Polygon) p); }
        return l;
    }
    private Polygon box(double x0, double y0, double x1, double y1) {
        return gf.createPolygon(new Coordinate[]{new Coordinate(x0, y0), new Coordinate(x1, y0), new Coordinate(x1, y1), new Coordinate(x0, y1), new Coordinate(x0, y0)});
    }
    private static double minWidthOf(Polygon p) { try { return new MinimumDiameter(p).getLength(); } catch (RuntimeException e) { return 0; } }

    // ------------------------------------------------------------------ entry point
    public List<Polygon> split(Polygon p) {
        List<Polygon> out = new ArrayList<>();
        switch (c.pattern) {
            case VORONOI: voronoi(p, out); break;
            case RIBBON: ribbon(p, out); break;
            case PATCHWORK: patchwork(p, 0, out); break;
            default: rect(p, 0, out);
        }
        return mergeSlivers(out);
    }

    /** Split into neighbourhoods first, then give each its own field direction.
     * Unlike independent Voronoi cells, adjacent fields form recognisable groups of strips
     * and trapezoids. All cuts partition the parent so the groups still meet exactly.
     */
    private void patchwork(Polygon p, int depth, List<Polygon> out) {
        double districtArea = Math.max(c.minArea * 4, meanTarget() * 6);
        if (p.getArea() > districtArea * 1.4 && depth < 16) {
            List<Polygon> districts = tryCut(p, districtArea, depth);
            if (districts != null) {
                for (Polygon q : districts) patchwork(q, depth + 1, out);
                return;
            }
        }
        double angle = dominantAngle(Collections.singletonList(
                Arrays.asList(p.getExteriorRing().getCoordinates())))
                + Math.toRadians(rnd.nextGaussian() * 12);
        Coordinate origin = p.getInteriorPoint().getCoordinate();
        GridXform local = new GridXform(origin.x, origin.y, angle);
        ParcelSplitter engine = new ParcelSplitter(c, rnd, roads == null ? null : local.toGrid(roads));
        List<Polygon> fields = new ArrayList<>();
        engine.rect((Polygon) local.toGrid(p), 0, fields);
        for (Polygon field : fields) out.add((Polygon) local.toWorld(field));
    }

    private double target() {
        double m = (c.bimodal && rnd.nextDouble() > c.weight1) ? c.mean2 + rnd.nextGaussian() * c.std2 : c.mean1 + rnd.nextGaussian() * c.std1;
        return Math.max(c.minArea * 1.5, m);
    }
    private double meanTarget() { return c.bimodal ? c.weight1 * c.mean1 + (1 - c.weight1) * c.mean2 : c.mean1; }

    // ------------------------------------------------------------------ guillotine cutting (GRID / FREE)
    private void rect(Polygon p, int depth, List<Polygon> out) {
        double a = p.getArea(), t = target();
        if (a <= t * c.stopFactor || a < 2 * c.minArea || depth > 60) { out.add(p); return; }
        List<Polygon> parts = tryCut(p, t, depth);
        if (parts == null) { out.add(p); return; }
        for (Polygon q : parts) rect(q, depth + 1, out);
    }

    private List<Polygon> tryCut(Polygon p, double t, int depth) {
        Envelope e = p.getEnvelopeInternal(); double a = p.getArea(), m = a / t;
        double k = Math.max(1, Math.round(m / 2.0)), ratio = Math.min(0.75, Math.max(0.25, k / m));
        ratio = Math.min(0.8, Math.max(0.2, ratio * (1 + rnd.nextGaussian() * 0.08)));
        if (rnd.nextBoolean()) ratio = 1 - ratio;
        int[] axes = chooseAxes(p, e, depth, Math.min(ratio, 1 - ratio));
        for (int axis : axes) for (int attempt = 0; attempt < 3; attempt++) {
            double r = attempt == 0 ? ratio : attempt == 1 ? 0.5 : 0.35 + 0.3 * rnd.nextDouble();
            List<Polygon> res = cutOnce(p, axis, r);
            if (res != null) return res;
        }
        return null;
    }

    /** axis 0 = vertical cut lines (x = const), 1 = horizontal cut lines (y = const). Returns [preferred, other]. */
    private int[] chooseAxes(Polygon p, Envelope e, int depth, double smallRatio) {
        double w = e.getWidth(), h = e.getHeight(); int primary; boolean forced = false;
        int roadAxis = roadContactAxis(p);
        if (c.axisMode.equals("Alternate")) { primary = depth % 2 == 0 ? 0 : 1; forced = true; }
        else if (c.axisMode.equals("Random")) { primary = rnd.nextBoolean() ? 0 : 1; forced = true; }
        else if (roadAxis != 0 && rnd.nextDouble() < c.roadBias) primary = roadAxis == 1 ? 0 : 1;
        else primary = rnd.nextDouble() < c.squareness ? (w >= h ? 0 : 1) : (w >= h ? 1 : 0);
        if (!forced) {
            double along = primary == 0 ? w : h, other = primary == 0 ? h : w, piece = along * smallRatio;
            double aspect = Math.max(piece, other) / Math.max(1e-6, Math.min(piece, other));
            if (aspect > c.maxAspect) primary = 1 - primary;
        }
        return new int[]{primary, 1 - primary};
    }

    /** 0 = no road, 1 = road runs along x, 2 = along y (judged by how this polygon's edges touch the selected roads). */
    private int roadContactAxis(Polygon p) {
        if (roads == null) return 0;
        Coordinate[] cs = p.getExteriorRing().getCoordinates(); double lx = 0, ly = 0;
        for (int i = 0; i + 1 < cs.length; i++) {
            Coordinate a = cs[i], b = cs[i + 1]; Point mid = gf.createPoint(new Coordinate((a.x + b.x) / 2, (a.y + b.y) / 2));
            if (DistanceOp.distance(mid, roads) <= c.roadTol) { lx += Math.abs(b.x - a.x); ly += Math.abs(b.y - a.y); }
        }
        if (lx + ly < 1e-6) return 0;
        return lx >= ly ? 1 : 2;
    }

    private List<Polygon> cutOnce(Polygon p, int axis, double ratio) {
        Envelope e = p.getEnvelopeInternal();
        double lo = axis == 0 ? e.getMinX() : e.getMinY(), hi = axis == 0 ? e.getMaxX() : e.getMaxY();
        if (hi - lo < c.minWidth * 1.4) return null;
        double pos = snap(positionForRatio(p, e, axis, ratio, lo, hi), lo, hi);
        double angle = (axis == 0 ? Math.PI / 2 : 0) + Math.toRadians((rnd.nextDouble() * 2 - 1) * c.jitterDeg);
        if (rnd.nextDouble() < c.skewChance) angle += Math.toRadians((rnd.nextBoolean() ? 1 : -1) * (0.3 + 0.7 * rnd.nextDouble()) * c.skewMaxDeg);
        Coordinate pivot = axis == 0 ? new Coordinate(pos, (e.getMinY() + e.getMaxY()) / 2) : new Coordinate((e.getMinX() + e.getMaxX()) / 2, pos);
        double extent = axis == 0 ? e.getHeight() : e.getWidth(), big = (e.getWidth() + e.getHeight()) * 2 + 200;
        Coordinate[] path = buildPath(pivot, angle, extent, big, rnd.nextDouble() < c.dogChance);
        return cutByPath(p, path, big);
    }

    /** Cuts p along the polyline; returns all pieces or null if the cut produced unacceptable lots. */
    private List<Polygon> cutByPath(Polygon p, Coordinate[] path, double big) {
        Polygon half = halfPlane(path, big);
        List<Polygon> l = polys(inter(p, half)), r = polys(diff(p, half));
        if (l.isEmpty() || r.isEmpty()) return null;
        List<Polygon> parts = new ArrayList<>(l); parts.addAll(r);
        for (Polygon q : parts) if (!acceptable(q)) return null;
        double sum = 0;
        for (Polygon q : parts) sum += q.getArea();
        if (Math.abs(sum - p.getArea()) > Math.max(0.01, p.getArea() * 1e-8)) return null;
        return parts;
    }
    private boolean acceptable(Polygon q) { return q.getArea() >= c.minArea && minWidthOf(q) >= c.minWidth; }

    private double positionForRatio(Polygon p, Envelope e, int axis, double ratio, double lo, double hi) {
        double a = p.getArea();
        if (a >= 0.97 * e.getArea()) return lo + ratio * (hi - lo);
        double x = lo, y = hi;
        for (int i = 0; i < 16; i++) {
            double mid = (x + y) / 2;
            Polygon b = axis == 0 ? box(e.getMinX() - 1, e.getMinY() - 1, mid, e.getMaxY() + 1) : box(e.getMinX() - 1, e.getMinY() - 1, e.getMaxX() + 1, mid);
            if (inter(p, b).getArea() < ratio * a) x = mid; else y = mid;
        }
        return (x + y) / 2;
    }

    /** Move a cut onto the nearest survey-grid line (coarsest step that has one close enough). */
    private double snap(double c0, double lo, double hi) {
        if (c.snapSteps.length == 0) return c0;
        double minPiece = Math.max(c.minWidth, 0.12 * (hi - lo)), tol = c.snapTol * (hi - lo);
        for (double s : c.snapSteps) {
            double k = Math.rint(c0 / s), best = Double.NaN;
            for (int dk = -1; dk <= 1; dk++) {
                double cand = (k + dk) * s;
                if (cand > lo + minPiece && cand < hi - minPiece && Math.abs(cand - c0) <= tol && (Double.isNaN(best) || Math.abs(cand - c0) < Math.abs(best - c0))) best = cand;
            }
            if (!Double.isNaN(best)) return best;
        }
        return c0;
    }

    private Coordinate[] buildPath(Coordinate pivot, double ang, double extent, double big, boolean dog) {
        double dx = Math.cos(ang), dy = Math.sin(ang), nx = -dy, ny = dx;
        List<double[]> ts = new ArrayList<>(); // {t, lateral}
        ts.add(new double[]{-big, 0});
        if (dog && c.dogMax > 1) {
            double t1 = (rnd.nextDouble() - 0.5) * 0.8 * extent, d1 = (rnd.nextBoolean() ? 1 : -1) * (0.3 + 0.7 * rnd.nextDouble()) * c.dogMax;
            ts.add(new double[]{t1, 0}); ts.add(new double[]{t1, d1});
            if (rnd.nextBoolean()) { double t2 = t1 + (0.15 + 0.35 * rnd.nextDouble()) * extent, d2 = rnd.nextBoolean() ? 0 : -d1 * rnd.nextDouble();
                ts.add(new double[]{t2, d1}); ts.add(new double[]{t2, d2}); ts.add(new double[]{big, d2}); }
            else ts.add(new double[]{big, d1});
        } else ts.add(new double[]{big, 0});
        Coordinate[] r = new Coordinate[ts.size()];
        for (int i = 0; i < r.length; i++) r[i] = new Coordinate(pivot.x + dx * ts.get(i)[0] + nx * ts.get(i)[1], pivot.y + dy * ts.get(i)[0] + ny * ts.get(i)[1]);
        return r;
    }
    /** polygon covering everything to the LEFT of the directed polyline */
    private Polygon halfPlane(Coordinate[] path, double big) {
        Coordinate a = path[0], b = path[path.length - 1];
        double dx = b.x - a.x, dy = b.y - a.y, l = Math.hypot(dx, dy); double nx = -dy / l, ny = dx / l;
        Coordinate[] ring = new Coordinate[path.length + 3];
        System.arraycopy(path, 0, ring, 0, path.length);
        ring[path.length] = new Coordinate(b.x + nx * big * 2, b.y + ny * big * 2);
        ring[path.length + 1] = new Coordinate(a.x + nx * big * 2, a.y + ny * big * 2);
        ring[path.length + 2] = ring[0];
        return gf.createPolygon(ring);
    }

    // ------------------------------------------------------------------ ribbon lots
    private LineString frontageLine(Polygon p) {
        if (roadZone == null) return null;
        Geometry near = inter(p.getExteriorRing(), roadZone);
        LineMerger m = new LineMerger(); m.add(near);
        LineString best = null;
        for (Object o : m.getMergedLineStrings()) { LineString ls = (LineString) o; if (best == null || ls.getLength() > best.getLength()) best = ls; }
        return best;
    }

    private void ribbon(Polygon p, List<Polygon> out) {
        LineString front = frontageLine(p);
        if (front == null || front.getLength() < c.minWidth * 3) { rect(p, 0, out); return; }
        Polygon work = p;
        if (c.stripDepth > 0) {
            Geometry band = front.buffer(c.stripDepth, 4, BufferParameters.CAP_FLAT);
            List<Polygon> fr = polys(inter(p, band)), rest = polys(diff(p, band));
            if (!fr.isEmpty() && !rest.isEmpty()) {
                fr.sort((x, y) -> Double.compare(y.getArea(), x.getArea()));
                work = fr.get(0);
                for (int i = 1; i < fr.size(); i++) rest.add(fr.get(i));
                for (Polygon q : rest) rect(q, 0, out);
            }
        }
        double len = front.getLength(), depth = Math.max(c.minWidth, work.getArea() / len), s = 0;
        Coordinate fs = front.getCoordinateN(0), fe = front.getCoordinateN(front.getNumPoints() - 1);
        double avgNx = -(fe.y - fs.y), avgNy = fe.x - fs.x; double al = Math.hypot(avgNx, avgNy); avgNx /= al; avgNy /= al;
        Polygon rem = work; List<Polygon> strips = new ArrayList<>();
        org.locationtech.jts.linearref.LengthIndexedLine lil = new org.locationtech.jts.linearref.LengthIndexedLine(front);
        int guard = 0;
        while (guard++ < 400) {
            double w = Math.max(c.minWidth, target() / depth);
            if (len - s < w * 1.5) break;
            double sc = s + w; Coordinate pt = lil.extractPoint(sc), p1 = lil.extractPoint(Math.max(0, sc - 3)), p2 = lil.extractPoint(Math.min(len, sc + 3));
            double nx, ny;
            if (c.perpRoad) { double tx = p2.x - p1.x, ty = p2.y - p1.y, tl = Math.hypot(tx, ty); nx = -ty / tl; ny = tx / tl; } else { nx = avgNx; ny = avgNy; }
            if (!rem.contains(gf.createPoint(new Coordinate(pt.x + nx * 4, pt.y + ny * 4)))) { nx = -nx; ny = -ny; }
            double ang = Math.atan2(ny, nx) + Math.toRadians((rnd.nextDouble() * 2 - 1) * c.jitterDeg);
            double big = rem.getEnvelopeInternal().getWidth() + rem.getEnvelopeInternal().getHeight() + 200;
            Coordinate[] path = {new Coordinate(pt.x - Math.cos(ang) * big, pt.y - Math.sin(ang) * big), new Coordinate(pt.x + Math.cos(ang) * big, pt.y + Math.sin(ang) * big)};
            Polygon half = halfPlane(path, big);
            if (!half.contains(gf.createPoint(fs))) { Coordinate t = path[0]; path[0] = path[1]; path[1] = t; half = halfPlane(path, big); }
            List<Polygon> piece = polys(inter(rem, half)), rest = polys(diff(rem, half));
            boolean ok = !piece.isEmpty() && !rest.isEmpty();
            for (Polygon q : piece) if (!acceptable(q)) ok = false;
            if (!ok) { s += w * 0.5; continue; }
            strips.addAll(piece); s = sc;
            rest.sort((x, y) -> Double.compare(y.getArea(), x.getArea()));
            rem = rest.get(0); for (int i = 1; i < rest.size(); i++) strips.add(rest.get(i));
        }
        strips.add(rem);
        if (rem.getArea() > meanTarget() * 2.2) { strips.remove(rem); rect(rem, 0, strips); }
        out.addAll(strips);
    }

    // ------------------------------------------------------------------ Voronoi / irregular
    private void voronoi(Polygon p, List<Polygon> out) {
        int n = (int) Math.round(p.getArea() / meanTarget());
        if (n < 2) { out.add(p); return; }
        List<Coordinate> seeds = poissonSeeds(p, n);
        for (int it = 0; it <= c.lloyd; it++) {
            List<Polygon> cells = cells(p, seeds);
            if (it == c.lloyd || cells.size() < 2) { out.addAll(cells.isEmpty() ? Collections.singletonList(p) : cells); return; }
            seeds = new ArrayList<>(); for (Polygon q : cells) seeds.add(q.getCentroid().getCoordinate());
        }
    }
    private List<Coordinate> poissonSeeds(Polygon p, int n) {
        Envelope e = p.getEnvelopeInternal(); List<Coordinate> s = new ArrayList<>();
        s.add(randomIn(p, e));
        while (s.size() < n) {
            Coordinate best = null; double bd = -1;
            for (int k = 0; k < 12; k++) {
                Coordinate q = randomIn(p, e); double d = 1e18;
                for (Coordinate o : s) d = Math.min(d, Math.hypot(o.x - q.x, o.y - q.y));
                if (d > bd) { bd = d; best = q; }
            }
            s.add(best);
        }
        return s;
    }
    private Coordinate randomIn(Polygon p, Envelope e) {
        for (int i = 0; i < 300; i++) {
            Coordinate q = new Coordinate(e.getMinX() + rnd.nextDouble() * e.getWidth(), e.getMinY() + rnd.nextDouble() * e.getHeight());
            if (p.contains(gf.createPoint(q))) return q;
        }
        return p.getInteriorPoint().getCoordinate();
    }
    private List<Polygon> cells(Polygon p, List<Coordinate> seeds) {
        List<Polygon> out = new ArrayList<>();
        try {
            VoronoiDiagramBuilder b = new VoronoiDiagramBuilder(); b.setSites(seeds);
            Envelope env = new Envelope(p.getEnvelopeInternal()); env.expandBy(env.getWidth() * 0.1 + 10, env.getHeight() * 0.1 + 10); b.setClipEnvelope(env);
            Geometry d = b.getDiagram(gf);
            for (int i = 0; i < d.getNumGeometries(); i++) out.addAll(polys(inter(p, d.getGeometryN(i))));
        } catch (RuntimeException ex) { out.clear(); out.add(p); }
        return out;
    }

    // ------------------------------------------------------------------ post-processing
    /** Merge lots that are too small / too thin into the neighbour they share the longest border with. */
    public List<Polygon> mergeSlivers(List<Polygon> lots) {
        List<Polygon> cur = new ArrayList<>(lots);
        for (int pass = 0; pass < 6; pass++) {
            boolean changed = false;
            for (int i = 0; i < cur.size() && cur.size() > 1; i++) {
                Polygon a = cur.get(i);
                if (a.getArea() >= c.minArea && minWidthOf(a) >= c.minWidth * 0.6) continue;
                int bestJ = -1; double bestLen = 1;
                for (int j = 0; j < cur.size(); j++) {
                    if (j == i || !cur.get(j).getEnvelopeInternal().intersects(a.getEnvelopeInternal())) continue;
                    double l = shared(a, cur.get(j)); if (l > bestLen) { bestLen = l; bestJ = j; }
                }
                if (bestJ < 0) continue;
                Geometry u = safeUnion(a, cur.get(bestJ));
                if (u instanceof Polygon) { cur.set(bestJ, (Polygon) u); cur.remove(i); i--; changed = true; }
            }
            if (!changed) break;
        }
        return cur;
    }
    private double shared(Polygon a, Polygon b) {
        try { Geometry g = a.getBoundary().intersection(b.getBoundary()); return g.getLength(); } catch (RuntimeException e) { return 0; }
    }
    private Geometry safeUnion(Polygon a, Polygon b) {
        try { return a.union(b); } catch (RuntimeException e) { try { return a.buffer(0).union(b.buffer(0)); } catch (RuntimeException e2) { return a; } }
    }

    /** Some lots absorb a smaller neighbour, giving L-shaped lots. Each lot is merged at most once. */
    public List<Polygon> lShapeMerge(List<Polygon> lots, double chance, double growth) {
        if (lots.size() < 2 || chance <= 0) return lots;
        List<Polygon> cur = new ArrayList<>(lots); boolean[] used = new boolean[cur.size()];
        List<Integer> order = new ArrayList<>(); for (int i = 0; i < cur.size(); i++) order.add(i);
        Collections.shuffle(order, rnd);
        List<Polygon> result = new ArrayList<>(); boolean[] gone = new boolean[cur.size()];
        for (int i : order) {
            if (used[i] || rnd.nextDouble() >= chance) continue;
            Polygon a = cur.get(i); int bestJ = -1; double bestLen = a.getLength() * 0.08;
            for (int j = 0; j < cur.size(); j++) {
                if (j == i || used[j] || !cur.get(j).getEnvelopeInternal().intersects(a.getEnvelopeInternal())) continue;
                Polygon b = cur.get(j);
                if (Math.max(a.getArea(), b.getArea()) * growth < a.getArea() + b.getArea()) continue;
                double l = shared(a, b); if (l > bestLen) { bestLen = l; bestJ = j; }
            }
            if (bestJ < 0) continue;
            Geometry u = safeUnion(a, cur.get(bestJ));
            if (!(u instanceof Polygon) || u.getArea() / u.convexHull().getArea() > 0.97) continue;   // want a real L, not a bigger rectangle
            cur.set(i, (Polygon) u); used[i] = true; used[bestJ] = true; gone[bestJ] = true;
        }
        for (int i = 0; i < cur.size(); i++) if (!gone[i]) result.add(cur.get(i));
        return result;
    }

    /** Keep a strip free beside the roads. Roads must be in the same space as the lots. */
    public List<Polygon> applySetback(List<Polygon> lots, Geometry roadsGeom, double dist) {
        if (roadsGeom == null || roadsGeom.isEmpty() || dist <= 0) return lots;
        Geometry buf = roadsGeom.buffer(dist, 4, BufferParameters.CAP_FLAT);
        List<Polygon> out = new ArrayList<>();
        for (Polygon lot : lots) {
            if (!lot.getEnvelopeInternal().intersects(buf.getEnvelopeInternal()) || !lot.intersects(buf)) { out.add(lot); continue; }
            List<Polygon> pieces = polys(diff(lot, buf)); double a = lot.getArea(), keep = 0;
            if (pieces.isEmpty()) { out.add(lot); continue; }
            for (Polygon q : pieces) keep = Math.max(keep, q.getArea());
            for (Polygon q : pieces) if (q.getArea() >= 0.2 * a || q.getArea() == keep) out.add(q);
        }
        return out;
    }

    // ------------------------------------------------------------------ grid direction helper
    /**
     * Dominant orientation (mod 90 degrees) of a set of polylines, length weighted. Returns the angle of the grid's
     * x axis in radians, in (-pi/4, pi/4]. Uses the 4*theta trick so perpendicular roads reinforce each other.
     */
    public static double dominantAngle(List<List<Coordinate>> lines) {
        double sx = 0, sy = 0;
        for (List<Coordinate> l : lines) for (int i = 0; i + 1 < l.size(); i++) {
            double dx = l.get(i + 1).x - l.get(i).x, dy = l.get(i + 1).y - l.get(i).y, len = Math.hypot(dx, dy);
            if (len < 1e-6) continue; double th = Math.atan2(dy, dx);
            sx += len * Math.cos(4 * th); sy += len * Math.sin(4 * th);
        }
        if (sx == 0 && sy == 0) return 0;
        return Math.atan2(sy, sx) / 4.0;
    }
}
