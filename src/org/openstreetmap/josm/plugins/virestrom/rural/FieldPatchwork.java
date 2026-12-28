package org.openstreetmap.josm.plugins.virestrom.rural;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.Envelope;
import org.locationtech.jts.geom.Polygon;
import org.locationtech.jts.geom.util.AffineTransformation;
import org.locationtech.jts.operation.polygonize.Polygonizer;

import static org.openstreetmap.josm.plugins.virestrom.rural.RuralGeometry.*;

/** Subdivides usable land into local groups of fields. Each cut is a shared edge. */
final class FieldPatchwork {
    private static final int MAX_DEPTH = 24;
    private static final int MAX_FIELDS_PER_COMPONENT = 1000;
    private final Random random;
    private final Runnable checkCancelled;
    private final double typicalArea;
    private final RuralSettings.PassamaqueetsOptions options;
    FieldPatchwork(Polygon component, double fieldArea, long layoutSeed, Runnable checkCancelled) {
        this(component,fieldArea,layoutSeed,checkCancelled,RuralSettings.DEFAULT_PASS);
    }

    FieldPatchwork(Polygon component, double fieldArea, long layoutSeed, Runnable checkCancelled,
                   RuralSettings.PassamaqueetsOptions options) {
        this.options = options;
        random = new Random(geometryId(component) ^ layoutSeed);
        this.checkCancelled = checkCancelled;
        // Scale up tiny requested fields on very large outlines to keep review manageable.
        typicalArea = Math.max(fieldArea, component.getArea() / 500);
    }

    List<Polygon> divide(Polygon component) {
        List<Polygon> fields = new ArrayList<>();
        divideGroups(component, fields, 0);
        return fields;
    }

    List<Polygon> regularPlots(Polygon component) {
        List<Polygon> plots = new ArrayList<>();
        divideRegular(component, plots, 0);
        return plots;
    }

    // Prefer the short crossing of each plot, with broad bends and nearly square junctions.
    private void divideRegular(Polygon plot, List<Polygon> plots, int depth) {
        // Stabilize the starting vertex before summing bearings and noding subsequent cuts.
        plot = (Polygon)plot.norm();
        checkCancelled.run();
        if (depth < MAX_DEPTH && plots.size() < MAX_FIELDS_PER_COMPONENT
                && plot.getArea() > typicalArea * between(1.22, 1.85)) {
            double axis = edgeDirection(plot);
            Envelope bounds = alignedBounds(plot, axis);
            if (bounds.getWidth() > bounds.getHeight()) axis += Math.PI / 2;
            for (int attempt = 0; attempt < 4; attempt++) {
                double angle = axis + (attempt < 2 ? 0 : Math.PI / 2) + Math.toRadians(between(-options.angle, options.angle));
                List<Polygon> parts = split(plot, angle, between(.39, .61), typicalArea * .32, false, false, true);
                if (parts.isEmpty()) continue;
                for (Polygon part : parts) divideRegular(part, plots, depth + 1);
                return;
            }
        }
        plots.add(plot);
    }

    private void divideGroups(Polygon group, List<Polygon> fields, int depth) {
        checkCancelled.run();
        double direction = edgeDirection(group);
        double groupLimit = typicalArea * between(5.5, 10.5);
        if (group.getArea() > groupLimit && depth < MAX_DEPTH) {
            // The longer divisions read as changes in field orientation across the landscape.
            double angle = direction + Math.toRadians(between(-28, 28));
            List<Polygon> parts = trySplit(group, angle, typicalArea * 1.4, true);
            if (!parts.isEmpty()) {
                for (Polygon part : parts) divideGroups(part, fields, depth + 1);
                return;
            }
        }
        double localSize = typicalArea * between(.65, 1.45);
        divideFields(group, fields, direction + Math.toRadians(between(-16, 16)), localSize, depth);
    }

    private void divideFields(Polygon field, List<Polygon> fields, double direction, double localSize, int depth) {
        checkCancelled.run();
        // Some broad fields survive among tighter runs of strips and smaller plots.
        double limit = localSize * (random.nextDouble() < .16 ? between(2.5, 5.4) : between(1.2, 1.9));
        if (field.getArea() > limit && depth < MAX_DEPTH && fields.size() < MAX_FIELDS_PER_COMPONENT) {
            double angle = direction + Math.toRadians(between(-12, 12));
            List<Polygon> parts = trySplit(field, angle, typicalArea * .16, false);
            if (!parts.isEmpty()) {
                for (Polygon part : parts) divideFields(part, fields, direction, localSize, depth + 1);
                return;
            }
        }
        fields.add(field);
    }

    private List<Polygon> trySplit(Polygon parent, double preferred, double minArea, boolean group) {
        // Vary the dominant cut direction, while keeping long strips in the same local family.
        Envelope bounds = alignedBounds(parent, preferred);
        boolean followLongSide = group ? random.nextDouble() < .25 : random.nextDouble() < .40;
        boolean horizontal = (bounds.getWidth() < bounds.getHeight()) != followLongSide;
        double firstAngle = preferred + (horizontal ? 0 : Math.PI / 2);
        for (int attempt = 0; attempt < 4; attempt++) {
            double angle = firstAngle + (attempt < 2 ? 0 : Math.PI / 2);
            double position = attempt % 2 == 0 ? between(.25, .72) : between(.42, .58);
            List<Polygon> result = split(parent, angle, position, minArea, group, attempt % 2 == 0, false);
            if (!result.isEmpty()) return result;
        }
        return List.of();
    }

