package org.openstreetmap.josm.plugins.virestrom.neighbourhood;

import java.util.*;
import java.util.stream.Collectors;
import org.locationtech.jts.geom.Coordinate;
import org.openstreetmap.josm.command.Command;
import org.openstreetmap.josm.data.Preferences;
import org.openstreetmap.josm.data.UndoRedoHandler;
import org.openstreetmap.josm.data.coor.LatLon;
import org.openstreetmap.josm.data.osm.*;
import org.openstreetmap.josm.data.projection.ProjectionRegistry;
import org.openstreetmap.josm.data.projection.Projections;
import org.openstreetmap.josm.plugins.virestrom.buildings.LocalFrame;
import org.openstreetmap.josm.plugins.virestrom.neighbourhood.AddressPlanner.Scheme;
import org.openstreetmap.josm.plugins.virestrom.neighbourhood.AddressPlanner.Settings;
import org.openstreetmap.josm.plugins.virestrom.neighbourhood.ReviewPlan.*;
import org.openstreetmap.josm.spi.preferences.Config;

public final class NeighbourhoodChecks {
    private static final LocalFrame FRAME = new LocalFrame(47,8);
    private static int checks;

    public static void main(String[] args) {
        Config.setPreferencesInstance(new Preferences());
        ProjectionRegistry.setProjection(Projections.getProjectionByCode("EPSG:3857"));
        int exit = 1;
        try {
            masks();
            localGeometryWarnings();
            addressPresets();
            cropAndCorner();
            ambiguousStreets();
            details();
            sharedHedges();
            contextualPlanting();
            adaptivePlanting();
            hedgeContinuation();
            reservedTrees();
            protectedRoutesAndGrounds();
            walkingFrontages();
            splitAndConnect();
            drawParkingLot();
            fittedParkingOutline();
            drawStreetParking();
            drawTrees();
            System.out.println("Neighbourhood details and addressing: " + checks + " checks passed.");
            exit = 0;
        } catch (RuntimeException | AssertionError failure) {
            failure.printStackTrace();
        } finally {
            // The JOSM undo queue starts a process-wide non-daemon reference cleaner.
            System.exit(exit);
        }
    }

    private static void masks() {
        DataSet ds = new DataSet();
        Way outer = rectangle(ds,0,0,200,100,Map.of());
        Way inner = rectangle(ds,50,25,25,25,Map.of());
        Way second = rectangle(ds,240,0,50,50,Map.of());
        Relation rel = new Relation();
        rel.put("type","multipolygon");
        rel.addMember(new RelationMember("outer",outer));
        rel.addMember(new RelationMember("inner",inner));
        rel.addMember(new RelationMember("outer",second));
        ds.addPrimitive(rel);
        NeighbourhoodInput input = read(ds,rel.getPrimitiveId(),List.of(),Set.of());
        check(input.mask.getNumGeometries() == 2 && Math.abs(input.mask.getArea()-21875) < 4,"multipolygon hole and disconnected outer");
        int count = ds.allPrimitives().size();
        read(ds,null,outline(0,0,20,20),Set.of());
        check(count == ds.allPrimitives().size(),"temporary area adds no source objects");
        try {
            NeighbourhoodInput.sketch(List.of(ll(0,0),ll(20,20),ll(0,20),ll(20,0)),FRAME);
            throw new AssertionError("self-intersecting outline accepted");
        } catch (IllegalArgumentException expected) {
            checks++;
        }
    }

    private static void localGeometryWarnings() {
        DataSet data = new DataSet();
        Way near = way(data,Map.of("natural","wood"),45,10,65,30,45,30,65,10);
        near.addNode(near.firstNode());
        Way far = way(data,Map.of("natural","wood"),850,10,870,30,850,30,870,10);
        far.addNode(far.firstNode());
        Way boundaryWay = way(data,Map.of("boundary","administrative"),0,0,130,0);
        Relation boundary = new Relation();
        boundary.setKeys(Map.of("type","boundary","boundary","administrative","place","country"));
        boundary.addMember(new RelationMember("outer",boundaryWay));
        data.addPrimitive(boundary);
        List<LatLon> mask = outline(0,0,130,80);
        NeighbourhoodInput input = read(data,null,mask,Set.of());
        check(input.warnings.size() == 1 && input.warnings.get(0).contains("Self-intersection"),
                "the preview identifies the geometry error of the nearby woodland only");
        check(input.byId.get(near.getPrimitiveId()).uncertain && !input.byId.containsKey(far.getPrimitiveId())
                && !input.byId.containsKey(boundary.getPrimitiveId()),
                "nearby broken physical geometry still reserves space while administrative boundaries supply no obstacles");
        check(read(data,null,outline(800,0,900,80),Set.of()).warnings.get(0).contains(Long.toString(far.getUniqueId())),
                "the distant woodland is diagnosed when its own area is previewed");
    }

    private static void addressPresets() {
        DataSet data = new DataSet();
        Way road = way(data,Map.of("highway","residential","name","Lindenstraße"),0,0,125,0);
        List<Way> houses = new ArrayList<>();
        for (double y : new double[]{12,-19}) for (int x : new int[]{20,45,70})
            houses.add(rectangle(data,x,y,6,7,Map.of("building","house")));
        Way garage = rectangle(data,92,9,5,5,Map.of("building","garage"));
        NeighbourhoodInput input = read(data,null,List.of(),Set.of(road.getPrimitiveId()));
        List<Group> parity = proposals(address(input,Scheme.PARITY,true,Map.of()));
        check(numbers(houses,parity).equals(List.of("1","3","5","2","4","6")),"odd/even street mode");
        check(parity.stream().noneMatch(g -> g.outputs.get(0).target.equals(garage.getPrimitiveId())),"garage excluded");
        check(numbers(houses,proposals(address(input,Scheme.LOOP,true,Map.of()))).equals(List.of("1","2","3","6","5","4")),
                "out-and-back street mode");
        check(numbers(houses,proposals(address(input,Scheme.DISTANCE,true,Map.of()))).equals(List.of("5","9","15","6","10","16")),
                "distance slots along known origin");
        String key = "street/" + input.byId.get(road.getPrimitiveId()).key;
        ReviewPlan reversed = new AddressPlanner().plan(input,new Settings(Scheme.PARITY,false,false,false,1,2,10,
                Map.of(key,new AddressPlanner.Direction(true,null)),Set.of()),Map.of(),Set.of());
        check(numbers(houses,proposals(reversed)).equals(List.of("6","4","2","5","3","1")),"reverse and recompute side parity");
        check(proposals(address(input,Scheme.PARITY,false,Map.of())).isEmpty(),"unanchored origin waits for confirmation");
        ReviewPlan plan = address(input,Scheme.PARITY,true,Map.of());
        Command command = ReviewWriter.prepare(data,plan,proposals(plan),"Automatic Addressing");
        UndoRedoHandler handler = UndoRedoHandler.getInstance();
        handler.add(command);
        check(handler.getUndoCommands().size() == 1 && houses.get(0).get("addr:street").equals("Lindenstraße"),"address apply uses one undo entry and original street name");
        handler.undo();
        check(!houses.get(0).hasKey("addr:housenumber"),"address undo restores previous tags");
        handler.redo();
        check(houses.get(0).get("addr:housenumber").equals("1") && proposals(address(read(data,null,List.of(),Set.of(road.getPrimitiveId())),
                Scheme.PARITY,true,Map.of())).isEmpty(),"address redo and rerun");
        handler.clean();
    }

