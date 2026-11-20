package org.openstreetmap.josm.plugins.virestrom.neighbourhood;

import java.util.*;
import java.util.concurrent.CancellationException;
import org.locationtech.jts.geom.*;
import org.locationtech.jts.index.strtree.STRtree;
import org.openstreetmap.josm.data.coor.LatLon;
import org.openstreetmap.josm.data.osm.*;
import org.openstreetmap.josm.plugins.virestrom.buildings.LocalFrame;
import org.openstreetmap.josm.plugins.virestrom.buildings.Vec2;
import org.openstreetmap.josm.plugins.virestrom.rural.RuralInputReader;
import static org.openstreetmap.josm.plugins.virestrom.rural.RuralGeometry.GF;

final class NeighbourhoodInput {
    private static final double WARNING_CONTEXT_METRES = 180;
    static final class Feature {
        final PrimitiveId id;
        final String key;
        final Geometry geometry;
        final Map<String,String> tags;
        final List<PrimitiveId> nodes;
        final boolean uncertain, complexRelation;

        Feature(OsmPrimitive primitive, Geometry geometry) {
            this(primitive, geometry, false);
        }

        Feature(OsmPrimitive primitive, Geometry geometry, boolean uncertain) {
            this.uncertain = uncertain;
            id = primitive.getPrimitiveId();
            key = RuralInputReader.id(primitive);
            this.geometry = geometry;
            tags = Map.copyOf(primitive.getKeys());
            complexRelation = primitive.getReferrers().stream().filter(Relation.class::isInstance).map(Relation.class::cast)
                    .anyMatch(r -> r.isIncomplete() || r.hasIncompleteMembers() || r.isMultipolygon()
                            || r.getMembers().stream().filter(m -> m.getMember().equals(primitive)).count() > 1);
            List<PrimitiveId> refs = new ArrayList<>();
            if (primitive instanceof Way) for (Node node : ((Way) primitive).getNodes()) refs.add(node.getPrimitiveId());
            nodes = List.copyOf(refs);
        }

        String get(String key) { return tags.getOrDefault(key, ""); }
        boolean has(String key) { return tags.containsKey(key); }
        boolean building() { return !uncertain && geometry.getDimension() == 2 && has("building") && !get("building").equals("no"); }
        boolean auxiliary() {
            return has("building:part") || Set.of("garage", "garages", "shed", "carport", "roof", "hut", "greenhouse",
                    "barn", "stable", "cowshed", "farm_auxiliary", "service", "toilets", "construction", "ruins").contains(get("building"));
        }
        boolean road() {
            return geometry instanceof LineString && Set.of("residential", "unclassified", "living_street", "tertiary",
                    "secondary", "primary", "trunk", "motorway", "service", "road", "pedestrian").contains(get("highway"));
        }
        boolean path() {
            return geometry instanceof LineString && Set.of("footway", "path", "pedestrian", "cycleway", "steps").contains(get("highway"));
        }
        boolean publicAccess() {
            return !Set.of("private", "no", "customers", "permit", "destination").contains(get("access"))
                    && !Set.of("private", "no").contains(get("foot"));
        }
        boolean surface() {
            return (!has("bridge") || get("bridge").equals("no")) && (!has("tunnel") || get("tunnel").equals("no"))
                    && (!has("layer") || get("layer").equals("0")) && (!has("covered") || get("covered").equals("no"));
        }
        double mappedWidth() {
            for (String key : List.of("width:carriageway","width")) if (has(key)) {
                try {
                    double width = Double.parseDouble(get(key).trim().replaceFirst(" ?m$", ""));
                    if (Double.isFinite(width) && width >= 2 && width <= 45) return width;
                } catch (NumberFormatException ignored) { }
            }
            return Double.NaN;
        }
        double halfWidth() {
            double width = mappedWidth();
            if (Double.isFinite(width)) return width / 2;
            switch (get("highway")) {
                case "motorway": case "trunk": return 12;
                case "primary": case "secondary": return 5.5;
                case "tertiary": return 4.2;
                case "living_street": case "service": return 2.8;
                default: return 3.5;
            }
        }
    }

