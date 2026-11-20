package org.openstreetmap.josm.plugins.virestrom.neighbourhood;

import java.util.*;
import org.locationtech.jts.geom.*;
import org.locationtech.jts.linearref.LengthIndexedLine;
import org.locationtech.jts.operation.distance.DistanceOp;
import org.openstreetmap.josm.data.osm.PrimitiveId;
import org.openstreetmap.josm.plugins.virestrom.neighbourhood.NeighbourhoodInput.Feature;
import org.openstreetmap.josm.plugins.virestrom.neighbourhood.ReviewPlan.Evidence;
import org.openstreetmap.josm.plugins.virestrom.neighbourhood.StreetNetwork.Projection;
import org.openstreetmap.josm.plugins.virestrom.neighbourhood.StreetNetwork.Street;
import static org.openstreetmap.josm.plugins.virestrom.rural.RuralGeometry.GF;

final class PlantingContext {
    static final class TreeSupport {
        final Evidence evidence;
        final List<PrimitiveId> sources;
        final String project, reason;
        final double start, end, offset, spacing, phase;
        final List<Double> mappedPositions;
        final int relevance;

        TreeSupport(Evidence evidence, List<PrimitiveId> sources, String project, String reason, double start, double end,
                double offset, double spacing, double phase, List<Double> mappedPositions, int relevance) {
            this.evidence = evidence;
            this.sources = List.copyOf(sources);
            this.project = project;
            this.reason = reason;
            this.start = start;
            this.end = end;
            this.offset = offset;
            this.spacing = spacing;
            this.phase = phase;
            this.mappedPositions = List.copyOf(mappedPositions);
            this.relevance = relevance;
        }
    }

    private static final class Tree {
        final Feature feature;
        final double along, offset;

        Tree(Feature feature, Projection p) {
            this.feature = feature;
            along = p.distance;
            offset = p.setback;
        }
    }

    private PlantingContext() { }

    static TreeSupport trees(NeighbourhoodInput input, Street street, boolean left, double start, double end, double width) {
        LengthIndexedLine indexed = new LengthIndexedLine(street.line);
        Geometry stretch = indexed.extractLine(start,end);
        List<Feature> near = input.near(stretch,35);
        TreeSupport mapped = mappedRows(street,left,start,end,width,near);
        if (mapped != null) return mapped;
        TreeSupport best = null;
        for (Feature f : near) {
            NeighbourhoodInput.checkCancelled();
            if (!publicGround(f)) continue;
            Geometry boundary = f.geometry.getBoundary();
            String name = f.get("name");
            if (name.isBlank()) name = f.has("amenity") ? f.get("amenity").replace('_',' ') : f.get("leisure").replace('_',' ');
            if (name.isBlank()) name = "public green";
            TreeSupport approach = publicApproach(input,street,left,start,end,width,f,name);
            if (approach != null && (best == null || approach.relevance > best.relevance)) best = approach;
            double run = Double.NaN;
            int count = Math.max(1,(int)Math.ceil((end-start)/3));
            for (int i = 0; i <= count+1; i++) {
                NeighbourhoodInput.checkCancelled();
                double along = start+(end-start)*i/count;
                Coordinate road = indexed.extractPoint(Math.min(along,end));
                Coordinate edge = DistanceOp.nearestPoints(boundary,GF.createPoint(road))[0];
                Projection p = new Projection(street.line,edge);
                double setback = road.distance(edge);
                boolean adjoins = i <= count && p.left == left && setback >= width-.2 && setback <= width+7
                        && Math.abs(p.distance-along) < 3
                        && !dividedFromSite(input,street,road,edge,null);
                if (adjoins) {
                    if (Double.isNaN(run)) run = along;
                } else if (!Double.isNaN(run)) {
                    double stop = start+(end-start)*(i-1)/count;
                    if (stop-run >= 19 && (best == null || best.relevance == 2 && stop-run > best.end-best.start))
                        best = new TreeSupport(Evidence.PUBLIC_APPROACH,List.of(f.id),f.key,
                                "Follows the mapped public edge of " + name + ".",run,stop,width+1.9,8,run+2,List.of(),2);
                    run = Double.NaN;
                }
            }
        }
        return best;
    }