    private static void cropAndCorner() {
        DataSet data = new DataSet();
        Way main = way(data,Map.of("highway","residential","name","Lindenstraße"),0,0,130,0);
        way(data,Map.of("highway","residential","name","Gartenweg"),70,-35,70,60);
        rectangle(data,9,12,6,7,Map.of("building","house","addr:street","Lindenstraße","addr:housenumber","11"));
        rectangle(data,103,12,6,7,Map.of("building","house","addr:street","Lindenstraße","addr:housenumber","19"));
        Way inside = rectangle(data,31,12,6,7,Map.of("building","house"));
        Way corner = rectangle(data,59,9,6,7,Map.of("building","house"));
        Way hasAddress = rectangle(data,39,-18,6,7,Map.of("building","house"));
        Node addr = node(data,41,-16);
        addr.setKeys(Map.of("addr:street","Lindenstraße","addr:housenumber","12A","entrance","yes"));
        NeighbourhoodInput crop = read(data,null,outline(22,-30,90,33),Set.of());
        ReviewPlan result = address(crop,Scheme.PARITY,false,Map.of());
        check(numbers(List.of(inside),proposals(result)).equals(List.of("13")),"uses loaded anchors beyond crop");
        Group group = result.groups.stream().filter(g -> g.key.equals("address/" + crop.byId.get(corner.getPrimitiveId()).key)).findFirst().orElseThrow();
        check(group.blocked && group.choices.size() == 2,"corner building needs explicit street");
        Edit choice = new Edit();
        choice.street = "street/" + crop.byId.get(main.getPrimitiveId()).key;
        check(numbers(List.of(corner),proposals(address(crop,Scheme.PARITY,false,Map.of(group.key,choice)))).equals(List.of("15")),
                "corner review reruns the affected numbering");
        choice.number = "19";
        ReviewPlan duplicate = address(crop,Scheme.PARITY,false,Map.of(group.key,choice));
        check(duplicate.groups.stream().anyMatch(g -> g.key.equals(group.key) && g.blocked && g.reason.contains("duplicates")),
                "manual duplicate blocked individually");
        check(proposals(duplicate).stream().noneMatch(g -> g.outputs.get(0).target.equals(hasAddress.getPrimitiveId())),"premises entrance address preserved");
        check(!proposals(duplicate).isEmpty(),"compatible addresses remain applicable");
    }

    private static void ambiguousStreets() {
        DataSet data = new DataSet();
        Way first = way(data, Map.of("highway","residential","name","Lindenstraße","oneway","yes"),0,5,120,5);
        Way second = way(data, Map.of("highway","residential","name","Lindenstraße","oneway","yes"),120,-5,0,-5);
        List<Way> houses = List.of(rectangle(data,30,14,5,5,Map.of("building","house")),
                rectangle(data,30,-19,5,5,Map.of("building","house")));
        NeighbourhoodInput divided = read(data,null,List.of(),Set.of(first.getPrimitiveId(),second.getPrimitiveId()));
        ReviewPlan corridor = address(divided,Scheme.PARITY,true,Map.of());
        check(corridor.streets.size() == 1 && corridor.streets.get(0).ways.size() == 2 && proposals(corridor).size() == 2,
                "paired divided street is numbered as one corridor");
        check(!numbers(houses,proposals(corridor)).get(0).equals(numbers(houses,proposals(corridor)).get(1)),
                "opposite carriageway frontages use distinct numbers");
        rectangle(data,34,14,3,5,Map.of("building","house"));
        divided = read(data,null,List.of(),Set.of(first.getPrimitiveId(),second.getPrimitiveId()));
        ReviewPlan distance = address(divided,Scheme.DISTANCE,true,Map.of());
        check(distance.groups.stream().filter(g -> g.blocked && g.reason.contains("distance slot")).count() == 2,
                "same-side distance slot collisions are review items");

        DataSet branch = new DataSet();
        Way main = way(branch,Map.of("highway","residential","name","Gartenweg"),0,0,55,0,110,0);
        Way turning = way(branch,Map.of("highway","residential","name","Gartenweg"),55,0,55,50);
        turning.setNodes(List.of(main.getNode(1),turning.lastNode()));
        NeighbourhoodInput junction = read(branch,null,List.of(),Set.of(main.getPrimitiveId()));
        check(address(junction,Scheme.PARITY,true,Map.of()).groups.stream().anyMatch(g -> g.blocked && g.reason.contains("branches")),
                "a same-name branch waits for an explicit run");
    }

