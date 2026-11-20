package org.openstreetmap.josm.plugins.virestrom.rural;
import java.util.*;
import org.locationtech.jts.geom.*;
import org.locationtech.jts.operation.polygonize.Polygonizer;
import org.locationtech.jts.operation.union.UnaryUnionOp;
import static org.openstreetmap.josm.plugins.virestrom.rural.RuralGeometry.*;
public final class RoadBlocks {
    private RoadBlocks(){}
    public static boolean surface(Map<String,String> tags){
        String tunnel=tags.get("tunnel"),bridge=tags.get("bridge"),layer=tags.get("layer");
        if(tunnel!=null && !"no".equals(tunnel) || bridge!=null && !"no".equals(bridge))return false;
        if("underground".equals(tags.get("location")))return false;
        if(layer!=null)try{return Double.parseDouble(layer)==0;}catch(NumberFormatException ex){return false;}
        return true;
    }
    private static void check(){if(Thread.currentThread().isInterrupted())throw new java.util.concurrent.CancellationException();}
    public static final class Result {
        public final List<Polygon> faces=new ArrayList<>();
        public Geometry diagnostics=empty();
        public final List<String> warnings=new ArrayList<>();
    }
    public static Result discover(List<RuralInput.Feature> roads){
        check();Result out=new Result();List<Geometry> lines=new ArrayList<>(),bad=new ArrayList<>();
        for(RuralInput.Feature road:roads)if(surface(road.tags))lines.add(road.geometry);
        else {out.warnings.add(road.id+": bridge/tunnel/nonzero layer cannot establish a surface block boundary.");bad.add(road.geometry);}
        if(lines.isEmpty()){out.warnings.add("No selected surface road network.");out.diagnostics=union(bad);return out;}
        check();Geometry noded=UnaryUnionOp.union(lines);check();
        Polygonizer polygonizer=new Polygonizer();polygonizer.add(noded);
        for(Object p:polygonizer.getPolygons())out.faces.add((Polygon)p);
        out.faces.sort(Comparator.comparingLong(RuralGeometry::geometryId));
        List<Geometry> dangling=new ArrayList<>();
        for(Object g:polygonizer.getDangles())dangling.add((Geometry)g);
        for(Object g:polygonizer.getCutEdges())dangling.add((Geometry)g);
        if(!dangling.isEmpty())out.warnings.add(dangling.size()+" open/dangling road sections highlighted; no endpoint repair or guessed closure.");
        if(out.faces.isEmpty())out.warnings.add("No bounded faces. Connect the highlighted open ends in the source roads and refresh.");
        dangling.addAll(bad);out.diagnostics=union(dangling);return out;
    }
}
