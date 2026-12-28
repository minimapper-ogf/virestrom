package org.openstreetmap.josm.plugins.virestrom.rural;

import java.util.*;
import org.locationtech.jts.geom.*;
import org.locationtech.jts.algorithm.Orientation;
import org.locationtech.jts.index.strtree.STRtree;
import org.openstreetmap.josm.plugins.virestrom.rural.RuralPlan.Block;
import org.openstreetmap.josm.plugins.virestrom.rural.RuralPlan.Candidate;
import static org.openstreetmap.josm.plugins.virestrom.rural.RuralGeometry.GF;

/** Round each shared turn once after dissolving plots. Both rings use the same samples. */
final class PassamaqueetsCurves {
    private final STRtree edges = new STRtree();
    private final Map<Coordinate, List<Coordinate>> neighbors = new HashMap<>();
    private final Map<Coordinate, List<Coordinate>> arcs = new HashMap<>();

    private final double curvature;

    private PassamaqueetsCurves(double curvature) {
        this.curvature = curvature;
    }

    static void smooth(Block block, Runnable check, int straightness) {
        if (straightness == 100) return;
        double curvature = (100-straightness)/70.0;
        // Relax short stair steps before rounding the remaining individual corners.
        for (int pass = 0; pass < 2; pass++) {
            if (!new PassamaqueetsCurves(curvature).shape(block, check, false)) break;
        }
        new PassamaqueetsCurves(curvature).shape(block, check, true);
    }

    private boolean shape(Block block, Runnable check, boolean round) {
        for (Candidate patch : block.candidates) {
            check.run();
            Polygon p = patch.geometry;
            index(p.getExteriorRing());
            for (int i = 0; i < p.getNumInteriorRing(); i++) index(p.getInteriorRingN(i));
        }
        for (Map.Entry<Coordinate,List<Coordinate>> entry : neighbors.entrySet()) {
            check.run();
            List<Coordinate> ends = entry.getValue();
            // A free turn belongs to two polygons with exactly the same incident segments.
            // Leave exterior boundaries, exclusions and multi-way junctions untouched.
            if (ends.size() != 4 || new HashSet<>(ends).size() != 2) continue;
            Coordinate a = ends.get(0), p = entry.getKey(), b = ends.get(1);
            if (round) round(a, p, b);
            else {
                double amount = curvature * Math.min(.11, 14 / Math.max(a.distance(p), b.distance(p)));
                arcs.put(p, List.of(new Coordinate(p.x + amount*(a.x+b.x-2*p.x),
                                                   p.y + amount*(a.y+b.y-2*p.y))));
            }
        }
        List<Candidate> result = new ArrayList<>();
        for (Candidate patch : block.candidates) {
            check.run();
            Polygon p = patch.geometry;
            LinearRing[] holes = new LinearRing[p.getNumInteriorRing()];
            for (int i = 0; i < holes.length; i++) holes[i] = ring(p.getInteriorRingN(i));
            Polygon shaped = GF.createPolygon(ring(p.getExteriorRing()), holes);
            // Discard this entire pass if moving a turn would collapse a narrow patch.
            if (!shaped.isValid() || shaped.getArea() < .65*p.getArea()
                    || Orientation.isCCW(shaped.getExteriorRing().getCoordinates())
                    != Orientation.isCCW(p.getExteriorRing().getCoordinates())) return false;
            result.add(new Candidate(patch.id, patch.blockId, patch.tags, shaped, patch.provenance));
        }
        block.candidates.clear();
        block.candidates.addAll(result);
        return true;
    }

    private void index(LineString ring) {
        Coordinate[] points = ring.getCoordinates();
        int n = points.length - 1;
        for (int i = 0; i < n; i++) {
            Coordinate p = points[i], next = points[i+1];
            List<Coordinate> ends = neighbors.computeIfAbsent(p, key -> new ArrayList<>(4));
            ends.add(points[(i+n-1)%n]);
            ends.add(next);
            edges.insert(new Envelope(p, next), new LineSegment(p, next));
        }
    }

    private void round(Coordinate a, Coordinate p, Coordinate b) {
        double la = p.distance(a), lb = p.distance(b);
        double trim = Math.min(.46, .44 * curvature) * Math.min(la, lb);
        if (trim < .5) return;
        // Keep the entire Bezier inside a disk disjoint from other turns and nearby edges.
        Envelope search = new Envelope(p);
        search.expandBy(2.3 * trim);
        for (Object item : edges.query(search)) {
            LineSegment edge = (LineSegment)item;
            if (!p.equals2D(edge.p0) && !p.equals2D(edge.p1))
                trim = Math.min(trim, .44 * edge.distance(p));
        }
        if (trim < .5) return;
        Coordinate start = new LineSegment(p,a).pointAlong(trim/la);
        Coordinate end = new LineSegment(p,b).pointAlong(trim/lb);
        double bend = new LineSegment(start,end).distance(p);
        if (bend < .18) return;
        int steps = Math.max(2, Math.min(9, (int)Math.ceil(Math.sqrt(bend * 2))));
        List<Coordinate> arc = new ArrayList<>();
        for (int i = 0; i <= steps; i++) {
            double t = (double)i/steps, u = 1-t;
            arc.add(new Coordinate(u*u*start.x + 2*u*t*p.x + t*t*end.x,
                                   u*u*start.y + 2*u*t*p.y + t*t*end.y));
        }
        arcs.put(p, arc);
    }

    private LinearRing ring(LineString source) {
        Coordinate[] points = source.getCoordinates();
        List<Coordinate> result = new ArrayList<>();
        int n = points.length-1;
        for (int i = 0; i < n; i++) {
            List<Coordinate> arc = arcs.get(points[i]);
            if (arc == null) result.add(points[i]);
            else if (neighbors.get(points[i]).get(0).equals2D(points[(i+n-1)%n])) result.addAll(arc);
            else for (int j = arc.size()-1; j >= 0; j--) result.add(arc.get(j));
        }
        result.add(result.get(0));
        return GF.createLinearRing(result.toArray(new Coordinate[0]));
    }
}
