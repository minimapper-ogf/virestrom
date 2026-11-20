package org.openstreetmap.josm.plugins.virestrom.neighbourhood;

import java.util.*;
import org.locationtech.jts.geom.*;
import org.locationtech.jts.index.quadtree.Quadtree;
import org.locationtech.jts.geom.prep.PreparedGeometry;
import org.locationtech.jts.geom.prep.PreparedGeometryFactory;
import org.locationtech.jts.geom.util.GeometryFixer;
import org.locationtech.jts.simplify.TopologyPreservingSimplifier;
import org.openstreetmap.josm.command.*;
import org.openstreetmap.josm.data.coor.LatLon;
import org.openstreetmap.josm.data.osm.*;
import org.openstreetmap.josm.plugins.virestrom.neighbourhood.ReviewPlan.*;
import static org.openstreetmap.josm.plugins.virestrom.rural.RuralGeometry.*;

final class ReviewWriter {
    private static final class Insertion {
        final int segment;
        final double position;
        final Node node;
        Insertion(int segment, double position, Node node) {
            this.segment = segment;
            this.position = position;
            this.node = node;
        }
    }

    private final DataSet data;
    private final NeighbourhoodInput input;
    private final Geometry bounds;
    private final List<Command> additions = new ArrayList<>(), modifications = new ArrayList<>();
    private final Map<Way,List<Insertion>> insertions = new LinkedHashMap<>();
    private final Map<Way,List<Output>> roadTags = new LinkedHashMap<>();
    private final Map<LatLon,Node> sharedNodes = new HashMap<>();
    private final Map<String,List<Group>> addresses = new HashMap<>();
    private final Map<String,String> localities = new HashMap<>();
    private final Set<Relation> splitRelations = new HashSet<>();

    private ReviewWriter(DataSet data, NeighbourhoodInput input) {
        this.data = data;
        this.input = input;
        bounds = input.mask == null ? null : input.mask.buffer(.022);
    }

    static Command prepare(DataSet data, ReviewPlan plan, List<Group> accepted, String label) {
        if (data.isLocked()) throw new IllegalStateException("The source layer is locked.");
        ReviewWriter writer = new ReviewWriter(data, plan.input);
        for (StreetNetwork.Street street : plan.streets) writer.localities.put(street.key,street.locality);
        Quadtree acceptedSites = new Quadtree();
        for (Group group : accepted) {
            if (!group.eligible()) continue;
            for (Output out : group.outputs) {
                if (out.tags.isEmpty()) continue;
                if (out.target != null) writer.edit(group, out);
                else {
                    if (out.geometry.getDimension() == 2) {
                        if (overlappingArea(acceptedSites,group.key,out))
                            throw new IllegalStateException("Two accepted areas overlap. Review their boundaries.");
                        acceptedSites.insert(out.geometry.getEnvelopeInternal(),new AreaOutput(group.key,out));
                    }
                    writer.add(out);
                }
            }
        }
        for (Map.Entry<Way,List<Insertion>> entry : writer.insertions.entrySet())
            if (!writer.roadTags.containsKey(entry.getKey()))
                writer.modifications.add(new ChangeNodesCommand(entry.getKey(), writer.nodes(entry.getKey(),0,entry.getKey().getNodesCount()-1)));
        for (Map.Entry<Way,List<Output>> entry : writer.roadTags.entrySet()) writer.road(entry.getKey(), entry.getValue());
        List<Command> children = new ArrayList<>(writer.additions);
        children.addAll(writer.modifications);
        return children.isEmpty() ? null : new Transaction(data, label, children);
    }

    private void edit(Group group, Output output) {
        OsmPrimitive target = resolve(output.target);
        if (output.first >= 0) {
            if (!(target instanceof Way)) throw new IllegalStateException("The edited road was removed.");
            roadTags.computeIfAbsent((Way) target, k -> new ArrayList<>()).add(output);
            return;
        }
        if (target.hasKey("addr:housenumber") || !target.hasKey("building"))
            throw new IllegalStateException("An address target changed. Refresh the preview.");
        String street = StreetNetwork.normalize(output.tags.get("addr:street"));
        String key = street + "\n" + StreetNetwork.normalize(output.tags.get("addr:housenumber"));
        List<Group> sameNumber = addresses.computeIfAbsent(key,k -> new ArrayList<>());
        String city = city(group);
        if (sameNumber.stream().anyMatch(g -> city.isEmpty() || city(g).isEmpty() || city(g).equals(city)))
            throw new IllegalStateException("Two accepted buildings use the same street, locality and number.");
        sameNumber.add(group);
        modifications.add(new ChangePropertyCommand(List.of(target), output.tags));
    }

