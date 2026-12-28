package org.openstreetmap.josm.plugins.virestrom.rural;

import java.util.*;
import org.locationtech.jts.geom.*;


/** Detected road blocks and independently reviewable connected fill components. */
public final class RuralPlan {
    public static final class Candidate {
        public final String id;
        public final long blockId;
        public final Polygon geometry;
        public final String provenance;
        public final Map<String,String> tags;
        public boolean keep=true, rounded, blocked;
        public Candidate(String id,long blockId,Map<String,String> tags,Polygon geometry,String provenance) {
            this.id=id;this.blockId=blockId;this.tags=Map.copyOf(tags);this.geometry=(Polygon)geometry.copy();this.provenance=provenance;
        }
        public Candidate copy(){Candidate c=new Candidate(id,blockId,tags,geometry,provenance);c.keep=keep;c.rounded=rounded;c.blocked=blocked;return c;}
        public String label(){return RuralSettings.tagText(new TreeMap<>(tags));}
        @Override public String toString(){return (keep?"Keep ":"Omit ")+label()+" · "+Math.round(geometry.getArea())+" m²";}
    }
    public static final class Block {
        public final long id;
        public final Polygon boundary;
        public final List<Candidate> candidates;
        public final List<String> warnings;
        final List<Polygon> lotOutlines;
        public Block(long id,Polygon boundary,List<Candidate> candidates,List<String> warnings) {
            this(id,boundary,candidates,warnings,List.of());
        }
        Block(long id,Polygon boundary,List<Candidate> candidates,List<String> warnings,List<Polygon> lotOutlines){
            this.id=id;this.boundary=boundary;this.candidates=new ArrayList<>(candidates);this.warnings=new ArrayList<>(warnings);
            this.lotOutlines=List.copyOf(lotOutlines);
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
        Map<String,Integer> counts=new TreeMap<>();int omitted=0, warnings=input.warnings.size();
        for(Candidate c:candidates()) { if(c.keep) counts.merge(c.label(),1,Integer::sum);else omitted++; }
        for(Block b:blocks) warnings+=b.warnings.size();
        StringJoiner kept=new StringJoiner(", ");
        counts.forEach((label,count)->kept.add(count+" × "+label));
        return blocks.size()+(input.mode==RuralInput.Mode.ROADS?" blocks · ":" areas · ")
                +(counts.isEmpty()?"0 kept":kept)+" · "+omitted+" omitted · "+warnings+" notices";
    }
    public String areaMix() {
        if(!settings.grouped(input.mode))return "";
        Map<Map<String,String>,Double> areas=new HashMap<>();
        double total=0;
        for(Candidate candidate:candidates())if(candidate.keep){
            double area=candidate.geometry.getArea();
            areas.merge(candidate.tags,area,Double::sum);
            total+=area;
        }
        if(total==0)return "";
        StringJoiner shares=new StringJoiner(" · ","Kept area  ","");
        for(Map<String,String> tags:settings.weights.keySet())
            shares.add(String.format(Locale.ROOT,"%s %.1f%%",RuralSettings.tagText(tags),100*areas.getOrDefault(tags,0.0)/total));
        for(var entry:areas.entrySet())if(!settings.weights.containsKey(entry.getKey()))
            shares.add(String.format(Locale.ROOT,"%s %.1f%%",RuralSettings.tagText(entry.getKey()),100*entry.getValue()/total));
        return "\n"+shares;
    }
}