    private static void details() {
        DataSet data = new DataSet();
        Way road = way(data,Map.of("highway","residential","name","Lindenstraße","width","7"),0,0,120,0);
        for (int x : new int[]{22,37,52,67,82,97}) rectangle(data,x,12,6,7,Map.of("building","house"));
        way(data,Map.of("highway","service","service","driveway"),43,0,43,11);
        way(data,Map.of("highway","footway"),107,35,125,35);
        Way meadow = rectangle(data,18,26,84,15,Map.of("landuse","meadow"));
        for (int x : new int[]{51,59,67}) node(data,x,5.4).put("natural","tree");
        List<LatLon> mask = outline(-8,-12,165,73);
        NeighbourhoodInput input = read(data,null,mask,Set.of());
        DetailPlanner planner = new DetailPlanner();
        DetailPlanner.Settings settings = new DetailPlanner.Settings(1,false);
        ReviewPlan plan = planner.plan(input,settings,Map.of());
        Group hedge = plan.groups.stream().filter(g -> g.category == Category.HEDGES && g.autoKeep).findFirst().orElseThrow();
        Group tree = plan.groups.stream().filter(g -> g.category == Category.TREES && g.autoKeep).findFirst().orElseThrow();
        check(hedge.placement.evidence == Evidence.FIELD_EDGE && hedge.placement.sources.contains(meadow.getPrimitiveId())
                && hedge.outputs.stream().anyMatch(o -> o.tags.isEmpty()) && tree.placement.evidence == Evidence.MAPPED_TREES,
                "mapped evidence supports the rear hedge and tree-row extension");
        Group site = plan.groups.stream().filter(g -> g.category == Category.SITES).findFirst().orElseThrow();
        check(plan.groups.stream().filter(g -> g.category == Category.SITES).count() == 1 && !site.eligible(),"one optional public site, suggestion only");
        Edit confirmed = new Edit();
        confirmed.use = Use.PLAY;
        ReviewPlan approved = planner.plan(input,settings,Map.of(site.key,confirmed));
        Group playground = approved.groups.stream().filter(g -> g.key.equals(site.key)).findFirst().orElseThrow();
        check(playground.eligible() && playground.outputs.size() == 2
                && playground.outputs.get(0).tags.get("surface").equals("grass"),"approved grass play area and entrance");
        Edit optionalSecond = confirmed.copy();
        way(data,Map.of("highway","footway"),155,35,167,35);
        optionalSecond.secondEntrance = List.of(ll(155,35));
        ReviewPlan withSecond = planner.plan(read(data,null,mask,Set.of()),settings,Map.of(site.key,optionalSecond));
        check(withSecond.groups.stream().anyMatch(g -> g.key.equals(site.key) && g.eligible()
                && g.outputs.stream().anyMatch(o -> o.role.equals("Second entrance"))),
                "a chosen second usable anchor supplies a distinct second path");
        optionalSecond.secondEntrance = List.of(ll(125,35));
        check(planner.plan(read(data,null,mask,Set.of()),settings,Map.of(site.key,optionalSecond))
                .groups.stream().anyMatch(g -> g.key.equals(site.key) && g.blocked),"the same anchor cannot supply two entrances");
        // Keep the original snapshot for the undo and redo checks.
        confirmed.hidden = Set.of("Entrance");
        check(planner.plan(input,settings,Map.of(site.key,confirmed)).groups.stream().anyMatch(g -> g.key.equals(site.key) && g.blocked),
                "removing sole entrance blocks dependent layout");
        Edit redraw = new Edit();
        redraw.points = List.of(ll(18,28),ll(67,27),ll(109,28));
        ReviewPlan edited = planner.plan(input,settings,Map.of(hedge.key,redraw));
        check(edited.groups.stream().anyMatch(g -> g.key.equals(hedge.key) && g.informational && !g.eligible()
                && g.geometry.getNumPoints() == 3) && edited.groups.stream().anyMatch(g -> g.key.equals(tree.key) && g.autoKeep),
                "redrawing a guide never turns it into a hedge or changes the existing tree recommendation");
        redraw.hedge = true;
        check(planner.plan(input,settings,Map.of(hedge.key,redraw)).groups.stream()
                .anyMatch(g -> g.key.equals(hedge.key) && g.autoKeep && g.placement.manual),"add hedge is an explicit planting action");
        Command command = ReviewWriter.prepare(data,plan,List.of(hedge,tree),"Generate Area Details");
        int before = data.allPrimitives().size();
        check(command.executeCommand() && data.allPrimitives().size() > before,"detail geometry applied");
        ReviewPlan rerun = planner.plan(read(data,null,mask,Set.of()),settings,Map.of());
        check(rerun.groups.stream().anyMatch(g -> g.key.equals(hedge.key) && !g.eligible()
                && g.reason.contains("mapped hedge")),"rerun recognizes existing vegetation without planting a duplicate");
        command.undoCommand();
        check(data.allPrimitives().size() == before && road.getNodesCount() == 2,"detail undo restores original map");
        check(command.executeCommand(),"detail redo");
    }

    private static void sharedHedges() {
        DetailPlanner planner = new DetailPlanner();
        DetailPlanner.Settings settings = new DetailPlanner.Settings(0,false);
        List<LatLon> mask = outline(-5,-8,130,75);
        DataSet data = opposingFrontages(60);
        NeighbourhoodInput input = read(data,null,mask,Set.of());
        ReviewPlan plan = planner.plan(input,settings,Map.of());
        check(eligibleHedges(plan).isEmpty() && plan.groups.stream().noneMatch(g -> g.category == Category.TREES && g.autoKeep),
                "ordinary opposing residential rows can have zero automatic planting");
        Group shared = plan.groups.stream().filter(g -> g.key.startsWith("hedge/shared/")).findFirst().orElseThrow();
        Coordinate centre = NeighbourhoodInput.local(input.frame,ll(60,30));
        check(shared.informational && shared.geometry.distance(org.openstreetmap.josm.plugins.virestrom.rural.RuralGeometry.GF.createPoint(centre)) < .04
                && shared.outputs.stream().filter(o -> o.tags.isEmpty()).anyMatch(o -> o.geometry.getNumGeometries() == 8),
                "shared rear guide spans both garden rows without creating a hedge");
        check(ReviewWriter.prepare(data,plan,List.of(shared),"Generate Area Details") == null,
                "garden guides cannot leak into the write set");

        Edit redraw = new Edit();
        redraw.points = List.of(ll(26,33.5),ll(92,33.5));
        Group movedGuide = planner.plan(input,settings,Map.of(shared.key,redraw)).groups.stream()
                .filter(g -> g.key.equals(shared.key)).findFirst().orElseThrow();
        check(!movedGuide.eligible() && movedGuide.geometry.distance(
                org.openstreetmap.josm.plugins.virestrom.rural.RuralGeometry.GF.createPoint(centre)) > 3,
                "redrawing a shared guide preserves its key and produces no write");
        redraw.hedge = true;
        ReviewPlan explicit = planner.plan(input,settings,Map.of(shared.key,redraw));
        List<Group> hedges = eligibleHedges(explicit);
        check(hedges.size() == 1 && hedges.get(0).placement.manual && hedges.get(0).autoKeep,
                "explicitly requested shared hedge creates one proposal");
        Command command = ReviewWriter.prepare(data,explicit,hedges,"Generate Area Details");
        UndoRedoHandler undo = UndoRedoHandler.getInstance();
        undo.add(command);
        check(undo.getUndoCommands().size() == 1 && data.getWays().stream().filter(w -> w.hasTag("barrier","hedge")).count() == 1,
                "applying the shared hedge adds one mapped way in one undo entry");
        undo.undo();
        check(data.getWays().stream().noneMatch(w -> w.hasTag("barrier","hedge")),"shared hedge undo");
        undo.redo();
        check(data.getWays().stream().filter(w -> w.hasTag("barrier","hedge")).count() == 1
                && eligibleHedges(planner.plan(read(data,null,mask,Set.of()),settings,Map.of())).isEmpty(),
                "redo restores the hedge and rerun recognizes it");
        undo.undo();
        undo.clean();

        way(data,Map.of("barrier","fence"),15,30,115,30);
        ReviewPlan obstructed = planner.plan(read(data,null,mask,Set.of()),settings,Map.of());
        check(obstructed.groups.stream().filter(g -> g.category == Category.HEDGES && g.informational).count() == 2
                && obstructed.groups.stream().noneMatch(g -> g.key.startsWith("hedge/shared/")),
                "an intervening barrier preserves separate guides");
        ReviewPlan wider = planner.plan(read(opposingFrontages(64),null,mask,Set.of()),settings,Map.of());
        check(wider.groups.stream().filter(g -> g.category == Category.HEDGES && g.informational).count() == 2,
                "rear guides more than ten metres apart remain separate");
    }

