package org.openstreetmap.josm.plugins.virestrom.rural;
import java.util.*;
import java.util.function.BooleanSupplier;
import java.util.concurrent.CancellationException;
import org.locationtech.jts.geom.*;
import org.openstreetmap.josm.plugins.virestrom.rural.RuralInput.*;
import org.openstreetmap.josm.plugins.virestrom.rural.RuralPlan.*;
import static org.openstreetmap.josm.plugins.virestrom.rural.RuralGeometry.*;
/** Deterministic continuous fill. No speculative yards, vegetation or random field cuts. */
public final class RuralEngine {
    private final BooleanSupplier cancelled;
    public RuralEngine(){this(()->false);}
    public RuralEngine(BooleanSupplier cancelled){this.cancelled=cancelled;}
    private void check(){if(cancelled.getAsBoolean() || Thread.currentThread().isInterrupted())throw new CancellationException();}
    public static final class Constraints {
        public final Geometry corridors,protectedAreas;
        Constraints(Geometry corridors,Geometry protectedAreas){this.corridors=corridors;this.protectedAreas=protectedAreas;}
    }
    public static double corridorWidth(Feature f,RuralSettings settings){
        double width=f.role==Role.WATERWAY?3:f.role==Role.DRIVE?4:8;
        String value=f.tags.get("width");
        if(value!=null)try{double n=Double.parseDouble(value.replace(" m","").trim());if(Double.isFinite(n) && n>0 && n<200)width=n;}catch(NumberFormatException ignored){}
        return f.role==Role.WATERWAY?width/2+settings.clearance:Math.max(settings.roadInset,width/2);
    }
    public static Constraints constraints(RuralInput input,RuralSettings settings){
        List<Geometry> corridors=new ArrayList<>(),areas=new ArrayList<>();
        for(Feature f:input.features){
            if(Thread.currentThread().isInterrupted())throw new CancellationException();
            if(!f.area()){
                if(RoadBlocks.surface(f.tags))corridors.add(intersection(f.geometry.buffer(corridorWidth(f,settings)),input.mask));
            }else areas.add(intersection(settings.clearance==0?f.geometry:outset(f.geometry,settings.clearance),input.mask));
        }
        return new Constraints(union(corridors),union(areas));
    }
    public RuralPlan generate(RuralInput input,RuralSettings settings){
        check();Constraints c=constraints(input,settings);List<Block> blocks=new ArrayList<>();
        Geometry yards=union(input.features.stream().filter(f->f.role==Role.YARD).map(f->f.geometry).collect(java.util.stream.Collectors.toList()));
        for(Polygon face:input.faces){
            check();long id=geometryId(face);List<String> warnings=new ArrayList<>();
            Geometry safe=inset(face,input.boundaryInset(settings));
            if(input.mode==Mode.ROADS && settings.rounding)safe=selectiveRound(safe,settings.radius);
            Geometry roadside=difference(safe,c.corridors);
            if(input.mode==Mode.AREA && settings.rounding)roadside=selectiveRound(roadside,settings.radius);
            Geometry available=difference(roadside,c.protectedAreas);
            List<Candidate> candidates=new ArrayList<>();int i=0;
            for(Polygon p:polygons(available)){
                Candidate candidate=new Candidate(Long.toHexString(id)+"/"+i++,id,settings.output,p,input.mode==Mode.ROADS?"Road block fill":"Selected area fill");
                candidate.keep=p.getArea()>=settings.minArea;candidates.add(candidate);
            }
            if(candidates.isEmpty())warnings.add("Already filled, protected, or too narrow after road inset.");
            else if(candidates.size()>1)warnings.add(candidates.size()+" disconnected pieces after inset and exclusions.");
            long outside=input.features.stream().filter(f->f.role==Role.BUILDING && f.geometry.intersects(face) && !yards.covers(f.geometry)).count();
            if(outside>0)warnings.add(outside+" building footprints outside mapped yards protected with exclusion clearance; consider mapping yards first.");
            blocks.add(new Block(id,face,candidates,warnings));
        }
        RuralPlan plan=new RuralPlan(input,settings,blocks,c.corridors,c.protectedAreas);RuralValidator.validate(plan,false);return plan;
    }
}
