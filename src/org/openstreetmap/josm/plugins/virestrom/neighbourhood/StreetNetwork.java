package org.openstreetmap.josm.plugins.virestrom.neighbourhood;

import java.text.Normalizer;
import java.util.*;
import org.locationtech.jts.geom.*;
import org.locationtech.jts.index.strtree.STRtree;
import org.locationtech.jts.linearref.LengthIndexedLine;
import org.openstreetmap.josm.data.osm.PrimitiveId;
import static org.openstreetmap.josm.plugins.virestrom.neighbourhood.NeighbourhoodInput.Feature;
import static org.openstreetmap.josm.plugins.virestrom.rural.RuralGeometry.GF;

final class StreetNetwork {
    static final class Street {
        final String key, name, normalized, locality, issue;
        final List<Feature> ways;
        final LineString line;
        final boolean selected;
        final double origin;
        final Envelope extent;

        Street(List<Feature> ways, LineString line, String issue, Set<PrimitiveId> selectedRoads) {
            this(ways,line,issue,selectedRoads,0);
        }

        Street(List<Feature> ways, LineString line, String issue, Set<PrimitiveId> selectedRoads, double origin) {
            this.origin = origin;
            this.ways = List.copyOf(ways);
            Feature first = ways.get(0);
            key = "street/" + first.key;
            name = first.get("name");
            normalized = normalize(name);
            locality = ways.stream().map(StreetNetwork::locality).filter(city -> !city.isBlank()).findFirst().orElse("");
            this.line = line;
            this.issue = issue;
            selected = ways.stream().anyMatch(f -> selectedRoads.contains(f.id));
            extent = new Envelope();
            for (Feature way : ways) extent.expandToInclude(way.geometry.getEnvelopeInternal());
        }

        String label() { return name.isEmpty() ? "Unnamed street " + ways.get(0).id.getUniqueId() : name; }
        boolean intersects(Geometry geometry) {
            return ways.stream().anyMatch(w -> w.geometry.intersects(geometry));
        }
    }

    static final class Projection {
        final double distance, setback;
        final boolean left;
        final Coordinate point;

        Projection(LineString line, Coordinate source) {
            LengthIndexedLine index = new LengthIndexedLine(line);
            distance = index.project(source);
            point = index.extractPoint(distance);
            Coordinate a = index.extractPoint(Math.max(0, distance - .35));
            Coordinate b = index.extractPoint(Math.min(line.getLength(), distance + .35));
            left = (b.x - a.x) * (source.y - a.y) - (b.y - a.y) * (source.x - a.x) > 0;
            setback = source.distance(point);
        }
    }

    private static final class Edge {
        final PrimitiveId a, b;
        final Coordinate p, q;

        Edge(PrimitiveId a, PrimitiveId b, Coordinate p, Coordinate q) {
            this.a = a;
            this.b = b;
            this.p = p;
            this.q = q;
        }

        PrimitiveId other(PrimitiveId node) { return node.equals(a) ? b : a; }
        Coordinate at(PrimitiveId node) { return node.equals(a) ? p : q; }
    }

    final List<Street> streets;
    private final STRtree index = new STRtree();

