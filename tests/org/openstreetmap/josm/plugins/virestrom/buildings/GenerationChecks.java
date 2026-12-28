package org.openstreetmap.josm.plugins.virestrom.buildings;

import java.nio.file.*;
import java.util.*;
import org.locationtech.jts.geom.*;
import org.openstreetmap.josm.command.*;
import org.openstreetmap.josm.data.osm.*;
import org.openstreetmap.josm.spi.preferences.*;

/** Fixed-seed acceptance checks; run with test.sh. No external test framework required. */
public final class GenerationChecks {
    static int checks;
    static void check(boolean pass,String message) {checks++;if(!pass)throw new AssertionError(message);}
    static List<BuildingPolygon> buildings(Plan p) {
        List<BuildingPolygon> out=new ArrayList<>();
        for(Plan.PlanWay w:p.ways)if(w.kind.equals("building"))out.add(new BuildingPolygon(w.pts,Collections.emptyList()));
        for(Plan.PlanBuilding b:p.polygons)out.add(b.polygon);return out;
    }
    static Generator.Options options(long seed) {Generator.Options o=new Generator.Options();o.seed=seed;o.side="Left";o.drive=1;o.outbuilding=1;o.fence=1;return o;}
    static Plan road(HouseStyle s,long seed) {
        Generator.Options o=options(seed);return new Generator(s,o,new Obstacles(),Collections.emptyList(),Collections.emptyList()).runRoads(Collections.singletonList(new Inputs.Road(null,Arrays.asList(new Vec2(0,0),new Vec2(500,0)))));
    }
    static Plan lot(HouseStyle s,List<Vec2> ring,long seed) {
        Generator.Options o=options(seed);o.roadMode=false;o.lotFront="Longest edge";
        return new Generator(s,o,new Obstacles(),Collections.emptyList(),Collections.emptyList()).runLots(Collections.singletonList(new Inputs.Lot(null,ring)));
    }
    static void area(Plan p,HouseStyle s) {
        List<BuildingPolygon> b=buildings(p);
        check(b.size()==p.buildings,"all buildings represented");
        for(BuildingPolygon g:b) {check(g.geometry().isValid(),"valid geometry");check(g.area()>=s.areaBounds(1)[0]-1e-6 && g.area()<=s.areaBounds(1)[1]+1e-6,"final area "+g.area()+" for "+s.name);}
        for(int i=0;i<b.size();i++)for(int j=0;j<i;j++)check(b.get(i).geometry().intersection(b.get(j).geometry()).getArea()<1e-6,"no overlaps");
    }
    static HouseStyle complex() {
        return StylePresets.compoundPresets().get(3).copy().set("fp.areaMin","220").set("fp.areaMax","220")
            .set("area.rangeMode","Strict").set("body.families","free:100").set("add.counts","4:100").set("detail.chance","0").set("recess.chance","0").set("chamfer.chance","0");
    }
    public static void main(String[] args) throws Exception {
        long started=System.nanoTime();
        Locale.setDefault(Locale.US);Config.setPreferencesInstance(new MemoryPreferences());
        editorRoundTrips();
        EditorWorkflowChecks.run();
        List<HouseStyle> all=StylePresets.all();
        check(all.size()==13,"four original plus nine compound presets");
        for(HouseStyle s:all) {
            s.validate();HouseStyle round=HouseStyle.parse(s.serialize());check(round.serialize().equals(s.serialize()),"style round trip "+s.name);
            HouseStyle copy=s.copy();copy.forms.get(0).weight=99;check(s.forms.get(0).weight!=99,"deep copy");
            if(s.compound()) {Plan p=road(s,12345);System.out.println(s.name+": "+p.summary()+" additions="+p.additions+" angled="+p.angledSections);check(p.buildings>0,"preset practical: "+s.name+" "+p.report());area(p,s);}
        }
        HouseStyle old=HouseStyle.parse("name=Old&p.fp.areaMin=120&p.fp.areaMax=150&p.future.key=kept");
        check(!old.compound()&&old.str("category").equals("Residential"),"legacy migration");check(HouseStyle.parse(old.serialize()).str("future.key").equals("kept"),"unknown keys survive");
        String oldForms=all.get(0).serialize();HouseStyle.parse(oldForms).validate();
        StyleStore.save(Collections.singletonList(old));List<HouseStyle> loaded=StyleStore.load();check(loaded.get(0).serialize().equals(old.serialize()),"preference migration preserves existing");
        try {HouseStyle.parse("name=bad&p.fp.areaMin=NaN");throw new AssertionError("NaN accepted");}catch(IllegalArgumentException expected){checks++;}
        try {complex().set("add.counts","99:1").validate();throw new AssertionError("unbounded count accepted");}catch(IllegalArgumentException expected){checks++;}
        HouseStyle.Form f=new HouseStyle.Form();f.minCut=1;f.cutDepthMin=0.3;f.cutDepthMax=6.096;f.bumpShare=1;
        int changed=0;List<Vec2> rect=Footprints.rect(0,0,10,12);
        for(int i=0;i<100;i++)if(Footprints.mods(rect,new boolean[]{true,true,true,true},f,4,new Random(i)).size()>4)changed++;
        check(changed>80,"20 ft maximum must permit smaller details: "+changed);
        HouseStyle c=complex();Plan growth=road(c,800);area(growth,c);
        check(growth.additions>growth.buildings,"major additions without micro details: "+growth.report());check(growth.angledSections>0,"angled sections");
        Plan chanceOff=road(c.copy().set("add.chance","0"),804);check(chanceOff.buildings>0&&chanceOff.additions==0,"zero addition chance yields simple buildings");
        Plan repeat=road(c,800);check(signature(growth).equals(signature(repeat)),"fixed seed reproducibility");
        HouseStyle orth=c.copy().set("angle.mode","Orthogonal").set("angle.chance","100");Plan ortho=road(orth,801);check(ortho.angledSections==0,"orthogonal deflection");
        for(BuildingPolygon p:buildings(ortho))for(int i=0;i<p.outer.size();i++){Vec2 d=p.outer.get((i+1)%p.outer.size()).sub(p.outer.get(i));check(Math.min(Math.abs(d.x),Math.abs(d.y))<1e-7,"orthogonal walls");}
        HouseStyle simple=c.copy().set("add.counts","0:100");Plan zeros=road(simple,800);check(zeros.additions==0,"zero additions");for(BuildingPolygon p:buildings(zeros))check(p.outer.size()==4,"zero complexity rectangle");
        List<Vec2> concave=Arrays.asList(new Vec2(0,0),new Vec2(50,0),new Vec2(50,15),new Vec2(20,15),new Vec2(20,55),new Vec2(0,55));
        List<Vec2> bridge=Arrays.asList(new Vec2(10,10),new Vec2(40,10),new Vec2(10,45));check(!Geom.insideTol(bridge,concave,0),"concave lot rejects escaping edge despite inside vertices");
        HouseStyle ls=simple.copy().set("fp.areaMin","120").set("fp.areaMax","120").set("set.frontMin","2").set("set.frontMax","2").set("set.sideMin","2").set("set.sideMax","2").set("set.rearMin","2");
        Plan lp=lot(ls,concave,50);check(lp.buildings>0,"concave lot fits a real building: "+lp.report());area(lp,ls);for(BuildingPolygon p:buildings(lp))check(BuildingPolygon.polygon(concave).covers(p.geometry()),"concave lot complete coverage");
        HouseStyle impossible=ls.copy().set("fp.areaMin","5000").set("fp.areaMax","5000");check(lot(impossible,Footprints.rect(0,0,20,20),1).buildings==0,"impossible area skipped");
        HouseStyle holes=simple.copy().set("fp.areaMin","1200").set("fp.areaMax","1200").set("court.chance","100").set("court.areaMin","0").set("court.sizeMin","4").set("court.sizeMax","6").set("lot.depthMin","100").set("lot.depthMax","100");
        Plan hp=road(holes,900);area(hp,holes);check(hp.courtyards>0,"courtyards generated: "+hp.report());check(hp.courtyardRequested==hp.courtyardEligible,"courtyard eligibility counted");
        BuildingPolygon donut=new BuildingPolygon(Footprints.rect(0,0,30,30),Collections.singletonList(Footprints.rect(10,10,20,20)));
        Obstacles obs=new Obstacles();obs.add(donut,1);
        check(!obs.blocked(new BuildingPolygon(Footprints.rect(12,12,18,18),Collections.emptyList()),2,new double[]{1,1,1,1}),"courtyard void does not collide");
        check(obs.blocked(new BuildingPolygon(Footprints.rect(5,5,15,15),Collections.emptyList()),1,new double[]{1,1,1,1}),"same group cannot overlap");
        writer(donut);
        HouseStyle rows=StylePresets.compoundPresets().get(4).copy();Plan rp=road(rows,455);area(rp,rows);sharedWalls(rp);
        Generator.Options cancel=options(3);cancel.cancelled=()->true;Plan cancelled=new Generator(c,cancel,new Obstacles(),Collections.emptyList(),Collections.emptyList()).runRoads(Collections.singletonList(new Inputs.Road(null,Arrays.asList(new Vec2(0,0),new Vec2(500,0)))));check(cancelled.buildings==0&&cancelled.cancelled,"cancellation");
        irregularRows();
        streetPlacementInArea();
        emptyLotSetbacks();
        broadAnglesAndLimits();
        batches();
        extrasAndFailures();
        expansionExamples();
        contactSheets(all);
        System.out.println("PASS: "+checks+" assertions in "+String.format(Locale.ROOT,"%.2f",(System.nanoTime()-started)/1e9)+" seconds");
    }

