package org.openstreetmap.josm.plugins.virestrom.neighbourhood;

import java.util.*;
import java.util.stream.Collectors;
import org.locationtech.jts.geom.*;
import org.locationtech.jts.index.strtree.STRtree;
import org.locationtech.jts.linearref.LengthIndexedLine;
import org.locationtech.jts.operation.distance.DistanceOp;
import org.locationtech.jts.simplify.DouglasPeuckerSimplifier;
import org.openstreetmap.josm.data.coor.LatLon;
import org.openstreetmap.josm.data.osm.PrimitiveId;
import org.openstreetmap.josm.plugins.virestrom.neighbourhood.NeighbourhoodInput.Feature;
import org.openstreetmap.josm.plugins.virestrom.neighbourhood.ReviewPlan.*;
import org.openstreetmap.josm.plugins.virestrom.neighbourhood.StreetNetwork.*;
import static org.openstreetmap.josm.plugins.virestrom.rural.RuralGeometry.*;

final class DetailPlanner {
    private static final double SHARED_HEDGE_GAP = 10;
    private static final double MIN_SHARED_OVERLAP = .65;
    static final class Settings {
        final int siteCap, treeCap, hedgeCap;
        final boolean finished, adaptivePlanting;
        Settings(int siteCap, boolean finished) { this(siteCap,finished,1,1,true); }

        Settings(int siteCap, boolean finished, int treeCap, int hedgeCap, boolean adaptivePlanting) {
            this.siteCap = siteCap;
            this.finished = finished;
            this.treeCap = treeCap;
            this.hedgeCap = hedgeCap;
            this.adaptivePlanting = adaptivePlanting;
        }

        int plantingLimit(Category category, int houses) {
            if (!adaptivePlanting) return category == Category.TREES ? treeCap : hedgeCap;
            return category == Category.TREES ? Math.min(12,Math.max(1,(houses+119)/120))
                    : Math.min(10,Math.max(1,(houses+159)/160));
        }
    }

    private static final class House {
        final Feature building;
        final Projection frontage;
        final double rear;
        House(Feature building, Projection frontage, double rear) {
            this.building = building;
            this.frontage = frontage;
            this.rear = rear;
        }
    }

    private static final class RearRun {
        final Group group;
        final LineString hedge, houseSide;
        final String street;
        final int houses;

        RearRun(Group group, LineString hedge, LineString houseSide, String street, int houses) {
            this.group = group;
            this.hedge = hedge;
            this.houseSide = houseSide;
            this.street = street;
            this.houses = houses;
        }
    }

    private static final class SharedHedge {
        final LineString line;
        final Geometry gap;
        final double halfGap;

        SharedHedge(LineString line, Geometry gap, double halfGap) {
            this.line = line;
            this.gap = gap;
            this.halfGap = halfGap;
        }
    }

    private static final class Site {
        final String key, name;
        final Geometry area;
        final Anchor access;
        final Feature source;
        final double score;
        Site(String key, String name, Geometry area, Anchor access, Feature source, double score) {
            this.key = key;
            this.name = name;
            this.area = area;
            this.access = access;
            this.source = source;
            this.score = score;
        }
    }

    ReviewPlan plan(NeighbourhoodInput input, Settings settings, Map<String,Edit> edits) {
        return plan(input,settings,edits,Set.of(),Set.of());
    }

    ReviewPlan plan(NeighbourhoodInput input, Settings settings, Map<String,Edit> edits,
            Set<String> kept, Set<String> rejected) {
        if (input.mask == null) throw new IllegalArgumentException("Select or draw a work area.");
        List<Group> groups = new ArrayList<>();
        List<RearRun> rearRuns = new ArrayList<>();
        Set<String> generated = new HashSet<>();
        StreetNetwork network = new StreetNetwork(input, false, Set.of());
        Geometry roadContext = input.mask.buffer(14);
        List<Feature> streets = input.near(input.mask, 50).stream().filter(f -> f.road() && f.surface() && f.publicAccess()
                && !Set.of("motorway","trunk").contains(f.get("highway")) && f.geometry.intersects(roadContext))
                .collect(Collectors.toList());
        Map<String,List<Feature>> assigned = assignHouses(input, network);
        for (Street street : network.near(input.mask, 50)) {
            NeighbourhoodInput.checkCancelled();
            if (street.line == null || street.line.isClosed() || street.line.distance(input.mask) > 45) continue;
            if (street.ways.stream().anyMatch(f -> !f.surface() || !f.publicAccess() || f.get("highway").equals("service"))) continue;
            int before = groups.size();
            frontage(input, street, assigned.getOrDefault(street.key, List.of()), edits, groups, rearRuns);
            addContextRows(input,street,groups,before,edits);
        }
        pathTrees(input,edits,groups);
        for (Feature road : streets) {
            NeighbourhoodInput.checkCancelled();
            if (road.get("highway").equals("service")) continue;
            for (boolean left : new boolean[]{true,false}) {
                String key = "request/" + road.key + "/" + side(left);
                if (edits.containsKey("trees/"+key)) {
                    Street chosen = new Street(List.of(road),(LineString)road.geometry,null,Set.of());
                    trees(input,chosen,left,2,chosen.line.getLength()-2,key,chosen.label(),edits,groups);
                }
                roadTags(input, road, left, false, edits, assigned, network, groups);
                roadTags(input, road, left, true, edits, assigned, network, groups);
            }
        }
        List<Geometry> reserved = new ArrayList<>();
        sites(input, settings, edits, groups, reserved);
        serviceCourts(input,settings,edits,groups,reserved);
        connections(input, edits, groups, reserved);
        joinRearGuides(input,groups,rearRuns,edits,reserved);
        for (Group group : groups) generated.add(group.key);
        for (Map.Entry<String,Edit> entry : edits.entrySet()) {
            if (generated.contains(entry.getKey()) || entry.getKey().startsWith("address/")) continue;
            Category category = category(entry.getKey());
            groups.add(new Group(entry.getKey(), "Unresolved edits", "Previous " + category.toString().toLowerCase(Locale.ROOT) + " edit",
                    "The edited source or geometry no longer resolves. Reset the edit or refresh after restoring its source.",
                    category, empty(), List.of(), false, true, List.of()));
        }
        List<Group> safe = new ArrayList<>();
        for (Group group : groups) safe.add(reservePlanting(input,group,reserved));
        List<Group> validated = ReviewWriter.validateGeometry(input,safe);
        int houses = assigned.values().stream().mapToInt(List::size).sum();
        return new ReviewPlan(input, rankPlanting(validated,settings,houses,kept,rejected), List.of());
    }

    private static Group reservePlanting(NeighbourhoodInput input, Group group, List<Geometry> reserved) {
        if (group.placement == null || group.blocked) return group;
        List<Output> available = group.outputs.stream().filter(o -> o.tags.isEmpty()
                || reserved.stream().noneMatch(path -> path.distance(o.geometry) < 1.5)).collect(Collectors.toList());
        Geometry geometry = group.geometry;
        if (group.category == Category.TREES) {
            List<Geometry> mapped = new ArrayList<>();
            if (group.placement.evidence == Evidence.MAPPED_TREES) for (PrimitiveId id : group.placement.sources) {
                Feature f = input.byId.get(id);
                if (f != null && f.get("natural").equals("tree")) mapped.add(f.geometry);
            }
            available = continuousTrees(available,group.placement.spacing,mapped);
            if (available.size() >= group.placement.minimum) geometry = treeFootprint(available);
            else available = List.of();
        }
        boolean lostOutput = group.eligible() && available.stream().noneMatch(o -> !o.tags.isEmpty());
        if (!lostOutput) return group.reviewed(geometry,available,group.reason,false,false,group.informational,true);
        return group.reviewed(geometry,available,"Reserved access leaves too little room for this planting.",
                false,true,false,true);
    }

    private static List<Group> rankPlanting(List<Group> groups, Settings settings, int houses, Set<String> kept, Set<String> rejected) {
        List<Group> ranked = groups.stream().filter(g -> g.placement != null && g.eligible())
                .sorted(Comparator.comparingInt((Group g) -> -g.placement.evidence.strength)
                    .thenComparingInt(g -> -g.placement.relevance)
                    .thenComparingDouble(g -> -g.geometry.getLength()).thenComparing(g -> g.key))
                .collect(Collectors.toList());
        Set<String> selected = new HashSet<>();
        for (Category category : List.of(Category.TREES,Category.HEDGES)) {
            List<Group> used = new ArrayList<>();
            for (Group g : ranked) {
                if (g.category != category || rejected.contains(g.key) || !g.placement.manual && !kept.contains(g.key)) continue;
                used.add(g);
                selected.add(g.key);
            }
            int cap = settings.plantingLimit(category,houses);
            double separation = category == Category.TREES ? 115 : 70;
            for (Group g : ranked) {
                NeighbourhoodInput.checkCancelled();
                if (used.size() >= cap) break;
                if (g.category != category || selected.contains(g.key) || g.placement.evidence == Evidence.NONE
                        || used.stream().anyMatch(other -> plantingAlternatives(g,other)
                            || settings.adaptivePlanting && g.geometry.distance(other.geometry) < separation)) continue;
                // A skipped candidate retains its ranking slot until its constraints change.
                used.add(g);
                if (!rejected.contains(g.key)) selected.add(g.key);
            }
        }
        List<Group> result = new ArrayList<>();
        for (Group g : groups) {
            boolean recommended = selected.contains(g.key);
            result.add(g.placement == null ? g : g.reviewed(g.geometry,g.outputs,g.reason,recommended,
                    g.blocked,g.informational,!recommended));
        }
        return result;
    }

    private static boolean plantingAlternatives(Group a, Group b) {
        Placement first = a.placement, second = b.placement;
        if (first.corridor.equals(second.corridor)) return true;
        if (!first.project.isEmpty() && first.project.equals(second.project)
                && a.geometry.distance(b.geometry) < 35) return true;
        if (a.geometry.distance(b.geometry) <= 25
                && first.sources.stream().anyMatch(second.sources::contains)) return true;
        return a.category == Category.HEDGES && a.geometry.distance(b.geometry) < SHARED_HEDGE_GAP
                && a.geometry.buffer(SHARED_HEDGE_GAP).intersection(b.geometry).getLength() >= b.geometry.getLength()*.65;
    }

    private static Map<String,List<Feature>> assignHouses(NeighbourhoodInput input, StreetNetwork network) {
        Map<String,List<Feature>> assigned = new HashMap<>();
        for (Feature building : input.near(input.mask, 60)) {
            NeighbourhoodInput.checkCancelled();
            if (!residential(building) || !input.inside(building.geometry.getInteriorPoint())) continue;
            Geometry frontage = StreetNetwork.frontage(input,building);
            List<Street> nearby = network.near(frontage, 50).stream().filter(s -> s.line != null
                    && s.line.distance(frontage) < 45 && s.ways.stream().allMatch(w -> w.surface() && w.publicAccess()
                        && !w.get("highway").equals("service")))
                    .sorted(Comparator.comparingDouble(s -> s.line.distance(frontage))).collect(Collectors.toList());
            if (nearby.isEmpty()) continue;
            Street first = StreetNetwork.viaAccess(input,frontage,nearby);
            if (first == null) {
                first = nearby.get(0);
                if (nearby.size() > 1 && nearby.get(1).line.distance(frontage) - first.line.distance(frontage)
                        < (frontage instanceof Point ? 4 : 10)) continue;
            }
            assigned.computeIfAbsent(first.key, k -> new ArrayList<>()).add(building);
        }
        return assigned;
    }

    private static boolean residential(Feature building) {
        return building.building() && !building.auxiliary() && !building.has("shop") && !building.has("amenity")
                && Set.of("yes","house","detached","semidetached_house","terrace","residential","apartments","bungalow")
                    .contains(building.get("building"));
    }