    StreetNetwork(NeighbourhoodInput input, boolean namedOnly, Set<String> separateRuns) {
        Map<String,List<Feature>> byName = new TreeMap<>();
        for (Feature f : input.features) {
            if (!f.road() || f.get("highway").equals("motorway")) continue;
            String name = normalize(f.get("name"));
            if (name.isEmpty() && namedOnly) continue;
            String key = name.isEmpty() ? f.key : name;
            if (separateRuns.contains("street/" + f.key)) key += "\n" + f.key;
            byName.computeIfAbsent(key, k -> new ArrayList<>()).add(f);
        }
        List<Street> result = new ArrayList<>();
        for (List<Feature> sameName : byName.values()) {
            Map<PrimitiveId,List<Feature>> membership = new HashMap<>();
            for (Feature f : sameName) for (PrimitiveId n : new LinkedHashSet<>(f.nodes))
                membership.computeIfAbsent(n, k -> new ArrayList<>()).add(f);
            Set<Feature> seen = new HashSet<>();
            for (Feature f : sameName) {
                NeighbourhoodInput.checkCancelled();
                if (!seen.add(f)) continue;
                List<Feature> component = new ArrayList<>();
                Deque<Feature> queue = new ArrayDeque<>();
                queue.add(f);
                Set<PrimitiveId> visitedNodes = new HashSet<>();
                while (!queue.isEmpty()) {
                    Feature current = queue.removeFirst();
                    component.add(current);
                    for (PrimitiveId id : current.nodes) {
                        if (!visitedNodes.add(id)) continue;
                        for (Feature next : membership.get(id)) if (seen.add(next)) queue.add(next);
                    }
                }
                component.sort(Comparator.comparingLong(w -> w.id.getUniqueId()));
                result.add(build(component, input.selectedRoads));
            }
        }
        if (namedOnly) {
            Map<String,List<Street>> names = new HashMap<>();
            for (Street street : result) names.computeIfAbsent(street.normalized, k -> new ArrayList<>()).add(street);
            for (List<Street> sameName : names.values()) {
                for (int i = 0; i < sameName.size(); i++) {
                    Street a = sameName.get(i);
                    if (a.line == null || separateRuns.contains(a.key)) continue;
                    for (int j = i + 1; j < sameName.size(); j++) {
                        Street b = sameName.get(j);
                        if (b.line == null || separateRuns.contains(b.key) || !a.extent.intersects(expand(b.extent, 24))) continue;
                        if (!a.ways.stream().allMatch(StreetNetwork::oneWay) || !b.ways.stream().allMatch(StreetNetwork::oneWay)) continue;
                        if (!parallel(a.line, b.line)) continue;
                        int ap = result.indexOf(a), bp = result.indexOf(b);
                        if (ap < 0 || bp < 0) continue;
                        LineString centre = corridor(a.line,b.line);
                        boolean localityMatches = a.locality.isEmpty() || b.locality.isEmpty() || a.locality.equals(b.locality);
                        long alternatives = sameName.stream().filter(s -> s != a && s != b && s.line != null
                                && s.extent.intersects(expand(a.extent,24)) && s.ways.stream().allMatch(StreetNetwork::oneWay)
                                && parallel(a.line,s.line)).count();
                        if (centre != null && localityMatches && alternatives == 0) {
                            List<Feature> combined = new ArrayList<>(a.ways);
                            combined.addAll(b.ways);
                            result.set(ap,new Street(combined,centre,null,input.selectedRoads));
                            result.remove(b);
                            break;
                        }
                        String issue = "Possible divided street. Choose an explicit run before numbering either carriageway.";
                        result.set(ap,new Street(a.ways,null,issue,input.selectedRoads));
                        result.set(bp,new Street(b.ways,null,issue,input.selectedRoads));
                    }
                }
            }
        }
        streets = List.copyOf(result);
        for (Street street : streets) index.insert(street.extent, street);
        index.build();
    }

    private static boolean oneWay(Feature f) { return Set.of("yes", "1", "-1").contains(f.get("oneway")); }

    private static boolean parallel(LineString a, LineString b) {
        LengthIndexedLine along = new LengthIndexedLine(a);
        Coordinate x = along.extractPoint(a.getLength() * .25), y = along.extractPoint(a.getLength() * .75);
        Projection px = new Projection(b, x), py = new Projection(b, y);
        return px.setback >= 2 && py.setback >= 2 && px.setback <= 22 && py.setback <= 22
                && px.left == py.left && Math.abs(px.distance - py.distance) > 10;
    }

    private static LineString corridor(LineString a, LineString b) {
        Coordinate aStart = a.getCoordinateN(0), aEnd = a.getCoordinateN(a.getNumPoints()-1);
        Coordinate bStart = b.getCoordinateN(0), bEnd = b.getCoordinateN(b.getNumPoints()-1);
        if (aStart.distance(bStart) + aEnd.distance(bEnd) > aStart.distance(bEnd) + aEnd.distance(bStart))
            b = (LineString) b.reverse();
        if (aStart.distance(b.getCoordinateN(0)) > 24 || aEnd.distance(b.getCoordinateN(b.getNumPoints()-1)) > 24
                || Math.abs(a.getLength() - b.getLength()) > Math.max(15,a.getLength()*.2)) return null;
        LengthIndexedLine first = new LengthIndexedLine(a), second = new LengthIndexedLine(b);
        Coordinate[] points = new Coordinate[Math.max(3,(int)Math.ceil(a.getLength()/8)+1)];
        for (int i = 0; i < points.length; i++) {
            double fraction = i/(points.length-1.0);
            Coordinate p = first.extractPoint(a.getLength()*fraction), q = second.extractPoint(b.getLength()*fraction);
            if (p.distance(q) > 26 || p.distance(q) < 1.5) return null;
            points[i] = new Coordinate((p.x+q.x)/2,(p.y+q.y)/2);
        }
        LineString centre = GF.createLineString(points);
        return centre.isSimple() ? centre : null;
    }