    private static void streetPlacementInArea() {
        List<Vec2> outline = Footprints.rect(0, 0, 200, 120);
        Polygon boundary = BuildingPolygon.polygon(outline);
        List<Inputs.Lot> areas = List.of(new Inputs.Lot(null, outline));
        Vec2 start = new Vec2(-60, -40);
        Vec2 end = new Vec2(260, 120);
        Way track = new Way();
        track.put("highway","track");
        Obstacles.Kind kind = Obstacles.Kind.forHighway(track.get("highway"));
        List<Inputs.Road> streets = kind==Obstacles.Kind.ROAD ? List.of(new Inputs.Road(track,List.of(start,end))) : List.of();
        check(Obstacles.Kind.forHighway("footway")==Obstacles.Kind.PATH,"footways still do not provide automatic frontage");
        Vec2 streetDirection = end.sub(start).norm();
        HouseStyle style = StylePresets.compoundPresets().get(4).copy()
                .set("fp.areaMin", "90").set("fp.areaMax", "90")
                .set("body.families", "rectangle:100").set("add.counts", "0:100")
                .set("detail.chance", "0").set("chamfer.chance", "0").set("rot.jitter", "0");
        for (int attachment : new int[]{1, 2}) {
            Obstacles obstacles = new Obstacles();
            obstacles.add(kind, List.of(start,end), false, 0);
            Generator.Options options = options(943);
            options.attach = attachment;
            options.fence = 2;
            Plan plan = new Generator(style, options, obstacles, streets, streets).runRoadsInAreas(streets, areas);
            check(plan.buildings > 3, "multiple buildings fit alongside the mapped street: " + plan.report());
            for (BuildingPolygon building : buildings(plan)) {
                check(boundary.covers(building.geometry()), "entire street building is inside the selected area");
                for (int i = 0; i < building.outer.size(); i++) {
                    Vec2 wall = building.outer.get((i + 1) % building.outer.size()).sub(building.outer.get(i)).norm();
                    check(Math.min(Math.abs(wall.cross(streetDirection)), Math.abs(wall.dot(streetDirection))) < 1e-7,
                            "walls follow the angled street through the axis-aligned outline");
                }
            }
            for (Plan.PlanWay way : plan.ways) {
                if (!way.closed) {
                    Coordinate[] points = way.pts.stream().map(p -> new Coordinate(p.x, p.y)).toArray(Coordinate[]::new);
                    check(boundary.covers(BuildingPolygon.GF.createLineString(points)), "extras stay inside the outline");
                }
            }
            if (attachment == 2) sharedWalls(plan);
        }
        Plan noStreets = new Generator(style, options(943), new Obstacles(), List.of(), List.of()).runRoadsInAreas(List.of(), areas);
        check(noStreets.buildings == 0, "an outline without streets does not generate an arbitrary building grid");
    }

