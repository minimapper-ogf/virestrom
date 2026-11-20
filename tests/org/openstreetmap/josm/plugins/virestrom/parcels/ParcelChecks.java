package org.openstreetmap.josm.plugins.virestrom.parcels;

import java.nio.file.*;
import java.util.*;
import org.locationtech.jts.geom.*;
import org.locationtech.jts.operation.union.UnaryUnionOp;
import org.openstreetmap.josm.command.*;
import org.openstreetmap.josm.data.osm.*;
import org.openstreetmap.josm.plugins.virestrom.buildings.LocalFrame;
import org.openstreetmap.josm.spi.preferences.*;

/** Fixed-seed coverage, finishing and OSM writer regressions. */
public final class ParcelChecks {
    private static final GeometryFactory GF = new GeometryFactory();
    private static int checks;
    private static void check(boolean condition, String message) {
        checks++;
        if (!condition) throw new AssertionError(message);
    }
    private static Polygon box(double x, double y, double w, double h) {
        return GF.createPolygon(new Coordinate[]{new Coordinate(x,y),new Coordinate(x+w,y),
                new Coordinate(x+w,y+h),new Coordinate(x,y+h),new Coordinate(x,y)});
    }
    private static void coverage(Geometry parent, List<Polygon> parts, double tolerance) {
        check(!parts.isEmpty(), "nonempty partition");
        double area = 0;
        for (Polygon p : parts) { check(p.isValid(), "valid parcel"); area += p.getArea(); }
        Geometry union = UnaryUnionOp.union(new ArrayList<Geometry>(parts));
        check(Math.abs(area - union.getArea()) < tolerance, "no overlapping lots");
        check(union.symDifference(parent).getArea() < tolerance, "partition covers parent");
    }
    public static void main(String[] args) throws Exception {
        Config.setPreferencesInstance(new MemoryPreferences());
        List<Tuning> presets = TuningPresets.subdivide();
        Polygon block = box(0, 0, 1609.344, 1609.344);
        Polygon concave = GF.createPolygon(new Coordinate[]{new Coordinate(0,0),new Coordinate(1200,0),
                new Coordinate(1200,350),new Coordinate(650,350),new Coordinate(650,1000),
                new Coordinate(0,1000),new Coordinate(0,0)});
        Polygon hole = box(400,400,200,200);
        Polygon donut = GF.createPolygon((LinearRing) block.getExteriorRing(),
                new LinearRing[]{(LinearRing) hole.getExteriorRing()});
        StringBuilder svg = new StringBuilder("<svg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 1200 650'><rect width='1200' height='650' fill='#faf8f0'/>");
        for (int style = 0; style < 2; style++) {
            Tuning t = presets.get(style);
            for (int seed = 0; seed < 8; seed++) {
                for (Polygon p : Arrays.asList(block, concave, donut)) {
                    ParcelSplitter engine = new ParcelSplitter(ParcelSplitter.Cfg.fromSubdivide(t), new Random(seed), p.getExteriorRing());
                    List<Polygon> parts = engine.split(p);
                    check(parts.size() > 3, "example style produces multiple fields");
                    coverage(p, parts, 0.1);
                    parts = engine.lShapeMerge(parts, t.num("merge.chance") / 100, t.num("merge.growth"));
                    coverage(p, parts, 0.1);
                }
            }
            ParcelSplitter engine = new ParcelSplitter(ParcelSplitter.Cfg.fromSubdivide(t), new Random(42), block.getExteriorRing());
            List<Polygon> parts = engine.split(block);
            parts = engine.lShapeMerge(parts, t.num("merge.chance") / 100, t.num("merge.growth"));
            List<Polygon> straight = parts;
            parts = OrganicEdges.apply(parts, block.getBoundary(), t.num("wob.amp"), t.num("wob.len"), t.num("wob.fade"), 42);
            if (style == 1) check(parts != straight, "Swiss boundaries actually gain organic detail");
            coverage(block, parts, 5);
            svg.append("<text x='").append(25 + style * 600).append("' y='28' font-family='sans-serif' font-size='18'>")
                    .append(style == 0 ? "US survey fields" : "Swiss meadow patchwork").append("</text>");
            svg.append("<g transform='translate(").append(25 + style * 600).append(" 55) scale(.34)'>");
            Random colors = new Random(4);
            for (Polygon p : parts) {
                svg.append("<path fill='").append(new String[]{"#a8ba79","#c9c991","#d9cc93","#b2c592","#90ae73"}[colors.nextInt(5)])
                        .append("' fill-rule='evenodd' stroke='#59634b' stroke-width='2' d='");
                path(svg, p.getExteriorRing());
                for (int h=0;h<p.getNumInteriorRing();h++) path(svg,p.getInteriorRingN(h));
                svg.append("'/>");
            }
            svg.append("</g>");
            System.out.println(t.name + ": " + parts.size() + " fields in a square mile");
        }
        svg.append("<text x='25' y='635' font-family='sans-serif' font-size='14'>Generated examples, seed 42; same 1 mile block for both styles.</text></svg>");
        Files.writeString(Path.of("validation/parcel-patterns.svg"), svg.toString());

        for (Tuning finish : TuningPresets.finish().subList(0, 2)) {
            FinishEngine.Result r = FinishEngine.run(block, Collections.singletonList(hole), block.getExteriorRing(), finish, 0, new Random(42));
            List<Polygon> all = new ArrayList<>(r.fields); all.addAll(r.homesteads);
            Geometry arable = block.difference(hole.buffer(finish.num("o.buffer"),6));
            coverage(arable, all, 10);
            check(!r.homesteads.isEmpty(), "farmyards placed");
        }
        Tuning custom = new Tuning(TuningPresets.SUBDIVIDE, "My saved preset").set("size.mean1",12345);
        TuningStore.savePresets(TuningPresets.SUBDIVIDE, Collections.singletonList(custom));
        List<Tuning> loaded = TuningStore.loadPresets(TuningPresets.SUBDIVIDE,TuningPresets::subdivide);
        check(loaded.get(0).num("size.mean1") == 12345, "custom preset preserved");
        check(loaded.stream().anyMatch(t -> t.name.equals(presets.get(1).name)), "new presets visible to existing users");
        loaded.removeIf(t -> t.name.equals(presets.get(1).name));
        TuningStore.savePresets(TuningPresets.SUBDIVIDE, loaded);
        check(TuningStore.loadPresets(TuningPresets.SUBDIVIDE,TuningPresets::subdivide).stream()
                .noneMatch(t -> t.name.equals(presets.get(1).name)), "deleted built-in stays deleted");
        writer(donut);
        junctions();
        System.out.println("PASS: " + checks + " parcel assertions");
    }
    private static void path(StringBuilder svg, LineString ring) {
        Coordinate[] cs = ring.getCoordinates();
        for(int i=0;i<cs.length;i++) svg.append(i==0?'M':'L').append(cs[i].x).append(' ').append(cs[i].y).append(' ');
        svg.append("Z ");
    }
    private static void junctions() {
        DataSet ds = new DataSet();
        JosmGeo.Pool pool = new JosmGeo.Pool(ds, new LocalFrame(47,8));
        Map<String,String> tags = Collections.singletonMap("landuse","farmland");
        pool.polygonWay(box(0,0,100,200),tags);
        pool.polygonWay(box(100,0,100,100),tags);
        pool.polygonWay(box(100,100,100,100),tags);
        SequenceCommand command = new SequenceCommand("test shared borders",pool.finish(Collections.emptyList()));
        check(command.executeCommand(), "junction commands execute");
        int shared = 0;
        for (Node n : ds.getNodes()) if (n.getReferrers().size()==3) shared++;
        check(shared==1, "T-junction corner belongs to all three ways");
        for (Way w : ds.getWays()) check("farmland".equals(w.get("landuse")), "simple way keeps output tags");
        command.undoCommand();
        check(ds.getWays().isEmpty() && ds.getNodes().isEmpty(), "noded lots undo together");
    }

    private static void writer(Polygon donut) {
        DataSet ds = new DataSet();
        JosmGeo.Pool pool = new JosmGeo.Pool(ds, new LocalFrame(47,8));
        check(pool.polygonWay(donut, Collections.singletonMap("landuse", "meadow")), "hole written");
        SequenceCommand command = new SequenceCommand("test landuse",pool.finish(Collections.emptyList()));
        check(command.executeCommand(), "write commands execute");
        check(ds.getRelations().size()==1 && ds.getWays().size()==2, "multipolygon has both rings");
        Relation relation = ds.getRelations().iterator().next();
        check("meadow".equals(relation.get("landuse")) && "multipolygon".equals(relation.get("type")), "tags on area relation");
        check(relation.getMembers().get(1).getRole().equals("inner"), "obstacle is an inner ring");
        command.undoCommand();
        check(ds.getRelations().isEmpty() && ds.getWays().isEmpty() && ds.getNodes().isEmpty(), "undo removes generated area");
        check(command.executeCommand(), "redo executes");
        check(ds.getRelations().size()==1, "redo restores hole");
    }
}