    private static void frontage(NeighbourhoodInput input, Street street, List<Feature> buildings, Map<String,Edit> edits,
            List<Group> groups, List<RearRun> rearRuns) {
        List<Double> breaks = breaks(input, street);
        for (boolean left : new boolean[]{true, false}) {
            List<House> homes = new ArrayList<>();
            for (Feature building : buildings) {
                Projection p = new Projection(street.line, building.geometry.getInteriorPoint().getCoordinate());
                if (p.left != left || p.setback < 3 || p.setback > 53) continue;
                double rear = p.setback;
                for (Coordinate c : building.geometry.getCoordinates()) {
                    Projection edge = new Projection(street.line, c);
                    if (edge.left == left) rear = Math.max(rear, edge.setback);
                }
                homes.add(new House(building, p, rear));
            }
            homes.sort(Comparator.comparingDouble((House h) -> h.frontage.distance).thenComparing(h -> h.building.key));
            List<House> run = new ArrayList<>();
            for (House home : homes) {
                if (!run.isEmpty()) {
                    House previous = run.get(run.size() - 1);
                    if (home.frontage.distance - previous.frontage.distance > 36
                            || Math.abs(home.frontage.setback - previous.frontage.setback) > 12
                            || breaks.stream().anyMatch(b -> b > previous.frontage.distance + 1 && b < home.frontage.distance - 1)
                            || barrierBetween(input, previous.frontage.point, home.frontage.point)) {
                        generateRun(input, street, left, run, edits, groups, rearRuns);
                        run.clear();
                    }
                }
                run.add(home);
            }
            generateRun(input, street, left, run, edits, groups, rearRuns);
        }
    }

    private static List<Double> breaks(NeighbourhoodInput input, Street street) {
        Set<PrimitiveId> chainNodes = street.ways.stream().flatMap(w -> w.nodes.stream()).collect(Collectors.toSet());
        List<Double> breaks = new ArrayList<>();
        for (Feature f : input.near(street.line, 1)) {
            if (!f.road() || !f.surface() || f.get("highway").equals("service") || street.ways.contains(f)) continue;
            Coordinate[] coords = f.geometry.getCoordinates();
            for (int i = 0; i < f.nodes.size(); i++) if (chainNodes.contains(f.nodes.get(i))) {
                breaks.add(new Projection(street.line, coords[i]).distance);
            }
        }
        return breaks;
    }

    private static boolean barrierBetween(NeighbourhoodInput input, Coordinate a, Coordinate b) {
        LineString span = GF.createLineString(new Coordinate[]{a,b});
        return input.near(span, 0).stream().anyMatch(f -> f.has("barrier") && f.geometry.intersects(span));
    }

    private static void generateRun(NeighbourhoodInput input, Street street, boolean left, List<House> homes,
            Map<String,Edit> edits, List<Group> groups, List<RearRun> rearRuns) {
        if (homes.size() < 3) return;
        House first = homes.get(0), last = homes.get(homes.size() - 1);
        String base = street.key + "/" + side(left) + "/" + first.building.key + "/" + last.building.key;
        String location = street.label() + " · " + side(left) + " of preview direction";
        double start = Math.max(2, first.frontage.distance - 4);
        double end = Math.min(street.line.getLength() - 2, last.frontage.distance + 4);
        if (end - start < 16) return;
        String key = "hedge/" + base;
        Edit edit = edits.getOrDefault(key, new Edit());
        double rear = homes.stream().mapToDouble(h -> h.rear).max().orElse(18);
        double depth = edit.offset == null ? 7 : edit.offset;
        LineString estimate = offset(street.line,start,end,(left ? 1 : -1)*(rear+depth));
        RearEdge mapped = edit.points.isEmpty() && edit.offset == null ? rearEdge(input,street,left,rear,estimate) : null;
        LineString guide = edit.points.size() >= 2 ? localLine(input,edit.points)
                : mapped != null && mapped.line.getLength() >= estimate.getLength()*.60 ? mapped.line : estimate;
        boolean manual = Boolean.TRUE.equals(edit.hedge);
        LineString planting = manual ? guide : mapped != null ? mapped.planting : null;
        LineString fringe = planting == null && !edits.containsKey(key)
                ? settlementEdge(input,street,left,start,end,rear,homes,guide) : null;
        if (fringe != null) planting = fringe;
        boolean protectedHedge = coveredByHedge(input,planting == null ? guide : planting,3.5,.65);
        String reason = fringe != null ? "Marks the rear edge where a row of gardens meets the open edge of town."
                : mapped == null ? "Estimated rear garden limit. Add a hedge to map this edge." : mapped.reason;
        String issue = null;
        List<Output> outputs = new ArrayList<>();
        if (!input.inside(guide) || !guide.isSimple()) issue = "The rear limit leaves the area or crosses itself.";
        else {
            rearDivisions(street,left,homes,guide,edit,outputs);
            if (protectedHedge) {
                reason = "A mapped hedge already marks this rear boundary.";
                if (manual) issue = reason;
            } else if (planting != null && !Boolean.FALSE.equals(edit.hedge) && !edit.hidden.contains("Hedge")) {
                if (clear(input,planting,1.25,Set.of(),false) && input.inside(planting) && planting.isSimple())
                    outputs.add(new Output(planting,Map.of("barrier","hedge"),"Hedge"));
                else if (manual) issue = "The hedge conflicts with mapped geometry or leaves the area.";
            }
            if ("shed".equals(edit.treatment)) {
                Geometry shed = GF.createPoint(offsetPoint(street.line,start+3,(left ? 1 : -1)*(rear+depth-4))).buffer(1.5,1);
                if (input.inside(shed) && clear(input,shed,2,Set.of(),false) && shed.distance(guide) > 1)
                    outputs.add(new Output(shed,Map.of("building","shed"),"Accessory shed"));
                else issue = "The requested shed has inadequate room near the garden edge.";
            }
        }
        boolean writes = outputs.stream().anyMatch(o -> !o.tags.isEmpty());
        String title = (writes && outputs.stream().anyMatch(o -> o.role.equals("Hedge")) ? "Rear hedge" : "Rear garden guide")
                + " behind " + homes.size() + " houses";
        List<PrimitiveId> sourceIds = new ArrayList<>();
        for (House house : homes) sourceIds.add(house.building.id);
        if (mapped != null) sourceIds.add(mapped.source.id);
        Evidence evidence = outputs.stream().noneMatch(o -> o.role.equals("Hedge")) ? Evidence.NONE
                : fringe != null ? Evidence.SETTLEMENT_EDGE : mapped == null ? Evidence.NONE : mapped.evidence;
        Group group = new Group(key,location,title,issue == null ? reason : issue,Category.HEDGES,guide,
                issue == null ? outputs : List.of(),false,issue != null, List.of())
                .withPlacement(new Placement(evidence,sourceIds,street.key,side(left),mapped == null ? "" : mapped.source.key,
                        start,end,0,0,fringe != null ? homes.size() : mapped == null ? 0 : 1,0,manual || "shed".equals(edit.treatment)));
        group = group.reviewed(guide,group.outputs,group.reason,false,group.blocked,!writes && issue == null,true);
        groups.add(group);
        if (!edits.containsKey(key) && guide.isSimple() && input.inside(guide)) {
            LineString houseSide = offset(street.line,start,end,(left ? 1 : -1)*rear);
            rearRuns.add(new RearRun(group,guide,houseSide,street.label(),homes.size()));
        }
        trees(input,street,left,start,end,base,location,edits,groups,homes);
    }

    private static LineString settlementEdge(NeighbourhoodInput input, Street street, boolean left, double start, double end,
            double rear, List<House> homes, LineString guide) {
        if (homes.size() < 7 || guide.getLength() < 54) return null;
        double nearestRear = homes.stream().mapToDouble(h -> h.rear).min().orElseThrow();
        if (rear-nearestRear > 9) return null;
        double sign = left ? 1 : -1;
        double middle = (start+end)/2;
        double half = Math.min(39,(end-start)/2);
        double a = middle-half, b = middle+half;
        // Examine the ground beyond the gardens, including context outside the work area.
        LineString beyond = offset(street.line,a,b,sign*(rear+39));
        Geometry open = beyond.buffer(25,1,org.locationtech.jts.operation.buffer.BufferParameters.CAP_FLAT);
        if (input.near(open,0).stream().anyMatch(f -> (f.building() || f.road() && f.surface() || f.path()
                || privateGround(f)) && open.intersects(f.geometry))) return null;
        double halfGuide = Math.min(39,guide.getLength()/2);
        LengthIndexedLine index = new LengthIndexedLine(guide);
        double centre = guide.getLength()/2;
        LineString hedge = (LineString)index.extractLine(centre-halfGuide,centre+halfGuide);
        return input.inside(hedge) && clear(input,hedge,1.25,Set.of(),false) && outsidePrivateGround(input,hedge)
                && !nearCoastline(input,hedge,12) && !coveredByHedge(input,hedge,4,.25) ? hedge : null;
    }

    private static void rearDivisions(Street street, boolean left, List<House> homes, LineString guide, Edit edit,
            List<Output> outputs) {
        if (edit.hidden.contains("Yard divisions")) return;
        List<LineString> divisions = new ArrayList<>();
        for (int i = 1; i < homes.size(); i++) {
            House a = homes.get(i-1), b = homes.get(i);
            double d = (a.frontage.distance+b.frontage.distance)/2;
            Coordinate near = offsetPoint(street.line,d,(left ? 1 : -1)*Math.max(a.rear,b.rear));
            Coordinate far = DistanceOp.nearestPoints(GF.createPoint(near),guide)[1];
            if (near.distance(far) > 1 && near.distance(far) < 20)
                divisions.add(GF.createLineString(new Coordinate[]{near,far}));
        }
        if (!divisions.isEmpty()) outputs.add(new Output(GF.createMultiLineString(divisions.toArray(new LineString[0])),
                Map.of(),"Yard divisions"));
    }

    private static final class RearEdge {
        final Feature source;
        final LineString line, planting;
        final Evidence evidence;
        final String reason;

        RearEdge(Feature source, LineString line, LineString planting, Evidence evidence, String reason) {
            this.source = source;
            this.line = line;
            this.planting = planting;
            this.evidence = evidence;
            this.reason = reason;
        }
    }

    private static RearEdge rearEdge(NeighbourhoodInput input, Street street, boolean left, double rear, LineString guide) {
        RearEdge best = null;
        for (Feature f : input.near(guide,10)) {
            NeighbourhoodInput.checkCancelled();
            if (f.uncertain || f.geometry.isEmpty()) continue;
            boolean hedge = f.get("barrier").equals("hedge");
            boolean meadow = Set.of("meadow","farmland","grass","village_green").contains(f.get("landuse"))
                    || f.get("natural").equals("grassland") || f.get("leisure").equals("park");
            boolean alley = f.get("service").equals("alley") || f.get("footway").equals("alley");
            boolean edgeOnly = f.has("boundary") || f.has("landuse") || f.has("barrier")
                    || Set.of("tree_row","wood","scrub").contains(f.get("natural"));
            if (!hedge && !meadow && !alley && !edgeOnly) continue;
            Geometry boundary = f.geometry.getDimension() == 2 ? f.geometry.getBoundary() : f.geometry;
            if (boundary.getDimension() != 1) continue;
            LineString fitted = followRearEdge(street,left,rear,guide,boundary,f,meadow,alley);
            if (fitted == null) continue;
            Evidence reason = Evidence.NONE;
            String text = "Uses a mapped edge behind these gardens.";
            LineString planting = null;
            if (hedge) {
                reason = Evidence.MAPPED_HEDGE;
                text = "Continues a mapped hedge along the rear of these gardens.";
                // Use the supported axis and create only the clear adjoining section.
                Projection alignment = new Projection(guide,fitted.getInteriorPoint().getCoordinate());
                LineString sharedAxis = offset(guide,0,guide.getLength(),(alignment.left ? 1 : -1)*alignment.setback);
                planting = hedgeContinuation(input,sharedAxis,boundary);
                if (planting == null) text = "A mapped hedge already marks this rear boundary.";
            } else if (meadow && f.geometry.getDimension() == 2) {
                reason = Evidence.FIELD_EDGE;
                String use = f.get("landuse");
                if (use.isBlank()) use = f.get("leisure");
                if (use.isBlank()) use = f.get("natural");
                text = "Marks where these gardens meet the mapped " + use.replace('_',' ') + ".";
                planting = fitted;
            } else if (alley) {
                reason = Evidence.ALLEY;
                text = "Follows the mapped rear alley while leaving its access clear.";
                planting = fitted;
            }
            if (planting != null && !clear(input,planting,1.25,Set.of(),false))
                planting = clearHedgeSection(input,planting);
            RearEdge next = new RearEdge(f,fitted,planting,reason,text);
            if (best == null || betterRearEdge(next,best)) best = next;
        }
        return best;
    }