    private static void emptyLotSetbacks() {
        HouseStyle style = StylePresets.compoundPresets().get(0).copy()
                .set("fp.areaMin", "120").set("fp.areaMax", "120").set("add.counts", "0:100")
                .set("set.frontMin", "10").set("set.frontMax", "10");
        List<Inputs.Lot> lots = List.of(new Inputs.Lot(null, Footprints.rect(0, 0, 8, 8)),
                new Inputs.Lot(null, Footprints.rect(40, 0, 85, 45)));
        Generator.Options options = options(943);
        options.roadMode = false;
        options.attach = 1;
        Plan plan = new Generator(style, options, new Obstacles(), List.of(), List.of()).runLots(lots);
        check(plan.skippedNoFit == 1 && plan.buildings == 1,
                "an empty setback polygon skips only that lot: " + plan.report());
    }

    static void irregularRows() {
        HouseStyle style=StylePresets.compoundPresets().get(4).copy().set("fp.areaMin","90").set("fp.areaMax","90")
            .set("att.groups","3:100").set("detail.chance","0").set("add.counts","1:100").set("angle.chance","20");
        List<Inputs.Lot> lots=new ArrayList<>();
        for(int i=0;i<3;i++) lots.add(new Inputs.Lot(null,Arrays.asList(new Vec2(i*8,0),new Vec2((i+1)*8,0),new Vec2((i+1)*8+4,40),new Vec2(i*8+4,40))));
        List<Inputs.Road> roads=Collections.singletonList(new Inputs.Road(null,Arrays.asList(new Vec2(-5,-4),new Vec2(35,-4))));
        Generator.Options opt=options(945);opt.roadMode=false;
        Plan p=new Generator(style,opt,new Obstacles(),roads,roads).runLots(lots);
        System.out.println("Irregular attached lots: "+p.report());
        check(p.buildings==3,"three trapezoidal attached lots fit");area(p,style);sharedWalls(p);
        List<BuildingPolygon> out=buildings(p);
        for(int i=0;i<3;i++) check(BuildingPolygon.polygon(lots.get(i).ring).buffer(1e-7).covers(out.get(i).geometry()),"attached unit remains within own lot");
    }
    static void broadAnglesAndLimits() {
        HouseStyle style=complex().set("angle.mode","Continuous").set("angle.min","-72").set("angle.max","68").set("angle.chance","100");
        Plan continuous=road(style,654);area(continuous,style);check(continuous.angledSections>5,"broad continuous angles");
        boolean intermediate=false;
        for(BuildingPolygon b:buildings(continuous)) for(int i=0;i<b.outer.size();i++) {Vec2 d=b.outer.get((i+1)%b.outer.size()).sub(b.outer.get(i));double angle=Math.toDegrees(Math.atan2(d.y,d.x));if(Math.abs(angle/15-Math.rint(angle/15))>0.01)intermediate=true;}
        check(intermediate,"continuous mode yields intermediate angles");
        HouseStyle oriented=style.copy().set("add.counts","0:100").set("orientation.mode","Weighted").set("orientation.weights","23:1");
        Plan rotated=road(oriented,43);check(rotated.buildings>0,"whole building orientation fits");area(rotated,oriented);
        for(BuildingPolygon b:buildings(rotated)) {Vec2 d=b.outer.get(1).sub(b.outer.get(0));check(Math.abs(Math.sin(4*(Math.atan2(d.y,d.x)-Math.toRadians(23))))<1e-6,"whole orientation independent from wings");}
        HouseStyle bounded=complex().set("search.buildings","3");Plan limited=road(bounded,1);check(limited.buildings<=3,"candidate limit bounds batch");
        HouseStyle capped=complex().set("fp.maxWidth","12").set("fp.maxDepth","28");Plan capPlan=road(capped,444);area(capPlan,capped);
        for(BuildingPolygon b:buildings(capPlan)){Envelope e=b.geometry().getEnvelopeInternal();check(e.getWidth()<=12.001&&e.getHeight()<=28.001,"final caps include all additions");}
        Obstacles obstacles=new Obstacles();obstacles.add(Obstacles.Kind.BUILDING,Footprints.rect(-20,-20,600,200),true,0);
        Plan blocked=new Generator(complex(),options(3),obstacles,Collections.emptyList(),Collections.emptyList()).runRoads(Collections.singletonList(new Inputs.Road(null,Arrays.asList(new Vec2(0,0),new Vec2(150,0)))));
        check(blocked.buildings==0&&blocked.skippedBlocked>0,"collision failure classified honestly");
        HouseStyle connected=complex().set("connector.chance","100").set("add.counts","3:1").set("angle.mode","Orthogonal");Plan linked=road(connected,22);area(linked,connected);check(linked.additions>0,"deliberate connectors generate connected wings");
        HouseStyle detailed=complex().set("add.counts","0:1").set("detail.chance","100").set("detail.counts","0:1");Plan zeroDetails=road(detailed,22);for(BuildingPolygon b:buildings(zeroDetails))check(b.outer.size()==4,"weighted zero detail count");
    }

