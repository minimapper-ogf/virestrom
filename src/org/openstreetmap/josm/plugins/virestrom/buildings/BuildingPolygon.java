package org.openstreetmap.josm.plugins.virestrom.buildings;

import java.util.*;
import org.locationtech.jts.geom.*;

/** A connected ground footprint, with deliberate holes and no construction-section outlines. */
public final class BuildingPolygon {
    static final GeometryFactory GF = new GeometryFactory();
    public final List<Vec2> outer;
    public final List<List<Vec2>> holes;
    public BuildingPolygon(List<Vec2> outer, List<List<Vec2>> holes) {
        this.outer = Collections.unmodifiableList(new ArrayList<>(outer));
        List<List<Vec2>> copy = new ArrayList<>();
        for (List<Vec2> h : holes) copy.add(Collections.unmodifiableList(new ArrayList<>(h)));
        this.holes = Collections.unmodifiableList(copy);
        Polygon p = geometry();
        for(int i=0;i<holes.size();i++) {
            Polygon hole=polygon(holes.get(i)),shell=polygon(outer);
            if(!shell.contains(hole) || shell.getBoundary().intersects(hole.getBoundary())) throw new IllegalArgumentException("Hole must be strictly inside its shell");
            for(int j=0;j<i;j++) if(!hole.disjoint(polygon(holes.get(j)))) throw new IllegalArgumentException("Courtyard holes touch or overlap");
        }
        if (!p.isValid() || p.isEmpty() || p.getArea() <= 0) throw new IllegalArgumentException("Invalid building polygon");
    }
    static LinearRing ring(List<Vec2> points) {
        Coordinate[] c = new Coordinate[points.size() + 1];
        for (int i = 0; i < points.size(); i++) c[i] = new Coordinate(points.get(i).x, points.get(i).y);
        c[points.size()] = new Coordinate(c[0]);
        return GF.createLinearRing(c);
    }
    static Polygon polygon(List<Vec2> points) { return GF.createPolygon(ring(points)); }
    public Polygon geometry() {
        LinearRing[] inner = new LinearRing[holes.size()];
        for (int i = 0; i < inner.length; i++) inner[i] = ring(holes.get(i));
        return GF.createPolygon(ring(outer), inner);
    }
    public double area() { return geometry().getArea(); }
    static List<Vec2> points(LineString line) {
        List<Vec2> pts = new ArrayList<>();
        Coordinate[] c = line.getCoordinates();
        for (int i = 0; i < c.length - 1; i++) pts.add(new Vec2(c[i].x, c[i].y));
        // Remove only numerically collinear points; preserve concavity and all meaningful sections.
        boolean changed = true;
        while (changed && pts.size() > 3) {
            changed = false;
            for (int i = 0; i < pts.size(); i++) {
                Vec2 a = pts.get((i + pts.size() - 1) % pts.size()), b = pts.get(i), d = pts.get((i + 1) % pts.size());
                if (b.dist(a) < 1e-8 || (Math.abs(b.sub(a).cross(d.sub(b))) < 1e-8 && b.sub(a).dot(d.sub(b)) >= 0)) {
                    pts.remove(i); changed = true; break;
                }
            }
        }
        return pts;
    }
    static BuildingPolygon from(Geometry g) {
        if (!(g instanceof Polygon) || !g.isValid() || g.isEmpty()) throw new IllegalArgumentException("Disconnected or invalid footprint");
        Polygon p = (Polygon) g;
        List<List<Vec2>> hs = new ArrayList<>();
        for (int i = 0; i < p.getNumInteriorRing(); i++) hs.add(points(p.getInteriorRingN(i)));
        return new BuildingPolygon(points(p.getExteriorRing()), hs);
    }
    BuildingPolygon world(PlotFrame fr) {
        List<Vec2> out = new ArrayList<>(); for (Vec2 p : outer) out.add(fr.toWorld(p));
        List<List<Vec2>> hs = new ArrayList<>();
        for (List<Vec2> h : holes) { List<Vec2> q = new ArrayList<>(); for (Vec2 p : h) q.add(fr.toWorld(p)); hs.add(q); }
        return new BuildingPolygon(out, hs);
    }
}