    private static boolean betterRearEdge(RearEdge a, RearEdge b) {
        if ((a.planting != null) != (b.planting != null)) return a.planting != null;
        if (a.evidence != b.evidence) return a.evidence.strength > b.evidence.strength;
        return a.line.getLength() > b.line.getLength();
    }

    private static LineString followRearEdge(Street street, boolean left, double rear, LineString guide,
            Geometry edge, Feature feature, boolean field, boolean alley) {
        LengthIndexedLine index = new LengthIndexedLine(guide);
        int count = Math.max(2,(int)Math.ceil(guide.getLength()/2));
        List<Coordinate> current = new ArrayList<>(), best = new ArrayList<>();
        for (int i = 0; i <= count; i++) {
            NeighbourhoodInput.checkCancelled();
            Coordinate p = index.extractPoint(guide.getLength()*i/count);
            Coordinate q = DistanceOp.nearestPoints(edge,GF.createPoint(p))[0];
            Projection projected = new Projection(street.line,q);
            Coordinate away = offsetPoint(street.line,projected.distance,(left ? 1 : -1)*(projected.setback+2.5));
            boolean valid = p.distance(q) <= 8 && projected.left == left && projected.setback > rear+1.25
                    && (!field || feature.geometry.getDimension() != 2 || feature.geometry.covers(GF.createPoint(away)));
            Coordinate candidate = alley ? p : q;
            if (!valid || !current.isEmpty() && current.get(current.size()-1).distance(candidate) > 4.5) current.clear();
            if (!valid) continue;
            if (current.isEmpty() || current.get(current.size()-1).distance(candidate) > .1) current.add(candidate);
            if (current.size() > best.size()) best = new ArrayList<>(current);
        }
        if (best.size() < 2) return null;
        LineString result = simplified(best);
        return result.getLength() >= Math.max(12,guide.getLength()*.27) && result.isSimple() ? result : null;
    }

    private static LineString hedgeContinuation(NeighbourhoodInput input, LineString guide, Geometry mapped) {
        if (intersection(guide,mapped.buffer(2)).getLength() < 8) return null;
        List<LineString> lines = new ArrayList<>();
        collectLines(difference(intersection(guide,mapped.buffer(32)),mapped.buffer(1.3)),lines);
        return lines.stream().filter(g -> g.getLength() >= 11 && g.distance(mapped) < 2.8
                && !coveredByHedge(input,g,3.5,.30)).max(Comparator.comparingDouble(Geometry::getLength)).orElse(null);
    }

    private static void collectLines(Geometry geometry, List<LineString> lines) {
        if (geometry instanceof LineString) lines.add((LineString)geometry);
        else if (geometry instanceof GeometryCollection) for (int i = 0; i < geometry.getNumGeometries(); i++)
            collectLines(geometry.getGeometryN(i),lines);
    }

    private static LineString clearHedgeSection(NeighbourhoodInput input, LineString line) {
        LengthIndexedLine index = new LengthIndexedLine(line);
        int steps = Math.max(2,(int)Math.ceil(line.getLength()/2));
        List<Coordinate> current = new ArrayList<>(), best = new ArrayList<>();
        Coordinate previous = line.getCoordinateN(0);
        for (int i = 1; i <= steps; i++) {
            NeighbourhoodInput.checkCancelled();
            Coordinate next = index.extractPoint(line.getLength()*i/steps);
            LineString section = GF.createLineString(new Coordinate[]{previous,next});
            if (input.inside(section) && clear(input,section,1.25,Set.of(),false)) {
                if (current.isEmpty()) current.add(previous);
                current.add(next);
                if (current.size() > best.size()) best = new ArrayList<>(current);
            } else current.clear();
            previous = next;
        }
        if (best.size() < 2) return null;
        LineString result = simplified(best);
        return result.getLength() >= 11 && clear(input,result,1.25,Set.of(),false) ? result : null;
    }

    private static LineString simplified(List<Coordinate> points) {
        return (LineString)DouglasPeuckerSimplifier.simplify(GF.createLineString(points.toArray(new Coordinate[0])),.08);
    }

    private static boolean coveredByHedge(NeighbourhoodInput input, LineString line, double distance, double ratio) {
        return input.near(line,distance).stream().anyMatch(f -> f.get("barrier").equals("hedge")
                && line.distance(f.geometry) < distance
                && intersection(line,f.geometry.buffer(distance)).getLength() >= line.getLength()*ratio);
    }

    private static void addContextRows(NeighbourhoodInput input, Street street, List<Group> groups, int from,
            Map<String,Edit> edits) {
        for (boolean left : new boolean[]{true,false}) {
            String side = side(left);
            String base = "context/" + street.key + "/" + side;
            boolean supported = groups.subList(from,groups.size()).stream().anyMatch(g -> g.category == Category.TREES
                    && g.eligible() && g.placement.side.equals(side) && g.placement.evidence != Evidence.NONE);
            if (!supported || edits.containsKey("trees/"+base))
                trees(input,street,left,3,street.line.getLength()-3,base,street.label(),edits,groups);
        }
    }

    @SuppressWarnings("unchecked")
    private static void joinRearGuides(NeighbourhoodInput input, List<Group> groups, List<RearRun> runs,
            Map<String,Edit> edits, List<Geometry> reserved) {
        STRtree index = new STRtree();
        for (RearRun run : runs) index.insert(run.hedge.getEnvelopeInternal(),run);
        index.build();
        Set<Group> replaced = new HashSet<>();
        List<Group> shared = new ArrayList<>();
        for (RearRun first : runs) {
            NeighbourhoodInput.checkCancelled();
            if (replaced.contains(first.group)) continue;
            Envelope bounds = StreetNetwork.expand(first.hedge.getEnvelopeInternal(),SHARED_HEDGE_GAP);
            List<RearRun> neighbours = new ArrayList<>((List<RearRun>)index.query(bounds));
            neighbours.sort(Comparator.comparing(r -> r.group.key));
            RearRun partner = null;
            Group best = null;
            double longest = 0;
            boolean editedPair = false;
            for (RearRun second : neighbours) {
                if (first == second || replaced.contains(second.group)) continue;
                SharedHedge candidate = sharedHedge(first,second);
                if (candidate == null) continue;
                String key = sharedKey(first,second);
                Edit edit = edits.get(key);
                boolean edited = edit != null;
                if (editedPair && !edited || edited == editedPair && candidate.line.getLength() <= longest) continue;
                boolean mapped = mappedSharedHedge(input,candidate);
                if (!mapped && edit == null && (first.group.blocked || second.group.blocked
                        || first.group.placement.evidence != Evidence.NONE || second.group.placement.evidence != Evidence.NONE
                        || !clear(input,candidate.gap,.25,Set.of(),false))) continue;
                Group joined = sharedGroup(input,first,second,candidate.line,key,edit,reserved,mapped);
                if (joined.blocked && !mapped && edit == null) continue;
                best = joined;
                partner = second;
                longest = candidate.line.getLength();
                editedPair = edited;
            }
            if (best != null) {
                replaced.add(first.group);
                replaced.add(partner.group);
                shared.add(best);
            }
        }
        groups.removeAll(replaced);
        groups.addAll(shared);
    }

    private static String sharedKey(RearRun first, RearRun second) {
        String a = first.group.key.substring("hedge/".length()), b = second.group.key.substring("hedge/".length());
        return "hedge/shared/" + (a.compareTo(b) <= 0 ? a + "|" + b : b + "|" + a);
    }

    private static SharedHedge sharedHedge(RearRun first, RearRun second) {
        LengthIndexedLine a = new LengthIndexedLine(first.hedge), b = new LengthIndexedLine(second.hedge);
        double u = a.project(second.hedge.getCoordinateN(0)), v = a.project(second.hedge.getEndPoint().getCoordinate());
        double start = Math.min(u,v), end = Math.max(u,v);
        if (end-start < Math.max(first.hedge.getLength(),second.hedge.getLength()) * MIN_SHARED_OVERLAP) return null;
        LengthIndexedLine firstHouses = new LengthIndexedLine(first.houseSide), secondHouses = new LengthIndexedLine(second.houseSide);
        List<Coordinate> midpoints = new ArrayList<>();
        List<LineString> sections = new ArrayList<>();
        int steps = Math.max(2,(int)Math.ceil((end-start)/2));
        double bStart = b.project(a.extractPoint(start)), bEnd = b.project(a.extractPoint(end));
        if (Math.abs(bEnd-bStart) < second.hedge.getLength()*MIN_SHARED_OVERLAP) return null;
        double direction = Math.signum(bEnd-bStart), previous = bStart, largestGap = 0;
        for (int i = 0; i <= steps; i++) {
            double along = start+(end-start)*i/steps;
            Coordinate p = a.extractPoint(along);
            double other = b.project(p);
            Coordinate q = b.extractPoint(other);
            double gap = p.distance(q);
            if (gap > SHARED_HEDGE_GAP || (other-previous)*direction < -.1) return null;
            largestGap = Math.max(largestGap,gap);
            Coordinate before = a.extractPoint(Math.max(0,along-.5)), after = a.extractPoint(along+.5);
            Coordinate houseA = firstHouses.extractPoint(firstHouses.project(p));
            Coordinate houseB = secondHouses.extractPoint(secondHouses.project(q));
            Coordinate middle = new Coordinate((p.x+q.x)/2,(p.y+q.y)/2);
            LineSegment axis = new LineSegment(middle,new Coordinate(middle.x+after.x-before.x,middle.y+after.y-before.y));
            if (before.distance(after) < .01 || axis.orientationIndex(houseA)*axis.orientationIndex(houseB) >= 0) return null;
            if (gap > .02) sections.add(GF.createLineString(new Coordinate[]{p,q}));
            midpoints.add(middle);
            previous = other;
        }
        LineString centre = (LineString)DouglasPeuckerSimplifier.simplify(GF.createLineString(midpoints.toArray(new Coordinate[0])),.08);
        Geometry gap = sections.isEmpty() ? centre : GF.createMultiLineString(sections.toArray(new LineString[0]));
        return new SharedHedge(centre,gap,largestGap/2);
    }

    private static boolean mappedSharedHedge(NeighbourhoodInput input, SharedHedge hedge) {
        return coveredByHedge(input,hedge.line,Math.max(2.5,hedge.halfGap+.35),.8);
    }