    private static TreeSupport mappedRows(Street street, boolean left, double start, double end, double width,
            List<Feature> near) {
        List<Tree> trees = new ArrayList<>();
        for (Feature f : near) {
            if (!f.get("natural").equals("tree") || !(f.geometry instanceof Point)) continue;
            Coordinate c = f.geometry.getCoordinate();
            Projection p = new Projection(street.line,c);
            if (p.left == left && p.setback >= width+1.15 && p.setback <= width+8
                    && c.distance(p.point) <= width+8 && p.distance >= start-28 && p.distance <= end+28)
                trees.add(new Tree(f,p));
        }
        trees.sort(Comparator.comparingDouble((Tree t) -> t.along).thenComparing(t -> t.feature.key));
        TreeSupport best = null;
        Set<List<Tree>> checkedOffsets = new HashSet<>();
        for (Tree seed : trees) {
            NeighbourhoodInput.checkCancelled();
            List<Tree> aligned = new ArrayList<>();
            for (Tree t : trees) if (Math.abs(t.offset-seed.offset) <= 1.25) aligned.add(t);
            if (aligned.size() < 3 || best != null && aligned.size() <= best.sources.size() || !checkedOffsets.add(aligned)) continue;
            for (int i = 2; i < aligned.size(); i++) {
                Tree a = aligned.get(i-2), b = aligned.get(i-1), c = aligned.get(i);
                double first = b.along-a.along, second = c.along-b.along, spacing = (first+second)/2;
                if (Math.min(first,second) < 4 || Math.max(first,second) > 17
                        || Math.abs(first-second) > spacing*.30) continue;
                List<PrimitiveId> sources = new ArrayList<>();
                List<Double> positions = new ArrayList<>();
                String project = a.feature.key;
                for (Tree t : aligned) {
                    double slot = (t.along-a.along)/spacing;
                    if (Math.abs(slot-Math.rint(slot)) > .22 || Math.abs(t.offset-b.offset) > 1.25) continue;
                    if (!positions.isEmpty() && t.along-positions.get(positions.size()-1) < spacing*.65) continue;
                    positions.add(t.along);
                    sources.add(t.feature.id);
                    if (t.feature.key.compareTo(project) < 0) project = t.feature.key;
                }
                if (positions.size() < 3 || best != null && positions.size() <= best.sources.size()) continue;
                double lo = Math.max(start,positions.get(0)-spacing*2.2);
                double hi = Math.min(end,positions.get(positions.size()-1)+spacing*2.2);
                if (hi-lo < 4) continue;
                best = new TreeSupport(Evidence.MAPPED_TREES,sources,project,
                        "Continues the mapped tree row on this side of " + street.label() + ".",
                        lo,hi,(a.offset+b.offset+c.offset)/3,spacing,b.along,positions,3);
            }
        }
        return best;
    }

    private static boolean publicGround(Feature f) {
        return !f.uncertain && f.publicAccess() && f.geometry.getDimension() == 2
                && (Set.of("park","recreation_ground","playground","common","garden").contains(f.get("leisure"))
                    || Set.of("village_green","recreation_ground").contains(f.get("landuse"))
                    || Set.of("townhall","community_centre","library","school").contains(f.get("amenity")))
                && (!f.get("leisure").equals("garden") || Set.of("yes","permissive").contains(f.get("access")));
    }

    private static TreeSupport publicApproach(NeighbourhoodInput input, Street street, boolean left, double start,
            double end, double width, Feature grounds, String name) {
        Geometry boundary = grounds.geometry.getBoundary();
        TreeSupport best = null;
        for (Feature f : input.near(boundary,3)) {
            if (!(f.geometry instanceof Point) || !f.publicAccess()
                    || !(Set.of("yes","main").contains(f.get("entrance")) || f.get("barrier").equals("gate"))
                    || f.geometry.distance(boundary) > 2.5) continue;
            Coordinate entry = f.geometry.getCoordinate();
            Projection door = new Projection(street.line,entry);
            if (door.left != left && door.setback > .4) continue;
            Projection joined = door;
            Feature approach = null;
            if (door.setback > width+3 || dividedFromSite(input,street,door.point,entry,f.id)) {
                for (Feature route : input.near(f.geometry,2)) {
                    if (street.ways.contains(route) || !route.path() || !route.publicAccess() || !route.surface()
                            || route.geometry.getLength() > 40 || route.geometry.distance(f.geometry) > 1) continue;
                    for (Coordinate endpoint : List.of(route.geometry.getCoordinate(),route.geometry.getCoordinates()[route.nodes.size()-1])) {
                        Projection p = new Projection(street.line,endpoint);
                        if (p.setback < .5 || p.left == left && p.setback < width+2
                                && !dividedFromSite(input,street,p.point,endpoint,null)) {
                            approach = route;
                            joined = p;
                            break;
                        }
                    }
                    if (approach != null) break;
                }
                if (approach == null) continue;
            }
            if (joined.distance < start-2 || joined.distance > end+2) continue;
            double low = Math.max(start,joined.distance-29), high = Math.min(end,joined.distance+29);
            if (high-low < 22) continue;
            List<PrimitiveId> sources = new ArrayList<>(List.of(grounds.id,f.id));
            if (approach != null) sources.add(approach.id);
            TreeSupport candidate = new TreeSupport(Evidence.PUBLIC_APPROACH,sources,grounds.key,
                    "Follows the mapped approach to " + name + ".",low,high,width+1.9,8,joined.distance+4,List.of(),3);
            if (best == null || high-low > best.end-best.start) best = candidate;
        }
        return best;
    }

    private static boolean dividedFromSite(NeighbourhoodInput input, Street street, Coordinate a, Coordinate b, PrimitiveId entrance) {
        if (a.distance(b) < .05) return false;
        LineString access = GF.createLineString(new Coordinate[]{a,b});
        for (Feature f : input.near(access,0)) {
            if (street.ways.contains(f) || !f.geometry.intersects(access)) continue;
            if (f.uncertain || f.building() || f.has("waterway") || f.has("railway") || f.get("natural").equals("water")
                    || f.road() && f.surface()) return true;
            if (f.has("barrier") && !Set.of("gate","entrance","bollard").contains(f.get("barrier"))
                    && (entrance == null || !f.nodes.contains(entrance)
                        || Arrays.stream(f.geometry.intersection(access).getCoordinates()).anyMatch(c -> c.distance(b) > .25)))
                return true;
        }
        return false;
    }

}
