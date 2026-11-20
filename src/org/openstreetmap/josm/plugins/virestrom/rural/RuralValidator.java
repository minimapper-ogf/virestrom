package org.openstreetmap.josm.plugins.virestrom.rural;
import java.util.*;
import org.locationtech.jts.geom.*;
import org.openstreetmap.josm.plugins.virestrom.rural.RuralPlan.*;
import static org.openstreetmap.josm.plugins.virestrom.rural.RuralGeometry.*;
/** Two-centimetre coordinate tolerance, no mandatory conversion inset or field gap. */
public final class RuralValidator {
    public static final double COORDINATE_TOLERANCE=.02;
    private RuralValidator(){}
    public static void validate(RuralPlan plan,boolean forApply){
        Set<String> ids=new HashSet<>();List<Candidate> kept=new ArrayList<>();
        for(Block b:plan.blocks)for(Candidate c:b.candidates){
            if(!ids.add(c.id))throw new IllegalStateException("Duplicate output identity.");
            if(!c.keep)continue;
            Polygon p=c.geometry;double tolerance=c.rounded?COORDINATE_TOLERANCE:1e-7;
            if(c.blocked || p.isEmpty() || !p.isValid())fail(c,"invalid topology");
            if(!inset(b.boundary,plan.input.boundaryInset(plan.settings)).buffer(tolerance).covers(p))fail(c,"outside fill boundary or road inset");
            if(!plan.protectedAreas.isEmpty() && intersection(p,inset(plan.protectedAreas,tolerance)).getArea()>1e-5)fail(c,"overlaps buffered exclusions");
            if(!plan.corridors.isEmpty() && intersection(p,inset(plan.corridors,tolerance)).getArea()>1e-5)fail(c,"overlaps road/water corridor");
            for(Candidate other:kept)if(intersection(p,other.geometry).getArea()>1e-5)fail(c,"overlapping output");
            if(forApply)c.kind.tags();kept.add(c);
        }
    }
    private static void fail(Candidate c,String message){throw new IllegalStateException("Block "+Long.toHexString(c.blockId)+", piece "+c.id+": "+message+". No edits applied.");}
    public static String vertexReport(RuralPlan plan){return plan.candidates().stream().filter(c->c.keep).count()+" kept connected areas; no field vertex target";}
}