    private static Street build(List<Feature> ways, Set<PrimitiveId> selected) {
        Set<String> localities = new HashSet<>();
        Map<PrimitiveId,List<Edge>> byNode = new HashMap<>();
        for (Feature way : ways) {
            if (!locality(way).isEmpty()) localities.add(locality(way));
            Coordinate[] coords = way.geometry.getCoordinates();
            for (int i = 1; i < coords.length; i++) {
                if (coords[i-1].equals2D(coords[i])) continue;
                Edge edge = new Edge(way.nodes.get(i-1), way.nodes.get(i), coords[i-1], coords[i]);
                byNode.computeIfAbsent(edge.a, k -> new ArrayList<>()).add(edge);
                byNode.computeIfAbsent(edge.b, k -> new ArrayList<>()).add(edge);
            }
        }
        List<PrimitiveId> ends = new ArrayList<>();
        for (Map.Entry<PrimitiveId,List<Edge>> e : byNode.entrySet()) {
            if (e.getValue().size() == 1) ends.add(e.getKey());
        }
        String problem = localities.size() > 1 ? "Street ways have conflicting localities."
                : ends.size() != 2 || byNode.values().stream().anyMatch(e -> e.size() > 2)
                ? "The street branches or loops. Choose a separate run." : null;
        if (problem != null) return new Street(ways, null, problem, selected);
        // Orient initially to match the lowest-ID source way where possible.
        ends.sort(Comparator.comparingLong(PrimitiveId::getUniqueId));
        PrimitiveId node = ends.get(0);
        Edge previous = null;
        List<Coordinate> coords = new ArrayList<>();
        coords.add(byNode.get(node).get(0).at(node));
        while (true) {
            Edge next = null;
            for (Edge edge : byNode.get(node)) if (edge != previous) { next = edge; break; }
            if (next == null) break;
            node = next.other(node);
            coords.add(next.at(node));
            previous = next;
        }
        LineString line = GF.createLineString(coords.toArray(new Coordinate[0]));
        Coordinate[] first = ways.get(0).geometry.getCoordinates();
        LengthIndexedLine indexed = new LengthIndexedLine(line);
        if (indexed.project(first[0]) > indexed.project(first[first.length - 1])) line = (LineString) line.reverse();
        return new Street(ways, line, null, selected);
    }

    @SuppressWarnings("unchecked")
    List<Street> near(Geometry geometry, double metres) {
        List<Street> nearby = new ArrayList<>((List<Street>) index.query(expand(geometry.getEnvelopeInternal(), metres)));
        nearby.sort(Comparator.comparing(s -> s.key));
        return nearby;
    }

    static Envelope expand(Envelope source, double metres) {
        Envelope e = new Envelope(source);
        e.expandBy(metres);
        return e;
    }

    static Geometry frontage(NeighbourhoodInput input, Feature building) {
        List<Feature> entrances = new ArrayList<>();
        for (Feature f : input.near(building.geometry,.15)) {
            if (!(f.geometry instanceof Point) || !f.has("entrance") || f.geometry.distance(building.geometry) > .15) continue;
            if (f.get("entrance").equals("main")) return f.geometry;
            if (!Set.of("no","exit","emergency","service").contains(f.get("entrance"))) entrances.add(f);
        }
        return entrances.size() == 1 ? entrances.get(0).geometry : building.geometry;
    }

    static Street viaAccess(NeighbourhoodInput input, Geometry building, List<Street> possible) {
        if (possible.size() < 2) return null;
        Set<Street> access = new HashSet<>();
        for (Feature f : input.near(building,6)) {
            if ((!f.get("service").equals("driveway") && !f.get("footway").equals("access")) || !f.surface()
                    || !(f.geometry instanceof LineString) || f.geometry.distance(building) > 6) continue;
            for (Street street : possible) for (Feature road : street.ways) if (road.surface()
                    && (road.nodes.contains(f.nodes.get(0)) || road.nodes.contains(f.nodes.get(f.nodes.size()-1))))
                access.add(street);
        }
        return access.size() == 1 ? access.iterator().next() : null;
    }

    static String normalize(String text) {
        return Normalizer.normalize(text, Normalizer.Form.NFKC).trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
    }

    static String locality(Feature f) {
        String city = f.get("addr:city");
        if (city.isBlank()) city = f.get("is_in:city");
        if (city.isBlank()) city = f.get("addr:place");
        return normalize(city);
    }
}
