package org.openstreetmap.josm.plugins.virestrom.neighbourhood;

import java.util.*;
import java.util.stream.Collectors;
import org.locationtech.jts.algorithm.MinimumDiameter;
import org.locationtech.jts.geom.*;
import org.locationtech.jts.geom.util.AffineTransformation;
import org.locationtech.jts.operation.buffer.BufferOp;
import org.locationtech.jts.operation.buffer.BufferParameters;
import org.locationtech.jts.linearref.LengthIndexedLine;
import org.openstreetmap.josm.data.coor.LatLon;
import org.openstreetmap.josm.data.osm.PrimitiveId;
import org.openstreetmap.josm.plugins.virestrom.buildings.LocalFrame;
import org.openstreetmap.josm.plugins.virestrom.neighbourhood.NeighbourhoodInput.Feature;
import org.openstreetmap.josm.plugins.virestrom.neighbourhood.ReviewPlan.*;
import static org.openstreetmap.josm.plugins.virestrom.rural.RuralGeometry.*;

final class DirectDetailPlanner {
    enum Tool {
        LOT("Parking lot"), CURB("Street-side parking"), TREE_LINE("Tree line"), BRUSH("Tree brush"), AREA("Area suggestions");
        final String label;
        Tool(String label) { this.label = label; }
        boolean trees() { return this == TREE_LINE || this == BRUSH; }
        @Override public String toString() { return label; }
    }

    static final class Options {
        final Tool tool;
        final List<List<LatLon>> strokes;
        final double spacing, radius;
        final int density;
        final boolean perpendicular;
        final LatLon entrance;

        Options(Tool tool, List<List<LatLon>> strokes, double spacing, double radius, int density,
                boolean perpendicular, LatLon entrance) {
            this.tool = tool;
            this.strokes = List.copyOf(strokes);
            this.spacing = spacing;
            this.radius = radius;
            this.density = density;
            this.perpendicular = perpendicular;
            this.entrance = entrance;
        }
    }

    private static final double AISLE_HALF = 3;
    private static final double BAY_LENGTH = 5;
    private static final double BAY_WIDTH = 2.5;
    private static final int MAX_BRUSH_CELLS = 200_000;
    static final String LOT_ACCESS = "Parking access road";

    static List<LatLon> treeContext(Options options) {
        List<LatLon> points = options.strokes.stream().flatMap(List::stream).collect(Collectors.toList());
        if (points.isEmpty()) throw new IllegalArgumentException("Draw a tree line or brush stroke first.");
        LatLon first = points.get(0);
        LocalFrame frame = new LocalFrame(first.lat(),first.lon());
        Envelope env = new Envelope();
        for (LatLon point : points) env.expandToInclude(NeighbourhoodInput.local(frame,point));
        env.expandBy(options.tool == Tool.BRUSH ? options.radius+2 : 3);
        return List.of(NeighbourhoodInput.latLon(frame,new Coordinate(env.getMinX(),env.getMinY())),
                NeighbourhoodInput.latLon(frame,new Coordinate(env.getMaxX(),env.getMinY())),
                NeighbourhoodInput.latLon(frame,new Coordinate(env.getMaxX(),env.getMaxY())),
                NeighbourhoodInput.latLon(frame,new Coordinate(env.getMinX(),env.getMaxY())));
    }

    ReviewPlan plan(NeighbourhoodInput input, Options options) {
        List<Group> groups;
        switch (options.tool) {
            case LOT: groups = List.of(lot(input,options.entrance)); break;
            case CURB: groups = curb(input,options.perpendicular); break;
            case TREE_LINE: case BRUSH: groups = List.of(trees(input,options)); break;
            default: throw new IllegalArgumentException("Select a drawing tool.");
        }
        return new ReviewPlan(input,ReviewWriter.validateGeometry(input,groups),List.of());
    }

