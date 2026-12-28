package org.openstreetmap.josm.plugins.virestrom.rural;

import java.util.*;
import org.locationtech.jts.geom.*;
import org.locationtech.jts.index.strtree.STRtree;
import org.locationtech.jts.operation.overlayng.CoverageUnion;
import org.locationtech.jts.operation.overlayng.UnaryUnionNG;
import org.locationtech.jts.operation.polygonize.Polygonizer;
import org.openstreetmap.josm.plugins.virestrom.rural.RuralPlan.Block;
import org.openstreetmap.josm.plugins.virestrom.rural.RuralPlan.Candidate;

import static org.openstreetmap.josm.plugins.virestrom.rural.RuralGeometry.*;

/** Assigns cover to individual plots, then dissolves edges between plots of the same kind. */
final class PatchworkCover {
    private static final PrecisionModel EDGE_GRID = new PrecisionModel(10_000_000);

    private static final class Plot {
        final int order;
        final Polygon geometry;
        final Coordinate center;
        final double area;
        final Set<Plot> neighbors = new LinkedHashSet<>();
        Map<String,String> tags;

        Plot(int order, Polygon geometry) {
            this.order = order;
            this.geometry = geometry;
            center = geometry.getCentroid().getCoordinate();
            area = geometry.getArea();
        }
    }

    static void merge(List<Block> blocks, RuralSettings settings, Runnable checkCancelled) {
        merge(blocks,settings,checkCancelled,null);
    }

    static void merge(List<Block> blocks, RuralSettings settings, Runnable checkCancelled, PassamaqueetsLandscape landscape) {
        List<List<Plot>> byBlock = new ArrayList<>();
        List<Plot> plots = new ArrayList<>();
        for (Block block : blocks) {
            checkCancelled.run();
            List<Plot> fields = nodedPlots(block.candidates, plots.size());
            byBlock.add(fields);
            plots.addAll(fields);
        }
        plots.sort(Comparator.comparingDouble((Plot p) -> p.area).reversed().thenComparingInt(p -> p.order));
        double totalArea = plots.stream().mapToDouble(p -> p.area).sum();
        double totalWeight = settings.weights.values().stream().mapToDouble(Integer::doubleValue).sum();
        Map<Map<String,String>, Double> remaining = new LinkedHashMap<>();
        settings.weights.forEach((tags, weight) -> {
            if (weight > 0) remaining.put(tags, totalArea * weight / totalWeight);
        });
        for (Plot seed : plots) {
            checkCancelled.run();
            if (seed.tags != null) continue;
            Map<String,String> tags = Collections.max(remaining.entrySet(), Map.Entry.comparingByValue()).getKey();
            double target = Math.min(settings.groupArea, remaining.get(tags));
            remaining.merge(tags, -assignNeighbors(seed, tags, target, checkCancelled), Double::sum);
        }
        for (int i = 0; i < blocks.size(); i++) {
            checkCancelled.run();
            Block block = blocks.get(i);
            dissolve(block, byBlock.get(i), settings.layout.toString());
            if (settings.layout == RuralSettings.Layout.PASSAMAQUEETS)
                PassamaqueetsCurves.smooth(block, checkCancelled, settings.pass.straightness);
            if (landscape != null)
                landscape.finish(block, settings.pass.treeRows == 0 ? List.of() : internalEdges(byBlock.get(i)));
        }
    }

    // Recover only shared edges that disappeared when neighboring farmland plots merged.
    private static List<LineString> internalEdges(List<Plot> plots) {
        Map<LineSegment, Plot> edges = new HashMap<>();
        org.locationtech.jts.operation.linemerge.LineMerger merger = new org.locationtech.jts.operation.linemerge.LineMerger();
        for (Plot plot : plots) {
            if (!"farmland".equals(plot.tags.get("landuse"))) continue;
            Geometry boundary = plot.geometry.getBoundary();
            for (int j = 0; j < boundary.getNumGeometries(); j++) {
                Coordinate[] points = boundary.getGeometryN(j).getCoordinates();
                for (int k = 1; k < points.length; k++) {
                    LineSegment edge = new LineSegment(points[k-1],points[k]);
                    edge.normalize();
                    Plot neighbor = edges.putIfAbsent(edge,plot);
                    if (neighbor != null && neighbor.tags.equals(plot.tags)) merger.add(edge.toGeometry(GF));
                }
            }
        }
        List<LineString> result = new ArrayList<>();
        for (Object line : merger.getMergedLineStrings()) result.add((LineString)line);
        return result;
    }

