package org.openstreetmap.josm.plugins.virestrom.rural;

import java.util.*;
import org.locationtech.jts.geom.*;
import org.locationtech.jts.index.strtree.STRtree;

/** Detached metric input. The engine has no access to the live JOSM dataset. */
public final class RuralInput {
    public enum Mode {
        ROADS("Fill Landuse Within Roads"), AREA("Fill Landuse Within Area");
        public final String title;
        Mode(String title){this.title=title;}
    }
    public final Mode mode;
    public double boundaryInset(RuralSettings settings){return mode==Mode.ROADS?settings.roadInset:0;}
    public enum Role { ROAD, DRIVE, WATERWAY, WATER, BUILDING, FOREST, GRASS, FIELD, YARD, PROTECTED, BLOCKED, WOOD_GUIDE, LOT_GUIDE }
    public static final class Feature {
        public final String id;
        public final Role role;
        public final Geometry geometry;
        public final Map<String,String> tags;
        public final boolean explicit;
        public Feature(String id,Role role,Geometry geometry,Map<String,String> tags,boolean explicit) {
            this.id=id; this.role=role; this.geometry=geometry.copy(); this.tags=Collections.unmodifiableMap(new TreeMap<>(tags)); this.explicit=explicit;
        }
        public boolean area() { return geometry.getDimension()==2; }
    }
    public final Geometry mask;
    public final List<Polygon> faces;
    public final Geometry diagnostics;
    public final List<Feature> features;
    public final List<String> warnings;
    private final STRtree index=new STRtree();
    public RuralInput(Geometry mask,List<Feature> features,List<String> warnings) {
        this(mask,features,warnings,RuralGeometry.polygons(mask),RuralGeometry.empty());
    }
    public RuralInput(Geometry mask,List<Feature> features,List<String> warnings,List<Polygon> faces,Geometry diagnostics) {
        this(mask,features,warnings,faces,diagnostics,Mode.ROADS);
    }
    public RuralInput(Geometry mask,List<Feature> features,List<String> warnings,List<Polygon> faces,Geometry diagnostics,Mode mode) {
        this.mode=Objects.requireNonNull(mode);
        if(!mask.isValid() || mask.getDimension()!=2) throw new IllegalArgumentException("Fill boundaries must form valid polygonal geometry.");
        this.mask=mask.copy();this.faces=Collections.unmodifiableList(new ArrayList<>(faces));this.diagnostics=diagnostics.copy();
        List<Feature> sorted=new ArrayList<>(features); sorted.sort(Comparator.comparing(f->f.id));
        this.features=Collections.unmodifiableList(sorted); this.warnings=Collections.unmodifiableList(new ArrayList<>(warnings));
        for(Feature f:sorted) index.insert(f.geometry.getEnvelopeInternal(),f); index.build();
    }
    public List<Feature> near(Geometry g,double distance) {
        Envelope e=new Envelope(g.getEnvelopeInternal()); e.expandBy(distance);
        List<Feature> out=new ArrayList<>();
        for(Object o:index.query(e)) { Feature f=(Feature)o; if(f.geometry.distance(g)<=distance) out.add(f); }
        out.sort(Comparator.comparing((Feature f)->!f.explicit).thenComparing(f->f.id)); return out;
    }
    public String summary() {
        Map<Role,Integer> counts=new EnumMap<>(Role.class); for(Feature f:features) counts.merge(f.role,1,Integer::sum);
        return String.format(Locale.ROOT,"%.2f km²; %d roads/drives, %d waterways, %d buildings, %d protected areas",
                mask.getArea()/1e6,counts.getOrDefault(Role.ROAD,0)+counts.getOrDefault(Role.DRIVE,0),
                counts.getOrDefault(Role.WATERWAY,0),counts.getOrDefault(Role.BUILDING,0),
                (int)features.stream().filter(f->f.area() && f.role!=Role.BUILDING).count());
    }
}
