package org.openstreetmap.josm.plugins.virestrom.rural;
import java.util.*;
import org.locationtech.jts.geom.*;
import org.locationtech.jts.index.quadtree.Quadtree;
import org.locationtech.jts.operation.overlayng.OverlayNG;
import org.openstreetmap.josm.plugins.virestrom.rural.RuralPlan.*;
import static org.openstreetmap.josm.plugins.virestrom.rural.RuralGeometry.*;
/** Two-centimetre coordinate tolerance, no mandatory conversion inset or field gap. */
public final class RuralValidator {
    public static final double COORDINATE_TOLERANCE=.02;
    private static final PrecisionModel FIELD_CHECK_PRECISION=new PrecisionModel(100_000);
    private RuralValidator(){}
    public static void validate(RuralPlan plan,boolean forApply){
        Set<String> ids=new HashSet<>();Quadtree kept=new Quadtree();
        Map<Double,Geometry> exclusions=new HashMap<>(),corridors=new HashMap<>();
        boolean patchwork=plan.settings.partitioned(plan.input.mode);
        boolean indiana=plan.settings.indiana(plan.input.mode);
        Geometry footprints=indiana?IndianaLandscape.buildingClearance(plan.input,plan.settings):empty();
        Map<Double,Geometry> buildings=new HashMap<>();
        double calculationTolerance=plan.settings.grouped(plan.input.mode) || indiana ? 1e-6 : 1e-7;
        for(Block b:plan.blocks){
            Map<Double,Geometry> boundaries=new HashMap<>();
            for(Candidate c:b.candidates){
                if(!ids.add(c.id))throw new IllegalStateException("Duplicate output identity.");
                if(!c.keep)continue;
                Polygon p=c.geometry;double tolerance=c.rounded?COORDINATE_TOLERANCE:calculationTolerance;
                if(c.blocked || p.isEmpty() || !p.isValid())fail(c,"invalid topology");
                Geometry boundary=boundaries.computeIfAbsent(tolerance,
                        t->inset(b.boundary,plan.input.boundaryInset(plan.settings)).buffer(t));
                if(!boundary.covers(p))fail(c,"outside fill boundary or road inset");
                Geometry protectedLand=exclusions.computeIfAbsent(tolerance,t->inset(plan.protectedAreas,t));
                if(!protectedLand.isEmpty() && intersection(p,protectedLand).getArea()>1e-5)fail(c,"overlaps buffered exclusions");
                if(indiana && !"residential".equals(c.tags.get("landuse"))){
                    Geometry reservedBuildings=buildings.computeIfAbsent(tolerance,t->inset(footprints,t));
                    if(!reservedBuildings.isEmpty() && intersection(p,reservedBuildings).getArea()>1e-5)fail(c,"overlaps building footprints");
                }
                Geometry reservedLand=corridors.computeIfAbsent(tolerance,t->inset(plan.corridors,t));
                if(!reservedLand.isEmpty() && intersection(p,reservedLand).getArea()>1e-5)fail(c,"overlaps road/water corridor");
                Envelope envelope=p.getEnvelopeInternal();
                for(Object item:kept.query(envelope)){
                    Polygon other=(Polygon)item;
                    if(envelope.intersects(other.getEnvelopeInternal()) && overlaps(p,other,patchwork))
                        fail(c,"overlapping output");
                }
                if(forApply && c.tags.isEmpty())fail(c,"missing output tags");
                kept.insert(envelope,p);
            }
        }
    }
    private static boolean overlaps(Polygon a,Polygon b,boolean patchwork){
        // Floating point cuts can place a T vertex infinitesimally off its neighbour's line.
        Geometry overlap=patchwork?OverlayNG.overlay(a,b,OverlayNG.INTERSECTION,FIELD_CHECK_PRECISION):intersection(a,b);
        return overlap.getArea()>1e-5;
    }
    private static void fail(Candidate c,String message){throw new IllegalStateException("Block "+Long.toHexString(c.blockId)+", piece "+c.id+": "+message+". No edits applied.");}
    public static String vertexReport(RuralPlan plan){return plan.candidates().stream().filter(c->c.keep).count()+" kept connected areas; no field vertex target";}
}