    private String city(Group group) {
        NeighbourhoodInput.Feature f = input.byId.get(group.outputs.get(0).target);
        String city = f == null ? "" : StreetNetwork.locality(f);
        return city.isEmpty() ? localities.getOrDefault(group.street,"") : city;
    }

    private OsmPrimitive resolve(PrimitiveId id) {
        OsmPrimitive found = data.getPrimitiveById(id);
        if (found == null || !found.isUsable()) throw new IllegalStateException("An edited feature is missing or incomplete. Refresh the preview.");
        return found;
    }

    private void road(Way way, List<Output> outputs) {
        TreeSet<Integer> breaks = new TreeSet<>();
        breaks.add(0);
        breaks.add(way.getNodesCount()-1);
        for (Output output : outputs) {
            if (output.first >= output.last || output.last >= way.getNodesCount())
                throw new IllegalStateException("An edited road interval no longer resolves.");
            breaks.add(output.first);
            breaks.add(output.last);
        }
        if (breaks.size() == 2) {
            if (insertions.containsKey(way)) modifications.add(new ChangeNodesCommand(way,nodes(way,0,way.getNodesCount()-1)));
            appendTagEdit(way, roadProperties(way, outputs,0,way.getNodesCount()-1));
            return;
        }
        List<List<Node>> chunks = new ArrayList<>();
        List<Map<String,String>> tags = new ArrayList<>();
        int from = breaks.first();
        for (int to : breaks.tailSet(from,false)) {
            chunks.add(nodes(way, from, to));
            tags.add(roadProperties(way, outputs, from, to));
            from = to;
        }
        SplitWayCommand split = SplitWayCommand.splitWay(way,chunks,List.of(),SplitWayCommand.Strategy.keepFirstChunk(),
                SplitWayCommand.WhenRelationOrderUncertain.ABORT)
                .orElseThrow(() -> new IllegalStateException("The road split would make relation order ambiguous. Review this interval in JOSM."));
        for (OsmPrimitive parent : way.getReferrers()) if (parent instanceof Relation && !splitRelations.add((Relation) parent))
            throw new IllegalStateException("Two accepted splits touch the same relation. Apply one split and refresh.");
        for (PseudoCommand child : split.getChildren()) modifications.add((Command) child);
        appendTagEdit(way, tags.get(0));
        List<Way> newWays = split.getNewWays();
        for (int i = 0; i < newWays.size(); i++) {
            // These detached ways will be inserted by the split command.
            Way child = newWays.get(i);
            for (Map.Entry<String,String> tag : tags.get(i+1).entrySet()) {
                if (tag.getValue().isEmpty()) child.remove(tag.getKey());
                else child.put(tag.getKey(),tag.getValue());
            }
        }
    }

    private Map<String,String> roadProperties(Way way, List<Output> outputs, int from, int to) {
        Map<String,String> tags = new LinkedHashMap<>();
        Map<String,String> opposite = new LinkedHashMap<>();
        for (Output output : outputs) if (output.first <= from && output.last >= to) {
            for (Map.Entry<String,String> entry : output.tags.entrySet()) {
                String key = entry.getKey(), value = entry.getValue();
                if ((key.startsWith("sidewalk:left") || key.startsWith("parking:left")) && output.role.endsWith("right")
                        || (key.startsWith("sidewalk:right") || key.startsWith("parking:right")) && output.role.endsWith("left")) {
                    opposite.put(key,value);
                    continue;
                }
                String old = tags.putIfAbsent(key,value);
                if (old != null && !old.equals(value)) throw new IllegalStateException("Two road edits conflict on " + key + ".");
            }
        }
        opposite.forEach(tags::putIfAbsent);
        tags.entrySet().removeIf(e -> way.hasTag(e.getKey(),e.getValue()) || e.getValue().isEmpty() && !way.hasKey(e.getKey()));
        return tags;
    }

