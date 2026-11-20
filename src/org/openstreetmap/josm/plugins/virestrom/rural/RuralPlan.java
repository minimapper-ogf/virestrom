package org.openstreetmap.josm.plugins.virestrom.rural;

import java.util.*;
import org.locationtech.jts.geom.*;
import org.openstreetmap.josm.plugins.virestrom.rural.RuralSettings.Kind;

/** Detected road blocks and independently reviewable connected fill components. */
public final class RuralPlan {
    public static final class Candidate {
        public final String id;
        public final long blockId;
        public final Polygon geometry;
        public final String provenance;
        public final Kind kind;
        public boolean keep=true, rounded, blocked;
        public Candidate(String id,long blockId,Kind kind,Polygon geometry,String provenance) {
            this.id=id;this.blockId=blockId;this.kind=kind;this.geometry=(Polygon)geometry.copy();this.provenance=provenance;
        }
        public Candidate copy(){Candidate c=new Candidate(id,blockId,kind,geometry,provenance);c.keep=keep;c.rounded=rounded;c.blocked=blocked;return c;}
        @Override public String toString(){return (keep?"Keep ":"Omit ")+kind+" · "+Math.round(geometry.getArea())+" m²";}
    }
    public static final class Block {
        public final long id;
        public final Polygon boundary;
        public final List<Candidate> candidates;
        public final List<String> warnings;
        public Block(long id,Polygon boundary,List<Candidate> candidates,List<String> warnings) {
            this.id=id;this.boundary=boundary;this.candidates=new ArrayList<>(candidates);this.warnings=new ArrayList<>(warnings);
        }
    }
    public final RuralInput input;
    public final RuralSettings settings;
    public final List<Block> blocks;
    public final Geometry corridors, protectedAreas;
    public RuralPlan(RuralInput input,RuralSettings settings,List<Block> blocks,Geometry corridors,Geometry protectedAreas) {
        this.input=input;this.settings=settings;this.blocks=new ArrayList<>(blocks);this.corridors=corridors;this.protectedAreas=protectedAreas;
    }
    public List<Candidate> candidates() { List<Candidate> all=new ArrayList<>();for(Block b:blocks) all.addAll(b.candidates);return all; }
    public String summary() {
        EnumMap<Kind,Integer> counts=new EnumMap<>(Kind.class);int omitted=0, warnings=input.warnings.size();
        for(Candidate c:candidates()) { if(c.keep) counts.merge(c.kind,1,Integer::sum);else omitted++; }
        for(Block b:blocks) warnings+=b.warnings.size();
        return blocks.size()+(input.mode==RuralInput.Mode.ROADS?" blocks · ":" areas · ")+counts+" · "+omitted+" omitted · "+warnings+" notices";
    }
}