    private static void contextualPlanting() {
        DetailPlanner planner = new DetailPlanner();
        DetailPlanner.Settings settings = new DetailPlanner.Settings(1,false);
        List<LatLon> mask = outline(-5,-14,130,80);
        DataSet data = opposingFrontages(60);
        List<PrimitiveId> mappedTrees = new ArrayList<>();
        for (int x : new int[]{35,44,53}) {
            Node tree = node(data,x,5.5);
            tree.put("natural","tree");
            mappedTrees.add(tree.getPrimitiveId());
        }
        for (double[] xy : new double[][]{{48,54},{50,54.3},{55,55},{96,54}})
            node(data,xy[0],xy[1]).put("natural","tree");
        NeighbourhoodInput input = read(data,null,mask,Set.of());
        ReviewPlan plan = planner.plan(input,settings,Map.of());
        List<Group> kept = plan.groups.stream().filter(g -> g.category == Category.TREES && g.autoKeep).collect(Collectors.toList());
        check(kept.size() == 1 && kept.get(0).placement.evidence == Evidence.MAPPED_TREES
                && kept.get(0).placement.sources.containsAll(mappedTrees) && Math.abs(kept.get(0).placement.spacing-9) < .1,
                "only an aligned row supplies mapped-tree evidence and observed spacing");
        check(plan.groups.stream().noneMatch(g -> g.category == Category.TREES && g.location.contains("Gartenweg")
                && g.placement.evidence == Evidence.MAPPED_TREES), "a solitary tree and an irregular cluster do not supply row evidence");
        Group top = kept.get(0);
        rectangle(data,20,66,95,13,Map.of("leisure","park","name","North Green"));
        input = read(data,null,mask,Set.of());
        plan = planner.plan(input,settings,Map.of());
        check(plan.groups.stream().anyMatch(g -> g.category == Category.TREES && g.eligible()
                && g.alternative && g.placement.evidence == Evidence.PUBLIC_APPROACH),
                "a second supported row remains an alternative under the default area-wide limit");
        Group alternative = plan.groups.stream().filter(g -> g.category == Category.TREES && g.eligible()
                && g.alternative && g.location.contains("Gartenweg")).findFirst().orElseThrow();
        Edit local = new Edit();
        local.spacing = 9.5;
        ReviewPlan refreshed = planner.plan(input,settings,Map.of(alternative.key,local),Set.of(),Set.of(top.key));
        check(refreshed.groups.stream().noneMatch(g -> g.category == Category.TREES && g.autoKeep)
                && refreshed.groups.stream().anyMatch(g -> g.key.equals(alternative.key) && g.alternative),
                "rejecting the top row leaves its slot empty and keeps the edited alternative reviewable");
        check(refreshed.groups.stream().noneMatch(g -> g.category == Category.SITES),
                "a broad interior without a route supplies no site suggestion");

        DataSet publicEdge = new DataSet();
        way(publicEdge,Map.of("highway","residential","name","Park Road","width","7"),0,0,120,0);
        rectangle(publicEdge,20,8,70,14,Map.of("leisure","park","name","Village Green"));
        ReviewPlan publicPlan = planner.plan(read(publicEdge,null,mask,Set.of()),settings,Map.of());
        check(publicPlan.groups.stream().filter(g -> g.category == Category.TREES && g.autoKeep).count() == 1
                && publicPlan.groups.stream().anyMatch(g -> g.category == Category.TREES && g.autoKeep
                    && g.placement.evidence == Evidence.PUBLIC_APPROACH && g.reason.contains("Village Green")),
                "a public edge anchors one side of a corridor even without houses");
        way(publicEdge,Map.of("barrier","fence"),15,7,100,7);
        check(planner.plan(read(publicEdge,null,mask,Set.of()),settings,Map.of()).groups.stream()
                .noneMatch(g -> g.category == Category.TREES && g.autoKeep),"a fence separates the corridor from public-edge evidence");
    }