    private List<Polygon> split(Polygon parent, double angle, double position, double minArea,
                                boolean group, boolean varied, boolean regular) {
        Envelope bounds = alignedBounds(parent, angle);
        double length = bounds.getWidth(), breadth = bounds.getHeight();
        double minWidth = Math.min(18, Math.sqrt(typicalArea) * .14);
        if (breadth < 2 * minWidth || length < minWidth) return List.of();
        double start = bounds.getMinX(), end = bounds.getMaxX();
        double middle = bounds.getMinY() + breadth * position;
        double pad = Math.max(length, breadth) + 1;
        double drift = varied ? Math.min(breadth * .16, length * .19) * between(-1, 1) : 0;
        double offset = Math.min(breadth * .17, Math.min(length * .25, group ? 65 : 27)) * between(.45, 1);
        if (random.nextBoolean()) offset = -offset;

        List<Coordinate> cut = new ArrayList<>();
        cut.add(new Coordinate(start - pad, middle - drift));
        cut.add(new Coordinate(start, middle - drift));
        if (regular) {
            double bow = (100-options.straightness)/70.0 * Math.min(Math.sqrt(typicalArea) * .18, Math.min(breadth, length) * .066) * between(-1, 1);
            int steps = Math.min(16, Math.max(1, (int)Math.round(length / (Math.sqrt(typicalArea) * 1.45))));
            for (int i = 1; i < steps; i++) {
                double t = (double)i / steps;
                cut.add(new Coordinate(start + length * t, middle + bow * Math.sin(Math.PI * t)));
            }
            offset = 0;
        } else if (varied && random.nextDouble() < (group ? .92 : .68)) {
            double jog = between(.23, .67);
            double before = middle + drift * (2 * jog - 1);
            cut.add(new Coordinate(start + length * jog, before));
            // A short diagonal or nearly square step marks a change in the line of a field.
            cut.add(new Coordinate(start + length * (jog + between(.015, .09)), before + offset));
            if (random.nextDouble() < (group ? .65 : .3)) {
                double shoulder = between(.81, .90);
                cut.add(new Coordinate(start + length * shoulder, middle + drift * (2 * shoulder - 1) + offset));
                cut.add(new Coordinate(start + length * (shoulder + .04), middle + drift));
                offset = 0;
            }
        } else {
            offset = 0;
        }
        cut.add(new Coordinate(end, middle + drift + offset));
        cut.add(new Coordinate(end + pad, middle + drift + offset));
        AffineTransformation toWorld = AffineTransformation.rotationInstance(angle);
        Polygonizer polygonizer = new Polygonizer();
        polygonizer.add(union(List.of(parent.getBoundary(),
                toWorld.transform(GF.createLineString(cut.toArray(new Coordinate[0]))))));
        List<Polygon> pieces = new ArrayList<>();
        double covered = 0;
        for (Object face : polygonizer.getPolygons()) {
            Polygon piece = (Polygon) face;
            if (!parent.covers(piece.getInteriorPoint())) continue;
            if (piece.getArea() < minArea || width(piece) < minWidth) return List.of();
            if (regular && sharpNewCorner(piece, parent)) return List.of();
            pieces.add(piece);
            covered += piece.getArea();
        }
        if (pieces.size() < 2 || Math.abs(covered - parent.getArea()) > Math.max(1e-6, parent.getArea() * 1e-9))
            return List.of();
        return polygons(GF.createGeometryCollection(pieces.toArray(new Polygon[0])));
    }

    private static boolean sharpNewCorner(Polygon piece, Polygon parent) {
        Coordinate[] ring = piece.getExteriorRing().getCoordinates();
        int n = ring.length - 1;
        for (int i = 0; i < n; i++) {
            double angle = org.locationtech.jts.algorithm.Angle.angleBetween(
                    ring[(i+n-1)%n], ring[i], ring[i+1]);
            if (angle < Math.PI / 4 && !java.util.Arrays.asList(parent.getCoordinates()).contains(ring[i]))
                return true;
        }
        return false;
    }

    private static Envelope alignedBounds(Polygon polygon, double angle) {
        return AffineTransformation.rotationInstance(-angle).transform(polygon).getEnvelopeInternal();
    }

    private static double edgeDirection(Polygon polygon) {
        // Fold perpendicular directions together so both ends of a parcel support its alignment.
        double x = 0, y = 0;
        Coordinate[] ring = polygon.getExteriorRing().getCoordinates();
        for (int i = 1; i < ring.length; i++) {
            double dx = ring[i].x - ring[i - 1].x, dy = ring[i].y - ring[i - 1].y;
            double angle = Math.atan2(dy, dx), weight = Math.pow(Math.hypot(dx, dy), 1.25);
            x += Math.cos(4 * angle) * weight;
            y += Math.sin(4 * angle) * weight;
        }
        return Math.atan2(y, x) / 4;
    }

    private double between(double min, double max) {
        return min + (max - min) * random.nextDouble();
    }
}
