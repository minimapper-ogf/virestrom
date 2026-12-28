package org.openstreetmap.josm.plugins.virestrom.rural;
import java.util.*;
import java.nio.file.*;
import org.locationtech.jts.geom.*;
import org.openstreetmap.josm.command.SequenceCommand;
import org.openstreetmap.josm.data.osm.*;
import org.openstreetmap.josm.data.coor.LatLon;
import org.openstreetmap.josm.plugins.virestrom.buildings.*;
import org.openstreetmap.josm.plugins.virestrom.rural.RuralInput.*;
import org.openstreetmap.josm.plugins.virestrom.rural.RuralPlan.*;
import static org.openstreetmap.josm.plugins.virestrom.rural.RuralGeometry.*;
import static org.openstreetmap.josm.plugins.virestrom.rural.RuralSettings.IndianaParameter.*;
/** Focused executable fill geometry and command/workflow fixtures. */
public final class RuralChecks {
    private static int checks;
    private static final LocalFrame FRAME=new LocalFrame(47.06,8.2);
    private static final RuralSettings DEFAULT=RuralSettings.defaults();
    private static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);checks++;}
    private static Polygon box(double x,double y,double w,double h){return GF.createPolygon(new Coordinate[]{new Coordinate(x,y),new Coordinate(x+w,y),new Coordinate(x+w,y+h),new Coordinate(x,y+h),new Coordinate(x,y)});}
    private static LineString line(double... xy){Coordinate[] cs=new Coordinate[xy.length/2];for(int i=0;i<cs.length;i++)cs[i]=new Coordinate(xy[2*i],xy[2*i+1]);return GF.createLineString(cs);}
    private static Feature f(String id,Role role,Geometry g){return new Feature(id,role,g,Collections.emptyMap(),true);}
    private static RuralInput input(Polygon face,Feature... features){return new RuralInput(face,Arrays.asList(features),Collections.emptyList());}
    private static RuralPlan generate(RuralInput input){return new RuralEngine().generate(input,DEFAULT);}
    private static Geometry kept(RuralPlan p){List<Geometry> gs=new ArrayList<>();for(Candidate c:p.candidates())if(c.keep)gs.add(c.geometry);return union(gs);}
    public static void main(String[] args)throws Exception{
        org.openstreetmap.josm.spi.preferences.Config.setPreferencesInstance(new org.openstreetmap.josm.data.Preferences());
        org.openstreetmap.josm.data.projection.ProjectionRegistry.setProjection(org.openstreetmap.josm.data.projection.Projections.getProjectionByCode("EPSG:3857"));
        graph();geometry();readerWriter();areaMode();patchworkMode();indianaMode();indianaTuning();indianaCanopy();groupedPatchwork();passamaqueets();passDetails();customCover();coverEdges();reshuffle();state();examples();
        String result="Landuse fill (roads and area): "+checks+" checks passed. Live JOSM review and timed mapper trials pending.\n";
        System.out.print(result);Files.writeString(Path.of("validation/road-block-fill-results.txt"),result);
    }
    private static void graph(){
        List<Feature> roads=new ArrayList<>();roads.add(f("loop",Role.ROAD,box(0,0,100,100).getExteriorRing()));
        check(RoadBlocks.discover(roads).faces.size()==1,"closed road face");
        roads.add(f("divide",Role.ROAD,line(50,-20,50,100)));roads.add(f("branch",Role.ROAD,line(0,50,20,50)));
        RoadBlocks.Result divided=RoadBlocks.discover(roads);check(divided.faces.size()==2,"noded adjacent faces with dangling branch");
        check(Math.abs(union(divided.faces).getArea()-10000)<1e-6,"discard exterior, no overlapping face output");
        check(!RoadBlocks.surface(Collections.singletonMap("tunnel","avalanche_protector")),"nonstandard tunnel values cannot invent surface connections");
        List<Feature> fragments=Arrays.asList(f("a",Role.ROAD,line(0,0,100,0,100,50)),f("b",Role.ROAD,line(0,100,100,100,100,50)),f("c",Role.ROAD,line(0,100,0,0)),f("t",Role.ROAD,line(0,50,100,50)));
        check(RoadBlocks.discover(fragments).faces.size()==2,"fragmented reversed roads and T junctions produce bounded faces");
        roads.add(f("duplicate reverse",Role.ROAD,line(50,100,50,-20)));check(RoadBlocks.discover(roads).faces.size()==2,"duplicate reversed edge deduplicated");
        Feature bridge=new Feature("bridge",Role.ROAD,line(-10,50,110,50),Collections.singletonMap("bridge","yes"),true);
        check(RoadBlocks.discover(Arrays.asList(roads.get(0),bridge)).faces.size()==1,"bridge does not create surface junctions");
        check(RoadBlocks.discover(Collections.singletonList(f("open",Role.ROAD,line(0,0,100,0,100,100,0,100)))).faces.isEmpty(),"open boundary never closed");
        roads=Arrays.asList(f("outer",Role.ROAD,box(0,0,100,100).getExteriorRing()),f("inner",Role.ROAD,box(20,20,20,20).getExteriorRing()));
        RoadBlocks.Result nested=RoadBlocks.discover(roads);double sum=nested.faces.stream().mapToDouble(Polygon::getArea).sum();check(Math.abs(sum-10000)<1e-6,"nested faces have holes, no duplicate overlap");
    }
    private static void geometry(){
        Polygon face=box(0,0,200,200);RuralPlan plain=generate(input(face));Geometry fill=kept(plain);
        check(plain.candidates().size()==1,"one continuous fill");check(fill.getArea()<188*188 && fill.getArea()>35000,"inset and inward corner fillets");
        check(inset(face,6).covers(fill),"fillets stay within inset");
        Geometry noRound=selectiveRound(face,0);check(noRound.equalsExact(face),"rounding off");
        for(double angle:new double[]{29,30,31}){
            double t=Math.toRadians(angle);Polygon p=GF.createPolygon(new Coordinate[]{new Coordinate(0,0),new Coordinate(100,0),new Coordinate(100+100*Math.cos(t),100*Math.sin(t)),new Coordinate(160,150),new Coordinate(0,150),new Coordinate(0,0)});
            Geometry rounded=selectiveRound(p,5);org.locationtech.jts.geom.Point corner=GF.createPoint(new Coordinate(100,0));
            check(angle<=30?rounded.distance(corner)<1e-7:rounded.distance(corner)>.01,"strict >30 degree rounding: "+angle);
        }
        List<Coordinate> dense=new ArrayList<>();dense.add(new Coordinate(0,0));
        for(int i=0;i<=9;i++){double a=-Math.PI/2+i*Math.PI/18;dense.add(new Coordinate(95+5*Math.cos(a),5+5*Math.sin(a)));}
        dense.add(new Coordinate(100,100));dense.add(new Coordinate(0,100));dense.add(new Coordinate(0,0));
        Polygon denseBend=GF.createPolygon(dense.toArray(new Coordinate[0]));Geometry denseRounded=selectiveRound(denseBend,10);
        check(denseBend.covers(denseRounded),"sampled bend fillet constrained to original inset");
        check(denseRounded.distance(GF.createPoint(new Coordinate(95+5/Math.sqrt(2),5-5/Math.sqrt(2))))>.1,"90 degree turn spread over dense vertices receives one fillet");
        Polygon concave=(Polygon)box(0,0,200,200).difference(box(100,100,100,100));check(concave.covers(selectiveRound(concave,200)),"concave and oversized radius remain safe");
        Feature forest=f("forest",Role.FOREST,box(40,40,40,40)),yard=f("yard",Role.YARD,box(110,110,30,30));
        RuralPlan holes=generate(input(face,forest,yard));check(holes.candidates().get(0).geometry.getNumInteriorRing()==2,"forest and yard cutouts");
        Feature spanning=f("residential",Role.YARD,box(90,-10,20,220));check(generate(input(face,spanning)).candidates().size()==2,"perimeter exclusion splits output");
        Polygon wood=(Polygon)box(20,20,160,160).difference(box(70,70,60,60));RuralPlan clearing=generate(input(face,f("wood",Role.FOREST,wood)));
        check(kept(clearing).covers(GF.createPoint(new Coordinate(100,100))),"forest inner clearing available");
        RuralPlan overlap=generate(input(face,forest,f("overlap",Role.YARD,box(60,60,40,40)),f("building",Role.BUILDING,box(130,30,10,10))));
        RuralValidator.validate(overlap,false);check(overlap.blocks.get(0).warnings.stream().anyMatch(w->w.contains("outside mapped yards")),"unyarded building notice");
        RuralPlan branch=generate(input(face,f("drive",Role.DRIVE,line(0,100,100,100))));
        check(!kept(branch).covers(GF.createPoint(new Coordinate(80,100))),"interior dangling drive reserves local corridor");
        Feature stream=new Feature("stream",Role.WATERWAY,line(100,0,100,200),Collections.singletonMap("width","10"),false);
        check(generate(input(face,stream)).candidates().size()==2,"explicit stream width reserves a splitting corridor");
        Feature outsideStream=new Feature("outside stream",Role.WATERWAY,line(-10,0,-10,200),Collections.singletonMap("width","100"),false);
        check(!kept(generate(input(face,outsideStream))).covers(GF.createPoint(new Coordinate(20,100))),"nearby exterior centerline still protects a corridor entering the face");
        Feature tunnel=new Feature("tunnel",Role.ROAD,line(100,0,100,200),Collections.singletonMap("tunnel","yes"),false);
        check(generate(input(face,tunnel)).candidates().size()==1,"tunnel reserves no surface strip");
        RuralSettings zero=new RuralSettings(RuralSettings.Kind.MEADOW,6,false,5,0,100);
        RuralPlan zeroPlan=new RuralEngine().generate(input(face,forest),zero);RuralPlan rounded=RuralWriter.rounded(zeroPlan,FRAME);
        check(Math.abs(kept(rounded).getArea()-kept(zeroPlan).getArea())<5,"coordinate rounding introduces no unconditional inset");
        RuralPlan repeat=generate(input(face,f("already",Role.FIELD,fill)));check(kept(repeat).isEmpty(),"existing generated fill protects repeated runs");
        RuralPlan skipped=new RuralEngine().generate(input(face),new RuralSettings(RuralSettings.Kind.MEADOW,6,false,5,0,50000));
        check(skipped.candidates().size()==1 && !skipped.candidates().get(0).keep,"small pieces visible and restorable");
        try{new RuralEngine(()->true).generate(input(face),DEFAULT);throw new AssertionError("cancellation");}catch(java.util.concurrent.CancellationException expected){checks++;}
        check(kept(generate(input(face,forest))).equalsExact(kept(generate(input(face,forest)))),"deterministic fill");
    }
    private static Way osm(DataSet ds,LineString ring,Map<String,String> tags){
        Way w=new Way();List<Node> nodes=new ArrayList<>();Coordinate[] cs=ring.getCoordinates();
        for(int i=0;i<cs.length;i++){
            if(i==cs.length-1 && cs[i].equals2D(cs[0])){nodes.add(nodes.get(0));continue;}
            Vec2 v=new Vec2(cs[i].x,cs[i].y);Node n=new Node(new LatLon(FRAME.lat(v),FRAME.lon(v)));ds.addPrimitive(n);nodes.add(n);
        }w.setNodes(nodes);w.setKeys(tags);ds.addPrimitive(w);return w;
    }
    private static void readerWriter(){
        DataSet openDs=new DataSet();Way openRoad=osm(openDs,line(0,0,100,0,100,100),Collections.singletonMap("highway","residential"));
        RuralInputReader.Read openRead=new RuralInputReader.Snapshot(openDs,Collections.singletonList(openRoad)).read();
        check(generate(openRead.input).blocks.isEmpty() && !openRead.input.diagnostics.isEmpty(),"open reader workflow shows diagnostics with no guessed fill");
        DataSet ds=new DataSet();Way road=osm(ds,box(0,0,500,500).getExteriorRing(),Collections.singletonMap("highway","residential"));
        Way outer=osm(ds,box(100,100,200,200).getExteriorRing(),Collections.emptyMap()),inner=osm(ds,box(150,150,60,60).getExteriorRing(),Collections.emptyMap());
        Relation forest=new Relation();forest.put("type","multipolygon");forest.put("landuse","forest");forest.addMember(new RelationMember("outer",outer));forest.addMember(new RelationMember("inner",inner));ds.addPrimitive(forest);
        ds.setSelected(road,outer,forest);int before=ds.allPrimitives().size();
        RuralInputReader.Read read=new RuralInputReader.Snapshot(ds,Collections.singletonList(road)).read();
        check(read.input.faces.size()==1,"reader derives road block");check(read.input.features.stream().filter(f->f.role==Role.FOREST).count()==1,"relation members not duplicated: "+read.input.warnings+" features="+read.input.features.stream().map(f->f.role+":"+f.id).collect(java.util.stream.Collectors.toList()));
        check(RuralInputReader.role(new Way())==null,"untagged closed geometry has no inferred role");
        RuralPlan plan=RuralWriter.rounded(generate(read.input),read.frame);SequenceCommand command=RuralWriter.prepare(ds,read.frame,plan);
        check(ds.allPrimitives().size()==before,"prepare makes no live edits");check(command.executeCommand(),"execute one operation");
        check(!road.isDeleted() && !outer.isDeleted() && forest.getMembersCount()==2,"sources preserved");
        check(ds.getRelations().size()>1,"output multipolygon written");
        for(Relation rel:ds.getRelations())if(rel!=forest)for(RelationMember member:rel.getMembers())check(!member.getWay().isTagged(),"output tags belong to relation only");
        RuralInputReader.Read repeat=new RuralInputReader.Snapshot(ds,Collections.singletonList(road)).read();check(kept(generate(repeat.input)).getArea()<.1,"writer round-trip avoids duplicate fill");
        command.undoCommand();check(ds.allPrimitives().size()==before,"undo removes nodes ways and relations");check(command.executeCommand(),"redo operation");command.undoCommand();
        Way far=osm(ds,box(100000,100000,100,100).getExteriorRing(),Collections.singletonMap("landuse","forest"));
        RuralInputReader.Read local=new RuralInputReader.Snapshot(ds,Collections.singletonList(road)).read();
        check(local.input.features.stream().noneMatch(f->f.id.equals(RuralInputReader.id(far))),"bounded snapshot excludes distant area");
        Way label=osm(ds,box(0,0,500,500).getExteriorRing(),Collections.singletonMap("place","village"));
        check(RuralInputReader.role(label)==null,"broad place label is not surface-use exclusion");
        RuralInputReader.Read override=new RuralInputReader.Snapshot(ds,Collections.singletonList(road),Collections.singletonList(label)).read();
        check(kept(generate(override.input)).isEmpty(),"explicit ambiguous selection role protects selected area");
        Relation broken=new Relation();broken.put("type","multipolygon");broken.put("landuse","forest");broken.addMember(new RelationMember("outer",outer));
        Way missing=new Way(98765432);ds.addPrimitive(missing);broken.addMember(new RelationMember("outer",missing));ds.addPrimitive(broken);
        RuralInputReader.Read blocked=new RuralInputReader.Snapshot(ds,Collections.singletonList(road)).read();
        check(blocked.input.features.stream().anyMatch(f->f.role==Role.BLOCKED),"incomplete exclusion blocks affected extent");
        check(kept(generate(blocked.input)).isEmpty(),"unknown relation outer never becomes available land");
        ds.removePrimitive(broken);ds.removePrimitive(missing);
        Way enclosing=osm(ds,box(-100,-100,700,700).getExteriorRing(),Collections.singletonMap("landuse","residential"));
        read=new RuralInputReader.Snapshot(ds,Collections.singletonList(road)).read();check(read.input.features.stream().anyMatch(f->f.id.equals(RuralInputReader.id(enclosing))),"containing area with external vertices discovered");check(kept(generate(read.input)).isEmpty(),"containing mapped area protected");
    }
    private static RuralInputReader.Read areaRead(DataSet ds,OsmPrimitive... outlines){
        return new RuralInputReader.Snapshot(ds,Arrays.asList(outlines),Collections.emptyList(),Mode.AREA).read();
    }
    private static void areaMode()throws Exception{
        RuralSettings settings=new RuralSettings(RuralSettings.Kind.MEADOW,12,false,5,.5,100);
        DataSet ds=new DataSet();Way outline=osm(ds,box(0,0,800,600).getExteriorRing(),Collections.emptyMap());
        ds.setSelected(outline);int initial=ds.allPrimitives().size();RuralInputReader.Read bare=areaRead(ds,outline);
        RuralPlan emptyFill=new RuralEngine().generate(bare.input,settings);
        check(bare.input.mode==Mode.AREA && bare.input.faces.size()==1,"explicit area mode derives the selected outline");
        check(difference(bare.input.mask,kept(emptyFill)).getArea()<1e-5,"road inset adds no setback along drawn outline");
        check(ds.allPrimitives().size()==initial,"area snapshot and preview do not mutate source geometry");
        Way road=osm(ds,line(400,-100,400,700),Collections.singletonMap("highway","unclassified"));
        RuralInputReader.Snapshot snapshot=new RuralInputReader.Snapshot(ds,Collections.singletonList(outline),Collections.emptyList(),Mode.AREA);
        road.put("width","100");RuralInputReader.Read frozen=snapshot.read();
        check(frozen.input.features.stream().filter(f->f.role==Role.ROAD).noneMatch(f->f.tags.containsKey("width")),"area snapshot is detached from subsequent road edits");road.remove("width");
        RuralInputReader.Read crossed=areaRead(ds,outline);RuralPlan split=new RuralEngine().generate(crossed.input,settings);
        check(split.blocks.size()==1 && split.candidates().size()==2,"automatically discovered open road divides fill without redefining the outline");
        check(crossed.input.features.stream().anyMatch(f->f.id.equals(RuralInputReader.id(road)) && !f.explicit),"unselected road discovered inside selected area");
        check(kept(split).distance(crossed.input.features.stream().filter(f->f.id.equals(RuralInputReader.id(road))).findFirst().get().geometry)>=11.999,"area mode respects road spacing");
        check(new RuralInputReader.Snapshot(ds,Collections.singletonList(road)).read().input.faces.isEmpty(),"unchanged roads action still requires bounded road faces");
        osm(ds,box(70,70,130,100).getExteriorRing(),Collections.singletonMap("natural","wood"));
        osm(ds,box(560,300,50,40).getExteriorRing(),Collections.singletonMap("building","yes"));
        osm(ds,line(30,450,350,450),Collections.singletonMap("waterway","stream"));
        RuralInputReader.Read read=areaRead(ds,outline);RuralPlan plan=RuralWriter.rounded(new RuralEngine().generate(read.input,settings),read.frame);
        RuralValidator.validate(plan,true);
        RuralPlan roundedCorners=RuralWriter.rounded(new RuralEngine().generate(read.input,DEFAULT),read.frame);
        RuralValidator.validate(roundedCorners,true);
        check(read.input.mask.buffer(.02).covers(kept(roundedCorners)) && !kept(roundedCorners).isEmpty(),"area-mode corner rounding remains valid and inside the outline");
        check(kept(RuralWriter.rounded(plan,read.frame)).equalsExact(kept(plan)),"area coordinate conversion is idempotent between preview and Apply");
        check(RuralSession.copy(plan).input.mode==Mode.AREA,"copied review plans preserve area mode");
        check(plan.candidates().stream().anyMatch(c->c.geometry.getNumInteriorRing()>0),"mapped forest and buildings create area-fill holes");
        for(Feature feature:read.input.features)if(feature.area())check(intersection(kept(plan),feature.geometry).getArea()<.01,"area output protects unselected "+feature.role);
        check(read.input.mask.buffer(.02).covers(kept(plan)),"area output and all road cuts remain within the chosen outline");
        int before=ds.allPrimitives().size();SequenceCommand command=RuralWriter.prepare(ds,read.frame,plan);
        check(ds.allPrimitives().size()==before,"area command preparation does not mutate source");
        check(command.getName().equals(Mode.AREA.title),"area fill has its own undo label");
        check(command.executeCommand() && !outline.isDeleted() && !road.isDeleted(),"area Apply preserves outline and discovered roads");
        check(!ds.getRelations().isEmpty(),"area Apply writes multipolygon cutouts");
        RuralPlan repeated=new RuralEngine().generate(areaRead(ds,outline).input,settings);check(kept(repeated).getArea()<.1,"area fill protects previously generated output on repeat runs");
        command.undoCommand();check(ds.allPrimitives().size()==before,"area undo restores the complete source dataset");
        check(command.executeCommand(),"area redo restores all output");command.undoCommand();
        svg(plan,"validation/area-fill-preview.svg");
        // Overlapping outlines form one mask; disjoint outlines remain separate.
        DataSet outlines=new DataSet();Way a=osm(outlines,box(0,0,200,200).getExteriorRing(),Collections.emptyMap());
        Way b=osm(outlines,box(100,0,200,200).getExteriorRing(),Collections.emptyMap());
        Way c=osm(outlines,box(400,0,100,100).getExteriorRing(),Collections.emptyMap());
        RuralInputReader.Read unioned=areaRead(outlines,a,b,c);
        check(unioned.input.faces.size()==2 && Math.abs(unioned.input.mask.getArea()-70000)<20,"overlapping outlines union without duplicate fill; disjoint outlines supported");
        // A type-only multipolygon is an explicit boundary, including its holes.
        DataSet multi=new DataSet();Way outer=osm(multi,box(0,0,400,400).getExteriorRing(),Collections.emptyMap());
        Way inner=osm(multi,box(100,100,100,100).getExteriorRing(),Collections.emptyMap());
        Relation boundary=new Relation();boundary.put("type","multipolygon");boundary.addMember(new RelationMember("outer",outer));boundary.addMember(new RelationMember("inner",inner));multi.addPrimitive(boundary);
        RuralInputReader.Read holed=areaRead(multi,boundary);RuralPlan holedPlan=new RuralEngine().generate(holed.input,settings);
        check(holedPlan.candidates().size()==1 && holedPlan.candidates().get(0).geometry.getNumInteriorRing()==1,"multipolygon outline holes remain unfilled");
        check(Math.abs(kept(holedPlan).getArea()-holed.input.mask.getArea())<1e-5,"multipolygon boundary receives no hidden outline setback");
        outer.put("landuse","forest");
        check(kept(new RuralEngine().generate(areaRead(multi,outer).input,settings)).isEmpty(),"tagged boundary still protects mapped landuse");
        DataSet invalid=new DataSet();Way open=osm(invalid,line(0,0,100,0,100,100),Collections.emptyMap());
        try{areaRead(invalid,open);throw new AssertionError("open outline accepted");}catch(IllegalArgumentException expected){check(true,"open outlines rejected instead of guessed closed");}
        Way bow=osm(invalid,line(0,0,100,100,0,100,100,0,0,0),Collections.emptyMap());
        try{areaRead(invalid,bow);throw new AssertionError("invalid outline accepted");}catch(IllegalArgumentException expected){check(true,"self-crossing outline rejected");}
    }
    private static void state(){
        RuralSession s=new RuralSession();RuralPlan plan=generate(input(box(0,0,100,100)));
        RuralSession.Ticket first=s.begin(),second=s.begin();check(!s.publish(first,plan),"old worker result rejected");check(s.publish(second,plan)&&s.canApply(),"current preview applicable");
        s.invalidate();check(!s.canApply(),"source/settings change disables Apply");RuralSession.Ticket next=s.begin();s.close();check(!s.publish(next,plan),"cancel rejects pending result");
    }
    private static void patchworkMode(){
        DataSet ds=new DataSet();
        Way outline=osm(ds,line(0,0,700,60,680,400,850,430,800,680,390,600,260,640,-20,460,0,0),Map.of());
        Way small=osm(ds,box(880,510,4,5).getExteriorRing(),Map.of());
        Way road=osm(ds,line(325,-90,400,170,410,350,510,740),Map.of("highway","track"));
        Way wood=osm(ds,box(80,110,78,47).getExteriorRing(),Map.of("natural","wood"));
        RuralInputReader.Read read=areaRead(ds,outline,small);
        RuralSettings settings=new RuralSettings(RuralSettings.Kind.ORCHARD,6,true,5,.5,100,
                RuralSettings.Layout.PATCHWORK,10_000);
        RuralEngine engine=new RuralEngine();
        RuralPlan raw=engine.generate(read.input,settings);
        Geometry available=difference(difference(read.input.mask,raw.corridors),raw.protectedAreas);
        check(raw.candidates().size()>15,"patchwork divides the outline into individual plots");
        check(raw.candidates().stream().allMatch(c->c.keep),"patchwork keeps even small pre-existing pockets");
        check(difference(available,kept(raw)).getArea()<1e-4,"plots cover all usable land with no rounding trim or artificial margins");
        List<Candidate> first=raw.candidates(),second=engine.generate(read.input,settings).candidates();
        check(first.size()==second.size(),"patchwork refresh keeps the same field count");
        for(int i=0;i<first.size();i++)
            check(first.get(i).geometry.norm().equalsExact(second.get(i).geometry.norm(),1e-7),
                    "patchwork refresh reproduces field geometry within calculation precision");
        check(raw.candidates().stream().mapToDouble(c->c.geometry.getArea()).max().orElseThrow()>15_000,"patchwork keeps larger fields among small plots");

        RuralPlan plan=RuralWriter.rounded(raw,read.frame);
        check(plan.candidates().stream().allMatch(c->c.keep),"rounding preserves all fields including those with T junctions");
        check(difference(available,kept(plan)).getArea()<available.getLength()*.012,"rounded coverage only changes at coordinate precision");
        check(plan.candidates().stream().allMatch(c->c.tags.equals(Map.of("landuse","orchard"))),"patchwork orchard tagging");

        int originalSize=ds.allPrimitives().size();
        SequenceCommand command=RuralWriter.prepare(ds,read.frame,plan);
        check(command.executeCommand(),"patchwork Apply");
        check(!outline.isDeleted() && !road.isDeleted() && !wood.isDeleted(),"patchwork preserves mapped features");
        Map<Node,Integer> uses=new HashMap<>();
        for(Way way:ds.getWays())if(way!=outline && way!=small && way!=road && way!=wood)
            for(Node node:new HashSet<>(way.getNodes()))uses.merge(node,1,Integer::sum);
        check(uses.values().stream().anyMatch(n->n>=3),"generated plots share OSM nodes at T junctions");
        RuralPlan repeat=engine.generate(areaRead(ds,outline,small).input,settings);
        check(kept(repeat).getArea()<.1,"patchwork protects previously applied plots on a repeat run");
        command.undoCommand();
        check(ds.allPrimitives().size()==originalSize,"patchwork undo removes the generated ways and shared nodes");
        check(command.executeCommand(),"patchwork redo");
        command.undoCommand();
    }
    private static Geometry woodland(RuralPlan plan){
        List<Geometry> woods=new ArrayList<>();
        for(Candidate c:plan.candidates())if("wood".equals(c.tags.get("natural")))woods.add(c.geometry);
        return union(woods);
    }
    private static void indianaTuning() throws Exception {
        var tuning=Map.of(FARM,80000.,HOME,5000.,GROVE,50.,RIVER,77.,STREAM,24.,DRAIN,0.,VARIATION,0.);
        var options=new RuralSettings.IndianaOptions(100,100,0,0,0,tuning,true);
        var water=new IndianaWater(options,()->{});
        Polygon mask=box(0,0,1500,1200);
        for(String type:List.of("river","stream","ditch","drain","canal")){
            Feature reach=new Feature(type,Role.WATERWAY,line(100,500,1100,500),Map.of("waterway",type),false);
            double width=water.cover(List.of(reach),mask,11,true).getArea()/2000;
            double expected=type.equals("stream")?24:type.equals("river") || type.equals("canal")?77:0;
            check(Math.abs(width-expected)<.01,"width per side for "+type);
        }
        javax.swing.SwingUtilities.invokeAndWait(()->{
            IndianaControls panel=new IndianaControls();
            panel.load(false);
            panel.display(true,tuningWithDefaults(options));
            panel.display(false,panel.values());
            for(var key:tuning.keySet())check(Math.abs(panel.values().get(key)-tuning.get(key))<1e-6,"round trip "+key);
        });
        DataSet ds=new DataSet();
        Way outline=osm(ds,mask.getExteriorRing(),Map.of());
        Way wood=osm(ds,box(300,350,210,230).getExteriorRing(),Map.of());
        Way field=osm(ds,box(720,70,320,340).getExteriorRing(),Map.of());
        osm(ds,box(360,400,40,30).getExteriorRing(),Map.of("natural","water"));
        osm(ds,box(10,10,1480,1180).getExteriorRing(),Map.of("highway","unclassified"));
        var read=new RuralInputReader.Snapshot(ds,List.of(outline),List.of(),Mode.AREA,Set.of(),
                Map.of(wood,Role.WOOD_GUIDE,field,Role.LOT_GUIDE)).read();
        var settings=new RuralSettings(RuralSettings.Kind.CROP,6,false,5,.5,100,
                RuralSettings.Layout.INDIANA,10000,60000,Map.of(),options);
        var plan=new RuralEngine().generate(read.input,settings,42);
        Geometry woodHint=read.input.features.stream().filter(f->f.role==Role.WOOD_GUIDE).findFirst().get().geometry;
        Geometry fieldHint=read.input.features.stream().filter(f->f.role==Role.LOT_GUIDE).findFirst().get().geometry;
        Geometry groves=woodland(plan);
        check(groves.intersects(woodHint) && intersection(groves,woodHint).getArea()<.8*woodHint.getArea(),
                "wood hint encourages nearby groves without filling the sketch");
        check(intersection(groves,plan.protectedAreas).getArea()==0,"suggested wood avoids mapped water");
        check(plan.candidates().stream().noneMatch(c->c.geometry.equalsTopo(fieldHint)),"field sketch is not copied");
        check(groves.equalsTopo(woodland(new RuralEngine().generate(read.input,settings,42))),"wood preference repeats on refresh");
        check(!groves.equalsTopo(woodland(new RuralEngine().generate(read.input,settings,43))),"reshuffle moves preferred woodlots");
        Polygon broad=box(200,200,1050,750);
        RuralInput open=new RuralInput(mask,List.of(f("broad",Role.WOOD_GUIDE,broad)),List.of(),List.of(mask),empty(),Mode.AREA);
        var scattered=new RuralSettings(RuralSettings.Kind.CROP,6,false,5,.5,100,
                RuralSettings.Layout.INDIANA,10000,60000,Map.of(),new RuralSettings.IndianaOptions(
                        100,0,100,0,0,Map.of(GROVE,20.),false));
        boolean sawPair=false;
        for(int variation=0;variation<12;variation++){
            Geometry woodland=woodland(new RuralEngine().generate(open,scattered,variation));
            List<Polygon> stands=polygons(woodland);
            stands.removeIf(p->!p.intersects(broad));
            sawPair|=stands.size()==2;
            double share=intersection(woodland,broad).getArea()/broad.getArea();
            check(stands.size()>=1 && stands.size()<=2 && share>.45 && share<.92,
                    "large guide attracts one or two substantial stands despite small frequent random lots: "+share);
            check(union(stands).equalsTopo(woodland(new RuralEngine().generate(open,settings,variation))),
                    "guided stands are independent of scattered woodlot settings");
        }
        check(sawPair,"reshuffling can generate two major stands");
        Geometry bent=difference(broad,box(390,180,650,580));
        RuralInput bentInput=new RuralInput(mask,List.of(f("bent",Role.WOOD_GUIDE,bent)),List.of(),List.of(mask),empty(),Mode.AREA);
        Geometry bentWood=woodland(new RuralEngine().generate(bentInput,settings,17));
        check(polygons(bentWood).size()<=2 && intersection(bentWood,bent).getArea()>.4*bent.getArea()
                && !bentWood.intersects(box(550,350,300,230)),"a bent guide leaves its central clearing open");
        Polygon tiny=box(700,600,12,12);
        RuralInput small=new RuralInput(mask,List.of(f("tiny",Role.WOOD_GUIDE,tiny)),List.of(),List.of(mask),empty(),Mode.AREA);
        Geometry beyond=woodland(new RuralEngine().generate(small,settings,77));
        check(beyond.intersects(tiny) && difference(beyond,tiny).getArea()>500,"wood can spread beyond a small hint");
        Polygon block=box(0,0,1100,500);
        var planner=new IndianaParcels(block,block.getExteriorRing(),empty(),6,0,new Random(10),()->{});
        var survey=planner.generate(block,List.of(),empty(),List.of(box(40,50,330,300)));
        check(survey.parcels.stream().anyMatch(lot->Math.abs(lot.shape.getEnvelopeInternal().getMaxX()-370)<50),
                "survey favors cuts near field guide edges");
        check(plan.candidates().stream().filter(c->c.provenance.equals("Farm lot")).count()>5,"smaller separate farm lots");
        check(difference(read.input.mask,union(List.of(kept(plan),plan.corridors,plan.protectedAreas))).getArea()<.1,"guide coverage");
        var command=RuralWriter.prepare(ds,read.frame,plan);
        check(command.executeCommand() && !wood.isDeleted() && !field.hasKeys(),"guides stay untouched on apply");
        command.undoCommand();
    }
    private static Map<RuralSettings.IndianaParameter,Double> tuningWithDefaults(RuralSettings.IndianaOptions options){
        var values=new EnumMap<RuralSettings.IndianaParameter,Double>(RuralSettings.IndianaParameter.class);
        for(var key:RuralSettings.IndianaParameter.values())values.put(key,options.value(key));
        return values;
    }
    private static void indianaMode(){
        DataSet ds=new DataSet();
        Way outline=osm(ds,box(0,0,1600,1050).getExteriorRing(),Map.of());
        Way road=osm(ds,line(-100,30,1700,30),Map.of("highway","unclassified"));
        Way house=osm(ds,box(125,90,16,14).getExteriorRing(),Map.of("building","house"));
        Way barn=osm(ds,box(156,110,19,15).getExteriorRing(),Map.of("building","barn"));
        Way silo=osm(ds,box(1400,560,10,12).getExteriorRing(),Map.of("building","silo"));
        osm(ds,line(620,-80,620,325,710,510,790,690),Map.of("waterway","drain"));
        osm(ds,line(-40,780,420,765,720,710,790,690,1200,737,1650,830),Map.of("waterway","river"));
        osm(ds,box(260,340,105,60).getExteriorRing(),Map.of("natural","water"));
        RuralInputReader.Read read=areaRead(ds,outline);
        RuralSettings settings=new RuralSettings(RuralSettings.Kind.MEADOW,6,true,5,.5,100,
                RuralSettings.Layout.INDIANA,10_000);
        RuralEngine engine=new RuralEngine();
        RuralPlan raw=engine.generate(read.input,settings,3052);
        check(raw.candidates().stream().allMatch(c->c.keep),"Indiana fill keeps every usable patch");
        check(raw.candidates().stream().anyMatch(c->"wood".equals(c.tags.get("natural"))),"wooded banks generated from waterways");
        check(raw.candidates().stream().anyMatch(c->"meadow".equals(c.tags.get("landuse"))),"grassy areas generated");
        List<Candidate> yards=new ArrayList<>();
        for(Candidate c:raw.candidates())if("residential".equals(c.tags.get("landuse")))yards.add(c);
        check(yards.size()==1,"one detected house and no homesite for a standalone silo");
        Geometry yard=yards.get(0).geometry;
        for(Way building:List.of(house,barn)){
            Feature feature=read.input.features.stream().filter(f->f.id.equals(RuralInputReader.id(building))).findFirst().orElseThrow();
            check(yard.covers(feature.geometry),"yard contains house and neighboring barn");
        }
        Feature frontage=read.input.features.stream().filter(f->f.id.equals(RuralInputReader.id(road))).findFirst().orElseThrow();
        check(Math.abs(yard.distance(frontage.geometry)-6)<1e-5,"yard reaches road inset without a driveway");
        Feature loneSilo=read.input.features.stream().filter(f->f.id.equals(RuralInputReader.id(silo))).findFirst().orElseThrow();
        check(intersection(kept(raw),loneSilo.geometry).getArea()<.001,"unyarded mapped buildings retain footprint protection");
        Geometry reserved=union(List.of(raw.corridors,raw.protectedAreas,IndianaLandscape.buildingClearance(read.input,settings)));
        Geometry covered=union(List.of(kept(raw),reserved));
        check(difference(read.input.mask,covered).getArea()<.5,"Indiana layout fills available land");
        RuralPlan rounded=RuralWriter.rounded(raw,read.frame);
        RuralPlan refreshed=RuralWriter.rounded(engine.generate(read.input,settings,3052),read.frame);
        RuralPlan reshuffled=RuralWriter.rounded(engine.generate(read.input,settings,757),read.frame);
        check(sameLayout(rounded.candidates(),refreshed.candidates()),"Indiana refresh repeats the current variation");
        check(!raw.blocks.get(0).lotOutlines.isEmpty() && raw.blocks.get(0).lotOutlines.equals(rounded.blocks.get(0).lotOutlines)
                        && raw.blocks.get(0).lotOutlines.equals(RuralSession.copy(rounded).blocks.get(0).lotOutlines),
                "temporary parcel outlines survive rounding and session copies without becoming fill candidates");
        check(!sameLayout(rounded.candidates(),reshuffled.candidates()),"Indiana reshuffle changes the preview");
        int before=ds.allPrimitives().size();
        SequenceCommand command=RuralWriter.prepare(ds,read.frame,rounded);
        check(command.executeCommand(),"Indiana preview applies");
        check(!road.isDeleted() && !house.isDeleted() && !silo.isDeleted(),"Indiana apply retains mapped source features");
        check(kept(engine.generate(areaRead(ds,outline).input,settings,3052)).getArea()<.5,"repeat respects generated landscape");
        command.undoCommand();check(ds.allPrimitives().size()==before,"Indiana changes undo together");

        Polygon large=box(0,0,1440,1000);
        RuralInput bare=new RuralInput(large,List.of(),List.of(),List.of(large),empty(),Mode.AREA);
        RuralSettings sparse=new RuralSettings(RuralSettings.Kind.MEADOW,6,true,5,.5,100,RuralSettings.Layout.INDIANA,
                10_000,60_000,Map.of(),new RuralSettings.IndianaOptions(100,0,0,45));
        RuralPlan continuous=engine.generate(bare,sparse);
        check(continuous.candidates().size()==1 && continuous.candidates().get(0).geometry.getArea()>1_400_000,
                "Indiana leaves a continuous 350-acre area whole");

        Feature gridRoad=new Feature("road",Role.ROAD,line(-100,20,1600,20),Map.of("highway","residential"),false);
        Feature gridHouse=new Feature("house",Role.BUILDING,box(165,105,14,16),Map.of("building","house"),false);
        RuralInput grid=new RuralInput(large,List.of(gridRoad,gridHouse),List.of(),List.of(large),empty(),Mode.AREA);
        RuralSettings residentialOnly=new RuralSettings(RuralSettings.Kind.MEADOW,6,true,5,.5,100,
                RuralSettings.Layout.INDIANA,10_000,60_000,Map.of(),new RuralSettings.IndianaOptions(100,0,0,0,0));
        RuralSettings farmOnly=new RuralSettings(RuralSettings.Kind.MEADOW,6,true,5,.5,100,
                RuralSettings.Layout.INDIANA,10_000,60_000,Map.of(),new RuralSettings.IndianaOptions(100,0,0,0,100));
        RuralPlan withFarms=engine.generate(grid,farmOnly,712);
        boolean smallLot=false,largeLot=false,offCenter=false;
        for(int seed=0;seed<32 && !(smallLot && largeLot && offCenter);seed++){
            RuralPlan withResidential=engine.generate(grid,residentialOnly,seed);
            Candidate yardPatch=withResidential.candidates().stream()
                    .filter(c->"residential".equals(c.tags.get("landuse"))).findFirst().orElseThrow();
            Polygon lot=withResidential.blocks.get(0).lotOutlines.stream().filter(p->p.covers(yardPatch.geometry))
                    .min(Comparator.comparingDouble(Polygon::getArea)).orElseThrow();
            var meadows=withResidential.candidates().stream().filter(c->c.provenance.equals("Road-front residential meadow"));
            Geometry meadow=union(meadows.map(c->c.geometry).collect(java.util.stream.Collectors.toList()));
            check(Math.abs(lot.distance(gridRoad.geometry)-6)<.03,"a home lot reaches the road inset");
            if(meadow.isEmpty()){
                smallLot|=lot.equalsTopo(yardPatch.geometry) && lot.getArea()>IndianaParcels.ACRE;
            }else {
                largeLot=true;
                check(lot.getArea()>=2*yardPatch.geometry.getArea() && lot.covers(meadow),
                        "meadow occupies the undeveloped part of a property at least twice its residential area");
                check(polygons(meadow).size()==1 && meadow.getBoundary().distance(yardPatch.geometry)<.01,
                        "large home lots have a connected adjoining meadow");
            }
            Envelope extent=lot.getEnvelopeInternal();
            double x=gridHouse.geometry.getCentroid().getX();
            offCenter|=Math.abs(x-extent.centre().x)/extent.getWidth()>.17;
        }
        check(smallLot && largeLot && offCenter,"Indiana produces residential-only lots, larger mixed lots and off-center houses");
        check(withFarms.candidates().stream().noneMatch(c->c.provenance.equals("Road-front residential meadow"))
                        && withFarms.candidates().stream().anyMatch(c->"residential".equals(c.tags.get("landuse"))),
                "a farm home retains its yard and leaves the adjoining ground available for crops");

        var noWoodlots=new RuralSettings(RuralSettings.Kind.MEADOW,6,true,5,.5,100,
                RuralSettings.Layout.INDIANA,10_000,60_000,Map.of(),new RuralSettings.IndianaOptions(100,85,0,0));
        var manyWoodlots=new RuralSettings(RuralSettings.Kind.MEADOW,6,true,5,.5,100,
                RuralSettings.Layout.INDIANA,10_000,60_000,Map.of(),new RuralSettings.IndianaOptions(100,85,100,0));
        RuralPlan banksOnly=engine.generate(read.input,noWoodlots,3052);
        RuralPlan mixedWoods=engine.generate(read.input,manyWoodlots,3052);
        List<Candidate> originalBanks=new ArrayList<>(), retainedBanks=new ArrayList<>();
        for(Candidate c:banksOnly.candidates())if(c.provenance.equals("Wooded bank"))originalBanks.add(c);
        for(Candidate c:mixedWoods.candidates())if(c.provenance.equals("Wooded bank"))retainedBanks.add(c);
        check(!originalBanks.isEmpty() && sameLayout(originalBanks,retainedBanks),"woodlot frequency does not alter wooded banks");
        check(banksOnly.candidates().stream().noneMatch(c->c.provenance.equals("Woodlot"))
                && mixedWoods.candidates().stream().anyMatch(c->c.provenance.equals("Woodlot")),
                "standalone woodlots can be added or disabled independently");

        Polygon shapedMeadow=IndianaEdges.meadow(new Envelope(0,75,0,90),true,true,new Random(911));
        check(shapedMeadow.isValid() && shapedMeadow.getNumPoints()==13 && shapedMeadow.getEnvelopeInternal().getMinX()==0,
                "meadow has sparse rounded corners and retains its yard-facing edge");
        check(shapedMeadow.getArea()>4_000 && shapedMeadow.getArea()<7_800,
                "meadow shaping retains a modest patch footprint");

        LineString axis=line(0,0,810,0);
        LineString wandering=IndianaEdges.wander(axis,IndianaMargins.STRAIGHT_DRIFT,130,453);
        check(wandering.getCoordinateN(0).equals2D(axis.getCoordinateN(0))
                && wandering.getCoordinateN(wandering.getNumPoints()-1).equals2D(axis.getCoordinateN(1)),
                "edge drift keeps both connections fixed");
        double deviation=Arrays.stream(wandering.getCoordinates()).mapToDouble(c->Math.abs(c.y)).max().orElseThrow();
        check(deviation>.25 && deviation<=1.524 && wandering.getNumPoints()<24,
                "a long straight divider drifts by at most five feet without dense sampling");
        check(wandering.equalsExact(IndianaEdges.wander(axis,IndianaMargins.STRAIGHT_DRIFT,130,453)),"Indiana edge drift is reproducible");
        Polygon woodlot=IndianaEdges.woodlot(box(0,0,120,90),90,new Random(12));
        check(woodlot.isValid() && woodlot.getNumPoints()>=12 && woodlot.getNumPoints()<=20
                && Math.abs(woodlot.getArea()/10_800-1)<.18,"woodlot edges get sparse irregular corners without losing their scale");
        Envelope houseBounds=new Envelope(24,41,43,58);
        Polygon yardTemplate=box(0,-4,83,100);
        Polygon adjustedYard=IndianaEdges.yard(yardTemplate,houseBounds,1,21,new Random(31));
        check(adjustedYard.covers(GF.toGeometry(houseBounds)) && adjustedYard.getNumPoints()>5
                && adjustedYard.getEnvelopeInternal().getMinY()==-4,
                "yard corners vary while preserving the house and frontage");

        Polygon surveyBlock=box(0,0,1800,1600);
        Geometry roads=surveyBlock.getExteriorRing();
        Geometry setback=IndianaMargins.roadSetback(roads);
        List<LineString> farms=List.of(line(270,0,270,75),line(1400,1600,1400,1530));
        var survey=new IndianaParcels(surveyBlock,roads,empty(),6,0,new Random(33),()->{}).generate(surveyBlock,farms,empty());
        check(survey.parcels.size()>=5 && survey.parcels.stream().filter(p->
                        p.shape.getArea()/IndianaParcels.ACRE>=39 && p.shape.getArea()/IndianaParcels.ACRE<=123).count()>=4,
                "the road-grid survey creates a range of plausible parcel sizes");
        check(survey.parcels.stream().allMatch(p->survey.parcels.stream().anyMatch(q->
                        p.holding==q.holding && intersection(q.shape,roads).getLength()>=38)),
                "every holding has a usable road frontage");
        check(survey.parcels.stream().map(p->p.holding).distinct().count()<survey.parcels.size(),
                "neighboring parcels sometimes belong to one holding");
        check(survey.junctions.size()>0,"the survey supplies interior parcel junctions for woodlots");
        Geometry dividers=IndianaMargins.generate(survey.holdingEdges,surveyBlock,empty(),setback,100,new Random(31),()->{});
        check(!dividers.isEmpty() && dividers.distance(roads)>=IndianaMargins.ROAD_SETBACK-.01,
                "survey dividers stay at least 350 feet from the road centerline");
        check(polygons(dividers).stream().allMatch(p->p.getNumInteriorRing()==0
                        && Math.max(p.getEnvelopeInternal().getWidth(),p.getEnvelopeInternal().getHeight())<430)
                        && polygons(difference(surveyBlock,dividers)).size()==1,
                "short dividers taper away without enclosing an interior field");
        check(IndianaMargins.generate(survey.holdingEdges,surveyBlock,empty(),setback,0,new Random(31),()->{}).isEmpty(),
                "zero divider frequency leaves continuous farmland");
        LineString crookedDrain=line(300,720,890,840,1430,705);
        var wet=new IndianaParcels(surveyBlock,roads,crookedDrain,6,0,new Random(33),()->{}).generate(surveyBlock,farms,empty());
        check(wet.parcels.stream().anyMatch(p->Arrays.stream(p.shape.getCoordinates()).anyMatch(c->
                        c.x>0 && c.x<1800 && c.y>0 && c.y<1600 && crookedDrain.distance(GF.createPoint(c))<.01))
                        && Math.abs(wet.parcels.stream().mapToDouble(p->p.shape.getArea()).sum()-surveyBlock.getArea())<2,
                "nearby water can guide oblique parcels without reserving a gap");

        LineString reach=line(-30,420,200,420,440,460,870,442,1440,420);
        IndianaWater vegetation=new IndianaWater(80,()->{});
        Geometry drain=vegetation.cover(List.of(new Feature("d",Role.WATERWAY,reach,Map.of("waterway","drain"),false)),large,41,true);
        Geometry river=vegetation.cover(List.of(new Feature("r",Role.WATERWAY,reach,Map.of("waterway","river"),false)),large,41,true);
        check(!drain.isEmpty() && river.getArea()>2*drain.getArea(),"river supports a wider wooded belt than a drain");
    }
    private static void indianaCanopy(){
        Polygon mask=box(0,0,1200,560);
        Feature river=new Feature("river",Role.WATERWAY,line(-30,280,1230,280),Map.of("waterway","river"),false);
        Feature road=new Feature("road",Role.ROAD,line(490,-30,490,590),Map.of("highway","residential"),false);
        Feature water=f("mapped river area",Role.WATER,box(800,268,235,24));
        RuralInput input=new RuralInput(mask,List.of(river,road,water),List.of(),List.of(mask),empty(),Mode.AREA);
        RuralSettings settings=new RuralSettings(RuralSettings.Kind.MEADOW,6,true,5,.5,100,RuralSettings.Layout.INDIANA,
                10_000,60_000,Map.of(),new RuralSettings.IndianaOptions(100,100,0,0));
        RuralPlan plan=new RuralEngine().generate(input,settings,278);
        List<Geometry> forest=new ArrayList<>();
        for(Candidate c:plan.candidates())if("wood".equals(c.tags.get("natural")))forest.add(c.geometry);
        Geometry canopy=union(forest);
        check(!canopy.isEmpty() && intersection(canopy,river.geometry).getLength()>100,
                "the same woodland can cross a river represented by a line");
        check(intersection(canopy,water.geometry).getArea()<1e-5
                && intersection(canopy,road.geometry.buffer(5.9)).getArea()<1e-5,
                "mapped water areas and road widths still constrain woodland");
        RuralPlan rounded=RuralWriter.rounded(plan,FRAME);
        check(rounded.candidates().stream().allMatch(c->c.keep),"crossing woodland remains valid at export precision");
        check(plan.protectedAreas.equalsTopo(water.geometry),"Indiana keeps mapped water at the shoreline without clearance");
        check(intersection(plan.corridors,river.geometry).getLength()<15,
                "only the road reserves space across the river centerline");
        Geometry mapped=union(List.of(kept(plan),plan.corridors,water.geometry));
        check(difference(mask,mapped).getArea()<.05,"river does not open an artificial break between land uses");
        Feature ditch=new Feature("ditch",Role.WATERWAY,line(680,-30,680,575),Map.of("waterway","ditch"),false);
        RuralInput lineOnly=new RuralInput(mask,List.of(river,ditch),List.of(),List.of(mask),empty(),Mode.AREA);
        RuralPlan filled=new RuralEngine().generate(lineOnly,settings,278);
        check(filled.corridors.isEmpty() && filled.protectedAreas.isEmpty()
                && difference(mask,kept(filled)).getArea()<.05,"river and ditch centerlines both preserve complete coverage");
        RuralSettings plain=RuralSettings.defaults();
        check(!RuralEngine.constraints(lineOnly,plain).corridors.isEmpty(),"Continuous Fill keeps its mapped waterway clearance");

        Polygon stepped=GF.createPolygon(line(0,0,55,0,38,56,82,59,126,67,156,70,
                149,105,0,105,0,0).getCoordinates());
        Geometry turningRoom=box(-70,-50,290,230);
        List<Geometry> bays=IndianaWoodMeadow.turningBays(stepped,difference(turningRoom,stepped));
        check(bays.size()==1 && bays.get(0).covers(GF.createPoint(new Coordinate(106,42)))
                && bays.get(0).covers(GF.createPoint(new Coordinate(132,36))),
                "a single curved meadow sweeps across the entire stepped woodlot recess");
        check(bays.get(0).isValid() && intersection(bays.get(0),stepped).getArea()<1e-5
                && bays.get(0).distance(stepped)<.01,"the meadow follows the existing woodlot and fills only outside it");

        Polygon grove=box(240,180,110,75);
        Geometry farmland=difference(mask,grove);
        check(IndianaWoodMeadow.turningBays(grove,farmland).isEmpty(),
                "an isolated outward corner does not sprout a pointed meadow apron");
        boolean extension=false;
        for(long seed=1;seed<=24;seed++){
            Geometry meadows=IndianaWoodMeadow.create(grove,farmland,seed,()->{});
            if(meadows.isEmpty())continue;
            check(meadows.isWithinDistance(grove,.01) && intersection(meadows,grove).getArea()<1e-5,
                    "woodlot meadows stay on the field side of the edge");
            extension|=meadows.getArea()>300;
        }
        check(extension,"some woodlots also get a small attached meadow extension");

    }
    private static RuralSettings passSettings(Map<String,String> tag,int straight,int angle,int rows,double min,double max){
        return new RuralSettings(RuralSettings.Kind.CROP,6,false,0,.5,100,RuralSettings.Layout.PASSAMAQUEETS,
                10000,60000,Map.of(tag,100),RuralSettings.DEFAULT_INDIANA,
                new RuralSettings.PassamaqueetsOptions(straight,angle,rows,min,max));
    }
    private static void passDetails(){
        var engine=new RuralEngine();
        Polygon mask=box(0,0,800,640);
        var wood=RuralSettings.Kind.WOOD.tags();
        var farm=RuralSettings.Kind.CROP.tags();
        var allWoods=passSettings(wood,30,16,0,3000,3000);
        var fields=passSettings(farm,30,16,100,3000,3000);
        var road=new Feature("road",Role.ROAD,line(50,-10,50,700),Map.of("highway","residential"),false);
        var house=new Feature("home",Role.BUILDING,box(225,300,16,12),Map.of("building","house"),false);
        var barn=new Feature("barn",Role.BUILDING,box(600,300,20,30),Map.of("building","barn"),false);
        var houses=new RuralInput(mask,List.of(house,barn),List.of(),List.of(mask),empty(),Mode.AREA);
        var plan=engine.generate(houses,allWoods,14);
        Geometry open=difference(mask,kept(plan));
        check(Math.abs(open.getArea()-3000-31*21)<.01,"target opening includes house and leaves barn at normal clearance");
        check(open.covers(house.geometry) && open.getNumPoints()>30,"rounded residential clearing");
        for(int i=0;i<4;i++){
            Geometry clearing=PassamaqueetsLandscape.opening(house.geometry,1800+i*600,new Random(i));
            check(clearing.covers(house.geometry) && Math.abs(clearing.getArea()-1800-i*600)<.001,"variable target opening area");
        }
        try{passSettings(wood,15,20,0,4000,1000);check(false,"reversed opening bounds must fail");}
        catch(IllegalArgumentException expected){checks++;}
        var remote=new RuralInput(mask,List.of(house,road),List.of(),List.of(mask),empty(),Mode.AREA);
        var forest=engine.generate(remote,allWoods,14);
        Geometry gaps=difference(mask,kept(forest));
        check(polygons(gaps).size()==1 && gaps.getArea()>forest.corridors.getArea()+3500,"winding cut connects remote home to road");
        var close=new Feature("near",Role.BUILDING,box(62,300,14,12),Map.of("building","detached"),false);
        var near=new RuralInput(mask,List.of(close,road),List.of(),List.of(mask),empty(),Mode.AREA);
        var nearPlan=engine.generate(near,allWoods,14);
        Random homeRandom=new Random(14^geometryId(close.geometry));
        homeRandom.nextDouble();
        Geometry expected=PassamaqueetsLandscape.opening(close.geometry,3000,homeRandom);
        check(Math.abs(kept(nearPlan).getArea()-difference(mask,union(List.of(nearPlan.corridors,expected))).getArea())<.01,
                "already connected home needs no additional cut");
        var pond=f("pond",Role.WATER,box(120,250,50,160));
        var wet=new RuralInput(mask,List.of(house,road,pond),List.of(),List.of(mask),empty(),Mode.AREA);
        check(polygons(difference(mask,kept(engine.generate(wet,allWoods,14)))).size()==3,"no path through water");
        var rows=engine.generate(remote,fields,14);
        var strips=rows.candidates().stream().filter(c->c.provenance.equals("Field tree row")).collect(java.util.stream.Collectors.toList());
        check(strips.size()>3 && strips.stream().allMatch(c->c.tags.equals(wood) && c.geometry.isValid()
                && c.geometry.getArea()/c.geometry.getLength()<4),"tree rows are narrow wood polygons");
        check(Math.abs(kept(rows).getArea()+rows.corridors.getArea()+3000-mask.getArea())<.01,
                "farmland stays filled around rows without a driveway cut through fields");
        check(rows.areaMix().contains("natural=wood"),"extra row area is reported");
        check(woodland(engine.generate(remote,passSettings(farm,30,16,0,3000,3000),14)).isEmpty(),"zero tree rows");
        var clean=engine.generate(houses,passSettings(wood,30,16,0,0,0),14);
        check(Math.abs(kept(clean).getArea()+clean.protectedAreas.getArea()-mask.getArea())<.01,"disabled clearings");
        DataSet ds=new DataSet();
        var command=RuralWriter.prepare(ds,FRAME,rows);
        check(command.executeCommand() && ds.getWays().stream().anyMatch(w->"wood".equals(w.get("natural")) && w.isClosed())
                && ds.getWays().stream().noneMatch(w->"tree_row".equals(w.get("natural"))),"only woodland polygons written");
        command.undoCommand();
        check(ds.allPrimitives().isEmpty(),"field strips and plots undo together");
        var straight=passSettings(farm,100,0,0,0,0);
        var plots=new FieldPatchwork(mask,10000,55,()->{},straight.pass).regularPlots(mask);
        check(plots.stream().allMatch(p->Math.abs(p.getEnvelopeInternal().getArea()-p.getArea())<.01),
                "straightest setting with no angle variation keeps rectangular cuts");
        var rotated=new FieldPatchwork(mask,10000,55,()->{},passSettings(farm,100,32,0,0,0).pass).regularPlots(mask);
        check(rotated.stream().anyMatch(p->p.getEnvelopeInternal().getArea()>1.2*p.getArea()),"angle variation rotates cuts");
    }
    private static void passamaqueets(){
        var style=RuralSettings.Layout.PASSAMAQUEETS;
        check(style.toString().equals("Passamaqueets") && RuralSettings.Layout.GROUPED.toString().equals("Avone")
                && RuralSettings.Layout.PATCHWORK.toString().equals("Avone-premerge")
                && RuralSettings.Layout.INDIANA.toString().equals("Mishota"),"area layout names");
        var wood=Map.of("natural","wood");
        var crop=RuralSettings.parseCoverTags("landuse=farmland; crop=hay");
        var weights=Map.of(wood,65,crop,35,Map.of("natural","scree"),0);
        var settings=new RuralSettings(RuralSettings.Kind.CROP,6,false,0,.5,100,style,10000,60000,weights);
        // A right-angle shared border should become one curve traversed in opposite directions.
        Polygon mask=box(0,0,200,200),small=box(0,0,100,100);
        Block block=new Block(1,mask,List.of(new Candidate("a",1,wood,small,"test"),
                new Candidate("b",1,crop,(Polygon)difference(mask,small),"test")),List.of());
        PassamaqueetsCurves.smooth(block,()->{},30);
        Polygon a=block.candidates.get(0).geometry,b=block.candidates.get(1).geometry;
        check(a.getNumPoints()>9 && a.getArea()<small.getArea(),"Passamaqueets rounds internal corners");
        check(union(List.of(a,b)).equalsTopo(mask) && intersection(a,b).getArea()==0,"curves fit exactly");
        DataSet ds=new DataSet();
        Way outline=osm(ds,line(0,0,1350,25,1400,650,1140,720,1100,980,0,940,0,0),Map.of());
        osm(ds,line(530,-20,570,420,700,1050),Map.of("highway","unclassified"));
        osm(ds,box(180,180,90,130).getExteriorRing(),Map.of("natural","water"));
        var read=areaRead(ds,outline);
        RuralEngine engine=new RuralEngine();
        RuralPlan plan=engine.generate(read.input,settings,17);
        Geometry available=difference(difference(read.input.mask,plan.corridors),plan.protectedAreas);
        check(Math.abs(kept(plan).getArea()-available.getArea())<.001,"curved groups fill around roads and water");
        check(plan.candidates().stream().allMatch(c->c.tags.equals(wood)||c.tags.equals(crop)),"custom multi-tag groups and zero weights");
        check(Math.abs(woodland(plan).getArea()/available.getArea()-.65)<.045,"Passamaqueets respects weighted areas");
        check(plan.areaMix().contains("crop=hay"),"Passamaqueets preview shows shares");
        RuralPlan smaller=engine.generate(read.input,new RuralSettings(RuralSettings.Kind.CROP,6,false,0,.5,100,
                style,10000,10000,weights),17);
        check(smaller.candidates().size()>plan.candidates().size(),"larger typical groups reduce fragmentation");
        var single=engine.generate(read.input,new RuralSettings(RuralSettings.Kind.CROP,6,false,0,.5,100,
                style,10000,60000,Map.of(wood,100)),17);
        check(single.candidates().size()==polygons(available).size(),"one tag dissolves all internal cuts");
        int before=ds.allPrimitives().size();
        var command=RuralWriter.prepare(ds,read.frame,plan);
        check(command.executeCommand(),"Passamaqueets applies");
        command.undoCommand();
        check(ds.allPrimitives().size()==before,"Passamaqueets undoes in one step");
    }
    private static void groupedPatchwork(){
        DataSet ds=new DataSet();
        Way outline=osm(ds,line(0,35,1270,0,1260,460,1050,475,1160,770,780,850,30,800,0,35),Map.of());
        Way track=osm(ds,line(510,-50,540,350,680,900),Map.of("highway","track"));
        Way wood=osm(ds,box(750,140,95,145).getExteriorRing(),Map.of("natural","wood"));
        RuralInputReader.Read read=areaRead(ds,outline);
        RuralEngine engine=new RuralEngine();
        RuralPlan individual=engine.generate(read.input,new RuralSettings(RuralSettings.Kind.ORCHARD,6,true,5,.5,100,
                RuralSettings.Layout.PATCHWORK,10_000));
        Map<Map<String,String>,Integer> weights=Map.of(RuralSettings.Kind.WOOD.tags(),3,RuralSettings.parseCoverTags("landuse=orchard; trees=apple"),4,
                RuralSettings.Kind.MEADOW.tags(),2,RuralSettings.Kind.SCREE.tags(),1);
        RuralPlan grouped=engine.generate(read.input,groupedSettings(45_000,weights));
        RuralPlan larger=engine.generate(read.input,groupedSettings(160_000,weights));
        check(individual.candidates().size()>grouped.candidates().size(),"grouped patchwork reduces the number of fields");
        check(grouped.candidates().size()>larger.candidates().size(),"larger group size retains fewer divisions");
        Geometry available=difference(difference(read.input.mask,grouped.corridors),grouped.protectedAreas);
        double total=grouped.candidates().stream().mapToDouble(c->c.geometry.getArea()).sum();
        check(Math.abs(total-available.getArea())<1e-4,"grouped patchwork keeps all available ground");
        List<Candidate> patches=grouped.candidates();
        for(Candidate field:individual.candidates()){
            Point interior=field.geometry.getInteriorPoint();
            check(patches.stream().filter(p->p.geometry.covers(interior)).count()==1,
                    "each underlying field belongs to one merged patch");
        }
        for(var weight:weights.entrySet()){
            double area=grouped.candidates().stream().filter(c->c.tags.equals(weight.getKey())).mapToDouble(c->c.geometry.getArea()).sum();
            check(Math.abs(area/total-weight.getValue()/10.0)<.05,"land cover weights apply to area, including across the track");
        }
        RuralPlan orchardOnly=engine.generate(read.input,groupedSettings(45_000,Map.of(RuralSettings.Kind.ORCHARD.tags(),1)));
        check(orchardOnly.candidates().stream().allMatch(c->c.tags.equals(RuralSettings.Kind.ORCHARD.tags())),"zero weights exclude a cover type");
        check(orchardOnly.candidates().size()==polygons(available).size(),"all edge-connected same-tag fields dissolve into one patch per component");
        RuralPlan screeOnly=engine.generate(read.input,groupedSettings(45_000,Map.of(RuralSettings.Kind.SCREE.tags(),100,
                RuralSettings.Kind.ORCHARD.tags(),0,RuralSettings.Kind.WOOD.tags(),0,RuralSettings.Kind.MEADOW.tags(),0)));
        check(screeOnly.candidates().stream().allMatch(c->c.tags.equals(Map.of("natural","scree"))),
                "three explicit zero weights allow a scree-only fill");
        try{
            engine.generate(read.input,groupedSettings(45_000,Map.of()));
            throw new AssertionError("all-zero area weights accepted");
        }catch(IllegalArgumentException expected){check(true,"all-zero area weights rejected");}
        RuralPlan rounded=RuralWriter.rounded(grouped,read.frame);
        check(rounded.candidates().stream().allMatch(c->c.keep),"merged patches survive snapping for export");
        check(rounded.areaMix().contains("landuse=orchard; trees=apple"),"preview reports actual area shares");
        int before=ds.allPrimitives().size();
        SequenceCommand command=RuralWriter.prepare(ds,read.frame,rounded);
        check(command.executeCommand(),"apply mixed cover patches");
        for(var tags:weights.keySet())
            check(ds.allPrimitives().stream().anyMatch(p->p!=wood && p.getKeys().entrySet().containsAll(tags.entrySet())),
                    "applied patch has "+tags);
        check(!track.isDeleted() && !wood.isDeleted(),"grouped fill preserves track and mapped wood");
        check(kept(engine.generate(areaRead(ds,outline).input,groupedSettings(45_000,weights))).getArea()<.1,
                "repeat run protects generated wood, orchards, and meadows");
        command.undoCommand();
        check(ds.allPrimitives().size()==before,"undo removes mixed cover patches");
    }
    private static RuralSettings groupedSettings(double groupArea,Map<Map<String,String>,Integer> weights){
        return new RuralSettings(RuralSettings.Kind.ORCHARD,6,true,5,.5,100,
                RuralSettings.Layout.GROUPED,10_000,groupArea,weights);
    }
    private static void customCover(){
        Map<String,String> tags=RuralSettings.parseCoverTags(" cover=rock ; surface=gravel ; name=Rock = Gravel ");
        check(tags.equals(Map.of("cover","rock","surface","gravel","name","Rock = Gravel")),"tag group parser trims and keeps complete values");
        for(String invalid:List.of("","landuse","=wood","landuse=","land use=wood","natural=wood; natural=scree","type=route")){
            try{
                RuralSettings.parseCoverTags(invalid);
                throw new AssertionError("accepted invalid cover tags: "+invalid);
            }catch(IllegalArgumentException expected){check(true,"malformed or structural cover tags rejected");}
        }
        DataSet ds=new DataSet();
        Way outline=osm(ds,box(0,0,400,300).getExteriorRing(),Map.of());
        osm(ds,box(150,150,20,20).getExteriorRing(),Map.of("natural","wood"));
        RuralInputReader.Read read=areaRead(ds,outline);
        RuralSettings settings=groupedSettings(45_000,Map.of(tags,100,Map.of("natural","scree"),0));
        RuralEngine engine=new RuralEngine();
        RuralPlan raw=engine.generate(read.input,settings);
        check(raw.candidates().size()==1 && raw.candidates().get(0).tags.equals(tags),"single custom group and disabled group");
        SequenceCommand command=RuralWriter.prepare(ds,read.frame,raw);
        check(command.executeCommand(),"custom tags applied");
        check(ds.getRelations().stream().anyMatch(r->r.isMultipolygon() && r.getKeys().entrySet().containsAll(tags.entrySet())),
                "all custom tags belong to the multipolygon");
        RuralInputReader.Read repeat=new RuralInputReader.Snapshot(ds,List.of(outline),List.of(),Mode.AREA,settings.weights.keySet()).read();
        check(kept(engine.generate(repeat.input,settings)).getArea()<.1,"configured custom cover is protected on repeat fill");
        command.undoCommand();
    }
    private static void coverEdges(){
        var kind=RuralSettings.Kind.SCREE.tags();
        List<Candidate> tiles=List.of(
                new Candidate("a",1,kind,box(0,0,40,40),"test"),
                new Candidate("b",1,kind,box(40,10,20,30),"test"),
                new Candidate("c",1,kind,box(60,40,30,40),"test"));
        Block block=new Block(1,box(0,0,90,80),tiles,List.of());
        PatchworkCover.merge(List.of(block),groupedSettings(100,Map.of(kind,100)),()->{});
        check(block.candidates.size()==2,"same cover dissolves across a partial edge and stops at a point contact");
        check(block.candidates.get(0).geometry.getArea()==2200 && block.candidates.get(1).geometry.getArea()==1200,
                "dissolve keeps the exact combined area and leaves the point-touching plot separate");
    }
    private static void reshuffle(){
        Polygon outline=box(0,0,860,570);
        Feature road=f("track",Role.DRIVE,line(500,-20,575,600));
        Feature forest=f("wood",Role.FOREST,box(145,205,85,180));
        RuralInput input=new RuralInput(outline,List.of(road,forest),List.of(),List.of(outline),empty(),Mode.AREA);
        RuralEngine engine=new RuralEngine();
        for(RuralSettings.Layout layout:List.of(RuralSettings.Layout.PATCHWORK,RuralSettings.Layout.GROUPED,RuralSettings.Layout.PASSAMAQUEETS)){
            RuralSettings settings=new RuralSettings(RuralSettings.Kind.ORCHARD,6,true,5,.5,100,layout,10_000,60_000,Map.of(Map.of("natural","wood"),30,Map.of("landuse","orchard"),70));
            RuralPlan original=RuralWriter.rounded(engine.generate(input,settings),FRAME);
            RuralPlan changed=RuralWriter.rounded(engine.generate(input,settings,48761),FRAME);
            RuralPlan refreshed=RuralWriter.rounded(engine.generate(input,settings,48761),FRAME);
            check(!sameLayout(original.candidates(),changed.candidates()),layout+" reshuffle changes the layout");
            check(sameLayout(changed.candidates(),refreshed.candidates()),layout+" refresh repeats the reshuffled layout");
            check(changed.candidates().stream().allMatch(c->c.keep),layout+" keeps usable plots after reshuffle");
            double available=outline.getArea()-union(List.of(changed.corridors,changed.protectedAreas)).getArea();
            double filled=changed.candidates().stream().mapToDouble(c->c.geometry.getArea()).sum();
            check(Math.abs(available-filled)<outline.getLength()*.02,layout+" reshuffle preserves coverage");
        }
    }
    private static boolean sameLayout(List<Candidate> first,List<Candidate> second){
        if(first.size()!=second.size())return false;
        for(int i=0;i<first.size();i++){
            Candidate a=first.get(i),b=second.get(i);
            if(!a.tags.equals(b.tags) || !a.geometry.norm().equalsExact(b.geometry.norm(),1e-7))return false;
        }
        return true;
    }
    private static void examples()throws Exception{
        StringBuilder report=new StringBuilder();
        for(String file:Arrays.asList("Switzerland.example.osm","US.example.osm")){
            DataSet ds;try(java.io.InputStream in=Files.newInputStream(Path.of("tests", "fixtures", file))){ds=org.openstreetmap.josm.io.OsmReader.parseDataSet(in,org.openstreetmap.josm.gui.progress.NullProgressMonitor.INSTANCE);}
            List<OsmPrimitive> roads=new ArrayList<>();for(Way w:ds.getWays())if(w.hasKey("highway")&&!w.isIncomplete()&&!w.isDeleted()&&w.getNodes().stream().allMatch(n->n.isLatLonKnown()))roads.add(w);
            ds.setSelected(roads);long start=System.nanoTime();RuralInputReader.Read read=new RuralInputReader.Snapshot(ds,roads).read();
            RuralPlan plan=RuralWriter.rounded(generate(read.input),read.frame);RuralValidator.validate(plan,false);
            check(!plan.blocks.isEmpty(),file+" has actual selected-road blocks");
            report.append(file).append(": ").append(plan.summary()).append(String.format(Locale.ROOT,"; %.2f s\n",(System.nanoTime()-start)/1e9));
            svg(plan,"validation/road-block-"+(file.startsWith("Switzerland")?"swiss":"us")+".svg");
        }
        Files.writeString(Path.of("validation/road-block-context-results.txt"),report.toString());System.out.print(report);
    }
    private static void svg(RuralPlan plan,String file)throws Exception{
        Envelope e=plan.input.mask.getEnvelopeInternal();double w=e.getWidth(),h=e.getHeight();StringBuilder s=new StringBuilder("<svg xmlns='http://www.w3.org/2000/svg' viewBox='").append(e.getMinX()-20).append(' ').append(-e.getMaxY()-20).append(' ').append(w+40).append(' ').append(h+40).append("'><title>Landuse fill preview with source context</title><rect x='").append(e.getMinX()-20).append("' y='").append(-e.getMaxY()-20).append("' width='").append(w+40).append("' height='").append(h+40).append("' fill='#faf8f0'/><g transform='scale(1 -1)'>");
        for(Feature f:plan.input.features)if(f.area())path(s,f.geometry,"#a7afa5");
        path(s,plan.corridors,"#9fbfd6");for(Candidate c:plan.candidates())path(s,c.geometry,c.keep?"#9ac774":"#eeeeee");
        for(Feature f:plan.input.features)if(f.role==Role.BUILDING)path(s,f.geometry,"#865545");
        for(Block b:plan.blocks){s.append("<path fill='none' stroke='#e58c31' stroke-width='2' d='");ring(s,b.boundary.getExteriorRing());s.append("'/>");}
        s.append("</g></svg>");Files.writeString(Path.of(file),s.toString());
    }
    private static void path(StringBuilder s,Geometry g,String color){s.append("<path fill='").append(color).append("' fill-rule='evenodd' stroke='#555' stroke-width='.5' d='");for(Polygon p:polygons(g)){ring(s,p.getExteriorRing());for(int i=0;i<p.getNumInteriorRing();i++)ring(s,p.getInteriorRingN(i));}s.append("'/>");}
    private static void ring(StringBuilder s,LineString ring){Coordinate[] cs=ring.getCoordinates();for(int i=0;i<cs.length;i++)s.append(i==0?'M':'L').append(cs[i].x).append(' ').append(cs[i].y).append(' ');s.append("Z ");}
}