    private static void adaptivePlanting() {
        DataSet data = new DataSet();
        for (int block = 0; block < 8; block++) {
            double x = 240*block;
            way(data,Map.of("highway","residential","name","South " + block,"width","6"),x,0,x+145,0);
            way(data,Map.of("highway","residential","name","North " + block,"width","6"),x+145,60,x,60);
            for (int home = 0; home < 12; home++) {
                rectangle(data,x+12+home*10,12,5,7,Map.of("building","house"));
                rectangle(data,x+12+home*10,41,5,7,Map.of("building","house"));
            }
        }
        List<LatLon> mask = outline(-10,-14,1850,80);
        NeighbourhoodInput input = read(data,null,mask,Set.of());
        DetailPlanner planner = new DetailPlanner();
        DetailPlanner.Settings modest = new DetailPlanner.Settings(0,false);
        ReviewPlan plan = planner.plan(input,modest,Map.of());
        List<Group> trees = plan.groups.stream().filter(g -> g.category == Category.TREES && g.autoKeep).collect(Collectors.toList());
        List<Group> hedges = plan.groups.stream().filter(g -> g.category == Category.HEDGES && g.autoKeep).collect(Collectors.toList());
        check(trees.size() == 2 && trees.stream().allMatch(g -> !g.alternative && g.placement.evidence == Evidence.BUILT_FRONTAGE
                && g.outputs.size() >= 4) && trees.get(0).geometry.distance(trees.get(1).geometry) >= 115,
                "a large residential selection keeps useful tree rows on spaced frontages");
        check(hedges.size() == 2 && hedges.stream().allMatch(g -> !g.alternative && g.placement.evidence == Evidence.SHARED_GARDENS)
                && hedges.get(0).geometry.distance(hedges.get(1).geometry) >= 70,
                "well-established paired garden rows get spaced shared hedges");
        List<Group> accepted = new ArrayList<>(trees);
        accepted.addAll(hedges);
        Command command = ReviewWriter.prepare(data,plan,accepted,"Generate Area Details");
        UndoRedoHandler undo = UndoRedoHandler.getInstance();
        undo.add(command);
        check(undo.getUndoCommands().size() == 1 && data.getWays().stream().filter(w -> w.hasTag("barrier","hedge")).count() == 2
                && data.getNodes().stream().filter(n -> n.hasTag("natural","tree")).count() >= 8,
                "the automatically kept details write together without any per-row approval");
        undo.undo();
        check(data.getNodes().stream().noneMatch(n -> n.hasTag("natural","tree")),"undo restores the large selection");
        undo.clean();
        ReviewPlan small = planner.plan(read(data,null,outline(-10,-14,150,80),Set.of()),modest,Map.of());
        check(small.groups.stream().filter(g -> g.category == Category.TREES && g.autoKeep).count() == 1
                && small.groups.stream().filter(g -> g.category == Category.HEDGES && g.autoKeep).count() == 1,
                "a single block still receives a modest batch");
        ReviewPlan custom = planner.plan(input,new DetailPlanner.Settings(0,false,0,1,false),Map.of());
        check(custom.groups.stream().noneMatch(g -> g.category == Category.TREES && g.autoKeep)
                && custom.groups.stream().filter(g -> g.category == Category.HEDGES && g.autoKeep).count() == 1,
                "explicit Custom caps still control automatic planting");

        DataSet fringe = new DataSet();
        way(fringe,Map.of("highway","residential","name","Edge Road"),0,0,125,0);
        for (int home = 0; home < 9; home++) rectangle(fringe,15+home*11,12,5,7,Map.of("building","house"));
        List<LatLon> fringeMask = outline(-5,-8,135,95);
        check(planner.plan(read(fringe,null,fringeMask,Set.of()),modest,Map.of()).groups.stream()
                .anyMatch(g -> g.autoKeep && g.placement != null && g.placement.evidence == Evidence.SETTLEMENT_EDGE),
                "a coherent outer row can mark the open edge of town");
        way(fringe,Map.of("highway","footway"),5,42,120,42);
        check(planner.plan(read(fringe,null,fringeMask,Set.of()),modest,Map.of()).groups.stream()
                .noneMatch(g -> g.autoKeep && g.placement != null && g.placement.evidence == Evidence.SETTLEMENT_EDGE),
                "a route behind the row defeats the inferred outer garden edge");
    }

    private static void hedgeContinuation() {
        DataSet data = new DataSet();
        way(data,Map.of("highway","residential","name","Field Road"),0,0,120,0);
        for (int x : new int[]{20,35,50,65,80,95}) rectangle(data,x,12,6,7,Map.of("building","house"));
        Way existing = way(data,Map.of("barrier","hedge"),16,26.6,60,26.6);
        List<LatLon> mask = outline(-5,-10,125,45);
        NeighbourhoodInput input = read(data,null,mask,Set.of());
        ReviewPlan plan = new DetailPlanner().plan(input,new DetailPlanner.Settings(0,false),Map.of());
        Group extension = plan.groups.stream().filter(g -> g.category == Category.HEDGES && g.autoKeep).findFirst().orElseThrow();
        Output hedge = extension.outputs.stream().filter(o -> o.role.equals("Hedge")).findFirst().orElseThrow();
        Coordinate test = NeighbourhoodInput.local(input.frame,ll(75,26.6));
        check(extension.placement.evidence == Evidence.MAPPED_HEDGE && extension.placement.sources.contains(existing.getPrimitiveId())
                && hedge.geometry.distance(org.openstreetmap.josm.plugins.virestrom.rural.RuralGeometry.GF.createPoint(test)) < .1
                && hedge.geometry.distance(input.byId.get(existing.getPrimitiveId()).geometry) >= 1.2,
                "existing vegetation anchors an aligned continuation without overlapping it");
    }

    private static void reservedTrees() {
        DataSet data = new DataSet();
        Way road = way(data,Map.of("highway","residential","name","Lindenstraße","width","7"),0,0,100,0);
        List<LatLon> mask = outline(-5,-10,110,40);
        NeighbourhoodInput input = read(data,null,mask,Set.of());
        String key = "trees/request/" + input.byId.get(road.getPrimitiveId()).key + "/left";
        Edit row = new Edit();
        row.treatment = "plant";
        row.points = List.of(ll(32,0),ll(54,0));
        DetailPlanner planner = new DetailPlanner();
        DetailPlanner.Settings settings = new DetailPlanner.Settings(0,false);
        Group clear = planner.plan(input,settings,Map.of(key,row)).groups.stream().filter(g -> g.key.equals(key)).findFirst().orElseThrow();
        check(clear.autoKeep && clear.outputs.size() == 3 && clear.geometry.getNumPoints() == 3,
                "a mapper can request a viable tree row with the exact surviving footprint");
        way(data,Map.of("highway","footway"),42,22,42,10);
        ReviewPlan plan = planner.plan(read(data,null,mask,Set.of()),settings,Map.of(key,row));
        Group restricted = plan.groups.stream().filter(g -> g.key.equals(key)).findFirst().orElseThrow();
        check(restricted.blocked && restricted.outputs.isEmpty() && restricted.reason.contains("Reserved access")
                && plan.groups.stream().anyMatch(g -> g.category == Category.CONNECTIONS && g.eligible()),
                "reserved access removes a tree and blocks the remaining undersized row");
    }

    private static DataSet opposingFrontages(double northStreet) {
        DataSet data = new DataSet();
        way(data,Map.of("highway","residential","name","Lindenstraße"),0,0,125,0);
        way(data,Map.of("highway","residential","name","Gartenweg"),125,northStreet,0,northStreet);
        for (int x : new int[]{25,40,55,70,85}) {
            rectangle(data,x,12,6,7,Map.of("building","house"));
            rectangle(data,x+2,northStreet-19,6,7,Map.of("building","house"));
        }
        return data;
    }

    private static List<Group> eligibleHedges(ReviewPlan plan) {
        return plan.groups.stream().filter(g -> g.category == Category.HEDGES && g.eligible()).collect(Collectors.toList());
    }