    final LocalFrame frame;
    final Geometry mask;
    final List<Feature> features;
    final Map<PrimitiveId,Feature> byId;
    final Set<PrimitiveId> selectedRoads;
    final List<String> warnings;
    private final STRtree index = new STRtree();

    private NeighbourhoodInput(LocalFrame frame, Geometry mask, List<Feature> features,
            Set<PrimitiveId> selectedRoads, List<String> warnings) {
        this.frame = frame;
        this.mask = mask;
        this.features = List.copyOf(features);
        this.selectedRoads = Set.copyOf(selectedRoads);
        this.warnings = List.copyOf(warnings);
        Map<PrimitiveId,Feature> sources = new HashMap<>();
        for (Feature f : features) {
            index.insert(f.geometry.getEnvelopeInternal(), f);
            sources.put(f.id, f);
        }
        index.build();
        byId = Map.copyOf(sources);
    }

    static DataSet snapshot(DataSet source) {
        // The caller holds the source read lock. Geometry analysis uses only this detached copy.
        List<Node> nodes = new ArrayList<>();
        List<Way> ways = new ArrayList<>();
        List<Relation> relations = new ArrayList<>();
        for (OsmPrimitive primitive : source.allPrimitives()) {
            checkCancelled();
            if (primitive instanceof Node) nodes.add((Node) primitive);
            else if (primitive instanceof Way) ways.add((Way) primitive);
            else if (primitive instanceof Relation) relations.add((Relation) primitive);
        }
        DataSet data = new DataSet();
        data.clonePrimitives(nodes, ways, relations);
        return data;
    }

    static NeighbourhoodInput read(DataSet data, PrimitiveId maskId, List<LatLon> vertices,
            Set<PrimitiveId> streets) {
        OsmPrimitive boundary = maskId == null ? null : data.getPrimitiveById(maskId);
        List<LatLon> basis = new ArrayList<>(vertices);
        appendCoordinates(boundary, basis);
        for (PrimitiveId street : streets) appendCoordinates(data.getPrimitiveById(street), basis);
        if (basis.isEmpty()) throw new IllegalArgumentException("Select a complete area, draw an area, or select a named street.");
        LocalFrame frame = new LocalFrame(basis.stream().mapToDouble(LatLon::lat).average().orElseThrow(),
                basis.stream().mapToDouble(LatLon::lon).average().orElseThrow());
        Geometry mask = null;
        if (!vertices.isEmpty()) {
            mask = sketch(vertices, frame);
        } else if (maskId != null) {
            if (boundary == null || !boundary.isUsable()) throw new IllegalArgumentException("The selected area is incomplete or was removed.");
            mask = RuralInputReader.strictArea(boundary, frame);
        }
        List<Feature> features = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        Set<PrimitiveId> structuralWays = new HashSet<>();
        List<OsmPrimitive> primitives = new ArrayList<>(data.allPrimitives());
        primitives.sort(Comparator.comparing(OsmPrimitive::getType).reversed().thenComparingLong(OsmPrimitive::getUniqueId));
        for (OsmPrimitive primitive : primitives) {
            checkCancelled();
            if (!primitive.isUsable() || !primitive.isTagged() || structuralWays.contains(primitive.getPrimitiveId())) continue;
            if (!relevant(primitive)) continue;
            try {
                Geometry geom = geometry(primitive, frame);
                if (geom == null) continue;
                features.add(new Feature(primitive, geom));
                if (primitive instanceof Relation && primitive.hasKey("building")) {
                    for (RelationMember member : ((Relation) primitive).getMembers())
                        if (member.isWay() && !member.getWay().hasKey("addr:housenumber"))
                            structuralWays.add(member.getWay().getPrimitiveId());
                }
            } catch (IllegalArgumentException ex) {
                if (primitive == boundary) throw ex;
                // Only nearby incomplete geometry can affect this area preview.
                List<LatLon> known = new ArrayList<>();
                appendCoordinates(primitive, known);
                Envelope envelope = new Envelope();
                for (LatLon ll : known) envelope.expandToInclude(local(frame, ll));
                if (envelope.isNull() && mask != null) continue;
                Geometry extent = envelope.isNull() ? null : GF.toGeometry(envelope).buffer(3);
                if (mask != null && extent.distance(mask) > WARNING_CONTEXT_METRES) continue;
                if (warnings.size() < 20)
                    warnings.add(RuralInputReader.id(primitive) + " — " + ex.getMessage());
                if (extent != null) features.add(new Feature(primitive,extent,true));
            }
        }
        return new NeighbourhoodInput(frame, mask, features, streets, warnings);
    }

