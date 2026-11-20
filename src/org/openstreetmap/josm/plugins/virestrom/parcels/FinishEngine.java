package org.openstreetmap.josm.plugins.virestrom.parcels;

import org.locationtech.jts.geom.*;
import org.locationtech.jts.linearref.LengthIndexedLine;
import org.locationtech.jts.operation.buffer.BufferParameters;
import org.locationtech.jts.operation.linemerge.LineMerger;
import org.locationtech.jts.operation.union.UnaryUnionOp;

import java.util.*;

/**
 * "Final touches" for one block: split into crop fields, carve road-front homesteads, give interior field
 * boundaries a natural wander. Works in world metres; JOSM free.
 */
public final class FinishEngine {
    private FinishEngine() {}

    public static final class Result {
        public final List<Polygon> fields = new ArrayList<>(), homesteads = new ArrayList<>();
        public int wanted, placed;
    }
    private static final double SQ_MILE = 2589988.11;
    private static final GeometryFactory GF = new GeometryFactory();

    /**
     * @param macro      the block (metres)
     * @param obstacles  woods / water polygons overlapping the block (metres)
     * @param roads      roads the block fronts onto (metres), or null
     * @param theta      grid direction (math angle of grid x axis)
     */
    public static Result run(Polygon macro, List<Polygon> obstacles, Geometry roads, Tuning t, double theta, Random rnd) {
        Result res = new Result();
        double obsBuf = t.num("o.buffer");
        Geometry arable = macro; List<Geometry> protect = new ArrayList<>(); protect.add(macro.getBoundary());
        for (Polygon o : obstacles) {
            if (!o.intersects(macro)) continue;
            Geometry b = obsBuf > 0 ? o.buffer(obsBuf, 6) : o;
            arable = ParcelSplitter.diff(arable, b); protect.add(b.getBoundary());
        }
        List<Polygon> bases = ParcelSplitter.polys(arable);
        if (bases.isEmpty()) return res;

        // ---- 1. fields, in grid space so they follow the road / survey direction
        Coordinate c0 = macro.getCentroid().getCoordinate(); GridXform gx = new GridXform(c0.x, c0.y, theta);
        ParcelSplitter.Cfg cfg = ParcelSplitter.Cfg.fromFinish(t);
        Geometry roadsGrid = roads == null ? null : gx.toGrid(roads);
        ParcelSplitter sp = new ParcelSplitter(cfg, rnd, roadsGrid);
        List<Polygon> fields = new ArrayList<>();
        for (Polygon b : bases) for (Polygon f : sp.split((Polygon) gx.toGrid(b))) fields.add((Polygon) gx.toWorld(f));

        // ---- 2. homesteads
        res.wanted = (int) Math.round(macro.getArea() / SQ_MILE * t.num("h.density"));
        Geometry zone = roads != null ? roads.buffer(Math.max(2, t.num("o.road")), 4, BufferParameters.CAP_FLAT) : macro.getBoundary().buffer(0.5);
        List<Polygon> homes = res.homesteads;
        for (int h = 0; h < res.wanted; h++) {
            Polygon home = null; int fi = -1; List<Polygon> remainder = null;
            List<Integer> order = new ArrayList<>(); for (int i = 0; i < fields.size(); i++) order.add(i);
            Collections.shuffle(order, rnd);
            for (int idx : order) {
                Object[] r = carve(fields.get(idx), zone, homes, t, rnd);
                if (r != null) { home = (Polygon) r[0]; remainder = (List<Polygon>) r[1]; fi = idx; break; }
            }
            if (home == null) break;
            fields.remove(fi); fields.addAll(remainder); homes.add(home); res.placed++;
        }
        fields = sp.mergeSlivers(fields);

        // ---- 3. natural edges, then optional hedgerow gaps
        List<Geometry> prot = new ArrayList<>(protect); for (Polygon hm : homes) prot.add(hm.getBoundary());
        if (roads != null) prot.add(roads);
        Geometry protGeom = UnaryUnionOp.union(prot);
        fields = OrganicEdges.apply(fields, protGeom, t.num("e.amp"), t.num("e.len"), t.num("e.fade"), rnd.nextLong());
        double gap = t.num("e.gap");
        if (gap > 0.1) fields = hedgerows(fields, protGeom, gap);
        res.fields.addAll(fields);
        return res;
    }

