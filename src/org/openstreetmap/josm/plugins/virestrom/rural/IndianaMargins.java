package org.openstreetmap.josm.plugins.virestrom.rural;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.TreeSet;
import org.locationtech.jts.geom.*;
import org.locationtech.jts.geom.util.GeometryFixer;
import org.locationtech.jts.linearref.LengthIndexedLine;
import org.locationtech.jts.operation.distance.DistanceOp;
import org.locationtech.jts.operation.linemerge.LineMerger;

import static org.openstreetmap.josm.plugins.virestrom.rural.RuralGeometry.*;

/** Short grass margins along selected boundaries between holdings. */
final class IndianaMargins {
    static final double STRAIGHT_DRIFT=1.524; // Five feet.
    static final double ROAD_SETBACK=106.68; // 350 feet.

    static Geometry roadSetback(Geometry roads){
        return roads.isEmpty()?empty():roads.buffer(ROAD_SETBACK+.55,8);
    }

    static Geometry generate(List<LineString> edges,Geometry farmland,Geometry woods,Geometry setback,
                             int frequency,Random random,Runnable check){
        if(frequency==0 || edges.isEmpty())return empty();
        Geometry room=areal(difference(farmland,setback));
        LineMerger merger=new LineMerger();
        merger.add(edges);
        List<Geometry> strips=new ArrayList<>();
        for(Object merged:merger.getMergedLineStrings()){
            check.run();
            LineString line=(LineString)merged;
            if(line.isClosed() || line.getLength()<85 || random.nextInt(100)>=frequency)continue;
            LengthIndexedLine index=new LengthIndexedLine(line);
            double length=line.getLength();
            double span=Math.min(420,length*(.44+.27*random.nextDouble()));
            double start=(length-span)*(.10+.80*random.nextDouble()), end=start+span;
            Coordinate connection=null;
            if(!woods.isEmpty() && line.isWithinDistance(woods,12)){
                Coordinate[] near=DistanceOp.nearestPoints(line,woods);
                double touch=index.project(near[0]);
                if(length-touch>=span || touch>=span){
                    start=touch;
                    end=length-touch>=span && (touch<span || random.nextBoolean())?touch+span:touch-span;
                    connection=near[1];
                }
            }
            LineString segment=(LineString)index.extractLine(start,end);
            if(connection!=null && connection.distance(segment.getCoordinateN(0))>.02){
                List<Coordinate> points=new ArrayList<>(List.of(segment.getCoordinates()));
                points.add(0,connection);
                segment=GF.createLineString(points.toArray(new Coordinate[0]));
            }
            if(segment.getNumPoints()>2)segment=IndianaEdges.gentleCorners(segment,8);
            double amplitude=STRAIGHT_DRIFT*Math.min(1,segment.getLength()/270);
            segment=IndianaEdges.wander(segment,amplitude,105+random.nextDouble()*78,random.nextLong());
            double width=1.15+2.0*random.nextDouble();
            double meadow=connection!=null && segment.getLength()>95 && random.nextDouble()<.31
                    ? (random.nextBoolean()?1:-1)*(7+10*random.nextDouble()):0;
            Geometry clipped=areal(intersection(room,taperedStrip(segment,width,meadow)));
            for(Polygon piece:polygons(clipped))
                if(piece.getArea()>50 && strips.stream().noneMatch(p->p.isWithinDistance(piece,9)))strips.add(piece);
        }
        return union(strips);
    }

    private static Geometry taperedStrip(LineString guide,double width,double meadow){
        double length=guide.getLength();
        double patchLength=Math.min(84,length*.65);
        TreeSet<Double> offsets=new TreeSet<>();
        double traveled=0;
        Coordinate[] vertices=guide.getCoordinates();
        offsets.add(0.0);
        for(int i=1;i<vertices.length;i++){
            traveled+=vertices[i-1].distance(vertices[i]);
            offsets.add(traveled);
        }
        if(meadow!=0)for(int step=1;step<=4;step++)offsets.add(patchLength*step/4);
        double[] stations=offsets.stream().mapToDouble(Double::doubleValue).toArray();
        LengthIndexedLine index=new LengthIndexedLine(guide);
        Coordinate[] axis=new Coordinate[stations.length];
        for(int i=0;i<stations.length;i++)axis[i]=index.extractPoint(stations[i]);
        List<Coordinate> left=new ArrayList<>(),right=new ArrayList<>();
        for(int i=0;i<axis.length-1;i++){
            Coordinate a=axis[Math.max(0,i-1)],b=axis[i+1];
            double span=a.distance(b);
            if(span<.01 || axis[i].distance(b)<.01)continue;
            double taper=Math.min(1,(length-stations[i])/Math.min(length*.34,30));
            double lobe=meadow*Math.pow(Math.sin(Math.PI*Math.min(1,stations[i]/patchLength)),2);
            double nx=(a.y-b.y)/span,ny=(b.x-a.x)/span;
            double l=width*taper+Math.max(0,lobe),r=width*taper+Math.max(0,-lobe);
            left.add(new Coordinate(axis[i].x+nx*l,axis[i].y+ny*l));
            right.add(new Coordinate(axis[i].x-nx*r,axis[i].y-ny*r));
        }
        if(left.isEmpty())return empty();
        left.add(axis[axis.length-1]);
        Collections.reverse(right);
        left.addAll(right);
        left.add(left.get(0));
        Polygon strip=GF.createPolygon(left.toArray(new Coordinate[0]));
        return strip.isValid()?strip:areal(GeometryFixer.fix(strip));
    }
}