    static void batches() {
        long started=System.nanoTime();int count=0,expanded=0;
        for(HouseStyle source:StylePresets.compoundPresets()) for(int seed=0;seed<4;seed++) {
            Plan p=road(source,10000+seed);area(p,source);count+=p.buildings;
            if(source.name.contains("expanded"))expanded+=p.additions;
        }
        check(count>500&&expanded>50,"representative seeded batches");
        HouseStyle rare=complex().set("add.counts","0:1").set("fp.areaMin","1000").set("fp.areaMax","1200")
            .set("court.chance","1").set("court.areaMin","500").set("court.sizeMin","4").set("court.sizeMax","8")
            .set("lot.depthMin","100").set("lot.depthMax","100");
        int eligible=0,requested=0,emitted=0;
        for(int seed=0;seed<80;seed++) {Plan p=road(rare,20000+seed);area(p,rare);eligible+=p.courtyardEligible;requested+=p.courtyardRequested;emitted+=p.courtyards;}
        check(eligible>700&&requested>0&&requested<eligible*0.05&&emitted>0&&emitted<=requested,"rare courtyard eligibility/draw/success accounting");
        Generator.Options opt=options(6);
        List<Inputs.Road> bend=Collections.singletonList(new Inputs.Road(null,Arrays.asList(new Vec2(0,0),new Vec2(50,0),new Vec2(75,20),new Vec2(150,20))));
        HouseStyle rows=StylePresets.compoundPresets().get(4);Plan p=new Generator(rows,opt,new Obstacles(),Collections.emptyList(),Collections.emptyList()).runRoads(bend);area(p,rows);
        check(p.reasons.containsKey("row split: road bend exceeds configured tolerance"),"bending road rows split with reason");
        HouseStyle narrow=complex().set("fp.areaMin","90").set("fp.areaMax","90").set("fp.maxWidth","6").set("fp.maxDepth","22").set("add.counts","0:1")
            .set("set.frontMin","2").set("set.frontMax","2").set("set.sideMin","1").set("set.sideMax","1").set("set.rearMin","3");
        Generator.Options narrowOptions=options(3);narrowOptions.roadMode=false;
        List<Inputs.Road> frontage=Collections.singletonList(new Inputs.Road(null,Arrays.asList(new Vec2(-10,-4),new Vec2(20,-4))));
        Plan fit=new Generator(narrow,narrowOptions,new Obstacles(),frontage,frontage).runLots(Collections.singletonList(new Inputs.Lot(null,Footprints.rect(0,0,8,45))));area(fit,narrow);check(fit.buildings==1,"narrow deep lot preserves area");
        Units metric=new Units(false),imperial=new Units(true);double length=6.096,area=185.80608;
        check(Math.abs(imperial.lenFromDisplay(imperial.lenToDisplay(length))-length)<1e-9,"feet roundtrip");
        check(Math.abs(imperial.areaFromDisplay(imperial.areaToDisplay(area))-area)<1e-9,"square feet roundtrip");
        System.out.println("Batch validation: "+count+" buildings; courtyard eligible/requested/emitted="+eligible+"/"+requested+"/"+emitted+"; "+String.format(Locale.ROOT,"%.2f",(System.nanoTime()-started)/1e9)+" seconds");
    }

