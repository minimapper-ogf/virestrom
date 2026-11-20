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
        graph();geometry();readerWriter();areaMode();state();examples();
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