    private static Group sharedGroup(NeighbourhoodInput input, RearRun first, RearRun second, LineString defaultLine,
            String key, Edit override, List<Geometry> reserved, boolean mapped) {
        Edit edit = override == null ? new Edit() : override;
        LineString line = edit.points.size() >= 2 ? localLine(input,edit.points) : defaultLine;
        boolean manual = Boolean.TRUE.equals(edit.hedge);
        boolean existing = mapped && edit.points.isEmpty() || coveredByHedge(input,line,3.5,.65);
        boolean supported = override == null && first.houses >= 5 && second.houses >= 5
                && first.houses+second.houses >= 12 && line.getLength() >= 50;
        LineString planting = line;
        if (supported && line.getLength() > 85) {
            double middle = line.getLength()/2;
            planting = (LineString)new LengthIndexedLine(line).extractLine(middle-42.5,middle+42.5);
        }
        boolean automatic = supported && !existing && clear(input,planting,1.25,Set.of(),false)
                && !coveredByHedge(input,planting,4,.25) && outsidePrivateGround(input,planting)
                && !approachesAccess(input,planting,reserved);
        String reason = existing ? "A mapped hedge already serves both frontages."
                : automatic ? "Marks a shared rear boundary between two established rows of gardens."
                : "A shared garden limit serves both frontages. Add a hedge to map this edge.";
        boolean blocked = false;
        List<Output> outputs = new ArrayList<>();
        if (manual && existing) blocked = true;
        else if (!line.isSimple() || !input.inside(line) || !existing && !clear(input,line,1.25,Set.of(),false)
                || manual && reserved.stream().anyMatch(path -> path.distance(line) < 1.5)) {
            reason = "The shared rear line conflicts with a mapped feature, reserved access, or the working area.";
            blocked = true;
        } else {
            if ((manual || automatic) && !edit.hidden.contains("Hedge"))
                outputs.add(new Output(planting,Map.of("barrier","hedge"),"Hedge"));
            if (!edit.hidden.contains("Yard divisions")) {
                List<LineString> divisions = new ArrayList<>();
                for (RearRun run : List.of(first,second)) for (Output output : run.group.outputs) {
                    if (!output.role.equals("Yard divisions")) continue;
                    for (int i = 0; i < output.geometry.getNumGeometries(); i++) {
                        LineString division = (LineString)output.geometry.getGeometryN(i);
                        Coordinate near = division.getCoordinateN(0);
                        Coordinate far = DistanceOp.nearestPoints(division.getStartPoint(),line)[1];
                        if (near.distance(far) > 1 && line.distance(division.getEndPoint()) <= SHARED_HEDGE_GAP)
                            divisions.add(GF.createLineString(new Coordinate[]{near,far}));
                    }
                }
                if (!divisions.isEmpty()) outputs.add(new Output(GF.createMultiLineString(divisions.toArray(new LineString[0])),
                        Map.of(),"Yard divisions"));
            }
        }
        List<PrimitiveId> sources = new ArrayList<>(first.group.placement.sources);
        sources.addAll(second.group.placement.sources);
        Group result = new Group(key,first.street + " / " + second.street,
                "Shared rear " + (manual || automatic ? "hedge" : "garden guide") + " behind " + (first.houses+second.houses) + " houses",
                reason,Category.HEDGES,line,outputs,false,blocked,List.of())
                .withPlacement(new Placement(automatic ? Evidence.SHARED_GARDENS : Evidence.NONE,sources,key,"","",
                        0,line.getLength(),0,0,Math.min(first.houses,second.houses),0,manual));
        Geometry display = automatic && !blocked ? planting : line;
        return result.reviewed(display,outputs,reason,false,blocked,!result.eligible() && !blocked,true);
    }

    private static void pathTrees(NeighbourhoodInput input, Map<String,Edit> edits, List<Group> groups) {
        for (Feature f : input.near(input.mask,4)) {
            NeighbourhoodInput.checkCancelled();
            if (!f.path() || !f.surface() || !f.publicAccess() || f.geometry.getLength() < 23 || ((LineString)f.geometry).isClosed()) continue;
            if (!Set.of("footway","path","cycleway","pedestrian").contains(f.get("highway"))) continue;
            Street path = new Street(List.of(f),(LineString)f.geometry,null,Set.of());
            String label = f.get("name").isBlank() ? "Public path · " + f.id.getUniqueId() : f.get("name");
            for (boolean left : new boolean[]{true,false})
                trees(input,path,left,3,path.line.getLength()-3,"path/"+f.key+"/"+side(left),label,edits,groups);
        }
    }

    private static void trees(NeighbourhoodInput input, Street street, boolean left, double start, double end,
            String base, String location, Map<String,Edit> edits, List<Group> groups) {
        trees(input,street,left,start,end,base,location,edits,groups,List.of());
    }

    private static void trees(NeighbourhoodInput input, Street street, boolean left, double start, double end,
            String base, String location, Map<String,Edit> edits, List<Group> groups, List<House> homes) {
        String key = "trees/" + base;
        Edit edit = edits.getOrDefault(key, new Edit());
        boolean manual = "plant".equals(edit.treatment);
        boolean mappedWidth = street.ways.stream().allMatch(w -> Double.isFinite(w.mappedWidth()));
        boolean path = street.ways.stream().allMatch(Feature::path);
        double width = path ? 1.2 : street.ways.stream().mapToDouble(Feature::halfWidth).max().orElse(3.5);
        if (edit.points.size() >= 2) {
            LengthIndexedLine indexed = new LengthIndexedLine(street.line);
            double a = indexed.project(NeighbourhoodInput.local(input.frame,edit.points.get(0)));
            double b = indexed.project(NeighbourhoodInput.local(input.frame,edit.points.get(edit.points.size()-1)));
            start = Math.min(a,b);
            end = Math.max(a,b);
        }
        if (end-start < 4 && !edits.containsKey(key)) return;
        PlantingContext.TreeSupport support = PlantingContext.trees(input,street,left,start,Math.max(start,end),width);
        if (support == null)
            support = builtFrontage(input,street,left,start,end,width,homes);
        boolean contextOnly = base.startsWith("context/");
        if (contextOnly && support == null && !edits.containsKey(key)) return;
        Evidence evidence = support == null ? Evidence.NONE : support.evidence;
        if (support != null && support.evidence == Evidence.MAPPED_TREES
                && (edit.offset != null && Math.abs(edit.offset-support.offset) > 1.25
                    || edit.spacing != null && Math.abs(edit.spacing-support.spacing) > support.spacing*.20)) {
            support = null;
            evidence = Evidence.NONE;
        }
        boolean observed = evidence == Evidence.MAPPED_TREES;
        if (support != null && !manual) {
            start = support.start;
            end = support.end;
        }
        double shift = edit.offset != null ? edit.offset : support == null ? width+1.9 : support.offset;
        double spacing = edit.spacing != null ? edit.spacing : support == null ? 8 : support.spacing;
        double phase = support == null ? start+2 : support.phase;
        double first = phase+Math.ceil((start-phase)/spacing)*spacing;
        double excludedStart = Double.POSITIVE_INFINITY, excludedEnd = Double.NEGATIVE_INFINITY;
        for (LatLon ll : edit.excluded) {
            double d = new Projection(street.line,NeighbourhoodInput.local(input.frame,ll)).distance;
            excludedStart = Math.min(excludedStart,d);
            excludedEnd = Math.max(excludedEnd,d);
        }
        LineString verge = offset(street.line,start,Math.max(start,end),(left ? 1 : -1)*shift);
        Set<Feature> ignored = new HashSet<>(street.ways);
        List<Geometry> existing = input.near(verge,spacing).stream().filter(f -> f.get("natural").equals("tree"))
                .map(f -> f.geometry).collect(Collectors.toList());
        List<Output> samples = new ArrayList<>();
        if (shift > width+1.15 && !"remove".equals(edit.treatment)) for (double d = first; d <= end-.5; d += spacing) {
            NeighbourhoodInput.checkCancelled();
            if (d >= excludedStart && d <= excludedEnd) continue;
            Point point = GF.createPoint(offsetPoint(street.line,d,(left ? 1 : -1)*shift));
            if (!input.inside(point) || !clear(input,point,1.6,ignored,false)
                    || evidence == Evidence.BUILT_FRONTAGE && (!outsidePrivateGround(input,point) || nearCoastline(input,point,6))
                    || existing.stream().anyMatch(tree -> tree.distance(point) < Math.max(3,spacing*.58))
                    || observed && !extendsPattern(input,street,left,shift,d,support,ignored)) continue;
            samples.add(new Output(point,Map.of("natural","tree"),"Tree"));
        }
        List<Geometry> mapped = new ArrayList<>();
        if (observed) for (PrimitiveId id : support.sources) mapped.add(input.byId.get(id).geometry);
        List<Output> trees = continuousTrees(samples,spacing,mapped);
        int minimum = observed ? 1 : evidence == Evidence.BUILT_FRONTAGE ? 4 : 3;
        boolean blocked = trees.size() < minimum;
        String reason = blocked ? "No continuous verge with room for the trees required by this row."
                : support != null ? support.reason : "This verge is usable for a mapper-requested tree row.";
        if ("remove".equals(edit.treatment)) reason = "Tree row omitted for this frontage.";
        if (!path) reason += " Road width used " + Math.round(width*20)/10.0 + " m" + (mappedWidth ? "." : " (inferred).");
        Group group = new Group(key,location,"Tree row on " + side(left) + " side of " + street.label(),reason,
                Category.TREES,blocked ? verge : treeFootprint(trees),blocked ? List.of() : trees,false,blocked,List.of());
        List<PrimitiveId> sourceIds = new ArrayList<>();
        for (Feature way : street.ways) sourceIds.add(way.id);
        if (support != null) sourceIds.addAll(support.sources);
        groups.add(group.withPlacement(new Placement(evidence,sourceIds,street.key,side(left),support == null ? "" : support.project,
                start,end,spacing,shift,support == null ? 0 : support.relevance,minimum,manual)));
    }

    private static PlantingContext.TreeSupport builtFrontage(NeighbourhoodInput input, Street street, boolean left,
            double start, double end, double width, List<House> homes) {
        if (homes.size() < 6 || end-start < 47 || width < 2.8
                || street.ways.stream().anyMatch(w -> !Set.of("residential","unclassified","living_street","tertiary").contains(w.get("highway"))))
            return null;
        double low = homes.stream().mapToDouble(h -> h.frontage.setback).min().orElseThrow();
        double high = homes.stream().mapToDouble(h -> h.frontage.setback).max().orElseThrow();
        if (high-low > 9 || low < width+1.8 || low > width+20) return null;
        double length = Math.min(84,end-start);
        double middle = (start+end)/2;
        double a = middle-length/2, b = middle+length/2;
        double shift = width+1.9;
        LineString verge = offset(street.line,a,b,(left ? 1 : -1)*shift);
        if (input.near(verge,18).stream().anyMatch(f -> Set.of("tree","tree_row","wood").contains(f.get("natural"))
                && f.geometry.distance(verge) < 16)) return null;
        List<PrimitiveId> sources = homes.stream().filter(h -> h.frontage.distance >= a-5 && h.frontage.distance <= b+5)
                .map(h -> h.building.id).collect(Collectors.toList());
        if (sources.size() < 5) return null;
        return new PlantingContext.TreeSupport(Evidence.BUILT_FRONTAGE,sources,"",
                "Plants a short row on a clear verge along a continuous row of houses.",
                a,b,shift,11,a+3,List.of(),sources.size());
    }

    private static boolean nearCoastline(NeighbourhoodInput input, Geometry geometry, double distance) {
        return input.near(geometry,distance).stream().anyMatch(f -> f.get("natural").equals("coastline")
                && f.geometry.distance(geometry) < distance);
    }

    private static boolean outsidePrivateGround(NeighbourhoodInput input, Geometry geometry) {
        return input.near(geometry,0).stream().noneMatch(f -> privateGround(f) && geometry.intersects(f.geometry));
    }

    private static boolean approachesAccess(NeighbourhoodInput input, Geometry geometry, List<Geometry> reserved) {
        return reserved.stream().anyMatch(path -> path.distance(geometry) < 1.5)
                || input.near(geometry,2).stream().anyMatch(f -> f.has("entrance") && f.geometry.distance(geometry) < 2);
    }

    private static boolean extendsPattern(NeighbourhoodInput input, Street street, boolean left, double shift,
            double distance, PlantingContext.TreeSupport support, Set<Feature> corridor) {
        double nearest = support.mappedPositions.stream().min(Comparator.comparingDouble(d -> Math.abs(d-distance))).orElseThrow();
        if (Math.abs(nearest-distance) > support.spacing*2.25) return false;
        Geometry between = offset(street.line,Math.min(nearest,distance),Math.max(nearest,distance),(left ? 1 : -1)*shift);
        Set<Feature> allowed = new HashSet<>(corridor);
        for (PrimitiveId id : support.sources) allowed.add(input.byId.get(id));
        return clear(input,between,.7,allowed,false);
    }