    private static Group trees(NeighbourhoodInput input, Options options) {
        List<Geometry> strokes = new ArrayList<>();
        for (List<LatLon> stroke : options.strokes) {
            if (stroke.isEmpty()) continue;
            Coordinate[] points = stroke.stream().map(p -> NeighbourhoodInput.local(input.frame,p)).toArray(Coordinate[]::new);
            strokes.add(points.length == 1 ? GF.createPoint(points[0]) : GF.createLineString(points));
        }
        boolean brush = options.tool == Tool.BRUSH;
        Geometry footprint;
        List<Coordinate> candidates = new ArrayList<>();
        if (brush) {
            footprint = union(strokes.stream().map(stroke -> stroke.buffer(options.radius,8)).collect(Collectors.toList()));
            double spacing = Math.sqrt(1000.0/options.density);
            int cells = 0;
            for (Polygon polygon : polygons(footprint)) {
                Envelope env = polygon.getEnvelopeInternal();
                var covered = org.locationtech.jts.geom.prep.PreparedGeometryFactory.prepare(polygon);
                for (long y = (long)Math.floor(env.getMinY()/spacing); y*spacing <= env.getMaxY(); y++) {
                    NeighbourhoodInput.checkCancelled();
                    for (long x = (long)Math.floor(env.getMinX()/spacing); x*spacing <= env.getMaxX(); x++) {
                        if (++cells > MAX_BRUSH_CELLS)
                            throw new IllegalArgumentException("This brush covers too much ground at this density. Use a smaller brush or lower density.");
                        long seed = mix(x*221057L+y*14372521L);
                        double dx = ((seed & 0xffff)/65535.0-.5)*.48;
                        double dy = (((seed >>> 16) & 0xffff)/65535.0-.5)*.48;
                        Coordinate p = new Coordinate((x+.5+dx)*spacing,(y+.5+dy)*spacing);
                        if (covered.covers(GF.createPoint(p))) candidates.add(p);
                    }
                }
            }
        } else {
            footprint = strokes.isEmpty() ? empty() : strokes.get(0);
            if (footprint instanceof LineString && footprint.getLength() > .05) {
                LengthIndexedLine line = new LengthIndexedLine(footprint);
                int count = (int)Math.floor((footprint.getLength()+.008)/options.spacing)+1;
                if (count > MAX_BRUSH_CELLS) throw new IllegalArgumentException("Use a shorter tree line or increase the spacing.");
                for (int i = 0; i < count; i++) candidates.add(line.extractPoint(i*options.spacing));
            }
        }
        List<Output> outputs = new ArrayList<>();
        Map<Coordinate,List<Coordinate>> occupied = new HashMap<>();
        double separation = brush ? Math.sqrt(1000.0/options.density)*.4 : Math.min(2,options.spacing*.5);
        for (Coordinate coordinate : candidates) {
            NeighbourhoodInput.checkCancelled();
            Point p = GF.createPoint(coordinate);
            if (blockedPoint(input,p)) continue;
            double x = Math.floor(coordinate.x/separation), y = Math.floor(coordinate.y/separation);
            boolean close = false;
            for (int dy = -1; dy <= 1 && !close; dy++) for (int dx = -1; dx <= 1 && !close; dx++)
                close = occupied.getOrDefault(new Coordinate(x+dx,y+dy),List.of()).stream().anyMatch(c -> c.distance(coordinate) < separation);
            if (close) continue;
            occupied.computeIfAbsent(new Coordinate(x,y),key -> new ArrayList<>()).add(coordinate);
            outputs.add(new Output(p,Map.of("natural","tree"),"Tree"));
        }
        String reason = outputs.isEmpty() ? "No trees fit in the sketch. Move the sketch away from mapped obstacles or adjust the tree spacing."
                : outputs.size() + " trees. " + (candidates.size()-outputs.size()) + " positions skipped for clearance or spacing.";
        return group(brush ? "draw/brush" : "draw/tree-line",options.tool.label,reason,Category.TREES,footprint,outputs);
    }

    private static boolean blockedPoint(NeighbourhoodInput input, Point p) {
        for (Feature f : input.near(p,25)) {
            if (!blocks(f) && !f.get("natural").equals("tree")) continue;
            double clearance = f.road() ? f.halfWidth()+1 : f.get("natural").equals("tree") ? 2.5 : 1;
            if (f.geometry.distance(p) < clearance) return true;
        }
        return false;
    }

