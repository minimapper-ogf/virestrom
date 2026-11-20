package org.openstreetmap.josm.plugins.virestrom.rural;
import java.util.*;
/** Compact, metric calculation settings; display conversion belongs to the dialog. */
public final class RuralSettings {
    public enum Kind { MEADOW, CROP;
        public Map<String,String> tags(){return Collections.singletonMap("landuse",this==MEADOW?"meadow":"farmland");}
        @Override public String toString(){return this==MEADOW?"Meadow":"Farmland";}
    }
    public final Kind output;
    public final double roadInset, radius, clearance, minArea;
    public final boolean rounding;
    public RuralSettings(Kind output,double roadInset,boolean rounding,double radius,double clearance,double minArea){
        if(output==null || !Double.isFinite(roadInset+radius+clearance+minArea) || Math.min(Math.min(roadInset,radius),Math.min(clearance,minArea))<0)
            throw new IllegalArgumentException("Distances and minimum area must be finite and nonnegative.");
        this.output=output;this.roadInset=roadInset;this.rounding=rounding;this.radius=radius;this.clearance=clearance;this.minArea=minArea;
    }
    public static RuralSettings defaults(){return new RuralSettings(Kind.MEADOW,6,true,5,.5,100);}
}