    private static List<Output> continuousTrees(List<Output> samples, double spacing, List<Geometry> mapped) {
        List<Output> best = new ArrayList<>(), run = new ArrayList<>();
        for (Output sample : samples) {
            if (!run.isEmpty() && sample.geometry.distance(run.get(run.size()-1).geometry) > spacing*2.05
                    && mapped.stream().noneMatch(tree -> tree.distance(sample.geometry) <= spacing*1.15
                        && tree.distance(run.get(run.size()-1).geometry) <= spacing*1.15)) run.clear();
            run.add(sample);
            if (run.size() > best.size()) best = new ArrayList<>(run);
        }
        return best;
    }

    static Geometry treeFootprint(List<Output> trees) {
        if (trees.size() == 1) return trees.get(0).geometry;
        return GF.createLineString(trees.stream().map(t -> t.geometry.getCoordinate()).toArray(Coordinate[]::new));
    }

    private static LineString offset(LineString line, double start, double end, double distance) {
        List<Coordinate> points = new ArrayList<>();
        points.add(offsetPoint(line, start, distance));
        double along = 0;
        Coordinate[] cs = line.getCoordinates();
        for (int i = 1; i < cs.length; i++) {
            along += cs[i-1].distance(cs[i]);
            if (along > start && along < end) points.add(offsetPoint(line, along, distance));
        }
        points.add(offsetPoint(line, end, distance));
        return GF.createLineString(points.toArray(new Coordinate[0]));
    }

    private static Coordinate offsetPoint(LineString line, double along, double offset) {
        LengthIndexedLine indexed = new LengthIndexedLine(line);
        Coordinate middle = indexed.extractPoint(along);
        Coordinate a = indexed.extractPoint(Math.max(0, along - .4)), b = indexed.extractPoint(Math.min(line.getLength(), along + .4));
        double length = a.distance(b);
        if (length < .001) return middle;
        return new Coordinate(middle.x - (b.y - a.y) * offset / length, middle.y + (b.x - a.x) * offset / length);
    }

    private static void roadTags(NeighbourhoodInput input, Feature way, boolean left, boolean parking,
            Map<String,Edit> edits, Map<String,List<Feature>> homes, StreetNetwork network, List<Group> groups) {
        LineString line = (LineString) way.geometry;
        String side = side(left), key = (parking ? "parking/" : "sidewalk/") + way.key + "/" + side;
        Edit edit = edits.getOrDefault(key, new Edit());
        String label = way.get("name").isBlank() ? "Unnamed street" : way.get("name");
        String treatment = edit.treatment;
        Category category = parking ? Category.PARKING : Category.SIDEWALKS;
        String tag = (parking ? "parking:" : "sidewalk:") + side;
        String suffix = parking ? " curb parking" : " sidewalk";
        boolean explicit = treatment != null;
        int first = 0, last = way.nodes.size() - 1;
        Coordinate[] coordinates = line.getCoordinates();
        if (edit.points.size() >= 2) {
            int a = nearestVertex(coordinates, NeighbourhoodInput.local(input.frame, edit.points.get(0)));
            int b = nearestVertex(coordinates, NeighbourhoodInput.local(input.frame, edit.points.get(edit.points.size()-1)));
            first = Math.min(a,b);
            last = Math.max(a,b);
        } else if (!input.inside(line)) {
            int best = 0, run = 0;
            for (int i = 1; i < coordinates.length; i++) {
                LineString segment = GF.createLineString(new Coordinate[]{coordinates[i-1],coordinates[i]});
                run = input.inside(segment) ? run + 1 : 0;
                if (run > best) {
                    best = run;
                    first = i - run;
                    last = i;
                }
            }
            if (best == 0) { first = 0; last = 0; }
        }
        boolean partial = first > 0 || last < way.nodes.size()-1;
        LineString section = first < last ? GF.createLineString(Arrays.copyOfRange(coordinates,first,last+1)) : line;
        double width = way.halfWidth();
        double depth = parking ? ("perpendicular".equals(treatment) ? 5.2 : "angled".equals(treatment) ? 4.5 : 2.4) : 1.35;
        LineString margin = offset(section, 0, section.getLength(), (left ? 1 : -1) * (width + depth * .54));
        boolean walkDemand = false;
        for (Street s : network.near(section, 0)) if (s.ways.contains(way)) {
            long count = homes.getOrDefault(s.key, List.of()).stream().filter(h -> {
                Projection p = new Projection(line, h.geometry.getInteriorPoint().getCoordinate());
                return p.left == left && p.setback < 32 && h.geometry.distance(section) < 31;
            }).count();
            walkDemand = count >= 3;
        }
        boolean requested = edits.containsKey(key);
        Map<Feature,List<Geometry>> junctions = new HashMap<>();
        List<Coordinate> walkingLinks = parking || first == last ? List.of()
                : sidewalkLinks(input,way,left,section,margin,first,junctions);
        boolean walkingSupport = walkingLinks.size() >= 2 || walkDemand && !walkingLinks.isEmpty();
        if (!requested) {
            if (parking && (!walkDemand || !Double.isFinite(way.mappedWidth())
                    || !input.inside(margin) || !clear(input,margin,depth*.48,Set.of(way),false))) return;
            if (!parking && !walkingSupport) return;
        }
        String reason = null;
        Map<String,String> tags = new LinkedHashMap<>();
        if (first == last || !input.inside(section)) reason = "Pick two distinct road vertices whose interval lies inside the area.";
        else if (partial && way.complexRelation && !"separate".equals(treatment))
            reason = "The split touches an incomplete or ambiguous relation. Resolve the relation first.";
        else if (partial && line.isClosed() && !"separate".equals(treatment))
            reason = "A closed way needs an explicit split in JOSM before assigning this interval.";
        else if (parking && (way.has("parking:lane:" + side) || way.has("parking:lane:both")))
            reason = "An existing parking lane uses a different tag profile.";
        else if (parking && way.get("highway").equals("pedestrian"))
            reason = "The selected way is mapped for pedestrians.";
        else if (!explicit && parking) reason = "Choose a parking orientation and review its width and access.";
        else if (!parking && explicitAbsence(way,left) && !explicit)
            reason = "A sidewalk is explicitly absent or mapped separately.";
        else if (!parking && (way.get(tag).equals("separate") || !way.has(tag)
                && (way.get("sidewalk:both").equals("separate") || way.get("sidewalk").equals("separate"))))
            reason = "A separately mapped sidewalk already serves this side.";
        else if (!parking && !explicit && sidewalk(way, left)) return;
        else if (!parking && !explicit && !walkingSupport)
            reason = "This side needs a mapped walking connection. Use Set sidewalk to propose it explicitly.";
        else if (parking && ! "remove".equals(treatment) && width * 2 < (depth > 3 ? 6.2 : 4.8))
            reason = "The carriageway does not support the required manoeuvring aisle.";
        else if (!"remove".equals(treatment) && !input.inside(margin))
            reason = "The selected side extends outside the working area.";
        else if (!Set.of("remove","separate").contains(treatment == null ? "" : treatment)
                && !clear(input,margin,depth*.48,Set.of(way),!parking,junctions))
            reason = "Clearance is inadequate along this side. Pick a shorter interval around the obstacle.";
        if (reason == null && "separate".equals(treatment)) {
            Group diverging = separateSidewalk(input,way,section,margin,left,key,label);
            groups.add(diverging);
            return;
        }
        if (reason == null) {
            if (parking) {
                String opposite = side(!left);
                for (String suffixKey : List.of("",":orientation")) {
                    String both = "parking:both"+suffixKey;
                    if (!way.has(both)) continue;
                    tags.put(both,"");
                    String oppositeKey = "parking:"+opposite+suffixKey;
                    if (!way.has(oppositeKey)) tags.put(oppositeKey,way.get(both));
                }
                tags.put(tag, "remove".equals(treatment) ? "no" : "lane");
                tags.put(tag + ":orientation", "remove".equals(treatment) ? "" : treatment);
            } else {
                String broad = way.get("sidewalk");
                String value = "remove".equals(treatment) ? "no" : "yes";
                String opposite = left ? "right" : "left";
                if (!broad.isEmpty() && !way.has("sidewalk:" + opposite)
                        && Set.of("both", "left", "right", "no", "none", "separate").contains(broad)) {
                    tags.put("sidewalk", "");
                    tags.put("sidewalk:" + opposite, broad.equals("separate") ? "separate"
                            : broad.equals("both") || broad.equals(opposite) ? "yes" : "no");
                }
                tags.put(tag, value);
            }
            if (tags.entrySet().stream().allMatch(e -> way.get(e.getKey()).equals(e.getValue()))) return;
        }
        String widthNote = " Width used " + Math.round(width * 20) / 10.0 + " m" + (Double.isFinite(way.mappedWidth()) ? "." : " (inferred).");
        List<Output> outputs = reason == null ? List.of(new Output(section, tags, way.id, first, last,
                (partial ? "Split way and set side tags on " : "Set side tags on ") + side)) : List.of();
        boolean suggested = parking && !explicit && reason != null && reason.startsWith("Choose");
        groups.add(new Group(key, label + " · way " + way.id.getUniqueId(), side + suffix,
                (reason == null ? (partial ? "Splits at the displayed road vertices. " : "")
                        + (!parking && !explicit ? "Connects to the mapped walking network on this side." : "Side is relative to the mapped way direction.")
                        : reason) + widthNote, category, margin, outputs, reason == null && (!parking || explicit),
                reason != null && !suggested, List.of()));
    }

    private static List<Coordinate> sidewalkLinks(NeighbourhoodInput input, Feature way, boolean left, LineString section,
            LineString verge, int first, Map<Feature,List<Geometry>> junctions) {
        List<Coordinate> links = new ArrayList<>();
        LengthIndexedLine centre = new LengthIndexedLine(section), edge = new LengthIndexedLine(verge);
        Coordinate[] vertices = section.getCoordinates();
        Map<PrimitiveId,Integer> sharedNodes = new HashMap<>();
        for (int i = 0; i < vertices.length; i++) sharedNodes.putIfAbsent(way.nodes.get(first+i),i);
        for (Feature f : input.near(verge,12)) {
            NeighbourhoodInput.checkCancelled();
            if (f == way || !f.surface()) continue;
            double end = f.geometry.getLength();
            if (!(f.geometry instanceof LineString) || end < .1) continue;
            LengthIndexedLine route = new LengthIndexedLine(f.geometry);
            if (f.road()) {
                for (int i = 0; i < f.nodes.size(); i++) {
                    Integer shared = sharedNodes.get(f.nodes.get(i));
                    if (shared == null) continue;
                    Coordinate meeting = vertices[shared];
                    junctions.computeIfAbsent(f,k -> new ArrayList<>()).add(GF.createPoint(meeting)
                            .buffer(way.halfWidth()+f.halfWidth()+1.5));
                    if (!f.publicAccess() || shared != 0 && shared != vertices.length-1
                            || i != 0 && i != f.nodes.size()-1) continue;
                    double here = shared == 0 ? 0 : section.getLength();
                    double there = i == 0 ? 0 : end;
                    double localStep = Math.min(2,section.getLength());
                    double otherStep = Math.min(2,end);
                    Coordinate intoSection = centre.extractPoint(shared == 0 ? localStep : here-localStep);
                    Coordinate intoOther = route.extractPoint(i == 0 ? otherStep : end-otherStep);
                    double length = meeting.distance(intoSection)*meeting.distance(intoOther);
                    double dot = (intoSection.x-meeting.x)*(intoOther.x-meeting.x)
                            + (intoSection.y-meeting.y)*(intoOther.y-meeting.y);
                    if (length <= .01 || dot > -length*.6) continue;
                    boolean neighbourLeft = left == (shared == 0 ? i != 0 : i == 0);
                    if (sidewalk(f,neighbourLeft)) {
                        Coordinate at = offsetPoint((LineString)f.geometry,there,(neighbourLeft ? 1 : -1)*(f.halfWidth()+.73));
                        if (verge.distance(GF.createPoint(at)) <= 3)
                            addWalkingLink(links,edge.extractPoint(edge.project(at)));
                    }
                }
            }
            if (!f.path() || !f.publicAccess() || f.get("foot").equals("no")) continue;
            for (boolean start : new boolean[]{true,false}) {
                Coordinate endpoint = route.extractPoint(start ? 0 : end);
                boolean shared = sharedNodes.containsKey(f.nodes.get(start ? 0 : f.nodes.size()-1));
                Coordinate comingFrom = route.extractPoint(start ? Math.min(4,end*.75) : end-Math.min(4,end*.75));
                Projection approach = new Projection(section,comingFrom);
                Coordinate join = edge.extractPoint(edge.project(endpoint));
                if (approach.left != left || approach.setback < way.halfWidth()-.3
                        || endpoint.distance(join) > (shared ? way.halfWidth()+1.4 : 1.1)) continue;
                LineString gap = GF.createLineString(new Coordinate[]{endpoint,join});
                if (!clear(input,gap,.2,Set.of(f,way),true)) continue;
                Coordinate inward = route.extractPoint(start ? Math.min(6,end) : Math.max(0,end-6));
                if (verge.distance(GF.createPoint(inward)) < .85 && inward.distance(join) > 2) continue;
                addWalkingLink(links,join);
                junctions.computeIfAbsent(f,k -> new ArrayList<>()).add(GF.createPoint(join).buffer(1.6));
            }
        }
        return links;
    }