    private static boolean blocks(Feature f) {
        return f.uncertain || f.building() || f.has("building:part") || f.has("barrier") || f.has("railway")
                || f.has("waterway") || f.has("entrance") || f.has("surface") && f.get("surface").equals("water")
                || Set.of("coastline","water","wetland","tree","tree_row","wood").contains(f.get("natural"))
                || Set.of("parking","parking_space","fuel").contains(f.get("amenity"))
                || Set.of("playground","pitch","swimming_pool").contains(f.get("leisure"))
                || Set.of("forest","reservoir","railway").contains(f.get("landuse"))
                || (f.road() || f.path()) && f.surface();
    }

    private static Geometry obstacles(NeighbourhoodInput input, Geometry work, Set<Feature> ignored, double margin) {
        List<Geometry> blocks = new ArrayList<>();
        for (Feature f : input.near(work,26)) {
            NeighbourhoodInput.checkCancelled();
            if (ignored.contains(f) || !blocks(f)) continue;
            double distance = margin + (f.road() ? f.halfWidth() : f.path() ? 1.25 : 0);
            if (f.geometry.distance(work) <= distance) blocks.add(f.geometry.buffer(distance,5));
        }
        return union(blocks);
    }

    private static Group lot(NeighbourhoodInput input, LatLon entrance) {
        Feature existing = input.near(input.mask,0).stream().filter(f -> f.get("amenity").equals("parking")
                && Set.of("","surface").contains(f.get("parking")))
                .filter(f -> f.geometry.getDimension() == 2 && f.geometry.equalsTopo(input.mask)).findFirst().orElse(null);
        if (input.mask.getArea() > 250_000) throw new IllegalArgumentException("Draw a smaller parking lot, up to 25 hectares.");
        Geometry free = difference(input.mask,obstacles(input,input.mask,existing == null ? Set.of() : Set.of(existing),.35));
        LotLayout best = null;
        for (Polygon area : polygons(free)) {
            NeighbourhoodInput.checkCancelled();
            if (area.getArea() < 55) continue;
            Coordinate[] rectangle = new MinimumDiameter(area).getMinimumRectangle().getCoordinates();
            if (rectangle.length < 3) continue;
            Coordinate a = rectangle[0], b = rectangle[1];
            double angle = Math.atan2(b.y-a.y,b.x-a.x);
            for (double heading : new double[]{angle,angle+Math.PI/2}) {
                LotLayout next = lotLayout(input,area,heading,entrance,existing);
                if (next != null && (best == null || next.bays.size() > best.bays.size())) best = next;
            }
        }
        if (best == null) return group("draw/lot","Parking lot",entrance == null
                ? "The outline has no clear space for a 6 m aisle and a bay row."
                : "The picked road has no clear connection to an aisle end. Pick a different connection or clear the entrance.",
                Category.PARKING,input.mask,List.of());
        Output access = entrance == null ? parkingAccess(input,best,null,existing) : best.access;
        Geometry outline = existing == null ? fittedOutline(best,access) : best.outline;
        List<Output> outputs = new ArrayList<>();
        if (existing == null) outputs.add(new Output(outline,Map.of("amenity","parking","parking","surface"),"Lot outline"));
        for (Geometry bay : best.bays) outputs.add(new Output(bay,Map.of("amenity","parking_space"),"Parking space"));
        for (LineString aisle : best.aisles)
            outputs.add(new Output(aisle,Map.of("highway","service","service","parking_aisle"),"Parking aisle"));
        if (best.spine != null) outputs.add(new Output(best.spine,Map.of("highway","service"),"Aisle connector"));
        if (access != null) outputs.add(access);
        return group("draw/lot","Parking lot",best.bays.size()+" spaces · "+best.aisles.size()+" aisles"
                +(access == null ? " · Pick an entrance to connect the lot to a road." : " · Connected to a mapped road."),
                Category.PARKING,outline,outputs);
    }

