package org.openstreetmap.josm.plugins.virestrom.rural;

import java.util.*;
import org.locationtech.jts.geom.*;
import org.openstreetmap.josm.command.*;
import org.openstreetmap.josm.data.coor.LatLon;
import org.openstreetmap.josm.data.osm.*;
import org.openstreetmap.josm.plugins.virestrom.buildings.*;
import org.openstreetmap.josm.plugins.virestrom.rural.RuralPlan.*;
import static org.openstreetmap.josm.plugins.virestrom.rural.RuralGeometry.*;

/** No cross-polygon node pooling. All commands and rounded geometry validate before mutation. */
public final class RuralWriter {
    private RuralWriter() {}
    public static SequenceCommand prepare(DataSet ds,LocalFrame frame,RuralPlan source) {
        if(ds.isLocked()) throw new IllegalStateException("The active dataset is locked.");
        RuralValidator.validate(source,true);
        RuralPlan rounded=rounded(source,frame);RuralValidator.validate(rounded,true);
        List<Command> nodes=new ArrayList<>(),ways=new ArrayList<>(),relations=new ArrayList<>();
        for(Candidate c:rounded.candidates()) if(c.keep) {
            Map<String,String> tags=c.kind.tags();Polygon p=c.geometry;
            Way outer=ring(ds,frame,p.getExteriorRing(),nodes);ways.add(new AddCommand(ds,outer));
            if(p.getNumInteriorRing()==0) outer.setKeys(tags);
            else {
                Relation area=new Relation();area.setKeys(tags);area.put("type","multipolygon");area.addMember(new RelationMember("outer",outer));
                for(int i=0;i<p.getNumInteriorRing();i++) {
                    Way inner=ring(ds,frame,p.getInteriorRingN(i),nodes);ways.add(new AddCommand(ds,inner));area.addMember(new RelationMember("inner",inner));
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
            for(Candidate c:b.candidates) {
                if(c.rounded) {candidates.add(c.copy());continue;}
                Polygon converted=(Polygon)c.geometry.copy();
                converted.apply((CoordinateFilter)p->{Vec2 v=new Vec2(p.x,p.y);Vec2 back=frame.toLocal(round(frame.lat(v)),round(frame.lon(v)));p.x=back.x;p.y=back.y;});
                converted.geometryChanged();
                Candidate copy;
                if(converted.isValid() && !converted.isEmpty()){
                    copy=new Candidate(c.id,c.blockId,c.kind,converted,c.provenance);copy.keep=c.keep;
                }else{
                    copy=new Candidate(c.id,c.blockId,c.kind,c.geometry,"Omitted: topology collapses at output coordinate precision. "+c.provenance);
                    copy.keep=false;copy.blocked=true;warnings.add(c.id+": conversion-unsafe area omitted.");
                }
                copy.rounded=true;candidates.add(copy);
            }
            blocks.add(new Block(b.id,b.boundary,candidates,warnings));
        }
        RuralPlan result=new RuralPlan(source.input,source.settings,blocks,source.corridors,source.protectedAreas);
        RuralValidator.validate(result,false);return result;
    }
    private static double round(double value) { return Math.rint(value*1e7)/1e7; }
    private static Way ring(DataSet ds,LocalFrame frame,LineString ring,List<Command> commands) {
        List<Node> nodes=new ArrayList<>();Set<LatLon> distinct=new HashSet<>();
        Coordinate[] coordinates=ring.getCoordinates();
        for(int i=0;i+1<coordinates.length;i++) {
            Vec2 p=new Vec2(coordinates[i].x,coordinates[i].y);LatLon ll=new LatLon(round(frame.lat(p)),round(frame.lon(p)));
            if(!nodes.isEmpty() && ll.equals(nodes.get(nodes.size()-1).getCoor())) continue;
            Node node=new Node(ll);nodes.add(node);distinct.add(ll);commands.add(new AddCommand(ds,node));
        }
        if(distinct.size()<3) throw new IllegalStateException("Coordinate rounding collapsed a ring.");
        Way way=new Way();way.setNodes(nodes);way.addNode(nodes.get(0));return way;
    }
}