    private static void protectedRoutesAndGrounds() {
        DataSet data = new DataSet();
        Way road = way(data,Map.of("highway","residential","name","Gartenweg","sidewalk:left","no","width","8"),
                0,0,120,0);
        for (int x : new int[]{14,30,46,62}) rectangle(data,x,12,6,7,Map.of("building","house"));
        way(data,Map.of("highway","footway"),70,-30,70,-19);
        rectangle(data,62,-17,16,13,Map.of("landuse","residential","access","private"));
        Way school = rectangle(data,80,21,32,36,Map.of("amenity","school","name","Gartenweg School"));
        way(data,Map.of("highway","footway"),98,4.7,98,21);
        Node entrance = node(data,98,21);
        entrance.setKeys(Map.of("entrance","main"));
        List<LatLon> mask = outline(-10,-35,130,70);
        NeighbourhoodInput input = read(data,null,mask,Set.of());
        DetailPlanner planner = new DetailPlanner();
        DetailPlanner.Settings modest = new DetailPlanner.Settings(0,false);
        ReviewPlan plan = planner.plan(input,modest,Map.of());
        String key = "sidewalk/" + input.byId.get(road.getPrimitiveId()).key + "/left";
        check(plan.groups.stream().anyMatch(g -> g.key.equals(key) && g.blocked && g.reason.contains("absent")),
                "explicit sidewalk absence blocks an automatic proposal");
        check(plan.groups.stream().anyMatch(g -> g.category == Category.CONNECTIONS && g.blocked && g.reason.contains("private")),
                "private yard blocks a pedestrian connection");
        Group yard = plan.groups.stream().filter(g -> g.category == Category.INSTITUTIONS).findFirst().orElseThrow();
        check(!yard.eligible() && yard.uses.contains(Use.YARD) && plan.groups.stream().noneMatch(g -> g.category == Category.SITES),
                "existing institutions are independent of optional-site rarity");
        Edit use = new Edit();
        use.use = Use.YARD;
        ReviewPlan edited = planner.plan(input,modest,Map.of(yard.key,use));
        Group grounds = edited.groups.stream().filter(g -> g.key.equals(yard.key)).findFirst().orElseThrow();
        check(grounds.eligible() && grounds.outputs.stream().anyMatch(o -> o.tags.getOrDefault("landuse","").equals("grass"))
                && grounds.outputs.stream().noneMatch(o -> o.tags.containsKey("leisure") || o.tags.containsKey("amenity"))
                && school.get("amenity").equals("school"), "modest school grounds preserve school identity and omit court and parking");
    }

    private static void walkingFrontages() {
        DataSet data = new DataSet();
        Way street = way(data,Map.of("highway","residential","name","Lindenstraße","width","6"),0,0,120,0);
        for (int x : new int[]{18,38,76,96}) rectangle(data,x,12,6,7,Map.of("building","house"));
        List<LatLon> mask = outline(-50,-15,130,32);
        DetailPlanner planner = new DetailPlanner();
        DetailPlanner.Settings settings = new DetailPlanner.Settings(0,false);
        NeighbourhoodInput input = read(data,null,mask,Set.of());
        String left = "sidewalk/" + input.byId.get(street.getPrimitiveId()).key + "/left";
        check(planner.plan(input,settings,Map.of()).groups.stream().noneMatch(g -> g.category == Category.SIDEWALKS),
                "unsupported residential frontages do not fill the review with rejected sidewalks");
        Edit manual = new Edit();
        manual.treatment = "yes";
        check(planner.plan(input,settings,Map.of(left,manual)).groups.stream().anyMatch(g -> g.key.equals(left) && g.eligible()),
                "a mapper can still request a safe sidewalk on a six-metre street");

        Way link = way(data,Map.of("highway","footway"),60,3.73,60,12);
        input = read(data,null,mask,Set.of());
        check(planner.plan(input,settings,Map.of()).groups.stream().anyMatch(g -> g.key.equals(left)
                && g.autoKeep && g.reason.contains("mapped walking network")),
                "a public footway joining the middle of the verge supports the matching sidewalk");
        link.put("access","private");
        input = read(data,null,mask,Set.of());
        check(planner.plan(input,settings,Map.of()).groups.stream().noneMatch(g -> g.key.equals(left)),
                "a private path does not count as walking evidence");
        data.removePrimitive(link);

        Way continuation = way(data,Map.of("highway","residential","name","Lindenstraße","sidewalk:right","yes","width","6"),
                0,0,-38,0);
        continuation.setNodes(List.of(street.firstNode(),continuation.lastNode()));
        input = read(data,null,mask,Set.of());
        check(planner.plan(input,settings,Map.of()).groups.stream().anyMatch(g -> g.key.equals(left) && g.eligible()),
                "the physically matching sidewalk on a reversed adjoining way is recognized");
        continuation.remove("sidewalk:right");
        continuation.put("sidewalk:left","yes");
        input = read(data,null,mask,Set.of());
        check(planner.plan(input,settings,Map.of()).groups.stream().noneMatch(g -> g.key.equals(left)),
                "a sidewalk on the opposite side supplies no automatic continuation");
    }

    private static void splitAndConnect() {
        DataSet data = new DataSet();
        Way road = way(data,Map.of("highway","residential","name","Lindenstraße","width","8","sidewalk:right","yes"),
                0,0,25,0,85,0,120,0);
        Relation route = new Relation();
        route.setKeys(Map.of("type","route","route","road"));
        route.addMember(new RelationMember("",road));
        data.addPrimitive(route);
        Way path = way(data,Map.of("highway","footway"),45,28,45,15);
        List<LatLon> mask = outline(24,-15,86,36);
        NeighbourhoodInput input = read(data,null,mask,Set.of());
        Edit parking = new Edit();
        parking.treatment = "parallel";
        parking.points = List.of(ll(25,0),ll(85,0));
        String key = "parking/" + input.byId.get(road.getPrimitiveId()).key + "/right";
        ReviewPlan plan = new DetailPlanner().plan(input,new DetailPlanner.Settings(0,false),Map.of(key,parking));
        Group curb = plan.groups.stream().filter(g -> g.key.equals(key)).findFirst().orElseThrow();
        Group link = plan.groups.stream().filter(g -> g.category == Category.CONNECTIONS && g.eligible()
                && g.outputs.get(0).anchors.values().stream().anyMatch(a -> a.way.equals(road.getPrimitiveId()))).findFirst().orElseThrow();
        check(curb.eligible() && link.eligible(),"one curb side over selected vertices and connected path");
        Command command = ReviewWriter.prepare(data,plan,List.of(curb,link),"Generate Area Details");
        command.executeCommand();
        List<Way> segments = route.getMemberPrimitivesList().stream().map(Way.class::cast).collect(Collectors.toList());
        check(segments.size() == 3 && segments.stream().allMatch(w -> w.hasTag("sidewalk:right","yes"))
                && segments.stream().filter(w -> w.hasTag("parking:right","lane")).count() == 1,"split preserves relation and opposite-side tags");
        Way middle = segments.stream().filter(w -> w.hasTag("parking:right","lane")).findFirst().orElseThrow();
        check(data.getWays().stream().anyMatch(w -> w != path && w.hasTag("highway","footway") && w.containsNode(path.lastNode())
                && middle.containsNode(w.lastNode())),"entrance uses common nodes at both ends");
        command.undoCommand();
        check(route.getMembersCount() == 1 && road.getNodesCount() == 4 && !road.hasKey("parking:right"),"one undo restores split relation and topology");
        command.executeCommand();
        check(route.getMembersCount() == 3,"redo restores relation split");
    }

