package org.openstreetmap.josm.plugins.virestrom.parcels;

import org.locationtech.jts.geom.*;
import org.locationtech.jts.index.strtree.STRtree;
import org.openstreetmap.josm.command.AddCommand;
import org.openstreetmap.josm.command.Command;
import org.openstreetmap.josm.command.DeleteCommand;
import org.openstreetmap.josm.data.coor.LatLon;
import org.openstreetmap.josm.data.osm.DataSet;
import org.openstreetmap.josm.data.osm.Node;
import org.openstreetmap.josm.data.osm.OsmPrimitive;
import org.openstreetmap.josm.data.osm.Way;
import org.openstreetmap.josm.data.osm.Relation;
import org.openstreetmap.josm.data.osm.RelationMember;
import org.openstreetmap.josm.plugins.virestrom.buildings.LocalFrame;
import org.openstreetmap.josm.plugins.virestrom.buildings.Vec2;

import java.util.*;

/** JOSM <-> JTS plumbing shared by both parcel actions. */
public final class JosmGeo {
    private JosmGeo() {}
    public static final GeometryFactory GF = new GeometryFactory();

    public static List<Coordinate> coords(Way w, LocalFrame fr) {
        List<Coordinate> l = new ArrayList<>();
        for (Node n : w.getNodes()) if (n.isLatLonKnown()) { Vec2 v = fr.toLocal(n.lat(), n.lon()); l.add(new Coordinate(v.x, v.y)); }
        return l;
    }
    public static LineString line(Way w, LocalFrame fr) {
        List<Coordinate> c = coords(w, fr); return c.size() < 2 ? null : GF.createLineString(c.toArray(new Coordinate[0]));
    }
    /** exterior ring as a valid polygon in metres, or null */
    public static Polygon polygon(Way w, LocalFrame fr) {
        List<Coordinate> c = coords(w, fr);
        if (c.size() < 4) return null;
        if (!c.get(0).equals2D(c.get(c.size() - 1))) c.add(new Coordinate(c.get(0)));
        try {
            Polygon p = GF.createPolygon(c.toArray(new Coordinate[0]));
            if (!p.isValid()) { List<Polygon> l = ParcelSplitter.polys(p.buffer(0)); if (l.isEmpty()) return null; l.sort((a, b) -> Double.compare(b.getArea(), a.getArea())); return l.get(0); }
            return p;
        } catch (RuntimeException e) { return null; }
    }

    /** Creates nodes (merging anything within 3 cm, reusing seeded existing nodes) and ways. */
    public static final class Pool {
        private static final double CELL = 0.1, TOL = 0.03;
        public final List<Command> cmds = new ArrayList<>(); final Set<Node> usedExisting = new HashSet<>();
        private int nodeCommandCount;
        private final List<Way> createdWays = new ArrayList<>();
        private final DataSet ds; private final LocalFrame fr;
        private final Map<Long, List<Object[]>> grid = new HashMap<>(); private final Set<Node> existing = new HashSet<>();
        public Pool(DataSet ds, LocalFrame fr) { this.ds = ds; this.fr = fr; }
        private static long key(long x, long y) { return (x << 32) ^ (y & 0xffffffffL); }
        private void reg(double x, double y, Node n) { grid.computeIfAbsent(key((long) Math.floor(x / CELL), (long) Math.floor(y / CELL)), k -> new ArrayList<>()).add(new Object[]{x, y, n}); }
        public void seed(Node n) { if (!n.isLatLonKnown()) return; Vec2 v = fr.toLocal(n.lat(), n.lon()); reg(v.x, v.y, n); existing.add(n); }
        public Node node(Coordinate c) {
            long cx = (long) Math.floor(c.x / CELL), cy = (long) Math.floor(c.y / CELL);
            for (long x = cx - 1; x <= cx + 1; x++) for (long y = cy - 1; y <= cy + 1; y++) {
                List<Object[]> l = grid.get(key(x, y)); if (l == null) continue;
                for (Object[] e : l) if (Math.hypot((Double) e[0] - c.x, (Double) e[1] - c.y) <= TOL) { Node n = (Node) e[2]; if (existing.contains(n)) usedExisting.add(n); return n; }
            }
            Node n = new Node(new LatLon(fr.lat(new Vec2(c.x, c.y)), fr.lon(new Vec2(c.x, c.y))));
            cmds.add(nodeCommandCount++, new AddCommand(ds, n)); reg(c.x, c.y, n); return n;
        }
        /** Preserve interior rings as multipolygons, so woods and water stay excluded. */
        public boolean polygonWay(Polygon p, Map<String, String> tags) {
            Way outer = ringWay(p.getExteriorRing());
            if (outer == null) return false;
            List<Way> inner = new ArrayList<>();
            for (int i = 0; i < p.getNumInteriorRing(); i++) {
                Way hole = ringWay(p.getInteriorRingN(i));
                if (hole == null) return false;
                inner.add(hole);
            }
            cmds.add(new AddCommand(ds, outer));
            if (inner.isEmpty()) {
                for (Map.Entry<String, String> e : tags.entrySet()) outer.put(e.getKey(), e.getValue());
            } else {
                Relation area = new Relation();
                for (Map.Entry<String, String> e : tags.entrySet()) area.put(e.getKey(), e.getValue());
                area.put("type", "multipolygon");
                area.addMember(new RelationMember("outer", outer));
                for (Way hole : inner) {
                    cmds.add(new AddCommand(ds, hole));
                    area.addMember(new RelationMember("inner", hole));
                }
                cmds.add(new AddCommand(ds, area));
            }
            return true;
        }