    @SuppressWarnings("unchecked")
    private static Object[] carve(Polygon field, Geometry zone, List<Polygon> existing, Tuning t, Random rnd) {
        double target = Math.max(500, t.num("h.size") * Math.max(0.4, Math.min(2.2, 1 + rnd.nextGaussian() * t.num("h.var") / 100)));
        double aspect = Math.max(0.6, t.num("h.aspect") * (0.85 + 0.3 * rnd.nextDouble()));
        double w = Math.sqrt(target * aspect), d = target / w, margin = t.num("h.margin"), spacing = t.num("h.spacing");
        Geometry near = ParcelSplitter.inter(field.getExteriorRing(), zone);
        LineMerger lm = new LineMerger(); lm.add(near);
        List<LineString> lines = new ArrayList<>();
        for (Object o : lm.getMergedLineStrings()) { LineString ls = (LineString) o; if (ls.getLength() >= w + 2 * margin) lines.add(ls); }
        if (lines.isEmpty()) return null;
        for (int attempt = 0; attempt < 10; attempt++) {
            LineString ls = lines.get(rnd.nextInt(lines.size())); double len = ls.getLength();
            double s = margin + rnd.nextDouble() * (len - 2 * margin - w);
            LengthIndexedLine lil = new LengthIndexedLine(ls);
            Coordinate a = lil.extractPoint(s), b = lil.extractPoint(s + w);
            double ux = b.x - a.x, uy = b.y - a.y, ul = Math.hypot(ux, uy); if (ul < 1) continue; ux /= ul; uy /= ul;
            double nx = -uy, ny = ux;
            Coordinate mid = new Coordinate((a.x + b.x) / 2, (a.y + b.y) / 2);
            if (!field.contains(GF.createPoint(new Coordinate(mid.x + nx * 3, mid.y + ny * 3)))) { nx = -nx; ny = -ny; }
            double lean = rnd.nextDouble() * 100 < t.num("h.slant") ? Math.tan(Math.toRadians(8 + rnd.nextDouble() * 10)) * d : 0, dl = lean * (rnd.nextBoolean() ? 1 : -1), dr = lean * (rnd.nextBoolean() ? 1 : -1);
            double out = 2.0;   // stick out past a slightly curved frontage so the front edge ends up exactly on the field boundary
            Coordinate[] q = {
                new Coordinate(a.x - nx * out, a.y - ny * out), new Coordinate(b.x - nx * out, b.y - ny * out),
                new Coordinate(b.x + nx * d + ux * dr, b.y + ny * d + uy * dr), new Coordinate(a.x + nx * d + ux * dl, a.y + ny * d + uy * dl), new Coordinate(a.x - nx * out, a.y - ny * out)};
            Geometry hg = ParcelSplitter.inter(field, GF.createPolygon(q));
            List<Polygon> hp = ParcelSplitter.polys(hg);
            if (hp.size() != 1 || hp.get(0).getArea() < target * 0.6) continue;
            Polygon home = hp.get(0); boolean tooClose = false;
            for (Polygon o : existing) if (o.distance(home) < spacing) { tooClose = true; break; }
            if (tooClose) continue;
            List<Polygon> rest = ParcelSplitter.polys(ParcelSplitter.diff(field, home));
            if (rest.isEmpty()) continue;
            return new Object[]{home, rest};
        }
        return null;
    }

    /** Leave a strip between neighbouring fields (interior boundaries only). */
    private static List<Polygon> hedgerows(List<Polygon> fields, Geometry protGeom, double gap) {
        List<Geometry> b = new ArrayList<>(); for (Polygon f : fields) b.add(f.getBoundary());
        Geometry lines = UnaryUnionOp.union(b), keep = protGeom.buffer(0.3);
        Geometry interior = ParcelSplitter.diff(lines, keep);
        if (interior.isEmpty()) return fields;
        Geometry strip = interior.buffer(gap / 2, 4, BufferParameters.CAP_FLAT);
        List<Polygon> out = new ArrayList<>();
        for (Polygon f : fields) { List<Polygon> pcs = ParcelSplitter.polys(ParcelSplitter.diff(f, strip)); if (pcs.isEmpty()) out.add(f); else out.addAll(pcs); }
        return out;
    }
}