    private void appendTagEdit(Way way, Map<String,String> tags) {
        if (tags.isEmpty()) return;
        Map<String,String> change = new LinkedHashMap<>();
        tags.forEach((key,value) -> change.put(key,value.isEmpty() ? null : value));
        modifications.add(new ChangePropertyCommand(data,List.of(way),change));
    }

    private List<Node> nodes(Way way, int first, int last) {
        List<Insertion> insertion = new ArrayList<>(insertions.getOrDefault(way,List.of()));
        insertion.sort(Comparator.comparingInt((Insertion i) -> i.segment).thenComparingDouble(i -> i.position));
        List<Node> nodes = new ArrayList<>();
        int next = 0;
        while (next < insertion.size() && insertion.get(next).segment < first) next++;
        for (int i = first; i <= last; i++) {
            nodes.add(way.getNode(i));
            while (i < last && next < insertion.size() && insertion.get(next).segment == i)
                nodes.add(insertion.get(next++).node);
        }
        return nodes;
    }

    static List<Group> validateGeometry(NeighbourhoodInput input, List<Group> groups) {
        Geometry bounds = input.mask == null ? null : input.mask.buffer(.022);
        List<Group> result = new ArrayList<>();
        Quadtree sites = new Quadtree();
        for (Group group : groups) {
            NeighbourhoodInput.checkCancelled();
            boolean invalid = false;
            List<Output> roundedOutputs = new ArrayList<>();
            Quadtree groupAreas = new Quadtree();
            for (Output out : group.outputs) {
                if (out.tags.isEmpty() || out.target != null) { roundedOutputs.add(out); continue; }
                boolean lotOutline = out.role.equals("Lot outline");
                Geometry geometry = rounded(input,lotOutline
                        ? TopologyPreservingSimplifier.simplify(out.geometry,.012) : out.geometry);
                if (lotOutline && !geometry.isValid()) geometry = rounded(input,GeometryFixer.fix(geometry));
                if (geometry instanceof LineString && !out.anchors.isEmpty()) {
                    Coordinate[] points = geometry.getCoordinates();
                    out.anchors.forEach((index,anchor) -> {
                        if (anchor.node != null) points[index] = anchor.location;
                    });
                    geometry = GF.createLineString(points);
                }
                if (!valid(geometry,outputBounds(bounds,out))) { invalid = true; break; }
                Output rounded = new Output(geometry,out.tags,out.anchors,out.role);
                if (geometry.getDimension() == 2) {
                    if (overlappingArea(sites,group.key,rounded)
                            || group.key.startsWith("draw/") && overlappingArea(groupAreas,group.key,rounded)) {
                        invalid = true;
                        break;
                    }
                    groupAreas.insert(geometry.getEnvelopeInternal(),new AreaOutput(group.key,rounded));
                }
                roundedOutputs.add(rounded);
            }
            if (invalid) result.add(group.reviewed(group.geometry,List.of(),
                    "The geometry overlaps another layout or becomes invalid at map coordinate precision.",
                    false,true,false,group.alternative));
            else {
                Geometry footprint = group.category == Category.TREES && !group.key.startsWith("draw/") && !roundedOutputs.isEmpty()
                        ? DetailPlanner.treeFootprint(roundedOutputs) : group.geometry;
                if (group.key.equals("draw/lot")) footprint = roundedOutputs.stream()
                        .filter(o -> o.role.equals("Lot outline")).map(o -> o.geometry).findFirst().orElse(footprint);
                result.add(group.reviewed(footprint,roundedOutputs,group.reason,group.autoKeep,
                        group.blocked,group.informational,group.alternative));
                for (Output o : roundedOutputs) if (!o.tags.isEmpty() && o.target == null && o.geometry.getDimension() == 2)
                    sites.insert(o.geometry.getEnvelopeInternal(),new AreaOutput(group.key,o));
            }
        }
        return result;
    }

    private static final class AreaOutput {
        final String group;
        final Output output;
        final PreparedGeometry lotOutline;