    private static ReviewPlan address(NeighbourhoodInput input, Scheme scheme, boolean confirm, Map<String,Edit> edits) {
        return new AddressPlanner().plan(input,new Settings(scheme,false,confirm,false,1,2,10,Map.of(),Set.of()),edits,Set.of());
    }

    private static List<Group> proposals(ReviewPlan plan) {
        return plan.groups.stream().filter(Group::eligible).collect(Collectors.toList());
    }

    private static List<String> numbers(List<Way> houses, List<Group> groups) {
        List<String> numbers = new ArrayList<>();
        for (Way house : houses) numbers.add(groups.stream().filter(g -> g.outputs.get(0).target.equals(house.getPrimitiveId()))
                .map(g -> g.number).findFirst().orElse(""));
        return numbers;
    }

    private static NeighbourhoodInput read(DataSet ds, PrimitiveId id, List<LatLon> mask, Set<PrimitiveId> roads) {
        ds.getReadLock().lock();
        try {
            return NeighbourhoodInput.read(NeighbourhoodInput.snapshot(ds),id,mask,roads);
        } finally { ds.getReadLock().unlock(); }
    }

    private static LatLon ll(double x, double y) { return NeighbourhoodInput.latLon(FRAME,new Coordinate(x,y)); }
    private static List<LatLon> outline(double x, double y, double east, double north) {
        return List.of(ll(x,y),ll(east,y),ll(east,north),ll(x,north));
    }
    private static Node node(DataSet ds, double x, double y) {
        Node node = new Node(ll(x,y));
        ds.addPrimitive(node);
        return node;
    }
    private static Way rectangle(DataSet data, double x, double y, double width, double height, Map<String,String> tags) {
        Way way = way(data,tags,x,y,x+width,y,x+width,y+height,x,y+height);
        way.addNode(way.firstNode());
        return way;
    }
    private static Way way(DataSet ds, Map<String,String> tags, double... coords) {
        List<Node> nodes = new ArrayList<>();
        for (int i = 0; i < coords.length; i += 2) nodes.add(node(ds,coords[i],coords[i+1]));
        Way way = new Way();
        way.setKeys(tags);
        way.setNodes(nodes);
        ds.addPrimitive(way);
        return way;
    }
    private static DirectDetailPlanner.Options drawing(DirectDetailPlanner.Tool tool, List<List<LatLon>> strokes,
            double spacing, double radius, int density, LatLon entrance) {
        return new DirectDetailPlanner.Options(tool,strokes,spacing,radius,density,false,entrance);
    }

    private static void drawParkingLot() {
        DataSet data = new DataSet();
        Way road = way(data,Map.of("highway","residential","width","6"),-4,-15,-4,90);
        Way obstruction = rectangle(data,67,53,12,10,Map.of("building","yes"));
        List<LatLon> shape = List.of(ll(0,0),ll(83,0),ll(83,59),ll(65,59),ll(65,65),ll(0,65));
        NeighbourhoodInput input = read(data,null,shape,Set.of());
        DirectDetailPlanner engine = new DirectDetailPlanner();
        var options = drawing(DirectDetailPlanner.Tool.LOT,List.of(),8,18,35,null);
        ReviewPlan plan = engine.plan(input,options);
        Group lot = plan.groups.get(0);
        check(lot.eligible() && lot.outputs.stream().filter(o -> o.role.equals("Parking space")).count() >= 80,
                "a drawn lot fits substantial individual spaces into the usable outline");
        check(lot.outputs.stream().allMatch(o -> input.mask.buffer(.022).covers(o.geometry)
                && !o.geometry.intersects(input.byId.get(obstruction.getPrimitiveId()).geometry)),
                "the irregular lot and each output stay within the sketch and clear of a building");
        check(lot.outputs.stream().filter(o -> o.role.equals("Parking aisle")).count() >= 2
                && lot.outputs.stream().anyMatch(o -> o.role.equals("Aisle connector")),
                "a large lot gets multiple aisles and a connector");

        Output firstAisle = lot.outputs.stream().filter(o -> o.role.equals("Parking aisle")).findFirst().orElseThrow();
        Coordinate end = Arrays.stream(firstAisle.geometry.getCoordinates()).min(Comparator.comparingDouble(c -> c.x)).orElseThrow();
        LatLon entrance = NeighbourhoodInput.latLon(input.frame,end);
        plan = engine.plan(input,drawing(DirectDetailPlanner.Tool.LOT,List.of(),8,18,35,new LatLon(entrance.lat(),ll(-4,0).lon())));
        lot = plan.groups.get(0);
        check(lot.eligible() && lot.outputs.stream().anyMatch(o -> o.role.equals(DirectDetailPlanner.LOT_ACCESS)),
                "a picked road connects to the aisle network outside the lot boundary");
        Command command = ReviewWriter.prepare(data,plan,List.of(lot),"Generate Area Details");
        UndoRedoHandler history = UndoRedoHandler.getInstance();
        history.add(command);
        List<Way> aisles = data.getWays().stream().filter(w -> w.hasTag("service","parking_aisle")).collect(Collectors.toList());
        List<Way> connectors = data.getWays().stream().filter(w -> w.hasTag("highway","service") && !w.hasKey("service")).collect(Collectors.toList());
        check(history.getUndoCommands().size() == 1 && connectors.stream().anyMatch(w -> aisles.stream()
                .filter(a -> a.getNodes().stream().anyMatch(w::containsNode)).count() >= 2),
                "lot areas, bays, and connected aisle ways apply in one undo entry");
        check(road.getNodesCount() == 3 && connectors.stream().anyMatch(w -> w.getNodes().stream().anyMatch(road::containsNode)),
                "the access road uses a shared node on the existing road");
        history.undo();
        check(road.getNodesCount() == 2 && data.getWays().size() == 2,"undo restores the lot and the road topology");
        history.redo();
        check(road.getNodesCount() == 3,"redo restores the connected entrance");
        history.clean();
    }