    private static Geometry fittedOutline(LotLayout lot, Output access) {
        List<Geometry> footprint = new ArrayList<>();
        // Slightly overlap the bay edges with the driving surface, so individual spaces do not etch notches into the outline.
        for (Geometry bay : lot.bays) footprint.add(squaredBuffer(bay,.25));
        for (LineString aisle : lot.aisles) footprint.add(squaredBuffer(aisle,AISLE_HALF));
        if (lot.spine != null) footprint.add(squaredBuffer(lot.spine,AISLE_HALF));
        if (access != null) footprint.add(squaredBuffer(access.geometry,AISLE_HALF));
        Geometry used = intersection(lot.outline,union(footprint));
        List<Polygon> parts = polygons(used);
        return parts.size() == 1 ? parts.get(0) : GF.createMultiPolygon(parts.toArray(new Polygon[0]));
    }

    private static Geometry squaredBuffer(Geometry geometry, double width) {
        return BufferOp.bufferOp(geometry,width,new BufferParameters(1,BufferParameters.CAP_SQUARE,
                BufferParameters.JOIN_MITRE,2));
    }

    private static final class LotLayout {
        final Geometry outline;
        final List<Geometry> bays;
        final List<LineString> aisles;
        final LineString spine;
        Output access;

        LotLayout(Geometry outline, List<Geometry> bays, List<LineString> aisles, LineString spine) {
            this.outline = outline;
            this.bays = bays;
            this.aisles = aisles;
            this.spine = spine;
        }
    }

    private static LotLayout lotLayout(NeighbourhoodInput input, Polygon outline, double heading, LatLon entrance, Feature existing) {
        Coordinate centre = outline.getCentroid().getCoordinate();
        AffineTransformation rotate = AffineTransformation.rotationInstance(-heading,centre.x,centre.y);
        AffineTransformation back = AffineTransformation.rotationInstance(heading,centre.x,centre.y);
        Geometry area = rotate.transform(outline);
        Geometry centreSpace = inset(area,AISLE_HALF+.05);
        if (centreSpace.isEmpty()) return null;
        Envelope extent = centreSpace.getEnvelopeInternal();
        LotLayout best = null;
        for (double phase = .1; phase < 16.4 && phase < extent.getHeight(); phase += 1.4) {
            NeighbourhoodInput.checkCancelled();
            List<LineString> aisles = new ArrayList<>();
            for (double y = extent.getMinY()+phase; y <= extent.getMaxY(); y += 16.4) {
                LineString axis = segment(new Coordinate(extent.getMinX()-1,y),new Coordinate(extent.getMaxX()+1,y));
                for (LineString line : lines(intersection(centreSpace,axis))) if (line.getLength() >= 5) aisles.add(line);
            }
            for (LineString aisle : aisles) {
                LotLayout single = buildLot(outline,area,back,List.of(aisle),null);
                best = largerConnectedLot(input,best,single,entrance,existing);
            }
            if (aisles.size() < 2) continue;
            // Try a cross-aisle near either end. Shared vertices connect it to each retained aisle.
            for (boolean left : new boolean[]{true,false}) {
                double x = left ? extent.getMinX()+1 : extent.getMaxX()-1;
                LineString cross = segment(new Coordinate(x,extent.getMinY()-1),new Coordinate(x,extent.getMaxY()+1));
                for (LineString spine : lines(intersection(centreSpace,cross))) {
                    List<LineString> connected = aisles.stream().filter(a -> a.distance(spine) < .001).collect(Collectors.toList());
                    if (connected.size() < 2) continue;
                    LotLayout combined = buildLot(outline,area,back,connected,x);
                    best = largerConnectedLot(input,best,combined,entrance,existing);
                }
            }
        }
        return best;
    }

    private static LotLayout largerConnectedLot(NeighbourhoodInput input, LotLayout best, LotLayout candidate,
            LatLon entrance, Feature existing) {
        if (candidate == null || best != null && candidate.bays.size() <= best.bays.size()) return best;
        if (entrance != null) {
            candidate.access = parkingAccess(input,candidate,entrance,existing);
            if (candidate.access == null) return best;
        }
        return candidate;
    }

