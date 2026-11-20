package org.openstreetmap.josm.plugins.virestrom.parcels;

import org.locationtech.jts.geom.*;
import org.locationtech.jts.geom.util.LineStringExtracter;
import org.locationtech.jts.operation.distance.IndexedFacetDistance;
import org.locationtech.jts.operation.polygonize.Polygonizer;
import org.locationtech.jts.operation.union.UnaryUnionOp;
import org.locationtech.jts.operation.overlayng.UnaryUnionNG;
import org.locationtech.jts.simplify.DouglasPeuckerSimplifier;

import java.util.*;

/**
 * Turns straight lot boundaries into gently wandering ones WITHOUT breaking shared edges.
 * All boundaries are noded into one linework first, so a boundary shared by two lots exists exactly once and is
 * displaced exactly once. Displacement is a smooth function of position, and it fades to zero next to protected
 * geometry (outer edge, roads, homesteads, woods), so those never move.
 */
public final class OrganicEdges {
    private OrganicEdges() {}

    private static final class Noise {
        final double[] kx, ky, ph; final int n = 4;
        Noise(Random r, double wavelength) {
            kx = new double[n]; ky = new double[n]; ph = new double[n];
            for (int i = 0; i < n; i++) {
                double a = r.nextDouble() * Math.PI * 2, wl = wavelength * (0.7 + 1.3 * r.nextDouble());
                kx[i] = Math.cos(a) * 2 * Math.PI / wl; ky[i] = Math.sin(a) * 2 * Math.PI / wl; ph[i] = r.nextDouble() * Math.PI * 2;
            }
        }
        double at(double x, double y) { double s = 0; for (int i = 0; i < n; i++) s += Math.sin(kx[i] * x + ky[i] * y + ph[i]); return Math.max(-1, Math.min(1, s / n * 1.7)); }
    }

    /** protectedGeom may be null. All in metres. Returns the original lots untouched if anything goes wrong. */
    public static List<Polygon> apply(List<Polygon> lots, Geometry protectedGeom, double amp, double wavelength, double fade, long seed) {
        if (lots.isEmpty() || amp <= 0.01 || wavelength < 5) return lots;
        try {
            GeometryFactory gf = lots.get(0).getFactory();

            List<Geometry> bounds = new ArrayList<>(); double areaBefore = 0;
            for (Polygon p : lots) { bounds.add(p.getBoundary()); areaBefore += p.getArea(); }
            // Snap-round all edges together: independently rounding polygon rings leaves
            // T-junctions a fraction of a millimetre off the neighbouring diagonal edge.
            Geometry noded = UnaryUnionNG.union(bounds, gf, new PrecisionModel(1000));
            List<LineString> edges = new ArrayList<>(); LineStringExtracter.getLines(noded, edges);

            Geometry prot = protectedGeom == null || protectedGeom.isEmpty() ? null : protectedGeom;
            IndexedFacetDistance dist = prot == null ? null : new IndexedFacetDistance(prot);
            Random r = new Random(seed); Noise nx = new Noise(r, wavelength), ny = new Noise(r, wavelength);
            double spacing = wavelength / 4, simplifyTol = amp * 0.08; fade = Math.max(fade, 1);

            List<Geometry> moved = new ArrayList<>();
            for (LineString e : edges) {
                if (dist != null && isProtected(e, dist)) { moved.add(e); continue; }
                Coordinate[] cs = e.getCoordinates(); if (cs.length < 2) continue;
                // canonical walk direction so densification never depends on which lot we came from
                boolean flip = cs[0].compareTo(cs[cs.length - 1]) > 0;
                List<Coordinate> dense = new ArrayList<>();
                for (int i = 0; i + 1 < cs.length; i++) {
                    Coordinate a = flip ? cs[cs.length - 1 - i] : cs[i], b = flip ? cs[cs.length - 2 - i] : cs[i + 1];
                    int k = (int) Math.max(1, Math.ceil(a.distance(b) / spacing));
                    for (int j = 0; j < k; j++) dense.add(new Coordinate(a.x + (b.x - a.x) * j / k, a.y + (b.y - a.y) * j / k));
                }
                dense.add(flip ? cs[0] : cs[cs.length - 1]);
                Coordinate[] out = new Coordinate[dense.size()];
                for (int i = 0; i < out.length; i++) {
                    Coordinate p = dense.get(i); double f = 1;
                    if (dist != null) f = Math.min(1, dist.distance(gf.createPoint(p)) / fade);
                    f = f * f * (3 - 2 * f);
                    out[i] = new Coordinate(p.x + nx.at(p.x, p.y) * amp * f, p.y + ny.at(p.x, p.y) * amp * f);
                }
                Geometry line = gf.createLineString(out);
                if (simplifyTol > 0) line = DouglasPeuckerSimplifier.simplify(line, simplifyTol);
                moved.add(line);
            }
            Polygonizer pz = new Polygonizer(); pz.add(moved);
            Geometry original = UnaryUnionOp.union(new ArrayList<Geometry>(lots));
            List<Polygon> result = new ArrayList<>(); double areaAfter = 0;
            for (Object o : pz.getPolygons()) {
                Polygon p = (Polygon) o;
                if (original.covers(p.getInteriorPoint())) { result.add(p); areaAfter += p.getArea(); }
            }
            if (result.size() != lots.size() || Math.abs(areaAfter - areaBefore) > 0.03 * areaBefore) return lots;
            return result;
        } catch (RuntimeException ex) { return lots; }
    }

    private static boolean isProtected(LineString e, IndexedFacetDistance dist) {
        GeometryFactory gf = e.getFactory(); Coordinate[] cs = e.getCoordinates();
        for (Coordinate c : cs) if (dist.distance(gf.createPoint(c)) > 0.05) return false;
        Coordinate m = new Coordinate((cs[0].x + cs[cs.length - 1].x) / 2, (cs[0].y + cs[cs.length - 1].y) / 2);
        return dist.distance(gf.createPoint(m)) < 0.2;
    }
}