    private static boolean relevant(OsmPrimitive p) {
        boolean physical = p.hasKey("building", "building:part", "highway", "landuse", "leisure", "amenity", "natural",
                "railway", "waterway", "entrance", "barrier", "addr:housenumber", "surface", "shop", "man_made");
        return physical || !p.hasTag("boundary","administrative") && p.hasKey("place","boundary");
    }

    private static Geometry geometry(OsmPrimitive primitive, LocalFrame frame) {
        if (primitive instanceof Node) {
            Node n = (Node) primitive;
            return n.isLatLonKnown() ? GF.createPoint(local(frame, n.getCoor())) : null;
        }
        if (primitive instanceof Relation) {
            return ((Relation) primitive).isMultipolygon() ? RuralInputReader.strictArea(primitive, frame) : null;
        }
        Way way = (Way) primitive;
        if (way.isClosed() && !way.hasKey("barrier", "railway", "waterway")
                && (!way.hasKey("highway") || way.hasTag("area", "yes"))) return RuralInputReader.strictArea(way, frame);
        if (way.getNodesCount() < 2 || way.getNodes().stream().anyMatch(n -> !n.isUsable() || !n.isLatLonKnown()))
            throw new IllegalArgumentException("Incomplete way.");
        LineString line = GF.createLineString(way.getNodes().stream().map(n -> local(frame, n.getCoor())).toArray(Coordinate[]::new));
        if (line.getLength() < .01) throw new IllegalArgumentException("Zero-length way.");
        return line;
    }

    static Geometry sketch(List<LatLon> vertices, LocalFrame frame) {
        if (vertices.size() < 3) throw new IllegalArgumentException("An outline needs at least three vertices.");
        List<Coordinate> ring = new ArrayList<>();
        for (LatLon point : vertices) ring.add(local(frame, point));
        if (!ring.get(0).equals2D(ring.get(ring.size()-1))) ring.add(ring.get(0));
        Polygon polygon = GF.createPolygon(ring.toArray(new Coordinate[0]));
        if (!polygon.isValid() || polygon.getArea() < .01)
            throw new IllegalArgumentException("The outline crosses itself or encloses no area.");
        return polygon;
    }

    private static void appendCoordinates(OsmPrimitive primitive, List<LatLon> out) {
        if (primitive instanceof Way) {
            for (Node n : ((Way) primitive).getNodes()) if (n.isLatLonKnown()) out.add(n.getCoor());
        } else if (primitive instanceof Relation) {
            for (RelationMember member : ((Relation) primitive).getMembers())
                if (member.isWay()) appendCoordinates(member.getWay(), out);
        }
    }

    @SuppressWarnings("unchecked")
    List<Feature> near(Geometry geometry, double metres) {
        Envelope envelope = new Envelope(geometry.getEnvelopeInternal());
        envelope.expandBy(metres);
        List<Feature> result = new ArrayList<>((List<Feature>) index.query(envelope));
        result.sort(Comparator.comparing(f -> f.key));
        return result;
    }

    boolean inside(Geometry geometry) { return mask == null || mask.covers(geometry); }

    static Coordinate local(LocalFrame frame, LatLon point) {
        Vec2 v = frame.toLocal(point.lat(), point.lon());
        return new Coordinate(v.x, v.y);
    }

    static LatLon latLon(LocalFrame frame, Coordinate point) {
        Vec2 v = new Vec2(point.x, point.y);
        return new LatLon(frame.lat(v), frame.lon(v));
    }

    static void checkCancelled() {
        if (Thread.currentThread().isInterrupted()) throw new CancellationException();
    }
}