    private static LotLayout buildLot(Polygon outline, Geometry area, AffineTransformation back,
            List<LineString> rows, Double crossX) {
        var covered = org.locationtech.jts.geom.prep.PreparedGeometryFactory.prepare(area);
        List<Geometry> spaces = new ArrayList<>();
        List<LineString> aisles = new ArrayList<>();
        List<Coordinate> joints = new ArrayList<>();
        for (LineString row : rows) {
            Envelope env = row.getEnvelopeInternal();
            double y = row.getCoordinate().y;
            int before = spaces.size();
            double firstBay = Double.POSITIVE_INFINITY, lastBay = Double.NEGATIVE_INFINITY;
            for (double x = env.getMinX()+.15; x+BAY_WIDTH <= env.getMaxX(); x += BAY_WIDTH) {
                if (crossX != null && x < crossX+AISLE_HALF+.2 && x+BAY_WIDTH > crossX-AISLE_HALF-.2) continue;
                for (int side : new int[]{-1,1}) {
                    double near = y+side*(AISLE_HALF+.1), far = near+side*BAY_LENGTH;
                    Polygon bay = rectangle(x,Math.min(near,far),x+BAY_WIDTH,Math.max(near,far));
                    if (covered.covers(bay)) {
                        spaces.add(back.transform(bay));
                        firstBay = Math.min(firstBay,x);
                        lastBay = Math.max(lastBay,x+BAY_WIDTH);
                    }
                }
            }
            if (spaces.size() == before) continue;
            double first = Math.max(env.getMinX(),firstBay-AISLE_HALF);
            double last = Math.min(env.getMaxX(),lastBay+AISLE_HALF);
            if (crossX != null) {
                first = Math.min(first,crossX);
                last = Math.max(last,crossX);
                joints.add(new Coordinate(crossX,y));
            }
            List<Coordinate> chain = new ArrayList<>();
            chain.add(new Coordinate(first,y));
            if (crossX != null && crossX > first && crossX < last) chain.add(new Coordinate(crossX,y));
            chain.add(new Coordinate(last,y));
            aisles.add((LineString)back.transform(GF.createLineString(chain.toArray(new Coordinate[0]))));
        }
        if (spaces.isEmpty() || crossX != null && joints.size() < 2) return null;
        LineString spine = null;
        if (crossX != null) {
            joints.sort(Comparator.comparingDouble(c -> c.y));
            spine = (LineString)back.transform(GF.createLineString(joints.toArray(new Coordinate[0])));
        }
        return new LotLayout(outline,spaces,aisles,spine);
    }

    private static Output parkingAccess(NeighbourhoodInput input, LotLayout lot, LatLon requested, Feature existing) {
        Point picked = requested == null ? null : GF.createPoint(NeighbourhoodInput.local(input.frame,requested));
        List<Feature> candidates = input.near(picked == null ? lot.outline : picked,picked == null ? 10 : 15);
        Geometry permitted = input.mask.buffer(11.5);
        Output best = null;
        double score = Double.POSITIVE_INFINITY;
        for (Feature road : candidates) {
            if (!road.road() || !road.surface() || Set.of("motorway","trunk","pedestrian").contains(road.get("highway"))
                    || road.get("motor_vehicle").equals("no") || road.get("access").equals("no")) continue;
            if (picked == null && (!road.get("highway").equals("service") || !road.publicAccess())) continue;
            Set<Feature> ignored = existing == null ? Set.of(road) : Set.of(road,existing);
            List<LineString> lines = new ArrayList<>(lot.aisles);
            if (lot.spine != null) lines.add(lot.spine);
            for (LineString aisle : lines) for (Coordinate end : List.of(aisle.getCoordinateN(0),aisle.getEndPoint().getCoordinate())) {
                Anchor anchor = DetailPlanner.anchor(road,picked == null ? end : picked.getCoordinate());
                if (picked == null && anchor.node == null || picked != null && picked.getCoordinate().distance(anchor.location) > 15) continue;
                if (anchor.location.distance(end) > 24 || anchor.location.distance(end) < .05) continue;
                LineString link = segment(anchor.location,end);
                if (!permitted.covers(link) || intersection(link,road.geometry.buffer(.12)).getLength() > .65
                        || lot.bays.stream().anyMatch(bay -> bay.distance(link) < 2.7)
                        || lines.stream().anyMatch(a -> intersection(link,a.buffer(.10)).getLength() > .6)
                        || obstacles(input,link,ignored,2.7).intersects(link)) continue;
                double value = link.getLength() + (picked == null ? 0 : 3*picked.getCoordinate().distance(anchor.location));
                if (value < score) {
                    best = new Output(link,Map.of("highway","service"),Map.of(0,anchor),LOT_ACCESS);
                    score = value;
                }
            }
        }
        return best;
    }

