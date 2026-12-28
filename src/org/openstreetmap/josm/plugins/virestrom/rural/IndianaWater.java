package org.openstreetmap.josm.plugins.virestrom.rural;

import java.util.*;
import org.locationtech.jts.geom.*;
import org.locationtech.jts.geom.util.GeometryFixer;
import org.locationtech.jts.geom.util.LineStringExtracter;
import org.locationtech.jts.linearref.LengthIndexedLine;
import org.locationtech.jts.simplify.TopologyPreservingSimplifier;
import org.locationtech.jts.simplify.DouglasPeuckerSimplifier;
import org.openstreetmap.josm.plugins.virestrom.rural.RuralInput.Feature;

import static org.openstreetmap.josm.plugins.virestrom.rural.RuralGeometry.*;
import static org.openstreetmap.josm.plugins.virestrom.rural.RuralSettings.IndianaParameter.*;

/** Correlated wooded, grassy and open reaches, with independent treatment of each bank. */
final class IndianaWater {
    private final RuralSettings.IndianaOptions options;
    private final Runnable check;

    IndianaWater(int woodedBanks,Runnable check){
        this(new RuralSettings.IndianaOptions(100,woodedBanks,0,0),check);
    }

    IndianaWater(RuralSettings.IndianaOptions options,Runnable check){
        this.options=options;
        this.check=check;
    }

    Geometry cover(List<Feature> features,Polygon face,long seed,boolean wood){
        if(wood && options.woodedBanks==0)return empty();
        List<Geometry> strips=new ArrayList<>();
        Geometry context=face.buffer(360);
        for(Feature feature:features){
            check.run();
            String tag=feature.tags.get("waterway");
            boolean major="riverbank".equals(tag) || "river".equals(tag) || "canal".equals(tag)
                    || feature.area() && Set.of("river","canal","reservoir").contains(feature.tags.getOrDefault("water",""));
            boolean drain="drain".equals(tag) || "ditch".equals(tag);
            double target=options.value(major?RIVER:drain?DRAIN:STREAM);
            Geometry lines=feature.area()?feature.geometry.getBoundary():feature.geometry;
            List<LineString> reaches=new ArrayList<>();
            LineStringExtracter.getLines(intersection(lines,context),reaches);
            for(LineString reach:reaches){
                if(reach.getLength()<15)continue;
                long key=mix(geometryId(reach)^seed);
                LineString guide=(LineString)DouglasPeuckerSimplifier.simplify(reach,major?1.65:.85);
                strips.add(bank(guide,major,target,1,new Random(key),wood));
                strips.add(bank(guide,major,target,-1,new Random(mix(key)),wood));
            }
        }
        return areal(union(strips));
    }

    private Geometry bank(LineString reach,boolean major,double target,int side,Random random,boolean wood){
        double length=reach.getLength();
        double variation=options.value(VARIATION)/100;
        double spacing=major?205:105;
        int count=Math.max(1,(int)Math.ceil(length/spacing));
        double[] widths=new double[count+1], stations=new double[count+1];
        double texture=random.nextDouble();
        for(int i=0;i<=count;i++){
            double shift=random.nextDouble()-.5;
            stations[i]=i==0?0:i==count?length:length*(i+.54*shift)/count;
            texture=.64*texture+.36*random.nextDouble();
            double coverChance=target==0?0:Math.min(1,options.woodedBanks/100.0*(major?1.48:1.09));
            double threshold=random.nextDouble();
            boolean wooded=threshold<coverChance;
            if(wood){
                double flare=random.nextDouble();
                double profile=2.8*(texture*texture-.27)+(flare>.83?1.25*flare:-.23);
                widths[i]=wooded?target*Math.max(.15,1+variation*profile):0;
            }else{
                random.nextDouble(); // Keep the same reach positions and bank treatment as the wood pass.
                widths[i]=wooded ? 0 : (threshold>coverChance+(1-coverChance)*.78?0:4+texture*(major?21:12));
            }
        }
        LengthIndexedLine indexed=new LengthIndexedLine(reach);
        double sample=major?22:15;
        long textureSeed=random.nextLong();
        int steps=Math.max(1,(int)Math.ceil(length/sample));
        List<Geometry> strips=new ArrayList<>();
        Coordinate previous=null, previousEdge=null;
        int lower=0;
        for(int i=0;i<=steps;i++){
            check.run();
            double at=length*i/steps;
            Coordinate center=indexed.extractPoint(at);
            Coordinate before=indexed.extractPoint(Math.max(0,at-sample*.65)),after=indexed.extractPoint(at+sample*.65);
            double dx=after.x-before.x,dy=after.y-before.y,norm=Math.hypot(dx,dy);
            while(lower<count-1 && at>stations[lower+1])lower++;
            double position=(at-stations[lower])/(stations[lower+1]-stations[lower]);
            // Hold each treatment for a stretch before transitioning to the next bank segment.
            double blend=Math.max(0,Math.min(1,(position-.16)/.68));
            blend=blend*blend*(3-2*blend);
            double width=widths[lower]*(1-blend)+widths[lower+1]*blend;
            // Broad changes in width overlap shorter irregular bays and projections.
            double broad=IndianaEdges.noise(at,major?94:54,textureSeed);
            double fine=IndianaEdges.noise(at,major?31:19,~textureSeed);
            double edge=width*(1+(wood?.29*variation:.12)*broad+(wood?.14*variation:.06)*fine);
            Coordinate outer=norm==0?center:new Coordinate(center.x-side*dy/norm*edge,center.y+side*dx/norm*edge);
            if(previous!=null && !previous.equals2D(center)){
                List<Coordinate> ring=new ArrayList<>();
                ring.add(previous);ring.add(center);
                if(!outer.equals2D(center))ring.add(outer);
                if(!previousEdge.equals2D(previous) && !previousEdge.equals2D(outer))ring.add(previousEdge);
                if(ring.size()>2){
                    ring.add(previous);
                    Polygon piece=GF.createPolygon(ring.toArray(new Coordinate[0]));
                    if(!piece.isEmpty())strips.add(piece.isValid()?piece:areal(GeometryFixer.fix(piece)));
                }
            }
            previous=center;previousEdge=outer;
        }
        return areal(TopologyPreservingSimplifier.simplify(areal(union(strips)),major?2.5:1.2));
    }
}