        private Way ringWay(LineString ring) {
            List<Node> ns = new ArrayList<>();
            Coordinate[] cs = ring.getCoordinates();
            for (int i = 0; i + 1 < cs.length; i++) {
                Node n = node(cs[i]);
                if (ns.isEmpty() || ns.get(ns.size() - 1) != n) ns.add(n);
            }
            if (ns.size() > 1 && ns.get(0) == ns.get(ns.size() - 1)) ns.remove(ns.size() - 1);
            if (new HashSet<>(ns).size() < 3) return null;
            Way w = new Way();
            for (Node n : ns) w.addNode(n);
            w.addNode(ns.get(0));
            createdWays.add(w);
            return w;
        }

        /** Insert T-junction corners into both neighbours, including straight grid lots. */
        private void nodeSharedBorders() {
            Map<Node, Coordinate> positions = new HashMap<>();
            STRtree index = new STRtree();
            for (Way w : createdWays) for (Node n : w.getNodes()) {
                if (positions.containsKey(n)) continue;
                Vec2 v = fr.toLocal(n.lat(), n.lon());
                Coordinate p = new Coordinate(v.x, v.y);
                positions.put(n, p);
                index.insert(new Envelope(p), n);
            }
            for (Way w : createdWays) {
                List<Node> original = w.getNodes(), noded = new ArrayList<>();
                for (int i = 0; i + 1 < original.size(); i++) {
                    Node start = original.get(i), end = original.get(i + 1);
                    Coordinate a = positions.get(start), b = positions.get(end);
                    double dx = b.x - a.x, dy = b.y - a.y, len2 = dx * dx + dy * dy;
                    noded.add(start);
                    if (len2 == 0) continue;
                    Envelope search = new Envelope(a, b); search.expandBy(TOL);
                    List<Node> middle = new ArrayList<>();
                    for (Object item : index.query(search)) {
                        Node n = (Node) item;
                        if (n == start || n == end) continue;
                        Coordinate p = positions.get(n);
                        double t = ((p.x - a.x) * dx + (p.y - a.y) * dy) / len2;
                        if (t > 0 && t < 1 && Math.hypot(p.x-a.x-t*dx, p.y-a.y-t*dy) <= TOL) middle.add(n);
                    }
                    middle.sort(Comparator.comparingDouble(n -> {
                        Coordinate p = positions.get(n);
                        return (p.x - a.x) * dx + (p.y - a.y) * dy;
                    }));
                    noded.addAll(middle);
                }
                noded.add(original.get(original.size() - 1));
                w.setNodes(noded);
            }
        }

        /** Commands so far plus deletion of the replaced ways and any of their nodes nothing else uses. */
        public List<Command> finish(Collection<Way> replaced) {
            nodeSharedBorders();
            Set<OsmPrimitive> del = new LinkedHashSet<>(replaced);
            Set<Way> old = new HashSet<>(replaced);
            for (Way w : replaced) for (Node n : w.getNodes()) {
                if (usedExisting.contains(n) || n.isTagged()) continue;
                boolean free = true; for (OsmPrimitive r : n.getReferrers()) if (!old.contains(r)) { free = false; break; }
                if (free) del.add(n);
            }
            List<Command> out = new ArrayList<>(cmds);
            if (!del.isEmpty()) out.add(new DeleteCommand(del));
            return out;
        }
    }
}