    private static List<Group> curb(NeighbourhoodInput input, boolean perpendicular) {
        List<Group> groups = new ArrayList<>();
        List<Geometry> proposed = new ArrayList<>();
        Geometry mask = input.mask;
        var inside = org.locationtech.jts.geom.prep.PreparedGeometryFactory.prepare(mask);
        Geometry context = mask.buffer(31);
        double depth = perpendicular ? 5 : 2.25, space = perpendicular ? 2.5 : 6;
        Set<String> roads = Set.of("residential","living_street","unclassified","tertiary","service");
        for (Feature road : input.near(mask,7)) {
            NeighbourhoodInput.checkCancelled();
            if (!road.road() || !road.surface() || !roads.contains(road.get("highway")) || !road.publicAccess()
                    || road.get("service").equals("driveway") || road.get("motor_vehicle").equals("no")
                    || road.halfWidth()*2 < (perpendicular ? 6 : 4.8)) continue;
            LineString line = (LineString)road.geometry;
            double size = line.getLength();
            LengthIndexedLine indexed = new LengthIndexedLine(line);
            Geometry nearbyLine = intersection(line,context);
            if (nearbyLine.isEmpty()) continue;
            List<Geometry> gaps = new ArrayList<>();
            List<Coordinate> crossings = new ArrayList<>();
            Set<PrimitiveId> junctions = new HashSet<>();
            for (Feature f : input.near(nearbyLine,road.halfWidth()+depth+9)) if (f != road && f.surface()) {
                if (f.road()) junctions.addAll(f.nodes);
                if (Set.of("crossing","traffic_signals","bus_stop").contains(f.get("highway"))
                        && f.geometry instanceof Point && f.geometry.distance(line) < road.halfWidth()+3)
                    crossings.add(f.geometry.getCoordinate());
            }
            Coordinate[] nodes = line.getCoordinates();
            for (int i = 0; i < nodes.length; i++) if (junctions.contains(road.nodes.get(i))) crossings.add(nodes[i]);
            for (Coordinate crossing : crossings) {
                Point point = GF.createPoint(crossing);
                if (point.distance(mask) < 8) gaps.add(point.buffer(7));
            }
            Geometry localRoad = intersection(mask,nearbyLine.buffer(road.halfWidth()+depth+1));
            gaps.add(obstacles(input,localRoad,Set.of(road),.7));
            var blockers = org.locationtech.jts.geom.prep.PreparedGeometryFactory.prepare(union(gaps));
            List<double[]> intervals = new ArrayList<>();
            for (LineString part : lines(nearbyLine)) {
                double low = indexed.project(part.getCoordinateN(0)), high = indexed.project(part.getEndPoint().getCoordinate());
                intervals.add(new double[]{Math.min(low,high),Math.max(low,high)});
            }
            for (boolean left : new boolean[]{true,false}) {
                String side = left ? "left" : "right";
                if (road.tags.keySet().stream().anyMatch(k -> k.startsWith("parking:"+side) || k.startsWith("parking:both")
                        || k.startsWith("parking:lane:") || k.startsWith("parking:condition:"))
                        || hasCurbSidewalk(road,side)) continue;
                List<Geometry> bays = new ArrayList<>();
                Set<Long> visited = new HashSet<>();
                for (double[] interval : intervals) for (long slot = Math.max(0,(long)Math.floor((interval[0]-5)/space));
                        5+slot*space+space <= Math.min(size-5,interval[1]+space); slot++) {
                    NeighbourhoodInput.checkCancelled();
                    if (!visited.add(slot)) continue;
                    double start = 5+slot*space;
                    Coordinate a = indexed.extractPoint(start), b = indexed.extractPoint(start+space);
                    double length = a.distance(b);
                    if (length < space*.94) continue;
                    double sign = left ? 1 : -1;
                    double dx = sign*(a.y-b.y)/length, dy = sign*(b.x-a.x)/length;
                    double inner = road.halfWidth()+.12, outer = inner+depth;
                    Polygon bay = GF.createPolygon(new Coordinate[]{shift(a,dx,dy,inner),shift(b,dx,dy,inner),
                            shift(b,dx,dy,outer),shift(a,dx,dy,outer),shift(a,dx,dy,inner)});
                    if (!inside.covers(bay) || blockers.intersects(bay)
                            || bay.distance(indexed.extractLine(start,start+space)) < road.halfWidth()-.05
                            || proposed.stream().anyMatch(other -> overlapsArea(bay,other))) continue;
                    bays.add(bay);
                }
                if (bays.isEmpty()) continue;
                Geometry shape = union(bays);
                proposed.add(shape);
                Map<String,String> tags = Map.of("amenity","parking","parking","street_side",
                        "orientation",perpendicular ? "perpendicular" : "parallel");
                List<Output> outputs = polygons(shape).stream().map(p -> new Output(p,tags,"Parking bay")).collect(Collectors.toList());
                String name = road.get("name").isBlank() ? "Way "+road.id.getUniqueId() : road.get("name");
                groups.add(new Group("draw/curb/"+road.key+"/"+side,name,"Street-side parking · "+side,
                        bays.size()+" spaces fit within this side of the outline.",Category.PARKING,shape,outputs,true,false,List.of()));
            }
        }
        return groups.isEmpty() ? List.of(group("draw/curb","Street-side parking",
                "No clear bays fit inside this outline. Include the space beside a suitable street.",Category.PARKING,mask,List.of())) : groups;
    }

