package org.openstreetmap.josm.plugins.virestrom.rural;

import java.util.*;
import org.locationtech.jts.geom.*;
import org.locationtech.jts.index.strtree.STRtree;
import org.locationtech.jts.operation.overlayng.UnaryUnionNG;
import org.locationtech.jts.operation.polygonize.Polygonizer;
import org.openstreetmap.josm.command.*;
import org.openstreetmap.josm.data.coor.LatLon;
import org.openstreetmap.josm.data.osm.*;
import org.openstreetmap.josm.plugins.virestrom.buildings.*;
import org.openstreetmap.josm.plugins.virestrom.rural.RuralPlan.*;
import static org.openstreetmap.josm.plugins.virestrom.rural.RuralGeometry.*;

/** Validate commands and rounded geometry before mutation. */
public final class RuralWriter {
    private RuralWriter() {}
    public static SequenceCommand prepare(DataSet ds,LocalFrame frame,RuralPlan source) {
        if(ds.isLocked()) throw new IllegalStateException("The active dataset is locked.");
        RuralValidator.validate(source,true);
        RuralPlan rounded=rounded(source,frame);RuralValidator.validate(rounded,true);
        List<Command> nodes=new ArrayList<>(),ways=new ArrayList<>(),relations=new ArrayList<>();
        Map<LatLon,Node> sharedNodes=source.settings.partitioned(source.input.mode)?new HashMap<>():null;
        for(Candidate c:rounded.candidates()) if(c.keep) {
            Map<String,String> tags=c.tags;Polygon p=c.geometry;
            Way outer=ring(ds,frame,p.getExteriorRing(),nodes,sharedNodes);ways.add(new AddCommand(ds,outer));
            if(p.getNumInteriorRing()==0) outer.setKeys(tags);
            else {
                Relation area=new Relation();area.setKeys(tags);area.put("type","multipolygon");area.addMember(new RelationMember("outer",outer));
                for(int i=0;i<p.getNumInteriorRing();i++) {
                    Way inner=ring(ds,frame,p.getInteriorRingN(i),nodes,sharedNodes);ways.add(new AddCommand(ds,inner));area.addMember(new RelationMember("inner",inner));
                }
                relations.add(new AddCommand(ds,area));
            }
        }
        List<Command> commands=new ArrayList<>(nodes);commands.addAll(ways);commands.addAll(relations);
        if(nodes.isEmpty()) throw new IllegalStateException("There are no kept output areas to apply.");
        return new SequenceCommand(source.input.mode.title,commands);
    }
    public static RuralPlan rounded(RuralPlan source,LocalFrame frame) {
        List<Block> blocks=new ArrayList<>();
        for(Block b:source.blocks) {
            List<Candidate> candidates=new ArrayList<>();List<String> warnings=new ArrayList<>(b.warnings);
            Map<Candidate,List<Polygon>> snapped=source.settings.partitioned(source.input.mode)
                    ? snapCoverage(b,frame) : null;
            for(Candidate c:b.candidates) {
                if(c.rounded) {candidates.add(c.copy());continue;}
                List<Polygon> converted=snapped==null?List.of(roundPolygon(c.geometry,frame)):snapped.getOrDefault(c,List.of());
                if(converted.isEmpty() || converted.stream().anyMatch(p->!p.isValid() || p.isEmpty())){
                    Candidate copy=new Candidate(c.id,c.blockId,c.tags,c.geometry,"Omitted: topology collapses at output coordinate precision. "+c.provenance);
                    copy.keep=false;copy.blocked=true;copy.rounded=true;candidates.add(copy);
                    warnings.add(c.id+": conversion-unsafe area omitted.");
                    continue;
                }
                for(int i=0;i<converted.size();i++){
                    String id=i==0?c.id:c.id+"."+i;
                    Candidate copy=new Candidate(id,c.blockId,c.tags,converted.get(i),c.provenance);
                    copy.keep=c.keep;copy.rounded=true;candidates.add(copy);
                }
            }
            blocks.add(new Block(b.id,b.boundary,candidates,warnings,b.lotOutlines));
        }
        RuralPlan result=new RuralPlan(source.input,source.settings,blocks,source.corridors,source.protectedAreas);
        RuralValidator.validate(result,false);return result;
    }
    private static Polygon roundPolygon(Polygon source,LocalFrame frame) {
        Polygon converted=(Polygon)source.copy();
        converted.apply((CoordinateFilter)p->{Vec2 v=new Vec2(p.x,p.y);Vec2 back=frame.toLocal(round(frame.lat(v)),round(frame.lon(v)));p.x=back.x;p.y=back.y;});
        converted.geometryChanged();
        return converted;
    }

    /** Snap all rings to the actual OSM grid together, including where plot ends meet a shared edge. */
    private static Map<Candidate,List<Polygon>> snapCoverage(Block block,LocalFrame frame) {
        if(block.candidates.stream().allMatch(c->c.rounded))return Collections.emptyMap();
        STRtree index=new STRtree();
        List<Geometry> rings=new ArrayList<>();
        for(Candidate c:block.candidates) {
            index.insert(c.geometry.getEnvelopeInternal(),c);
            Geometry boundary=c.geometry.getBoundary().copy();
            boundary.apply((CoordinateFilter)p->{
                Vec2 local=new Vec2(p.x,p.y);
                p.x=frame.lon(local);p.y=frame.lat(local);
            });
            boundary.geometryChanged();
            rings.add(boundary);
        }
        Polygonizer polygonizer=new Polygonizer();
        polygonizer.add(UnaryUnionNG.union(rings,GF,new PrecisionModel(1e7)));
        Map<Candidate,List<Polygon>> result=new HashMap<>();
        for(Object face:polygonizer.getPolygons()){
            Polygon field=(Polygon)((Polygon)face).copy();
            field.apply((CoordinateFilter)p->{
                Vec2 local=frame.toLocal(p.y,p.x);p.x=local.x;p.y=local.y;
            });
            field.geometryChanged();
            Point interior=field.getInteriorPoint();
            for(Object match:index.query(interior.getEnvelopeInternal())){
                Candidate original=(Candidate)match;
                if(original.geometry.covers(interior)) {
                    result.computeIfAbsent(original,key->new ArrayList<>()).add(field);
                    break;
                }
            }
        }
        return result;
    }
    private static double round(double value) { return Math.rint(value*1e7)/1e7; }
    private static Way ring(DataSet ds,LocalFrame frame,LineString ring,List<Command> commands,Map<LatLon,Node> sharedNodes) {
        List<Node> nodes=new ArrayList<>();Set<LatLon> distinct=new HashSet<>();
        Coordinate[] coordinates=ring.getCoordinates();
        for(int i=0;i+1<coordinates.length;i++) {
            Vec2 p=new Vec2(coordinates[i].x,coordinates[i].y);LatLon ll=new LatLon(round(frame.lat(p)),round(frame.lon(p)));
            if(!nodes.isEmpty() && ll.equals(nodes.get(nodes.size()-1).getCoor())) continue;
            Node node=sharedNodes==null?null:sharedNodes.get(ll);
            if(node==null){
                node=new Node(ll);commands.add(new AddCommand(ds,node));
                if(sharedNodes!=null)sharedNodes.put(ll,node);
            }
            nodes.add(node);distinct.add(ll);
        }
        if(distinct.size()<3) throw new IllegalStateException("Coordinate rounding collapsed a ring.");
        Way way=new Way();way.setNodes(nodes);way.addNode(nodes.get(0));return way;
    }
}
