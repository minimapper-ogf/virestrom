package org.openstreetmap.josm.plugins.virestrom.buildings;

import org.openstreetmap.josm.command.AddCommand;
import org.openstreetmap.josm.command.ChangeCommand;
import org.openstreetmap.josm.command.Command;
import org.openstreetmap.josm.data.coor.LatLon;
import org.openstreetmap.josm.data.osm.DataSet;
import org.openstreetmap.josm.data.osm.Node;
import org.openstreetmap.josm.data.osm.Way;
import org.openstreetmap.josm.data.osm.Relation;
import org.openstreetmap.josm.data.osm.RelationMember;

import java.util.*;

/**
 * Turns a Plan into JOSM commands. Nodes within 4 cm of each other are merged, which is what makes
 * party walls between row-house units (and walls that end on lot corners) share real nodes.
 */
public final class OsmWriter {
    private static final double CELL = 0.1, TOL = 0.04;
    private double snapTolerance=TOL;
    private final DataSet ds; private final LocalFrame fr;
    private final List<Command> cmds = new ArrayList<>();
    private final Map<Long, List<Object[]>> pool = new HashMap<>();
    private final Map<Way, List<Object[]>> inserts = new IdentityHashMap<>();   // road -> {seg, t, node}
    private final Map<Way, Map<String, Node>> junctions = new IdentityHashMap<>();

    public OsmWriter(DataSet ds, LocalFrame fr) { this.ds = ds; this.fr = fr; }

    private static long key(long cx, long cy) { return (cx << 32) ^ (cy & 0xffffffffL); }

    /** Register an existing node so new geometry snaps onto it. */
    public void seed(Vec2 p, Node n) { register(p, n); }
    private void register(Vec2 p, Node n) {
        pool.computeIfAbsent(key((long) Math.floor(p.x / CELL), (long) Math.floor(p.y / CELL)), k -> new ArrayList<>()).add(new Object[]{p, n});
    }
    private Node nodeAt(Vec2 p) {
        long cx = (long) Math.floor(p.x / CELL), cy = (long) Math.floor(p.y / CELL);
        for (long x = cx - 1; x <= cx + 1; x++) for (long y = cy - 1; y <= cy + 1; y++) {
            List<Object[]> l = pool.get(key(x, y)); if (l == null) continue;
            for (Object[] e : l) if (((Vec2) e[0]).dist(p) <= snapTolerance) return (Node) e[1];
        }
        Node n = new Node(new LatLon(fr.lat(p), fr.lon(p)));
        cmds.add(new AddCommand(ds, n)); register(p, n); return n;
    }

    private Node junction(Plan.RoadHit h) {
        Way road = (Way) h.road;
        Node a = road.getNode(h.seg), b = road.getNode(h.seg + 1);
        double len = fr.toLocal(a.lat(), a.lon()).dist(fr.toLocal(b.lat(), b.lon()));
        if (h.t * len < 0.5) return a;
        if ((1 - h.t) * len < 0.5) return b;
        String k = h.seg + ":" + Math.round(h.t * len * 5);
        Map<String, Node> m = junctions.computeIfAbsent(road, r -> new HashMap<>());
        Node n = m.get(k);
        if (n == null) {
            n = new Node(new LatLon(fr.lat(h.pt), fr.lon(h.pt)));
            cmds.add(new AddCommand(ds, n)); m.put(k, n);
            inserts.computeIfAbsent(road, r -> new ArrayList<>()).add(new Object[]{h.seg, h.t, n});
        }
        return n;
    }

