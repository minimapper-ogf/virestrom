package org.openstreetmap.josm.plugins.virestrom;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.text.NumberFormat;
import java.util.*;
import org.locationtech.jts.algorithm.Orientation;
import org.locationtech.jts.geom.*;
import org.locationtech.jts.index.strtree.STRtree;
import org.locationtech.jts.operation.polygonize.Polygonizer;
import org.locationtech.jts.geom.prep.PreparedGeometry;
import org.locationtech.jts.geom.prep.PreparedGeometryFactory;
import org.openstreetmap.josm.data.SystemOfMeasurement;
import org.openstreetmap.josm.data.osm.*;
import org.openstreetmap.josm.plugins.virestrom.rural.RuralInputReader;
import static org.openstreetmap.josm.plugins.virestrom.rural.RuralGeometry.*;

final class PopulationStatistics {
    private static final String RESIDENTS = "building:residents";
    private static final double SEMI_MAJOR_AXIS = 6378137;
    private static final double ECCENTRICITY_SQUARED = 0.0066943799901413165;
    private static final double ECCENTRICITY = Math.sqrt(ECCENTRICITY_SQUARED);

    static final class Result {
        final String name;
        final BigInteger population;
        final double landSquareMetres;
        final int buildings, invalidResidents, invalidGeometry, invalidWater;

        Result(String name, BigInteger population, double landSquareMetres, int buildings,
                int invalidResidents, int invalidGeometry, int invalidWater) {
            this.name = name;
            this.population = population;
            this.landSquareMetres = landSquareMetres;
            this.buildings = buildings;
            this.invalidResidents = invalidResidents;
            this.invalidGeometry = invalidGeometry;
            this.invalidWater = invalidWater;
        }

        String landArea(SystemOfMeasurement units) {
            double largeArea = units.bValue*units.bValue;
            double length = landSquareMetres/largeArea < .01 ? units.aValue : units.bValue;
            String name = length == units.aValue ? units.aName : units.bName;
            return areaFormat().format(landSquareMetres/(length*length))+" "+name+"²";
        }

        String density(SystemOfMeasurement units) {
            if (landSquareMetres <= 0) return "—";
            NumberFormat number = NumberFormat.getNumberInstance();
            number.setMaximumFractionDigits(2);
            double factor = units.bValue*units.bValue/landSquareMetres;
            return number.format(new BigDecimal(population).multiply(BigDecimal.valueOf(factor)))+" people/"+units.bName+"²";
        }

        private static NumberFormat areaFormat() {
            NumberFormat number = NumberFormat.getNumberInstance();
            number.setMaximumFractionDigits(4);
            return number;
        }
    }

    private PopulationStatistics() { }

    static boolean isArea(OsmPrimitive p) {
        return p.isUsable() && (p instanceof Relation && ((Relation)p).isMultipolygon()
                || p instanceof Way && ((Way)p).isClosed() && ((Way)p).getNodesCount() >= 4);
    }

