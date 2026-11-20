package org.openstreetmap.josm.plugins.virestrom;

import java.math.BigInteger;
import java.util.*;
import org.openstreetmap.josm.data.Preferences;
import org.openstreetmap.josm.data.SystemOfMeasurement;
import org.openstreetmap.josm.data.coor.LatLon;
import org.openstreetmap.josm.data.osm.*;
import org.openstreetmap.josm.data.projection.ProjectionRegistry;
import org.openstreetmap.josm.data.projection.Projections;
import org.openstreetmap.josm.plugins.virestrom.buildings.LocalFrame;
import org.openstreetmap.josm.plugins.virestrom.buildings.Vec2;
import org.openstreetmap.josm.spi.preferences.Config;

public final class PopulationStatisticsChecks {
    private static final LocalFrame FRAME = new LocalFrame(47,8);
    private static int checks;

    public static void main(String[] args) throws InterruptedException {
        Preferences preferences = new Preferences();
        preferences.enableSaveOnPut(false);
        Config.setPreferencesInstance(preferences);
        ProjectionRegistry.setProjection(Projections.getProjectionByCode("EPSG:3857"));
        Locale.setDefault(Locale.US);
        relationCount();
        coastlineAndUnits();
        antimeridian();
        System.out.println("Population statistics: "+checks+" checks passed.");
    }

    private static void relationCount() throws InterruptedException {
        DataSet data = new DataSet();
        Way perimeter = rectangle(data,0,0,1000,1000,Map.of());
        Way hole = rectangle(data,200,200,400,400,Map.of());
        Way island = rectangle(data,1200,200,1400,400,Map.of());
        Relation area = new Relation();
        area.setKeys(Map.of("type","boundary","boundary","administrative","name","Test district"));
        area.setMembers(List.of(new RelationMember("outer",perimeter),new RelationMember("inner",hole),new RelationMember("outer",island)));
        Relation unloaded = new Relation(8001);
        data.addPrimitive(unloaded);
        area.addMember(new RelationMember("subarea",unloaded));
        data.addPrimitive(area);
        rectangle(data,25,25,37,40,Map.of("building","house","building:residents","4"));
        rectangle(data,240,240,253,253,Map.of("building","house","building:residents","100"));
        rectangle(data,1260,240,1270,253,Map.of("building","house","building:residents","3"));
        rectangle(data,990,80,1020,90,Map.of("building","house","building:residents","90"));
        rectangle(data,42,25,57,40,Map.of("building","house","building:residents","unknown"));
        Way building = rectangle(data,60,50,80,65,Map.of("building","apartments","building:residents","300"));
        Relation apartments = new Relation();
        apartments.setKeys(Map.of("type","multipolygon","building","apartments","building:residents","12"));
        apartments.addMember(new RelationMember("outer",building));
        data.addPrimitive(apartments);
        rectangle(data,65,55,72,60,Map.of("building:part","yes","building:residents","8"));
        rectangle(data,-10,700,300,1050,Map.of("natural","water"));
        rectangle(data,100,700,400,1000,Map.of("waterway","riverbank"));

        PopulationStatistics.Result result = count(data,area,perimeter);
        check(result.name.equals("Test district") && result.population.equals(BigInteger.valueOf(19)) && result.buildings == 3,
                "count works across multiple outer rings and ignores holes, excluded footprints and duplicate building members");
        check(result.invalidResidents == 1,"malformed resident values are reported and skipped");
        check(Math.abs(result.landSquareMetres-880000) < 1100,"land area clips and unions overlapping mapped water areas");
        check(data.getPrimitiveById(unloaded.getPrimitiveId()) == unloaded,"unloaded subareas do not prevent or change a boundary count");
        try {
            count(data,perimeter,island);
            throw new AssertionError("ambiguous selection was accepted");
        } catch (IllegalArgumentException expected) { checks++; }
    }

    private static void coastlineAndUnits() throws InterruptedException {
        DataSet data = new DataSet();
        Way area = rectangle(data,0,0,1000,1000,Map.of());
        way(data,Map.of("natural","coastline"),500,-100,500,500,500,1100);
        rectangle(data,100,100,112,114,Map.of("building","house","building:residents","50"));
        PopulationStatistics.Result result = count(data,area);
        check(result.population.intValueExact() == 50 && Math.abs(result.landSquareMetres-500000) < 700,
                "a directed continuous coastline excludes the sea side");
        SystemOfMeasurement.setSystemOfMeasurement(SystemOfMeasurement.METRIC);
        check(result.landArea(SystemOfMeasurement.getSystemOfMeasurement()).endsWith("km²")
                && result.density(SystemOfMeasurement.getSystemOfMeasurement()).startsWith("100"),
                "metric area and density use JOSM kilometres");
        SystemOfMeasurement.setSystemOfMeasurement(SystemOfMeasurement.IMPERIAL);
        check(result.landArea(SystemOfMeasurement.getSystemOfMeasurement()).endsWith("mi²")
                && result.density(SystemOfMeasurement.getSystemOfMeasurement()).startsWith("259"),
                "the same result switches to square miles and people per square mile");
    }

    private static void antimeridian() throws InterruptedException {
        DataSet data = new DataSet();
        Way area = new Way();
        Node a = node(data,new LatLon(-.03,179.9));
        Node b = node(data,new LatLon(-.03,-179.9));
        Node c = node(data,new LatLon(.03,-179.9));
        Node d = node(data,new LatLon(.03,179.9));
        area.setNodes(List.of(a,b,c,d,a));
        data.addPrimitive(area);
        node(data,new LatLon(0,179.96)).put("building:residents","7");
        node(data,new LatLon(0,-179.96)).put("building:residents","11");
        node(data,new LatLon(0,20)).put("building:residents","90");
        check(count(data,area).population.intValueExact() == 18,"a dateline-spanning boundary counts both sides near the dateline");
    }

    private static PopulationStatistics.Result count(DataSet data, OsmPrimitive... areas) throws InterruptedException {
        List<PrimitiveId> ids = new ArrayList<>();
        for (OsmPrimitive area : areas) ids.add(area.getPrimitiveId());
        data.getReadLock().lock();
        try { return PopulationStatistics.count(data,ids); }
        finally { data.getReadLock().unlock(); }
    }

    private static Way rectangle(DataSet data, double x, double y, double xx, double yy, Map<String,String> tags) {
        Way way = way(data,tags,x,y,xx,y,xx,yy,x,yy);
        way.addNode(way.firstNode());
        return way;
    }

    private static Way way(DataSet data, Map<String,String> tags, double... coords) {
        List<Node> nodes = new ArrayList<>();
        for (int i = 0; i < coords.length; i += 2) {
            Vec2 v = new Vec2(coords[i],coords[i+1]);
            nodes.add(node(data,new LatLon(FRAME.lat(v),FRAME.lon(v))));
        }
        Way way = new Way();
        way.setNodes(nodes);
        way.setKeys(tags);
        data.addPrimitive(way);
        return way;
    }

    private static Node node(DataSet data, LatLon ll) {
        Node node = new Node(ll);
        data.addPrimitive(node);
        return node;
    }

    private static void check(boolean ok, String label) {
        if (!ok) throw new AssertionError(label);
        checks++;
    }
}