    private static void addWalkingLink(List<Coordinate> links, Coordinate link) {
        if (links.stream().noneMatch(existing -> existing.distance(link) < 7)) links.add(link);
    }

    private static Group separateSidewalk(NeighbourhoodInput input, Feature road, LineString section, LineString verge,
            boolean left, String key, String label) {
        Coordinate start = verge.getCoordinateN(0), end = verge.getCoordinateN(verge.getNumPoints()-1);
        Anchor a = nearbyPath(input,start,12), b = nearbyPath(input,end,12);
        LineString geometry = verge;
        String issue = null;
        if (a == null || b == null || a.way.equals(b.way)) issue = "A separate sidewalk needs two usable connections to the walking network.";
        else {
            List<Coordinate> points = new ArrayList<>();
            points.add(a.location);
            for (Coordinate point : verge.getCoordinates()) if (point.distance(points.get(points.size()-1)) > .1
                    && point.distance(b.location) > .1) points.add(point);
            points.add(b.location);
            geometry = GF.createLineString(points.toArray(new Coordinate[0]));
            Set<Feature> ignored = Set.of(road,input.byId.get(a.way),input.byId.get(b.way));
            if (!geometry.isSimple() || !input.inside(geometry) || !clear(input,geometry,.65,ignored,true)
                    || geometry.crosses(section) || overlapsRoute(geometry,input.byId.get(a.way))
                    || overlapsRoute(geometry,input.byId.get(b.way)))
                issue = "The sidewalk alignment conflicts with a crossing, a building or a mapped path.";
        }
        List<Output> outputs = issue == null ? List.of(new Output(geometry,Map.of("highway","footway","footway","sidewalk"),
                Map.of(0,a,geometry.getNumPoints()-1,b),"Separate connected sidewalk")) : List.of();
        return new Group(key,label + " · way " + road.id.getUniqueId(),side(left)+" separate sidewalk",
                issue == null ? "Separate footway with distinct mapped connections at both ends." : issue,
                Category.SIDEWALKS,geometry,outputs,issue == null,issue != null,List.of());
    }

    private static Anchor nearbyPath(NeighbourhoodInput input, Coordinate point, double limit) {
        Anchor nearest = null;
        for (Feature f : input.near(GF.createPoint(point),limit)) {
            if (!f.path() || !f.surface() || !f.publicAccess()) continue;
            Anchor a = anchor(f,point);
            if (a.location.distance(point) < limit) {
                nearest = a;
                limit = a.location.distance(point);
            }
        }
        return nearest;
    }

    private static boolean sidewalk(Feature f, boolean left) {
        String specific = f.get("sidewalk:" + side(left));
        if (specific.isEmpty()) specific = f.get("sidewalk:both");
        if (!specific.isEmpty()) return specific.equals("yes");
        return Set.of("yes","both",side(left)).contains(f.get("sidewalk"));
    }

    private static boolean explicitAbsence(Feature f, boolean left) {
        String specific = f.get("sidewalk:" + side(left));
        if (specific.isEmpty()) specific = f.get("sidewalk:both");
        return Set.of("no","separate").contains(specific) || specific.isEmpty() && Set.of("no","none","separate",side(!left)).contains(f.get("sidewalk"));
    }

    static String side(boolean left) { return left ? "left" : "right"; }

    private static int nearestVertex(Coordinate[] points, Coordinate target) {
        int best = 0;
        for (int i = 1; i < points.length; i++) if (points[i].distance(target) < points[best].distance(target)) best = i;
        return best;
    }

    private static LineString localLine(NeighbourhoodInput input, List<LatLon> points) {
        return GF.createLineString(points.stream().map(p -> NeighbourhoodInput.local(input.frame,p)).toArray(Coordinate[]::new));
    }

    private static boolean clear(NeighbourhoodInput input, Geometry geometry, double clearance,
            Set<Feature> ignored, boolean allowDriveway) {
        return clear(input,geometry,clearance,ignored,allowDriveway,Map.of());
    }

    private static boolean clear(NeighbourhoodInput input, Geometry geometry, double clearance,
            Set<Feature> ignored, boolean allowDriveway, Map<Feature,List<Geometry>> junctions) {
        for (Feature f : input.near(geometry, Math.max(clearance, 15))) {
            if (ignored.contains(f)) continue;
            Geometry checked = geometry;
            for (Geometry junction : junctions.getOrDefault(f,List.of())) checked = difference(checked,junction);
            if (checked.isEmpty()) continue;
            double distance = checked.distance(f.geometry);
            if (f.uncertain && distance < clearance) return false;
            if (f.road() && f.surface() && !(allowDriveway && f.get("highway").equals("service")) && distance < f.halfWidth() + clearance)
                return false;
            if (obstacle(f) && distance < clearance) return false;
        }
        return true;
    }

    private static boolean obstacle(Feature f) {
        return f.uncertain || f.building() || f.has("building:part") || (f.has("barrier") || f.has("railway") || f.has("waterway") || f.has("entrance"))
                || Set.of("water","wetland","tree","tree_row","wood").contains(f.get("natural"))
                || Set.of("parking","grave_yard").contains(f.get("amenity"))
                || Set.of("pitch","playground","swimming_pool").contains(f.get("leisure"))
                || Set.of("railway","construction","reservoir","forest","industrial").contains(f.get("landuse"))
                || f.path() && f.surface()
                || Set.of("crossing","street_lamp").contains(f.get("highway"))
                || Set.of("utility_pole","manhole").contains(f.get("man_made"));
    }

    private static boolean privateGround(Feature f) {
        return f.geometry.getDimension() == 2 && (!f.publicAccess() || Set.of("farmyard","allotments","industrial").contains(f.get("landuse"))
                || f.get("leisure").equals("garden") && !Set.of("yes","permissive").contains(f.get("access")));
    }

    private static boolean throughYard(NeighbourhoodInput input, Geometry line, Set<Feature> ignored) {
        for (Feature f : input.near(line, 11)) if (!ignored.contains(f)) {
            if (privateGround(f) && line.intersects(f.geometry)) return true;
            if (residential(f) && line.distance(f.geometry) < 10) return true;
        }
        return false;
    }

    private static void connections(NeighbourhoodInput input, Map<String,Edit> edits, List<Group> groups, List<Geometry> reserved) {
        List<Feature> routes = input.near(input.mask, 50).stream().filter(f -> route(f) && f.publicAccess() && f.surface())
                .collect(Collectors.toList());
        Map<PrimitiveId,Integer> uses = new HashMap<>();
        Map<PrimitiveId,List<Step>> graph = new HashMap<>();
        for (Feature f : routes) {
            for (PrimitiveId node : new HashSet<>(f.nodes)) uses.merge(node,1,Integer::sum);
            Coordinate[] points = f.geometry.getCoordinates();
            for (int i = 1; i < points.length; i++) {
                PrimitiveId a = f.nodes.get(i-1), b = f.nodes.get(i);
                double length = points[i-1].distance(points[i]);
                graph.computeIfAbsent(a,k -> new ArrayList<>()).add(new Step(b,length));
                graph.computeIfAbsent(b,k -> new ArrayList<>()).add(new Step(a,length));
            }
        }
        for (Feature from : routes) {
            if (!from.path() && (!Set.of("living_street","residential","unclassified").contains(from.get("highway"))
                    || from.get("foot").equals("no"))) continue;
            NeighbourhoodInput.checkCancelled();
            Coordinate[] coords = from.geometry.getCoordinates();
            for (int i : new int[]{0,coords.length-1}) {
                if (uses.getOrDefault(from.nodes.get(i),0) != 1) continue;
                Point p = GF.createPoint(coords[i]);
                if (!input.inside(p)) continue;
                String key = "link/" + from.key + "/" + from.nodes.get(i).getUniqueId();
                Edit edit = edits.getOrDefault(key, new Edit());
                Feature to = null;
                Anchor finish = null;
                double best = 36;
                Point search = edit.points.isEmpty() ? p : GF.createPoint(NeighbourhoodInput.local(input.frame, edit.points.get(edit.points.size()-1)));
                for (Feature f : input.near(search, best)) {
                    if (f == from || !f.surface() || !f.publicAccess() || !route(f)) continue;
                    if (from.key.compareTo(f.key) > 0 && f.path() && f.nodes.size() >= 2
                            && (f.geometry.getCoordinate().distance(p.getCoordinate()) < 1
                                || f.geometry.getCoordinates()[f.nodes.size()-1].distance(p.getCoordinate()) < 1)) continue;
                    Anchor target = anchor(f, search.getCoordinate());
                    double distance = target.location.distance(search.getCoordinate());
                    double gap = target.location.distance(p.getCoordinate());
                    if (distance < best && gap >= 2 && gap <= 42) { best = distance; to = f; finish = target; }
                }
                if (to == null) continue;
                if (edit.points.isEmpty() && to.path() && from.key.compareTo(to.key) > 0 && finish.node != null
                        && uses.getOrDefault(finish.node,0) == 1
                        && (finish.node.equals(to.nodes.get(0)) || finish.node.equals(to.nodes.get(to.nodes.size()-1)))) continue;
                Anchor start = new Anchor(from.id, from.nodes.get(i), Math.max(0,i-1), coords[i]);
                List<Coordinate> points = new ArrayList<>();
                points.add(start.location);
                if (edit.points.size() >= 2) points.add(NeighbourhoodInput.local(input.frame,edit.points.get(0)));
                points.add(finish.location);
                LineString line = GF.createLineString(points.toArray(new Coordinate[0]));
                Set<Feature> ignored = Set.of(from,to);
                boolean savesDetour = !nearbyDetour(graph,start,finish,to,line.getLength() + 15);
                boolean can = savesDetour && line.isSimple() && input.inside(line) && clear(input,line,.7,ignored,false)
                        && !throughYard(input,line,ignored) && !overlapsRoute(line,from) && !overlapsRoute(line,to)
                        && reserved.stream().noneMatch(r -> r.crosses(line) || r.overlaps(line));
                List<Output> output = can ? List.of(new Output(line, Map.of("highway","footway"),
                        Map.of(0,start,points.size()-1,finish), "Connected footway")) : List.of();
                if (can) reserved.add(line);
                groups.add(new Group(key, from.get("name").isEmpty() ? "Path connections" : from.get("name"),
                        "Connect a path end to " + (to.get("name").isEmpty() ? "a public route" : to.get("name")),
                        can ? "Joins the existing ways at the marked endpoints. Review access and the saved detour."
                            : !savesDetour ? "An existing connection already serves this link."
                                : "No clear public passage through the mask. Check buildings, private yards and barriers.",
                        Category.CONNECTIONS,line,output,false,!can,List.of()));
            }
        }
    }