    static void expansionExamples() throws Exception {
        HouseStyle style=complex();Random random=new Random(8080);Plan diagnostics=new Plan();int emitted=0;boolean branched=false;
        StringBuilder svg=new StringBuilder("<svg xmlns='http://www.w3.org/2000/svg' width='1000' height='580' viewBox='0 0 1000 580'><rect width='100%' height='100%' fill='#f6f4ee'/><text x='25' y='30' font-family='sans-serif' font-size='20'>Substantial successive expansion — 220 m² each, local detail off</text>");
        for(int attempt=0;attempt<400&&emitted<6;attempt++) {
            CompoundFootprints.Result result=CompoundFootprints.create(style,style.forms.get(0),220,Footprints.rect(0,0,15,15),false,Footprints.rect(-100,-100,100,100),random,diagnostics,false,false,()->false,false);
            if(result==null || result.additions<3)continue;
            check(Math.abs(result.polygon.area()-220)<1e-6,"multi-expansion exact area");
            for(CompoundFootprints.Section section:result.sections)if(section.parent>=0) {
                check(section.netRegion.getArea()>0,"substantial positive net new section");if(section.generation>=2)branched=true;
            }
            Envelope e=result.polygon.geometry().getEnvelopeInternal();double scale=Math.min(7,Math.min(260/e.getWidth(),190/e.getHeight()));
            int x=25+(emitted%3)*330,y=65+(emitted/3)*250;
            svg.append("<text x='").append(x).append("' y='").append(y).append("' font-family='sans-serif' font-size='15'>").append(result.additions).append(" additions; ").append(result.angled).append(" angled</text><g transform='translate(").append(x).append(',').append(y+15).append(") scale(").append(scale).append(") translate(").append(-e.getMinX()).append(',').append(-e.getMinY()).append(")'><path fill='#577d89' stroke='#263f49' stroke-width='.15' d='").append(path(result.polygon)).append("'/></g>");emitted++;
        }
        check(emitted==6&&branched,"six examples with at least three meaningful expansions and successive generations");
        svg.append("</svg>");Files.writeString(Path.of("validation/expansion-examples.svg"),svg);
    }