        AreaOutput(String group, Output output) {
            this.group = group;
            this.output = output;
            lotOutline = output.role.equals("Lot outline")
                    ? PreparedGeometryFactory.prepare(output.geometry.buffer(.022)) : null;
        }
    }

    private static boolean overlappingArea(Quadtree index, String group, Output output) {
        for (Object item : index.query(output.geometry.getEnvelopeInternal())) {
            AreaOutput earlier = (AreaOutput)item;
            if (!earlier.output.geometry.getEnvelopeInternal().intersects(output.geometry.getEnvelopeInternal())) continue;
            boolean nestedParking = group.equals("draw/lot") && group.equals(earlier.group)
                    && ((earlier.lotOutline != null && output.role.equals("Parking space")
                         && earlier.lotOutline.covers(output.geometry))
                        || (output.role.equals("Lot outline") && earlier.output.role.equals("Parking space")
                         && output.geometry.buffer(.022).covers(earlier.output.geometry)));
            if (!nestedParking && intersection(earlier.output.geometry,output.geometry).getArea() > .1) return true;
        }
        return false;
    }

    private static Geometry outputBounds(Geometry bounds, Output output) {
        return bounds != null && output.role.equals(DirectDetailPlanner.LOT_ACCESS) && !output.anchors.isEmpty()
                ? bounds.buffer(12) : bounds;
    }

    private static boolean valid(Geometry geometry, Geometry bounds) {
        return !geometry.isEmpty() && geometry.isValid() && geometry.isSimple()
                && (geometry.getDimension() != 2 || geometry.getArea() >= .01)
                && (geometry.getDimension() != 1 || geometry.getLength() >= .05)
                && (bounds == null || bounds.covers(geometry));
    }

    private void add(Output output) {
        Geometry geometry = rounded(input, output.geometry);
        if (!valid(geometry,outputBounds(bounds,output)))
            throw new IllegalStateException("An accepted object is invalid at map coordinate precision.");
        if (geometry instanceof Point) {
            Node node = new Node(roundedLatLon(output.geometry.getCoordinate()));
            node.setKeys(output.tags);
            additions.add(new AddCommand(data,node));
        } else if (geometry instanceof LineString) {
            Way way = shape(output.geometry.getCoordinates(), false, output.anchors);
            way.setKeys(output.tags);
            additions.add(new AddCommand(data,way));
        } else {
            List<Polygon> polygons = polygons(output.geometry);
            if (polygons.size() == 1 && polygons.get(0).getNumInteriorRing() == 0) {
                Way way = shape(polygons.get(0).getExteriorRing().getCoordinates(),true,Map.of());
                way.setKeys(output.tags);
                additions.add(new AddCommand(data,way));
            } else {
                Relation relation = new Relation();
                relation.setKeys(output.tags);
                relation.put("type","multipolygon");
                for (Polygon polygon : polygons) {
                    addRing(relation,"outer",polygon.getExteriorRing());
                    for (int i = 0; i < polygon.getNumInteriorRing(); i++) addRing(relation,"inner",polygon.getInteriorRingN(i));
                }
                additions.add(new AddCommand(data,relation));
            }
        }
    }

    private void addRing(Relation relation, String role, LineString ring) {
        Way way = shape(ring.getCoordinates(),true,Map.of());
        additions.add(new AddCommand(data,way));
        relation.addMember(new RelationMember(role,way));
    }

    private Way shape(Coordinate[] coordinates, boolean closed, Map<Integer,Anchor> anchors) {
        List<Node> nodes = new ArrayList<>();
        for (int i = 0; i < coordinates.length; i++) {
            Anchor anchor = anchors.get(i);
            Node node = anchor == null ? geometryNode(roundedLatLon(coordinates[i])) : attach(anchor);
            if (nodes.isEmpty() || !nodes.get(nodes.size()-1).getCoor().equals(node.getCoor())) nodes.add(node);
        }
        if (nodes.size() < (closed ? 4 : 2) || closed && nodes.get(0) != nodes.get(nodes.size()-1))
            throw new IllegalStateException("An accepted geometry collapses at map coordinate precision.");
        Way way = new Way();
        way.setNodes(nodes);
        return way;
    }

