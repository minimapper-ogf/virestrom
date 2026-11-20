package org.openstreetmap.josm.plugins.virestrom.tagging;

import java.util.*;
import org.openstreetmap.josm.command.*;
import org.openstreetmap.josm.data.osm.*;
import org.openstreetmap.josm.tools.Geometry;
import org.openstreetmap.josm.plugins.virestrom.tagging.TagSettings.*;

/** Prepares all tag edits first, then returns one ordinary JOSM undoable operation. */
public final class TagEngine {
    private TagEngine(){}
    private static boolean candidate(OsmPrimitive p){
        if(p.isDeleted()||p.isIncomplete()||p.hasKey("highway"))return false;
        if(!p.hasKey("building") && p.hasKey("landuse","natural","leisure","amenity","boundary"))return false;
        if(p instanceof Way)return ((Way)p).isClosed() && ((Way)p).getNodesCount()>=4 && ((Way)p).getNodes().stream().allMatch(n->!n.isIncomplete()&&n.isLatLonKnown());
        return p instanceof Relation && ((Relation)p).isMultipolygon() && !((Relation)p).hasIncompleteMembers();
    }
    public static List<OsmPrimitive> targets(Collection<? extends OsmPrimitive> selection){
        List<OsmPrimitive> out=new ArrayList<>();Set<OsmPrimitive> selected=new HashSet<>(selection);
        for(OsmPrimitive p:selected)if(candidate(p)){
            if(p instanceof Way && p.getReferrers().stream().anyMatch(r->r instanceof Relation && ((Relation)r).isMultipolygon() && (r.hasKey("building")||selected.contains(r))))continue;
            out.add(p);
        }
        out.sort(Comparator.comparing((OsmPrimitive p)->p.getType().toString()).thenComparingLong(OsmPrimitive::getUniqueId));return out;
    }
    public static Map<String,String> tags(Profile p,double area,Map<String,String> existing,Map<String,String> globalAdded,Random random){
        p.validate();if(!Double.isFinite(area)||area<=0)throw new IllegalArgumentException("Building area must be complete, valid and positive.");
        int levels=(int)p.levels.sample(random);double floorArea=area*levels;
        Map<String,String> tags=new LinkedHashMap<>();tags.put("building",p.type);tags.put("building:levels",Integer.toString(levels));
        tags.put("height",String.format(Locale.ROOT,"%.1f",levels*p.floorHeight));
        tags.put("building:units",null);tags.put("building:residents",null);
        if(p.use==Use.HOUSE)tags.put("building:residents",Integer.toString((int)p.residents.sample(random)));
        if(p.use==Use.APARTMENTS){
            double estimated=levels==0?0:Math.max(1,Math.floor(floorArea/p.unitArea));
            if(estimated>100000)throw new IllegalArgumentException("Apartment estimate exceeds 100,000 units; check unit size and floor count.");
            int units=(int)estimated;long residents=0;for(int i=0;i<units;i++)residents+=(int)p.residents.sample(random);
            if(residents>Integer.MAX_VALUE)throw new IllegalArgumentException("Resident total exceeds the supported range.");
            tags.put("building:units",Integer.toString(units));tags.put("building:residents",Long.toString(residents));
        }
        tags.putAll(globalAdded);Map<String,String> added=TagSettings.parseTags(p.addedTags);tags.putAll(added);
        if(p.use==Use.BUSINESS && p.estimateEmployees && (!p.existingEmployeesOnly||existing.containsKey("employees")||globalAdded.containsKey("employees")||added.containsKey("employees"))){
            double employees=p.employees.sample(random)*floorArea/p.densityUnit.squareMetres();
            if(!Double.isFinite(employees)||employees>Integer.MAX_VALUE)throw new IllegalArgumentException("Employee estimate exceeds the supported range.");
            tags.put("employees",Long.toString(Math.round(employees)));
        }
        return tags;
    }
    public static final class Prepared {
        public final SequenceCommand command;public final int count;public final String nextNumber;
        Prepared(SequenceCommand command,int count,String nextNumber){this.command=command;this.count=count;this.nextNumber=nextNumber;}
    }
    public static Prepared prepare(DataSet ds,Collection<? extends OsmPrimitive> selection,TagSettings settings,Random random){
        if(ds.isLocked())throw new IllegalStateException("The source dataset is locked.");settings.validate();
        List<OsmPrimitive> targets=targets(selection);if(targets.isEmpty())throw new IllegalArgumentException("Select closed building outlines or building multipolygons. Nodes, roads, open ways and other mapped areas are skipped.");
        Map<String,String> added=TagSettings.parseTags(settings.addedTags);List<Command> commands=new ArrayList<>();String number=settings.firstNumber;
        for(OsmPrimitive p:targets){
            if(p.getDataSet()!=ds)throw new IllegalArgumentException("A selected building is no longer in the source dataset.");
            Double area=Geometry.computeArea(p);
            if(area==null||!Double.isFinite(area)||area<=0)throw new IllegalArgumentException(p.getType()+":"+p.getUniqueId()+": cannot calculate a complete building footprint area.");
            Map<String,String> changes=tags(settings.sample(random),area,p.getKeys(),added,random);
            for(Map.Entry<String,String> e:settings.address.entrySet())if(!e.getValue().trim().isEmpty())changes.put(e.getKey(),e.getValue().trim());
            if(!number.isEmpty())changes.put("addr:housenumber",number);
            commands.add(new ChangePropertyCommand(ds,Collections.singletonList(p),changes));
            if(!number.isEmpty()&&settings.increment!=0)try{number=Long.toString(Math.addExact(Long.parseLong(number),settings.increment));}catch(ArithmeticException ex){throw new IllegalArgumentException("House-number sequence overflows.");}
        }
        return new Prepared(new SequenceCommand("Create Building Tags",commands),targets.size(),number);
    }
}