    static void extrasAndFailures() {
        HouseStyle style=StylePresets.compoundPresets().get(0).copy();Generator.Options o=options(811);
        o.drive=2;o.outbuilding=2;o.fence=2;
        Plan p=new Generator(style,o,new Obstacles(),Collections.emptyList(),Collections.emptyList()).runRoads(Collections.singletonList(new Inputs.Road(null,Arrays.asList(new Vec2(0,0),new Vec2(300,0)))));
        area(p,style);check(p.driveways>0&&p.outbuildings>0&&p.fences>0,"extras remain available with compound footprints");
        for(Plan.PlanWay w:p.ways) if(w.kind.equals("driveway")) {
            List<Vec2> points=new ArrayList<>(w.pts);int last=points.size()-1;Vec2 end=points.get(last),before=points.get(last-1);points.set(last,end.sub(end.sub(before).norm().mul(0.02)));
            Geometry route=BuildingPolygon.GF.createLineString(points.stream().map(v -> new Coordinate(v.x,v.y)).toArray(Coordinate[]::new));
            for(BuildingPolygon building:buildings(p))check(!route.intersects(building.geometry()),"driveway route avoids final wings");
        }
        Obstacles blocked=new Obstacles();blocked.add(Obstacles.Kind.BUILDING,Footprints.rect(-30,-30,400,200),true,0);
        Plan failure=new Generator(style,o,blocked,Collections.emptyList(),Collections.emptyList()).runRoads(Collections.singletonList(new Inputs.Road(null,Arrays.asList(new Vec2(0,0),new Vec2(150,0)))));
        check(failure.ways.isEmpty()&&failure.polygons.isEmpty(),"failed generation emits no extras or orphan geometry");
        DataSet ds=new DataSet();Plan invalid=new Plan();invalid.add("building",Arrays.asList(new Vec2(0,0),new Vec2(3,3),new Vec2(0,3),new Vec2(3,0)),true,Collections.emptyMap());
        try {new OsmWriter(ds,new LocalFrame(49,6)).write(invalid);throw new AssertionError("invalid output accepted");}catch(IllegalArgumentException expected){check(ds.allPrimitives().isEmpty(),"failed writer leaves dataset unchanged");}
        List<HouseStyle> saved=StyleStore.load();String removed=saved.get(saved.size()-1).name;saved.remove(saved.size()-1);StyleStore.save(saved);check(StyleStore.load().stream().noneMatch(s -> s.name.equals(removed)),"deleted presets stay deleted");
    }
    static void editorRoundTrips() {
        HouseStyle.Param tolerance=HouseStyle.param("valid.epsilon");
        for(boolean imperial:new boolean[]{false,true}) {
            Units units=new Units(imperial);
            for(HouseStyle original:StylePresets.all()) {
                HouseStyle saved=original.copy();
                for(HouseStyle.Param param:HouseStyle.PARAMS) {
                    if(param.type!=HouseStyle.Type.LENGTH && param.type!=HouseStyle.Type.AREA)continue;
                    String initial=original.str(param.key);
                    String displayed=StyleEditorDialog.displayMeasure(param.type,initial,units);
                    String read=StyleEditorDialog.readMeasure(param.type,displayed,initial,units);
                    check(read.equals(initial),"unchanged editor value preserved: "+param.key+" "+units.len());
                    saved.set(param.key,read);
                }
                saved.validate();check(saved.num("valid.epsilon")==0.001,"unchanged style editor retains valid default tolerance");
            }
            for(String value:new String[]{"0.000001","0.001","0.01"}) {
                String displayed=StyleEditorDialog.displayMeasure(tolerance.type,value,units);
                check(Double.parseDouble(displayed)>0,"tiny tolerance remains visible");
                String read=StyleEditorDialog.readMeasure(tolerance.type,displayed,value,units);
                new HouseStyle("Tolerance bounds").set(tolerance.key,read).validate();
                check(read.equals(value),"tolerance boundaries survive unit conversion exactly");
            }
            String reset=StyleEditorDialog.displayMeasure(tolerance.type,tolerance.def,units);
            String read=StyleEditorDialog.readMeasure(tolerance.type,reset,"0.002",units);
            new HouseStyle("Reset tolerance").set(tolerance.key,read).validate();
            check(Math.abs(Double.parseDouble(read)-0.001)<1e-15,"reset preserves sub-centimetre default");
            String edited=StyleEditorDialog.readMeasure(HouseStyle.Type.LENGTH,"2","1",units);
            check(Double.parseDouble(edited)==units.lenFromDisplay(2),"edited measurements still convert to metres");
            check(Double.parseDouble(StyleEditorDialog.readMeasure(HouseStyle.Type.LENGTH,"0","0.001",units))==0,"explicit zero is not replaced by original");
        }
    }