    private static final class Step {
        final PrimitiveId node;
        final double distance;
        Step(PrimitiveId node, double distance) { this.node = node; this.distance = distance; }
    }

    private static boolean nearbyDetour(Map<PrimitiveId,List<Step>> graph, Anchor start, Anchor end, Feature route, double limit) {
        Map<PrimitiveId,Double> stops = new HashMap<>();
        if (end.node != null) stops.put(end.node,0.0);
        else {
            Coordinate[] c = route.geometry.getCoordinates();
            stops.put(route.nodes.get(end.segment),c[end.segment].distance(end.location));
            stops.put(route.nodes.get(end.segment+1),c[end.segment+1].distance(end.location));
        }
        PriorityQueue<Step> queue = new PriorityQueue<>(Comparator.comparingDouble(s -> s.distance));
        Set<PrimitiveId> visited = new HashSet<>();
        queue.add(new Step(start.node,0));
        while (!queue.isEmpty()) {
            Step step = queue.remove();
            if (step.distance > limit) break;
            if (!visited.add(step.node)) continue;
            if (step.distance + stops.getOrDefault(step.node,Double.POSITIVE_INFINITY) <= limit) return true;
            for (Step next : graph.getOrDefault(step.node,List.of()))
                if (!visited.contains(next.node)) queue.add(new Step(next.node,step.distance+next.distance));
        }
        return false;
    }

    private static boolean route(Feature f) {
        return f.path() || f.road() && Set.of("residential","living_street","unclassified","service","pedestrian").contains(f.get("highway"));
    }

    private static boolean overlapsRoute(LineString link, Feature existing) {
        Geometry overlap = intersection(link, existing.geometry.buffer(.12));
        return overlap.getLength() > .4;
    }

    static Anchor anchor(Feature feature, Coordinate point) {
        Coordinate[] coords = feature.geometry.getCoordinates();
        double best = Double.POSITIVE_INFINITY;
        Coordinate projected = coords[0];
        int segment = 0;
        for (int i = 1; i < coords.length; i++) {
            Coordinate candidate = new LineSegment(coords[i-1],coords[i]).closestPoint(point);
            if (candidate.distance(point) < best) {
                best = candidate.distance(point);
                projected = candidate;
                segment = i-1;
            }
        }
        PrimitiveId node = null;
        if (projected.distance(coords[segment]) < .25) {
            node = feature.nodes.get(segment);
            projected = coords[segment];
        } else if (projected.distance(coords[segment+1]) < .25) {
            node = feature.nodes.get(segment+1);
            projected = coords[segment+1];
        }
        return new Anchor(feature.id, node, segment, projected);
    }

    private static void sites(NeighbourhoodInput input, Settings settings, Map<String,Edit> edits, List<Group> groups, List<Geometry> reserved) {
        List<Site> options = new ArrayList<>();
        for (Feature f : input.near(input.mask, 180)) {
            NeighbourhoodInput.checkCancelled();
            if (f.uncertain) continue;
            if (Set.of("school","kindergarten","community_centre","townhall","college").contains(f.get("amenity"))
                    && f.geometry.getDimension() == 2 && f.geometry.intersects(input.mask)) {
                institution(input, f, settings, edits, groups, reserved);
            }
            if (f.geometry.getDimension() != 2 || !Set.of("grass","greenfield","recreation_ground","village_green","brownfield").contains(f.get("landuse"))
                    || !f.publicAccess() || !input.inside(f.geometry) || f.geometry.getArea() < 180 || f.geometry.getArea() > 9000) continue;
            if (input.near(f.geometry, 130).stream().anyMatch(e -> e != f && comparableFacility(e) && e.geometry.distance(f.geometry) < 120)) continue;
            List<Feature> occupants = input.near(f.geometry, 1);
            Site site = candidate(input, "site/" + f.key, f.geometry, f, occupants);
            if (site != null) options.add(site);
        }
        // A mapped public path end can establish access to otherwise unclassified interior space.
        for (Feature path : input.near(input.mask, 20)) {
            if (!path.path() || !path.surface() || !path.publicAccess()) continue;
            Coordinate[] cs = path.geometry.getCoordinates();
            for (int i : new int[]{0,cs.length-1}) {
                Coordinate end = cs[i], inward = cs[i == 0 ? 1 : cs.length-2];
                double len = end.distance(inward);
                if (len < 1) continue;
                double dx = (end.x-inward.x)/len, dy = (end.y-inward.y)/len;
                Coordinate center = new Coordinate(end.x + dx*15, end.y + dy*15);
                Point point = GF.createPoint(center);
                Geometry sketch = openPocket(input,point.buffer(12,2),Set.of(path));
                if (sketch.isEmpty() || throughYard(input,sketch,Set.of(path))) continue;
                if (input.near(sketch,125).stream().anyMatch(f -> (comparableFacility(f) || f.has("landuse")
                        && !Set.of("residential","grass","greenfield","village_green").contains(f.get("landuse")))
                        && f.geometry.distance(sketch) < (comparableFacility(f) ? 120 : 1))) continue;
                long houses = input.near(sketch,90).stream().filter(f -> residential(f) && f.geometry.distance(sketch) < 85).count();
                if (houses < 3) continue;
                Site site = new Site("site/" + path.key + "/" + path.nodes.get(i).getUniqueId(),
                        "Open interior",sketch,new Anchor(path.id,path.nodes.get(i),Math.max(0,i-1),end),null,houses);
                if (usableSite(input,site)) options.add(site);
            }
        }
        options.sort(Comparator.comparing((Site s) -> !edits.containsKey(s.key))
                .thenComparingDouble(s -> -s.score).thenComparing(s -> s.key));
        int shown = 0;
        List<Geometry> shownAreas = new ArrayList<>();
        for (Site site : options) {
            if (!edits.containsKey(site.key)
                    && (shown >= settings.siteCap || shownAreas.stream().anyMatch(g -> g.distance(site.area) < 30))) continue;
            shown++;
            shownAreas.add(site.area);
            site(input, site, false, settings, edits, groups, reserved);
        }
    }

    private static boolean comparableFacility(Feature f) {
        return Set.of("park","playground","recreation_ground").contains(f.get("leisure"))
                || f.get("landuse").equals("recreation_ground");
    }

    private static Site candidate(NeighbourhoodInput input, String key, Geometry area, Feature source, List<Feature> occupants) {
        Geometry insetArea = inset(area,2);
        if (insetArea.isEmpty() || insetArea.getArea() < 140) return null;
        List<Anchor> accesses = new ArrayList<>();
        Geometry boundary = area.getBoundary();
        for (Feature entrance : input.near(boundary,4)) {
            NeighbourhoodInput.checkCancelled();
            if (!(entrance.geometry instanceof Point) || !entrance.publicAccess()
                    || !(Set.of("yes","main").contains(entrance.get("entrance")) || entrance.get("barrier").equals("gate"))
                    || entrance.geometry.distance(boundary) > 3) continue;
            Anchor access = nearbyAccess(input,entrance.geometry.getCoordinate(),4);
            if (access != null) accesses.add(access);
        }
        for (Feature path : occupants) {
            if (!path.path() || !path.surface() || !path.publicAccess()) continue;
            for (Coordinate point : List.of(path.geometry.getCoordinate(),path.geometry.getCoordinates()[path.nodes.size()-1]))
                if (GF.createPoint(point).distance(boundary) < 4) accesses.add(anchor(path,point));
        }
        if (accesses.isEmpty()) return null;
        boolean institution = key.startsWith("yard/");
        long households = input.near(area,100).stream().filter(f -> residential(f) && f.geometry.distance(area) < 90).count();
        if (!institution && households < 3 && input.near(area,40).stream().noneMatch(f -> f.path()
                && f.publicAccess() && f.surface() && f.geometry.distance(area) < 35)) return null;
        String name = source == null || source.get("name").isBlank() ? "Open land" : source.get("name");
        for (Anchor access : accesses) {
            NeighbourhoodInput.checkCancelled();
            Geometry usable = institution ? insetArea : openPocket(input,insetArea,entranceContext(input,source,access));
            if (usable.isEmpty()) continue;
            Site site = new Site(key,name,usable,access,source,households+Math.min(usable.getArea(),1000)/500);
            if (institution || usableSite(input,site)) return site;
        }
        return null;
    }

    private static Geometry openPocket(NeighbourhoodInput input, Geometry space, Set<Feature> ignored) {
        List<Geometry> obstacles = new ArrayList<>();
        for (Feature f : input.near(space,15)) {
            NeighbourhoodInput.checkCancelled();
            if (ignored.contains(f)) continue;
            if (privateGround(f) || obstacle(f) || f.road() && f.surface()) {
                double clearance = f.road() ? f.halfWidth()+1.6 : f.building() ? 4 : 1.6;
                if (f.geometry.distance(space) < clearance) obstacles.add(f.geometry.buffer(clearance));
            }
        }
        Geometry available = difference(intersection(space,input.mask),union(obstacles));
        return polygons(available).stream().filter(p -> p.getArea() >= 140 && width(p) >= 8)
                .max(Comparator.comparingDouble(Geometry::getArea)).map(Geometry.class::cast).orElse(empty());
    }

    private static boolean usableSite(NeighbourhoodInput input, Site site) {
        return entranceLink(input,site.area,site.access,site.source,false,List.of()) != null;
    }

    private static Set<Feature> entranceContext(NeighbourhoodInput input, Feature source, Anchor access) {
        Set<Feature> ignored = new HashSet<>();
        if (source != null && !source.building()) ignored.add(source);
        if (access == null) return ignored;
        Feature way = input.byId.get(access.way);
        if (way != null) ignored.add(way);
        Point point = GF.createPoint(access.location);
        for (Feature f : input.near(point,1)) if (f.geometry instanceof Point && f.publicAccess()
                && (f.has("entrance") || f.get("barrier").equals("gate")) && point.distance(f.geometry) < 1) ignored.add(f);
        return ignored;
    }

    private static LineString entranceLink(NeighbourhoodInput input, Geometry area, Anchor access, Feature source,
            boolean institution, List<Geometry> reserved) {
        if (access == null || area.isEmpty()) return null;
        Feature way = input.byId.get(access.way);
        Set<Feature> ignored = entranceContext(input,source,access);
        Coordinate edge = DistanceOp.nearestPoints(area.getBoundary(),GF.createPoint(access.location))[0];
        Coordinate inside = new LineSegment(edge,area.getInteriorPoint().getCoordinate()).pointAlong(.35);
        LineString link = access.location.distance(edge) < .2
                ? GF.createLineString(new Coordinate[]{access.location,inside})
                : GF.createLineString(new Coordinate[]{access.location,edge,inside});
        if (link.getLength() < .5 || link.getLength() > 36 || !input.inside(link) || !area.covers(link.getEndPoint())
                || !clear(input,link,.65,ignored,false) || !institution && throughYard(input,link,ignored)
                || way != null && overlapsRoute(link,way)
                || reserved.stream().anyMatch(r -> r.crosses(link) || r.overlaps(link))) return null;
        return link;
    }

    private static Anchor nearbyAccess(NeighbourhoodInput input, Coordinate point, double limit) {
        Point location = GF.createPoint(point);
        Anchor found = null;
        for (Feature f : input.near(location,limit)) if (route(f) && f.surface() && f.publicAccess()) {
            Anchor a = anchor(f,point);
            double gap = a.location.distance(point);
            if (gap <= limit) { limit = gap; found = a; }
        }
        return found;
    }

