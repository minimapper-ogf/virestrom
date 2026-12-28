package org.openstreetmap.josm.plugins.virestrom.rural;
import java.util.*;
import java.util.function.BooleanSupplier;
import java.util.concurrent.CancellationException;
import org.locationtech.jts.geom.*;
import org.openstreetmap.josm.plugins.virestrom.rural.RuralInput.*;
import org.openstreetmap.josm.plugins.virestrom.rural.RuralPlan.*;
import static org.openstreetmap.josm.plugins.virestrom.rural.RuralGeometry.*;
/** Calculate protected space and fill the available land. */
public final class RuralEngine {
    private final BooleanSupplier cancelled;
    public RuralEngine(){this(()->false);}
    public RuralEngine(BooleanSupplier cancelled){this.cancelled=cancelled;}
    private void check(){if(cancelled.getAsBoolean() || Thread.currentThread().isInterrupted())throw new CancellationException();}
    public static final class Constraints {
        public final Geometry corridors,protectedAreas;
        Constraints(Geometry corridors,Geometry protectedAreas){
            this.corridors=corridors;this.protectedAreas=protectedAreas;
        }
    }
    public static double corridorWidth(Feature f,RuralSettings settings){
        double width=f.role==Role.WATERWAY?3:f.role==Role.DRIVE?4:8;
        String value=f.tags.get("width");
        if(value!=null)try{double n=Double.parseDouble(value.replace(" m","").trim());if(Double.isFinite(n) && n>0 && n<200)width=n;}catch(NumberFormatException ignored){}
        return f.role==Role.WATERWAY?width/2+settings.clearance:Math.max(settings.roadInset,width/2);
    }
    public static Constraints constraints(RuralInput input,RuralSettings settings){
        List<Geometry> corridors=new ArrayList<>(),areas=new ArrayList<>();
        boolean indiana=settings.indiana(input.mode);
        for(Feature f:input.features){
            if(Thread.currentThread().isInterrupted())throw new CancellationException();
            if(f.role==Role.WOOD_GUIDE || f.role==Role.LOT_GUIDE)continue;
            boolean water=f.role==Role.WATER || f.role==Role.WATERWAY;
            if(!f.area()){
                if((!indiana || !water) && RoadBlocks.surface(f.tags))
                    corridors.add(areal(intersection(f.geometry.buffer(corridorWidth(f,settings)),input.mask)));
            }else if(f.role!=Role.BUILDING || !indiana){
                Geometry footprint=settings.clearance==0 || indiana && water
                        ?f.geometry:outset(f.geometry,settings.clearance);
                areas.add(areal(intersection(footprint,input.mask)));
            }
        }
        return new Constraints(union(corridors),union(areas));
    }
    public RuralPlan generate(RuralInput input,RuralSettings settings){
        return generate(input,settings,0);
    }
    public RuralPlan generate(RuralInput input,RuralSettings settings,long layoutSeed){
        boolean patchwork=settings.patchwork(input.mode);
        boolean grouped=settings.grouped(input.mode);
        if(grouped && settings.weights.values().stream().noneMatch(weight->weight>0))
            throw new IllegalArgumentException("Set at least one area weight above zero.");
        check();Constraints c=constraints(input,settings);List<Block> blocks=new ArrayList<>();
        Geometry yards=union(input.features.stream().filter(f->f.role==Role.YARD).map(f->f.geometry).collect(java.util.stream.Collectors.toList()));
        IndianaLandscape indiana=settings.indiana(input.mode)?new IndianaLandscape(input,settings,layoutSeed,this::check):null;
        for(Polygon face:input.faces){
            check();long id=geometryId(face);List<String> warnings=new ArrayList<>();
            Geometry safe=inset(face,input.boundaryInset(settings));
            if(input.mode==Mode.ROADS && settings.rounding)safe=selectiveRound(safe,settings.radius);
            Geometry roadside=difference(safe,c.corridors);
            if(input.mode==Mode.AREA && settings.rounding && !settings.partitioned(input.mode))roadside=selectiveRound(roadside,settings.radius);
            Geometry available=difference(roadside,c.protectedAreas);
            List<Polygon> components=polygons(available);
            List<Candidate> candidates;
            List<Polygon> lotOutlines=new ArrayList<>();
            if(indiana!=null){
                candidates=indiana.generate(face,available,id,warnings,lotOutlines);
            }else{
                candidates=new ArrayList<>();
                for(Polygon p:components){
                    List<Polygon> fields=List.of(p);
                    if(patchwork){
                        FieldPatchwork divider=new FieldPatchwork(p,settings.fieldArea,layoutSeed,this::check,settings.pass);
                        fields=settings.layout==RuralSettings.Layout.PASSAMAQUEETS?divider.regularPlots(p):divider.divide(p);
                    }
                    for(Polygon field:fields){
                        String provenance=patchwork?settings.layout.toString():input.mode==Mode.ROADS?"Road block fill":"Selected area fill";
                        Candidate candidate=new Candidate(Long.toHexString(id)+"/"+candidates.size(),id,settings.output.tags(),field,provenance);
                        candidate.keep=patchwork || field.getArea()>=settings.minArea;
                        candidates.add(candidate);
                    }
                }
            }
            if(candidates.isEmpty())warnings.add("Already filled, protected, or too narrow after road inset.");
            else if(components.size()>1)warnings.add(components.size()+" disconnected pieces after inset and exclusions.");
            if(indiana==null){
                long outside=input.features.stream().filter(f->f.role==Role.BUILDING && f.geometry.intersects(face) && !yards.covers(f.geometry)).count();
                if(outside>0)warnings.add(outside+" building footprints outside mapped yards protected with exclusion clearance; consider mapping yards first.");
            }
            blocks.add(new Block(id,face,candidates,warnings,lotOutlines));
        }
        if(grouped){
            PassamaqueetsLandscape landscape=settings.layout==RuralSettings.Layout.PASSAMAQUEETS
                    ?new PassamaqueetsLandscape(input,settings,layoutSeed,this::check):null;
            PatchworkCover.merge(blocks,settings,this::check,landscape);
        }
        RuralPlan plan=new RuralPlan(input,settings,blocks,c.corridors,c.protectedAreas);RuralValidator.validate(plan,false);return plan;
    }
}