    // The caller holds the source dataset's read lock so the count reflects one consistent state.
    static Result count(DataSet data, List<PrimitiveId> selection) throws InterruptedException {
        List<OsmPrimitive> areas = new ArrayList<>();
        Set<PrimitiveId> areaMembers = new HashSet<>();
        for (PrimitiveId id : selection) {
            OsmPrimitive p = data.getPrimitiveById(id);
            if (p == null || !isArea(p)) continue;
            areas.add(p);
            if (p instanceof Relation) addRingMembers((Relation)p,areaMembers);
        }
        areas.removeIf(p -> p instanceof Way && areaMembers.contains(p.getPrimitiveId()));
        if (areas.size() != 1) throw new IllegalArgumentException("Select one complete boundary relation, multipolygon, or closed way in the map.");
        OsmPrimitive area = areas.get(0);
        BBox bounds = area.getBBox();
        double width = bounds.getMaxLon()-bounds.getMinLon();
        double longitude = (bounds.getMinLon()+bounds.getMaxLon())/2 + (width > 180 ? 180 : 0);
        Geometry boundary = RuralInputReader.projectedArea(area,n -> equalArea(n,longitude));
        PreparedGeometry inside = PreparedGeometryFactory.prepare(boundary);

        // An area spanning the antimeridian can contain features beyond the sampled longitude bounds.
        BBox search = width <= 180 ? bounds : new BBox(-180,bounds.getMinLat(),180,bounds.getMaxLat());
        List<OsmPrimitive> candidates = data.searchPrimitives(search);
        List<Geometry> water = coastalWater(candidates,boundary,longitude);
        Set<PrimitiveId> coveredMembers = new HashSet<>();
        BigInteger population = BigInteger.ZERO;
        int buildings = 0, invalidResidents = 0, invalidGeometry = 0, invalidWater = 0;
        // Read building relations before their ways to avoid double-counting tagged ring members.
        for (OsmPrimitive p : candidates) {
            checkCancelled();
            if (!p.isUsable() || !waterArea(p)) continue;
            try {
                Geometry shape = RuralInputReader.projectedArea(p,n -> equalArea(n,longitude));
                if (inside.intersects(shape)) water.add(intersection(boundary,shape));
            } catch (IllegalArgumentException ex) { invalidWater++; }
        }
        for (boolean relations : new boolean[]{true,false}) for (OsmPrimitive p : candidates) {
            checkCancelled();
            if (relations != (p instanceof Relation) || !p.isUsable() || !p.hasKey(RESIDENTS)
                    || p.hasTag("building","no") || p.hasKey("building:part") && !p.hasKey("building")
                    || coveredMembers.contains(p.getPrimitiveId())) continue;
            Point location;
            try {
                if (p instanceof Node) {
                    Node node = (Node)p;
                    if (!node.isLatLonKnown()) continue;
                    location = GF.createPoint(equalArea(node,longitude));
                } else location = RuralInputReader.projectedArea(p,n -> equalArea(n,longitude)).getInteriorPoint();
            } catch (IllegalArgumentException ex) {
                invalidGeometry++;
                continue;
            }
            BigInteger residents = residents(p.get(RESIDENTS));
            if (relations && residents != null) addRingMembers((Relation)p,coveredMembers);
            if (!inside.covers(location)) continue;
            if (residents == null) invalidResidents++;
            else {
                population = population.add(residents);
                buildings++;
            }
        }
        double land = boundary.getArea() - (water.isEmpty() ? 0 : union(water).getArea());
        String name = area.get("name");
        if (name == null || name.isBlank()) name = (area instanceof Relation ? "Relation " : "Area ") + area.getUniqueId();
        return new Result(name,population,Math.max(0,land),buildings,invalidResidents,invalidGeometry,invalidWater);
    }

    private static void checkCancelled() throws InterruptedException {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
    }

    private static BigInteger residents(String value) {
        String number = value.strip();
        return number.matches("[0-9]{1,19}") ? new BigInteger(number) : null;
    }

    private static void addRingMembers(Relation relation, Set<PrimitiveId> members) {
        for (RelationMember member : relation.getMembers()) {
            if (member.isWay() && Set.of("","outer","inner").contains(member.getRole()))
                members.add(member.getMember().getPrimitiveId());
        }
    }