    private Node geometryNode(LatLon ll) {
        if (!ll.isValid()) throw new IllegalStateException("A proposal contains coordinates outside the map.");
        return sharedNodes.computeIfAbsent(ll, key -> {
            Node node = new Node(key);
            additions.add(new AddCommand(data,node));
            return node;
        });
    }

    private Node attach(Anchor anchor) {
        Way way = (Way) resolve(anchor.way);
        if (anchor.node != null) {
            Node node = (Node) resolve(anchor.node);
            if (!way.containsNode(node)) throw new IllegalStateException("An entrance node no longer belongs to its way.");
            return node;
        }
        int i = anchor.segment;
        if (i < 0 || i+1 >= way.getNodesCount()) throw new IllegalStateException("The connection segment no longer resolves.");
        Node a = way.getNode(i), b = way.getNode(i+1);
        LatLon ll = roundedLatLon(anchor.location);
        if (a.getCoor().equals(ll)) return a;
        if (b.getCoor().equals(ll)) return b;
        Coordinate x = NeighbourhoodInput.local(input.frame,a.getCoor()), y = NeighbourhoodInput.local(input.frame,b.getCoor());
        LineSegment segment = new LineSegment(x,y);
        if (segment.distance(NeighbourhoodInput.local(input.frame,ll)) > .02)
            throw new IllegalStateException("The rounded connection no longer meets the existing way.");
        Node node = geometryNode(ll);
        List<Insertion> in = insertions.computeIfAbsent(way,k -> new ArrayList<>());
        if (in.stream().noneMatch(p -> p.segment == i && p.node == node))
            in.add(new Insertion(i,segment.projectionFactor(anchor.location),node));
        return node;
    }

    private LatLon roundedLatLon(Coordinate c) {
        LatLon ll = NeighbourhoodInput.latLon(input.frame,c);
        return new LatLon(LatLon.roundToOsmPrecision(ll.lat()),LatLon.roundToOsmPrecision(ll.lon()));
    }

    private static Geometry rounded(NeighbourhoodInput input, Geometry source) {
        Geometry result = source.copy();
        result.apply((CoordinateFilter) c -> {
            LatLon ll = NeighbourhoodInput.latLon(input.frame,c);
            Coordinate back = NeighbourhoodInput.local(input.frame,new LatLon(
                    LatLon.roundToOsmPrecision(ll.lat()),LatLon.roundToOsmPrecision(ll.lon())));
            c.x = back.x;
            c.y = back.y;
        });
        result.geometryChanged();
        return result;
    }

    private static final class Transaction extends SequenceCommand {
        private final List<Command> commands;
        Transaction(DataSet data, String label, List<Command> commands) {
            super(data,label,commands,false);
            this.commands = List.copyOf(commands);
        }

        @Override public boolean executeCommand() {
            DataSet data = getAffectedDataSet();
            data.beginUpdate();
            int done = 0;
            try {
                for (Command child : commands) {
                    if (!child.executeCommand()) throw new IllegalStateException("JOSM rejected a prepared edit.");
                    done++;
                }
                return true;
            } catch (RuntimeException | AssertionError failure) {
                Command failed = commands.get(done);
                for (OsmPrimitive p : failed.getParticipatingPrimitives()) {
                    if (p == null || p.getDataSet() != data) continue;
                    try {
                        if (failed instanceof AddCommand) data.removePrimitive(p);
                        else {
                            PrimitiveData original = failed.getOrig(p);
                            if (original != null) p.load(original);
                        }
                    } catch (RuntimeException | AssertionError rollback) { failure.addSuppressed(rollback); }
                }
                for (int i = done-1; i >= 0; i--) {
                    try { commands.get(i).undoCommand(); }
                    catch (RuntimeException | AssertionError rollback) { failure.addSuppressed(rollback); }
                }
                throw failure;
            } finally {
                data.endUpdate();
            }
        }

        @Override public void undoCommand() {
            DataSet data = getAffectedDataSet();
            data.beginUpdate();
            try {
                for (int i = commands.size()-1; i >= 0; i--) commands.get(i).undoCommand();
            } finally {
                data.endUpdate();
            }
        }
    }
}
