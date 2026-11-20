package org.openstreetmap.josm.plugins.virestrom.neighbourhood;

import java.util.*;
import org.locationtech.jts.geom.*;
import org.openstreetmap.josm.data.coor.LatLon;
import org.openstreetmap.josm.data.osm.PrimitiveId;

final class ReviewPlan {
    enum Category {
        HEDGES("Rear gardens"), TREES("Street trees"), SIDEWALKS("Sidewalks"), CONNECTIONS("Connections"),
        SITES("Public sites"), INSTITUTIONS("Institutional grounds"), PARKING("Parking"), ADDRESS("Addresses");
        final String label;
        Category(String label) { this.label = label; }
        @Override public String toString() { return label; }
    }

    enum Use {
        LEAVE_OPEN("Leave open"), GREEN("Simple green"), PLAY("Grass play area"), YARD("Plain institutional yard"),
        PARKING("Small parking area"), COURT("School court"), SERVICE("Shared service court");
        final String label;
        Use(String label) { this.label = label; }
        @Override public String toString() { return label; }
    }

    static final class Edit {
        Use use;
        String street, number, treatment;
        Double offset, spacing;
        List<LatLon> points = List.of();
        List<LatLon> entrance = List.of();
        List<LatLon> secondEntrance = List.of();
        Boolean hedge;
        List<LatLon> excluded = List.of();
        Set<String> hidden = Set.of();
        String surface;

        Edit copy() {
            Edit e = new Edit();
            e.use = use;
            e.street = street;
            e.number = number;
            e.treatment = treatment;
            e.offset = offset;
            e.spacing = spacing;
            e.points = points;
            e.entrance = entrance;
            e.secondEntrance = secondEntrance;
            e.hedge = hedge;
            e.excluded = excluded;
            e.hidden = hidden;
            e.surface = surface;
            return e;
        }
    }

    static final class Anchor {
        final PrimitiveId way, node;
        final int segment;
        final Coordinate location;

        Anchor(PrimitiveId way, PrimitiveId node, int segment, Coordinate location) {
            this.way = way;
            this.node = node;
            this.segment = segment;
            this.location = location;
        }
    }

    static final class Output {
        final Geometry geometry;
        final Map<String,String> tags;
        final PrimitiveId target;
        final int first, last;
        final Map<Integer,Anchor> anchors;
        final String role;

        Output(Geometry geometry, Map<String,String> tags, String role) {
            this(geometry, tags, null, -1, -1, Map.of(), role);
        }

        Output(Geometry geometry, Map<String,String> tags, Map<Integer,Anchor> anchors, String role) {
            this(geometry, tags, null, -1, -1, anchors, role);
        }

        Output(Geometry geometry, Map<String,String> tags, PrimitiveId target, int first, int last, String role) {
            this(geometry, tags, target, first, last, Map.of(), role);
        }

        private Output(Geometry geometry, Map<String,String> tags, PrimitiveId target, int first, int last,
                Map<Integer,Anchor> anchors, String role) {
            this.geometry = geometry;
            this.tags = Map.copyOf(tags);
            this.target = target;
            this.first = first;
            this.last = last;
            this.anchors = Map.copyOf(anchors);
            this.role = role;
        }
    }

    enum Evidence {
        NONE(0), BUILT_FRONTAGE(1), SHARED_GARDENS(1), SETTLEMENT_EDGE(1), ALLEY(2), FIELD_EDGE(2), PUBLIC_APPROACH(2), MAPPED_HEDGE(3), MAPPED_TREES(3);
        final int strength;
        Evidence(int strength) { this.strength = strength; }
    }

    static final class Placement {
        final Evidence evidence;
        final List<PrimitiveId> sources;
        final String corridor, side, project;
        final double start, end, spacing, offset;
        final int relevance, minimum;
        final boolean manual;

        Placement(Evidence evidence, List<PrimitiveId> sources, String corridor, String side, String project,
                double start, double end, double spacing, double offset, int relevance, int minimum, boolean manual) {
            this.evidence = evidence;
            this.sources = List.copyOf(sources);
            this.corridor = corridor;
            this.side = side;
            this.project = project;
            this.start = start;
            this.end = end;
            this.spacing = spacing;
            this.offset = offset;
            this.relevance = relevance;
            this.minimum = minimum;
            this.manual = manual;
        }
    }

    static final class Group {
        final String key, location, title, reason, street, number;
        final Category category;
        final Geometry geometry;
        final List<Output> outputs;
        final List<Use> uses;
        final Map<String,String> choices;
        final boolean autoKeep, blocked, informational, alternative;
        final Placement placement;

        Group(String key, String location, String title, String reason, Category category, Geometry geometry,
                List<Output> outputs, boolean autoKeep, boolean blocked, List<Use> uses) {
            this(key, location, title, reason, category, geometry, outputs, autoKeep, blocked, false, uses, null, null, Map.of());
        }

        Group(String key, String location, String title, String reason, Category category, Geometry geometry,
                List<Output> outputs, boolean autoKeep, boolean blocked, boolean informational,
                List<Use> uses, String street, String number, Map<String,String> choices) {
            this(key,location,title,reason,category,geometry,outputs,autoKeep,blocked,informational,uses,street,number,choices,null,false);
        }

        private Group(String key, String location, String title, String reason, Category category, Geometry geometry,
                List<Output> outputs, boolean autoKeep, boolean blocked, boolean informational,
                List<Use> uses, String street, String number, Map<String,String> choices, Placement placement, boolean alternative) {
            this.key = key;
            this.location = location;
            this.title = title;
            this.reason = reason;
            this.category = category;
            this.geometry = geometry;
            this.outputs = List.copyOf(outputs);
            this.autoKeep = autoKeep;
            this.blocked = blocked;
            this.informational = informational;
            this.uses = List.copyOf(uses);
            this.street = street;
            this.number = number;
            this.choices = Collections.unmodifiableMap(new LinkedHashMap<>(choices));
            this.placement = placement;
            this.alternative = alternative;
        }

        Group withPlacement(Placement value) {
            return new Group(key,location,title,reason,category,geometry,outputs,autoKeep,blocked,informational,
                    uses,street,number,choices,value,true);
        }

        Group reviewed(Geometry geometry, List<Output> outputs, String reason, boolean kept,
                boolean blocked, boolean informational, boolean alternative) {
            return new Group(key,location,title,reason,category,geometry,outputs,kept,blocked,informational,
                    uses,street,number,choices,placement,alternative);
        }

        boolean eligible() { return !blocked && outputs.stream().anyMatch(o -> !o.tags.isEmpty()); }
    }

    final NeighbourhoodInput input;
    final List<Group> groups;
    final List<StreetNetwork.Street> streets, baseStreets;

    ReviewPlan(NeighbourhoodInput input, List<Group> groups, List<StreetNetwork.Street> streets) {
        this(input,groups,streets,streets);
    }

    ReviewPlan(NeighbourhoodInput input, List<Group> groups, List<StreetNetwork.Street> streets, List<StreetNetwork.Street> baseStreets) {
        this.input = input;
        this.baseStreets = List.copyOf(baseStreets);
        this.streets = List.copyOf(streets);
        List<Group> ordered = new ArrayList<>(groups);
        ordered.sort(Comparator.comparing((Group g) -> g.location, String.CASE_INSENSITIVE_ORDER)
                .thenComparing(g -> g.blocked).thenComparing(g -> !g.autoKeep).thenComparing(g -> g.key));
        this.groups = List.copyOf(ordered);
    }
}