    private static List<Geometry> coastalWater(List<OsmPrimitive> candidates, Geometry boundary, double longitude)
            throws InterruptedException {
        List<Geometry> water = new ArrayList<>();
        List<Geometry> edges = new ArrayList<>();
        STRtree directions = new STRtree();
        for (OsmPrimitive p : candidates) {
            checkCancelled();
            if (!(p instanceof Way) || !p.isUsable() || !p.hasTag("natural","coastline")) continue;
            Coordinate previous = null;
            List<Coordinate> chain = new ArrayList<>();
            for (Node node : ((Way)p).getNodes()) {
                if (!node.isUsable() || !node.isLatLonKnown()) {
                    addCoastChain(chain,edges,directions,boundary);
                    chain.clear();
                    previous = null;
                    continue;
                }
                Coordinate point = equalArea(node,longitude);
                if (previous == null || !previous.equals2D(point)) chain.add(point);
                previous = point;
            }
            addCoastChain(chain,edges,directions,boundary);
        }
        if (edges.isEmpty()) return water;
        edges.add(boundary.getBoundary());
        directions.build();
        Polygonizer polygonizer = new Polygonizer();
        polygonizer.add(union(edges));
        for (Object entry : polygonizer.getPolygons()) {
            checkCancelled();
            Polygon face = (Polygon)entry;
            if (!boundary.covers(face.getInteriorPoint())) continue;
            int side = coastSide(face.getExteriorRing(),false,directions);
            for (int i = 0; i < face.getNumInteriorRing(); i++) side |= coastSide(face.getInteriorRingN(i),true,directions);
            // In OSM, land is on the left of a directed coastline. Leave mixed or unresolved faces alone.
            if (side == 2) water.add(face);
        }
        return water;
    }

    private static void addCoastChain(List<Coordinate> chain, List<Geometry> edges, STRtree directions, Geometry boundary) {
        if (chain.size() < 2) return;
        LineString line = GF.createLineString(chain.toArray(new Coordinate[0]));
        if (!line.getEnvelopeInternal().intersects(boundary.getEnvelopeInternal())) return;
        Geometry clip = intersection(boundary,line);
        if (clip.getLength() <= 0) return;
        edges.add(clip);
        for (int i = 1; i < chain.size(); i++) {
            LineSegment segment = new LineSegment(chain.get(i-1),chain.get(i));
            Envelope envelope = new Envelope(segment.p0,segment.p1);
            if (boundary.getEnvelopeInternal().intersects(envelope)) directions.insert(envelope,segment);
        }
    }

    private static int coastSide(LineString ring, boolean hole, STRtree index) {
        Coordinate[] coordinates = ring.getCoordinates();
        boolean left = Orientation.isCCW(coordinates) != hole;
        int side = 0;
        for (int i = 1; i < coordinates.length && side != 3; i++) {
            LineSegment face = new LineSegment(coordinates[i-1],coordinates[i]);
            if (face.getLength() < .01) continue;
            Coordinate midpoint = face.midPoint();
            Envelope probe = new Envelope(midpoint);
            probe.expandBy(.001);
            for (Object hit : index.query(probe)) {
                LineSegment coast = (LineSegment)hit;
                if (coast.distance(midpoint) > .001 || face.distancePerpendicular(coast.p0) > .001
                        || face.distancePerpendicular(coast.p1) > .001) continue;
                double dot = (face.p1.x-face.p0.x)*(coast.p1.x-coast.p0.x)+(face.p1.y-face.p0.y)*(coast.p1.y-coast.p0.y);
                side |= (dot > 0) == left ? 1 : 2;
            }
        }
        return side;
    }

    private static boolean waterArea(OsmPrimitive p) {
        if (!(p instanceof Relation && ((Relation)p).isMultipolygon()
                || p instanceof Way && ((Way)p).isClosed())) return false;
        return p.hasTag("natural","water","bay","strait") || p.hasTag("waterway","riverbank")
                || p.hasTag("landuse","reservoir","basin") || p.hasTag("place","sea","ocean")
                || p.hasTag("water","sea","ocean");
    }

    /** Ellipsoidal cylindrical equal-area coordinates, in metres on the WGS84 ellipsoid. */
    private static Coordinate equalArea(Node node, double longitude) {
        double s = Math.sin(Math.toRadians(node.lat()));
        double es = ECCENTRICITY*s;
        double q = (1-ECCENTRICITY_SQUARED)*(s/(1-es*es)-Math.log((1-es)/(1+es))/(2*ECCENTRICITY));
        double lon = Math.IEEEremainder(node.lon()-longitude,360);
        return new Coordinate(SEMI_MAJOR_AXIS*Math.toRadians(lon),SEMI_MAJOR_AXIS*q/2);
    }
}