    private static void fittedParkingOutline() {
        DataSet data = new DataSet();
        List<LatLon> shape = List.of(ll(0,0),ll(100,0),ll(100,45),ll(52,45),ll(52,75),
                ll(48,75),ll(48,45),ll(0,45));
        NeighbourhoodInput input = read(data,null,shape,Set.of());
        ReviewPlan plan = new DirectDetailPlanner().plan(input,drawing(DirectDetailPlanner.Tool.LOT,List.of(),8,18,35,null));
        Group lot = plan.groups.get(0);
        check(lot.eligible() && lot.geometry.getArea() < input.mask.getArea()
                && input.mask.buffer(.022).covers(lot.geometry)
                && lot.geometry.distance(org.openstreetmap.josm.plugins.virestrom.rural.RuralGeometry.GF.createPoint(
                        NeighbourhoodInput.local(input.frame,ll(50,67)))) > 16,
                "the fitted outline removes a narrow unused portion of the sketch");
        Output outline = lot.outputs.stream().filter(o -> o.role.equals("Lot outline")).findFirst().orElseThrow();
        check(lot.outputs.stream().filter(o -> !o.role.equals("Lot outline"))
                .allMatch(o -> outline.geometry.buffer(.022).covers(o.geometry)),
                "the fitted outline covers the actual bays and aisles");

        LocalFrame coastalFrame = new LocalFrame(42.1,109.12);
        for (double heading : new double[]{0,17,44}) {
            double angle = Math.toRadians(heading);
            List<LatLon> rotated = new ArrayList<>();
            for (double[] point : new double[][]{{0,0},{83,0},{83,47},{61,47},{61,65},{0,65}}) {
                double x = point[0]*Math.cos(angle)-point[1]*Math.sin(angle);
                double y = point[0]*Math.sin(angle)+point[1]*Math.cos(angle);
                rotated.add(NeighbourhoodInput.latLon(coastalFrame,new Coordinate(x,y)));
            }
            NeighbourhoodInput rotatedInput = read(data,null,rotated,Set.of());
            ReviewPlan rotatedPlan = new DirectDetailPlanner().plan(rotatedInput,
                    drawing(DirectDetailPlanner.Tool.LOT,List.of(),8,18,35,null));
            Group fitted = rotatedPlan.groups.get(0);
            check(fitted.eligible() && fitted.geometry.getArea() < rotatedInput.mask.getArea()
                    && ReviewWriter.prepare(data,rotatedPlan,List.of(fitted),"Create parking lot") != null,
                    "trimmed parking geometry stays valid at map precision for rotated sketches");
        }
    }

    private static void drawStreetParking() {
        DataSet data = new DataSet();
        Way road = way(data,Map.of("highway","residential","width","6","parking:right","no"),0,0,120,0);
        Way driveway = way(data,Map.of("highway","service","service","driveway"),49,0,49,18);
        Node crossing = node(data,74,0);
        crossing.put("highway","crossing");
        List<LatLon> shape = outline(15,-9,98,10);
        NeighbourhoodInput input = read(data,null,shape,Set.of());
        ReviewPlan plan = new DirectDetailPlanner().plan(input,drawing(DirectDetailPlanner.Tool.CURB,List.of(),8,18,35,null));
        List<Group> accepted = plan.groups.stream().filter(Group::eligible).collect(Collectors.toList());
        check(accepted.size() == 1 && accepted.get(0).key.endsWith("/left"),
                "street-side parking honors an existing restriction on the other side");
        check(accepted.get(0).outputs.size() >= 2 && accepted.get(0).outputs.stream().allMatch(o -> input.mask.buffer(.022).covers(o.geometry)
                && o.geometry.distance(input.byId.get(driveway.getPrimitiveId()).geometry) > 2.7
                && o.geometry.distance(input.byId.get(crossing.getPrimitiveId()).geometry) > 6.9
                && o.tags.get("parking").equals("street_side")), "bays stop at the sketch and leave the mapped driveway clear");
        Command command = ReviewWriter.prepare(data,plan,accepted,"Generate Area Details");
        command.executeCommand();
        check(road.getNodesCount() == 2 && road.hasTag("parking:right","no")
                && data.getWays().stream().anyMatch(w -> w.hasTag("parking","street_side")),
                "street-side bays use separate geometries and preserve road tags");
        command.undoCommand();
        road.put("sidewalk:left","yes");
        ReviewPlan withSidewalk = new DirectDetailPlanner().plan(read(data,null,shape,Set.of()),
                drawing(DirectDetailPlanner.Tool.CURB,List.of(),8,18,35,null));
        check(withSidewalk.groups.stream().noneMatch(Group::eligible),
                "separate bays do not take space reserved for a tagged curbside sidewalk");
    }

    private static void drawTrees() {
        DataSet data = new DataSet();
        rectangle(data,9,3,2,5,Map.of("building","yes"));
        node(data,25,5).put("natural","tree");
        DirectDetailPlanner engine = new DirectDetailPlanner();
        var row = drawing(DirectDetailPlanner.Tool.TREE_LINE,List.of(List.of(ll(0,5),ll(30,5),ll(30,15))),5,18,35,null);
        NeighbourhoodInput input = read(data,null,DirectDetailPlanner.treeContext(row),Set.of());
        List<Output> line = engine.plan(input,row).groups.get(0).outputs;
        check(line.size() == 7 && line.stream().noneMatch(o -> o.geometry.distance(
                org.openstreetmap.josm.plugins.virestrom.rural.RuralGeometry.GF.createPoint(NeighbourhoodInput.local(input.frame,ll(10,5)))) < 1),
                "tree spacing follows the line through bends while mapped obstacles leave gaps");
        var brush = drawing(DirectDetailPlanner.Tool.BRUSH,List.of(List.of(ll(0,40),ll(15,40)),
                List.of(ll(0,40),ll(15,40)),List.of(ll(100,40))),8,10,60,null);
        NeighbourhoodInput foliage = read(data,null,DirectDetailPlanner.treeContext(brush),Set.of());
        ReviewPlan plan = engine.plan(foliage,brush);
        Group group = plan.groups.get(0);
        check(group.eligible() && group.outputs.size() > 25, "dragging and clicking both produce a density-controlled tree brush");
        double emptyMiddle = NeighbourhoodInput.local(foliage.frame,ll(55,40)).x;
        check(group.outputs.stream().noneMatch(o -> Math.abs(o.geometry.getCoordinate().x-emptyMiddle) < 20)
                && group.outputs.stream().map(o -> o.geometry.toText()).distinct().count() == group.outputs.size(),
                "disjoint strokes leave untouched space and overlapping strokes do not double-plant");
        check(engine.plan(foliage,brush).groups.get(0).outputs.stream().map(o -> o.geometry.toText()).collect(Collectors.toList())
                .equals(group.outputs.stream().map(o -> o.geometry.toText()).collect(Collectors.toList())),
                "repeated brush previews are deterministic");
        var lowerDensity = drawing(DirectDetailPlanner.Tool.BRUSH,brush.strokes,8,10,20,null);
        check(engine.plan(foliage,lowerDensity).groups.get(0).outputs.size() < group.outputs.size(),
                "reducing brush density produces fewer trees");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
        checks++;
    }
}