    static String signature(Plan p){StringBuilder s=new StringBuilder();for(BuildingPolygon b:buildings(p))s.append(b.geometry().toText());return s.toString();}
    static void writer(BuildingPolygon donut) {
        DataSet ds=new DataSet();Plan plan=new Plan();plan.building(donut,HouseStyle.parseTags("building=commercial;name=Test;type=overridden"));
        Plan.PlanWay drive=plan.add("driveway",Arrays.asList(new Vec2(15,-5),new Vec2(15,0)),false,HouseStyle.parseTags("highway=service"));
        LocalFrame fr=new LocalFrame(49.6,6.1);Node a=new Node(new org.openstreetmap.josm.data.coor.LatLon(fr.lat(new Vec2(0,-5)),fr.lon(new Vec2(0,-5))));Node b=new Node(new org.openstreetmap.josm.data.coor.LatLon(fr.lat(new Vec2(30,-5)),fr.lon(new Vec2(30,-5))));
        ds.addPrimitive(a);ds.addPrimitive(b);Way road=new Way();road.setNodes(Arrays.asList(a,b));road.put("highway","track");ds.addPrimitive(road);
        drive.anchors.put(0,new Plan.RoadHit(road,0,0.5,new Vec2(15,-5)));
        List<Command> cmds=new OsmWriter(ds,fr).write(plan);check(ds.getRelations().isEmpty()&&road.getNodesCount()==2,"writer allocates commands without mutation");
        SequenceCommand seq=new SequenceCommand("Test courtyard",cmds);seq.executeCommand();
        check(ds.getRelations().size()==1,"relation emitted");Relation rel=ds.getRelations().iterator().next();check(rel.hasTag("type","multipolygon")&&rel.hasTag("building","commercial"),"relation tags");
        check(rel.getMembersCount()==2&&rel.getRole(0).equals("outer")&&rel.getRole(1).equals("inner"),"member roles");
        for(RelationMember member:rel.getMembers())check(!member.getWay().hasKey("building")&&member.getWay().isClosed(),"closed untagged member ways");
        check(road.getNodesCount()==3 && road.hasTag("highway","track"),"driveway junction preserves the track tag");int count=ds.allPrimitives().size();seq.undoCommand();check(ds.allPrimitives().size()==3&&road.getNodesCount()==2,"atomic undo nodes ways relation road");seq.executeCommand();check(ds.allPrimitives().size()==count&&road.getNodesCount()==3,"atomic redo");
    }
    static void sharedWalls(Plan p) {
        DataSet ds=new DataSet();List<Command> cmds=new OsmWriter(ds,new LocalFrame(49.6,6.1)).write(p);new SequenceCommand("Rows",cmds).executeCommand();
        List<Way> ways=new ArrayList<>(ds.getWays());int shared=0;
        for(int i=0;i<ways.size();i++)for(int j=0;j<i;j++) {Set<Node> a=new HashSet<>(ways.get(i).getNodes());a.retainAll(ways.get(j).getNodes());if(a.size()>=2)shared++;}
        check(shared>0,"terrace units share real party-wall nodes");
    }
    static String path(BuildingPolygon b) {
        StringBuilder s=new StringBuilder();List<List<Vec2>> rings=new ArrayList<>();rings.add(b.outer);rings.addAll(b.holes);
        for(List<Vec2> ring:rings){s.append("M");for(Vec2 p:ring)s.append(String.format(Locale.ROOT,"%.3f,%.3f ",p.x,p.y));s.append("Z ");}return s.toString();
    }
    static void contactSheets(List<HouseStyle> styles) throws Exception {
        StringBuilder svg=new StringBuilder("<svg xmlns='http://www.w3.org/2000/svg' width='1500' height='2200' viewBox='0 0 1500 2200'><rect width='100%' height='100%' fill='#f6f4ee'/><style>text{font-family:sans-serif;fill:#24343a}path{fill:#577d89;stroke:#263f49;stroke-width:.16;fill-rule:evenodd}</style><text x='30' y='30' font-size='20'>Virestrom footprint comparison — 180–220 m², fixed seeds</text>");
        List<HouseStyle> selected=new ArrayList<>();selected.add(styles.get(0));selected.addAll(StylePresets.compoundPresets());
        int row=0;
        for(HouseStyle source:selected) {
            HouseStyle style=source.copy().set("fp.areaMin","180").set("fp.areaMax","220").set("att.groups","1:100").set("area.rangeMode","Strict").set("lot.depthMin","100").set("lot.depthMax","100");
            svg.append("<text x='25' y='").append(65+row*210).append("' font-size='17'>").append(style.name.replace("&","&amp;")).append("</text>");
            Plan plan=road(style,1000+row);int col=0;
            for(BuildingPolygon b:buildings(plan)) {if(col==8)break;Envelope e=b.geometry().getEnvelopeInternal();svg.append("<g transform='translate(").append(35+col*180).append(',').append(85+row*210).append(") scale(4) translate(").append(-e.getMinX()).append(',').append(-e.getMinY()).append(")'><path d='").append(path(b)).append("'/></g>");col++;}
            row++;
        }
        svg.append("</svg>");Files.writeString(Path.of("validation/footprint-contact-sheet.svg"),svg);
        HouseStyle rowstyle=StylePresets.compoundPresets().get(4);Plan rowplan=road(rowstyle,455);
        StringBuilder street=new StringBuilder("<svg xmlns='http://www.w3.org/2000/svg' width='1500' height='300' viewBox='-10 -10 520 100'><rect x='-10' y='-10' width='520' height='100' fill='#f6f4ee'/><path d='M0,0 L500,0' stroke='#bab8b0' stroke-width='7'/><g fill='#577d89' stroke='#263f49' stroke-width='.15'>");
        for(BuildingPolygon b:buildings(rowplan))street.append("<path d='").append(path(b)).append("'/>");street.append("</g></svg>");Files.writeString(Path.of("validation/terrace-street.svg"),street);
    }
}