    public List<Command> write(Plan plan) {
        snapTolerance=plan.precise?0.000001:TOL;
        // Preflight before allocating any primitives. Invalid plans produce no partial command list.
        for(Plan.PlanWay pw:plan.ways) {
            if(pw.closed && !BuildingPolygon.polygon(pw.pts).isValid()) throw new IllegalArgumentException("Invalid closed output way");
            if(pw.pts.size()<(pw.closed?3:2)) throw new IllegalArgumentException("Insufficient output vertices");
        }
        List<Vec2> buildingVertices=new ArrayList<>();
        for(Plan.PlanWay pw:plan.ways) if(pw.kind.equals("building")) buildingVertices.addAll(pw.pts);
        for(Plan.PlanBuilding pb:plan.polygons) buildingVertices.addAll(pb.polygon.outer);

        for (Plan.PlanWay pw : plan.ways) {
            List<Node> nodes = new ArrayList<>();
            List<Vec2> points=pw.kind.equals("building")?nodeSharedEdges(pw.pts,buildingVertices):pw.pts;
            for (int i = 0; i < points.size(); i++) {
                Plan.RoadHit h = pw.anchors.get(i);
                Node n = h != null ? junction(h) : nodeAt(points.get(i));
                if (nodes.isEmpty() || nodes.get(nodes.size() - 1) != n) nodes.add(n);
            }
            if (pw.closed) { if (nodes.size() > 1 && nodes.get(0) == nodes.get(nodes.size() - 1)) nodes.remove(nodes.size() - 1); if (nodes.size() < 3) continue; nodes.add(nodes.get(0)); }
            else if (nodes.size() < 2) continue;
            Way w = new Way();
            for (Node n : nodes) w.addNode(n);
            for (Map.Entry<String, String> e : pw.tags.entrySet()) w.put(e.getKey(), e.getValue());
            cmds.add(new AddCommand(ds, w));
        }
        for(Plan.PlanBuilding pb:plan.polygons) {
            Relation relation=new Relation();
            for(Map.Entry<String,String> tag:pb.tags.entrySet()) relation.put(tag.getKey(),tag.getValue());
            relation.put("type","multipolygon");
            relation.addMember(new RelationMember("outer",ringWay(nodeSharedEdges(pb.polygon.outer,buildingVertices))));
            for(List<Vec2> hole:pb.polygon.holes) relation.addMember(new RelationMember("inner",ringWay(hole)));
            cmds.add(new AddCommand(ds,relation));
        }
        for (Map.Entry<Way, List<Object[]>> e : inserts.entrySet()) {
            Way road = e.getKey(); List<Node> out = new ArrayList<>(); List<Node> orig = road.getNodes();
            for (int i = 0; i < orig.size(); i++) {
                out.add(orig.get(i));
                List<Object[]> here = new ArrayList<>();
                for (Object[] x : e.getValue()) if ((Integer) x[0] == i) here.add(x);
                here.sort(Comparator.comparingDouble(x -> (Double) x[1]));
                for (Object[] x : here) out.add((Node) x[2]);
            }
            Way changed = new Way(road); changed.setNodes(out);
            cmds.add(new ChangeCommand(road, changed));
        }
        return cmds;
    }
    private Way ringWay(List<Vec2> points) {
        Way w=new Way();for(Vec2 p:points) w.addNode(nodeAt(p));w.addNode(w.firstNode());
        cmds.add(new AddCommand(ds,w));return w;
    }
    private static List<Vec2> nodeSharedEdges(List<Vec2> ring,List<Vec2> vertices) {
        List<Vec2> out=new ArrayList<>();
        for(int i=0;i<ring.size();i++) {
            Vec2 a=ring.get(i),b=ring.get((i+1)%ring.size()),d=b.sub(a);double length=d.len();
            List<Vec2> extra=new ArrayList<>();
            for(Vec2 p:vertices) {
                double t=p.sub(a).dot(d)/(length*length);
                if(t>1e-7 && t<1-1e-7 && Geom.pointSeg(p,a,b)<0.000001) extra.add(p);
            }
            extra.sort(Comparator.comparingDouble(p -> p.sub(a).dot(d)));
            out.add(a);for(Vec2 p:extra) if(out.get(out.size()-1).dist(p)>1e-7) out.add(p);
        }
        return out;
    }

}