    private static List<Plot> nodedPlots(List<Candidate> candidates, int start) {
        if (candidates.isEmpty()) return List.of();
        List<Geometry> rings = new ArrayList<>();
        STRtree originals = new STRtree();
        for (Candidate candidate : candidates) {
            Polygon polygon = candidate.geometry;
            originals.insert(polygon.getEnvelopeInternal(), polygon);
            rings.add(polygon.getBoundary());
        }
        // Node all boundaries together so a long side and several short ones use the same edges.
        Polygonizer polygonizer = new Polygonizer();
        polygonizer.add(UnaryUnionNG.union(rings, GF, EDGE_GRID));
        List<Polygon> fields = new ArrayList<>();
        for (Object face : polygonizer.getPolygons()) {
            Polygon polygon = (Polygon) face;
            Point inside = polygon.getInteriorPoint();
            for (Object match : originals.query(inside.getEnvelopeInternal())) {
                if (((Polygon) match).covers(inside)) {
                    fields.add(polygon);
                    break;
                }
            }
        }
        fields.sort(Comparator.comparingDouble((Polygon p) -> p.getEnvelopeInternal().getMinX())
                .thenComparingDouble(p -> p.getEnvelopeInternal().getMinY()).thenComparingDouble(Polygon::getArea));
        Map<LineSegment, Plot> edges = new HashMap<>();
        List<Plot> result = new ArrayList<>();
        for (Polygon polygon : fields) {
            Plot plot = new Plot(start + result.size(), polygon);
            result.add(plot);
            addNeighbors(plot, polygon.getExteriorRing(), edges);
            for (int i = 0; i < polygon.getNumInteriorRing(); i++)
                addNeighbors(plot, polygon.getInteriorRingN(i), edges);
        }
        return result;
    }

    private static void addNeighbors(Plot plot, LineString ring, Map<LineSegment, Plot> edges) {
        Coordinate[] points = ring.getCoordinates();
        for (int i = 1; i < points.length; i++) {
            LineSegment edge = new LineSegment(points[i - 1], points[i]);
            edge.normalize();
            Plot neighbor = edges.putIfAbsent(edge, plot);
            if (neighbor != null && neighbor != plot) {
                plot.neighbors.add(neighbor);
                neighbor.neighbors.add(plot);
            }
        }
    }

    private static double assignNeighbors(Plot seed, Map<String,String> tags, double target, Runnable checkCancelled) {
        seed.tags = tags;
        double assigned = seed.area;
        PriorityQueue<Plot> nearby = new PriorityQueue<>(Comparator
                .comparingDouble((Plot plot) -> plot.center.distance(seed.center)).thenComparingInt(plot -> plot.order));
        nearby.addAll(seed.neighbors);
        while (assigned < target && !nearby.isEmpty()) {
            checkCancelled.run();
            Plot next = nearby.remove();
            if (next.tags != null || assigned + next.area / 2 > target) continue;
            next.tags = tags;
            assigned += next.area;
            for (Plot neighbor : next.neighbors) if (neighbor.tags == null) nearby.add(neighbor);
        }
        return assigned;
    }

    private static void dissolve(Block block, List<Plot> plots, String layout) {
        Map<Map<String,String>, List<Polygon>> byTags = new LinkedHashMap<>();
        for (Plot plot : plots) byTags.computeIfAbsent(plot.tags, tags -> new ArrayList<>()).add(plot.geometry);
        block.candidates.clear();
        byTags.forEach((tags, fields) -> {
            Geometry dissolved = CoverageUnion.union(GF.createGeometryCollection(fields.toArray(new Polygon[0])));
            for (Polygon polygon : polygons(dissolved)) {
                String id = Long.toHexString(block.id) + "/" + block.candidates.size();
                block.candidates.add(new Candidate(id, block.id, tags, polygon, layout));
            }
        });
    }
}