    private static void institution(NeighbourhoodInput input, Feature institution, Settings settings, Map<String,Edit> edits,
            List<Group> groups, List<Geometry> reserved) {
        if (institution.building() && input.near(institution.geometry,0).stream().anyMatch(f -> f != institution
                && f.get("amenity").equals(institution.get("amenity")) && f.geometry.getDimension() == 2 && f.geometry.covers(institution.geometry))) return;
        Geometry grounds = institution.building() ? institution.geometry.buffer(18).difference(institution.geometry.buffer(2))
                : inset(institution.geometry,2);
        grounds = intersection(grounds,input.mask);
        List<Geometry> obstacles = new ArrayList<>();
        if (input.near(grounds,0).stream().anyMatch(f -> f != institution && f.get("landuse").equals("grass")
                && f.geometry.getDimension() == 2 && institution.geometry.covers(f.geometry))) return;
        for (Feature f : input.near(grounds,6)) if (f != institution && (obstacle(f) || f.road()) && f.geometry.distance(grounds) < 6)
            obstacles.add(f.geometry.buffer(f.road() ? f.halfWidth()+1 : 1.6));
        grounds = difference(grounds,union(obstacles));
        Polygon yard = polygons(grounds).stream().max(Comparator.comparingDouble(Geometry::getArea)).orElse(null);
        String key = "yard/" + institution.key;
        if (yard == null || yard.getArea() < 85) {
            groups.add(new Group(key, institution.get("amenity"),"Institutional yard","No clear usable ground within the area.",
                    Category.INSTITUTIONS,institution.geometry,List.of(),false,true,List.of(Use.LEAVE_OPEN,Use.YARD)));
            return;
        }
        Anchor access = null;
        for (Feature f : input.near(institution.geometry,5)) if (f.geometry instanceof Point && f.has("entrance")
                && Set.of("main","yes").contains(f.get("entrance")) && f.geometry.distance(institution.geometry) < 5) {
            access = nearbyAccess(input,f.geometry.getCoordinate(),9);
            if (access != null) break;
        }
        if (access == null) {
            Site connected = candidate(input,key,institution.geometry,institution,input.near(institution.geometry,4));
            if (connected != null) access = connected.access;
        }
        String name = institution.get("name").isEmpty() ? institution.get("amenity") : institution.get("name");
        site(input,new Site(key,name,yard,access,institution,0),true,settings,edits,groups,reserved);
    }

    private static void serviceCourts(NeighbourhoodInput input, Settings settings, Map<String,Edit> edits,
            List<Group> groups, List<Geometry> reserved) {
        for (Feature drive : input.near(input.mask,15)) {
            if (!drive.road() || !drive.get("highway").equals("service") || !drive.surface() || !drive.publicAccess()
                    || Set.of("parking_aisle","drive-through","emergency_access").contains(drive.get("service"))) continue;
            NeighbourhoodInput.checkCancelled();
            Coordinate[] points = drive.geometry.getCoordinates();
            for (int n : new int[]{0,points.length-1}) {
                Coordinate end = points[n], previous = points[n == 0 ? 1 : n-1];
                if (end.distance(previous) < 2 || !input.inside(GF.createPoint(end))) continue;
                Point endpoint = GF.createPoint(end);
                if (input.near(endpoint,1).stream().anyMatch(f -> f != drive && f.road()
                        && f.surface() && f.geometry.distance(endpoint) < .8)) continue;
                double distance = end.distance(previous);
                Coordinate centre = new Coordinate(end.x+(end.x-previous.x)*13/distance,end.y+(end.y-previous.y)*13/distance);
                Geometry court = GF.createPoint(centre).buffer(10,2);
                if (!input.inside(court) || !clear(input,court,.8,Set.of(drive),false)) continue;
                long businesses = input.near(court,34).stream().filter(f -> f.building()
                        && (f.has("shop") || Set.of("commercial","retail","industrial","warehouse").contains(f.get("building")))
                        && f.geometry.distance(court) < 30).count();
                if (businesses < 2) continue;
                String key = "service/" + drive.key + "/" + drive.nodes.get(n).getUniqueId();
                Anchor access = new Anchor(drive.id,drive.nodes.get(n),Math.max(n-1,0),end);
                Site site = new Site(key,"Commercial frontage",court,access,null,businesses);
                site(input,site,false,settings,edits,groups,reserved);
            }
        }
    }

    private static void site(NeighbourhoodInput input, Site site, boolean institution, Settings settings, Map<String,Edit> edits,
            List<Group> groups, List<Geometry> reserved) {
        Edit edit = edits.getOrDefault(site.key,new Edit());
        boolean commercial = site.key.startsWith("service/");
        Category category = institution ? Category.INSTITUTIONS : commercial ? Category.PARKING : Category.SITES;
        List<Use> uses = institution ? List.of(Use.LEAVE_OPEN,Use.YARD,Use.COURT)
                : commercial ? List.of(Use.LEAVE_OPEN,Use.SERVICE,Use.PARKING) : List.of(Use.LEAVE_OPEN,Use.GREEN,Use.PLAY,Use.PARKING);
        Geometry area = site.area;
        Anchor access = site.access;
        String issue = null;
        if (edit.points.size() >= 3) try { area = NeighbourhoodInput.sketch(edit.points,input.frame); }
        catch (IllegalArgumentException ex) { issue = ex.getMessage(); }
        if (!edit.entrance.isEmpty()) access = nearbyAccess(input,NeighbourhoodInput.local(input.frame,edit.entrance.get(0)),12);
        String title = institution ? "Plain yard at " + site.name
                : commercial ? "Possible service court with mapped access" : "Possible green with mapped access";
        List<Output> outputs = new ArrayList<>();
        boolean confirmed = edit.use != null && edit.use != Use.LEAVE_OPEN;
        if (confirmed && issue == null) {
            Feature accessWay = access == null ? null : input.byId.get(access.way);
            Set<Feature> ignored = entranceContext(input,site.source,access);
            if (!area.isValid() || !input.inside(area) || area.getArea() < 80
                    || !clear(input,area,.65,ignored,false) || !institution && throughYard(input,area,ignored))
                issue = "The chosen layout overlaps mapped geometry or leaves the area.";
            else if (access == null || edit.hidden.contains("Entrance"))
                issue = "No entrance connects the layout to a mapped route.";
            else if ((edit.use == Use.PARKING || edit.use == Use.SERVICE) && (accessWay == null || !accessWay.road() || accessWay.halfWidth() < 2.5
                    || area.getArea() < 220 || polygons(area).stream().noneMatch(p -> width(p) >= 11)))
                issue = "A vehicle layout needs a usable entrance and at least 11 m across the manoeuvring area.";
            else if (edit.use == Use.COURT && (area.getArea() < 220 || polygons(area).stream().noneMatch(p -> width(p) >= 11)))
                issue = "The court needs a larger clear area.";
            else {
                LineString link = entranceLink(input,area,access,site.source,institution,reserved);
                Anchor second = edit.secondEntrance.isEmpty() || edit.hidden.contains("Second entrance") ? null
                        : nearbyAccess(input,NeighbourhoodInput.local(input.frame,edit.secondEntrance.get(0)),9);
                boolean secondRequested = !edit.secondEntrance.isEmpty() && !edit.hidden.contains("Second entrance");
                List<Geometry> firstReserved = new ArrayList<>(reserved);
                if (link != null) firstReserved.add(link);
                LineString secondLink = second == null || access.location.distance(second.location) < 8 ? null
                        : entranceLink(input,area,second,site.source,institution,firstReserved);
                if (link == null) {
                    issue = "No clear entrance connection fits this outline.";
                } else if (secondRequested && (secondLink == null || link.distance(secondLink) < 1.5)) {
                    issue = "The second entrance needs a distinct, clear connection to a mapped route.";
                } else {
                    Map<String,String> tags = new LinkedHashMap<>();
                    switch (edit.use) {
                        case PLAY: tags.put("leisure","playground"); break;
                        case GREEN: tags.put("leisure","park"); break;
                        case YARD: tags.put("landuse","grass"); break;
                        case PARKING: tags.put("amenity","parking"); break;
                        case COURT: tags.put("leisure","pitch"); break;
                        case SERVICE: tags.put("highway","service"); tags.put("area","yes"); break;
                        default: break;
                    }
                    if (edit.surface != null) tags.put("surface",edit.surface);
                    else if (edit.use == Use.PLAY) tags.put("surface","grass");
                    if (link.getNumPoints() == 3) area = insertBoundaryPoint(area,link.getCoordinateN(1));
                    if (secondLink != null && secondLink.getNumPoints() == 3)
                        area = insertBoundaryPoint(area,secondLink.getCoordinateN(1));
                    outputs.add(new Output(area,tags,"Site outline"));
                    Map<String,String> pathTags = new LinkedHashMap<>();
                    boolean vehicle = edit.use == Use.PARKING || edit.use == Use.SERVICE;
                    pathTags.put("highway",vehicle ? "service" : "footway");
                    if (edit.use == Use.PARKING) pathTags.put("service","parking_aisle");
                    outputs.add(new Output(link,pathTags,Map.of(0,access),"Entrance"));
                    reserved.add(link);
                    if (secondLink != null) {
                        outputs.add(new Output(secondLink,pathTags,Map.of(0,second),"Second entrance"));
                        reserved.add(secondLink);
                    }
                    if (settings.finished && !vehicle && edit.use != Use.COURT && !edit.hidden.contains("Tree")) {
                        Point tree = area.getInteriorPoint();
                        if (tree.distance(link) > 4 && (secondLink == null || tree.distance(secondLink) > 4)
                                && clear(input,tree,2,ignored,false))
                            outputs.add(new Output(tree,Map.of("natural","tree"),"Tree"));
                    }
                    title = edit.use + " · " + site.name;
                }
            }
        }
        String reason = issue != null ? issue : edit.use == Use.LEAVE_OPEN ? "Leave this ground open."
                : confirmed ? "Uses the marked entrance. Layout and entrance apply together."
                : access == null ? "Mapped institution. Pick a usable entrance before applying a yard."
                    : "Open ground with mapped access. Choose a use to make a layout eligible.";
        Group group = new Group(site.key,site.name,title,reason,category,area,outputs,confirmed && issue == null,issue != null,uses);
        groups.add(edit.use == Use.LEAVE_OPEN
                ? group.reviewed(area,outputs,reason,false,false,true,false) : group);
    }

    private static Geometry insertBoundaryPoint(Geometry area, Coordinate point) {
        if (!(area instanceof Polygon)) return area;
        Polygon p = (Polygon) area;
        Coordinate[] cs = p.getExteriorRing().getCoordinates();
        for (Coordinate c : cs) if (c.distance(point) < .03) return area;
        List<Coordinate> ring = new ArrayList<>();
        boolean inserted = false;
        for (int i = 0; i < cs.length; i++) {
            if (i > 0 && !inserted && new LineSegment(cs[i-1],cs[i]).distance(point) < .01) {
                ring.add(point);
                inserted = true;
            }
            ring.add(cs[i]);
        }
        LinearRing[] holes = new LinearRing[p.getNumInteriorRing()];
        for (int i = 0; i < holes.length; i++) holes[i] = p.getInteriorRingN(i);
        return inserted ? GF.createPolygon(GF.createLinearRing(ring.toArray(new Coordinate[0])),holes) : area;
    }

    private static Category category(String key) {
        if (key.startsWith("hedge/")) return Category.HEDGES;
        if (key.startsWith("trees/")) return Category.TREES;
        if (key.startsWith("sidewalk/")) return Category.SIDEWALKS;
        if (key.startsWith("parking/") || key.startsWith("service/")) return Category.PARKING;
        if (key.startsWith("link/")) return Category.CONNECTIONS;
        if (key.startsWith("yard/")) return Category.INSTITUTIONS;
        return Category.SITES;
    }
}