    private static boolean hasCurbSidewalk(Feature road, String side) {
        String sidewalk = road.get("sidewalk:"+side);
        if (sidewalk.isEmpty()) sidewalk = road.get("sidewalk:both");
        if (!sidewalk.isEmpty()) return Set.of("yes","separate").contains(sidewalk);
        return Set.of("yes","both","separate",side).contains(road.get("sidewalk"));
    }

    private static boolean overlapsArea(Geometry a, Geometry b) {
        return a.getEnvelopeInternal().intersects(b.getEnvelopeInternal()) && intersection(a,b).getArea() > .02;
    }

    private static List<LineString> lines(Geometry geometry) {
        List<LineString> result = new ArrayList<>();
        addLines(geometry,result);
        return result;
    }

    private static void addLines(Geometry geometry, List<LineString> result) {
        if (geometry instanceof LineString && !geometry.isEmpty()) result.add((LineString)geometry);
        else if (geometry instanceof GeometryCollection) for (int i = 0; i < geometry.getNumGeometries(); i++)
            addLines(geometry.getGeometryN(i),result);
    }

    private static Group group(String key, String title, String reason, Category category, Geometry geometry, List<Output> outputs) {
        return new Group(key,title,title,reason,category,geometry,outputs,!outputs.isEmpty(),outputs.isEmpty(),List.of());
    }

    private static Coordinate shift(Coordinate a, double x, double y, double distance) {
        return new Coordinate(a.x+x*distance,a.y+y*distance);
    }

    private static LineString segment(Coordinate a, Coordinate b) {
        return GF.createLineString(new Coordinate[]{a,b});
    }

    private static Polygon rectangle(double x, double y, double xx, double yy) {
        return GF.createPolygon(new Coordinate[]{new Coordinate(x,y),new Coordinate(xx,y),new Coordinate(xx,yy),
                new Coordinate(x,yy),new Coordinate(x,y)});
    }
}
