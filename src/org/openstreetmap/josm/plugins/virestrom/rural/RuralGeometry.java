package org.openstreetmap.josm.plugins.virestrom.rural;

import java.util.*;
import org.locationtech.jts.geom.*;
import org.locationtech.jts.operation.overlayng.OverlayNG;
import org.locationtech.jts.operation.overlayng.OverlayNGRobust;
import org.locationtech.jts.operation.union.UnaryUnionOp;
import org.locationtech.jts.algorithm.MinimumDiameter;

/** Geometry failures are reported, never treated as empty protection. */
public final class RuralGeometry {
    private RuralGeometry() {}
    public static final GeometryFactory GF=new GeometryFactory();
    public static Geometry empty() { return GF.createPolygon(); }
    public static Geometry union(Collection<? extends Geometry> geometries) {
        return geometries.isEmpty()?empty():OverlayNGRobust.union(new ArrayList<Geometry>(geometries),GF);
    }
    public static Geometry intersection(Geometry a,Geometry b) { return OverlayNGRobust.overlay(a,b,OverlayNG.INTERSECTION); }
    public static Geometry difference(Geometry a,Geometry b) { return OverlayNGRobust.overlay(a,b,OverlayNG.DIFFERENCE); }
    static Geometry areal(Geometry geometry) {
        if(geometry instanceof Polygonal)return geometry;
        List<Polygon> areas=polygons(geometry);
        return areas.isEmpty()?empty():GF.buildGeometry(areas);
    }
    public static List<Polygon> polygons(Geometry geometry) {
        List<Polygon> result=new ArrayList<>(); collect(geometry,result);
        result.sort(Comparator.comparingDouble((Polygon p)->p.getEnvelopeInternal().getMinX())
                .thenComparingDouble(p->p.getEnvelopeInternal().getMinY()).thenComparingDouble(Polygon::getArea));
        return result;
    }
    private static void collect(Geometry g,List<Polygon> out) {
        if(g instanceof Polygon) { if(!g.isEmpty() && g.getArea()>.01) out.add((Polygon)g); }
        else if(g instanceof GeometryCollection) for(int i=0;i<g.getNumGeometries();i++) collect(g.getGeometryN(i),out);
    }
    /** Remove sub-metre overlay joins when their displacement is below 10 cm.
     * Short meaningful constraint bends remain; callers clip back to the planned cell.
     */
    public static Geometry cleanSegments(Geometry geometry,double minimum) {
        List<Geometry> out=new ArrayList<>();
        for(Polygon p:polygons(geometry)) {
            LinearRing shell=cleanRing(p.getExteriorRing(),minimum);LinearRing[] holes=new LinearRing[p.getNumInteriorRing()];
            for(int i=0;i<holes.length;i++)holes[i]=cleanRing(p.getInteriorRingN(i),minimum);
            Polygon cleaned=GF.createPolygon(shell,holes);out.add(cleaned.isValid()?cleaned:p);
        }
        return union(out);
    }
    private static LinearRing cleanRing(LineString ring,double minimum) {
        List<Coordinate> points=new ArrayList<>(Arrays.asList(ring.getCoordinates()));points.remove(points.size()-1);
        for(int pass=0;pass<6 && points.size()>3;pass++) {
            boolean changed=false;
            for(int i=0;i<points.size() && points.size()>3;i++) {
                Coordinate before=points.get((i+points.size()-1)%points.size()),p=points.get(i),after=points.get((i+1)%points.size());
                if(Math.min(before.distance(p),p.distance(after))<minimum
                        && org.locationtech.jts.algorithm.Distance.pointToSegment(p,before,after)<.10) {
                    points.remove(i--);changed=true;
                }
            }
            if(!changed)break;
        }
        points.add(points.get(0));return GF.createLinearRing(points.toArray(new Coordinate[0]));
    }
    /** Parallel exclusion clearance with sharp source corners retained. */
    public static Geometry outset(Geometry geometry,double distance){
        return org.locationtech.jts.operation.buffer.BufferOp.bufferOp(geometry,distance,
            new org.locationtech.jts.operation.buffer.BufferParameters(1,
                org.locationtech.jts.operation.buffer.BufferParameters.CAP_FLAT,
                org.locationtech.jts.operation.buffer.BufferParameters.JOIN_MITRE,5));
    }
    public static Geometry inset(Geometry geometry,double distance) {
        return org.locationtech.jts.operation.buffer.BufferOp.bufferOp(geometry,-distance,
                new org.locationtech.jts.operation.buffer.BufferParameters(1,
                org.locationtech.jts.operation.buffer.BufferParameters.CAP_FLAT,
                org.locationtech.jts.operation.buffer.BufferParameters.JOIN_MITRE,2));
    }
    /** Convex trimming only. Concave corners retain the safe inset. Arc error <= 2 cm.
     * Coalesce road samples within 10 cm over short (<= 12 m) tangents first. */
    public static Geometry selectiveRound(Geometry geometry,double radius) {
        if(radius<=0)return geometry;
        List<Geometry> output=new ArrayList<>();
        for(Polygon polygon:polygons(geometry)) {
            Coordinate[] original=polygon.getExteriorRing().getCoordinates();
            List<Coordinate> pts=new ArrayList<>(Arrays.asList(original));pts.remove(pts.size()-1);
            boolean changed=true;
            while(changed && pts.size()>3){changed=false;
                for(int i=0;i<pts.size();i++){
                    Coordinate a=pts.get((i+pts.size()-1)%pts.size()),b=pts.get(i),c=pts.get((i+1)%pts.size());
                    if(a.distance(c)<=12 && org.locationtech.jts.algorithm.Distance.pointToSegment(b,a,c)<.10){pts.remove(i);changed=true;break;}
                }
            }
            double sign=org.locationtech.jts.algorithm.Orientation.isCCW(original)?1:-1;
            pts=coalesceBends(pts,sign);
            List<Coordinate> ring=new ArrayList<>();
            for(int i=0;i<pts.size();i++) {
                Coordinate a=pts.get((i+pts.size()-1)%pts.size()),b=pts.get(i),c=pts.get((i+1)%pts.size());
                double l1=a.distance(b),l2=b.distance(c),ux=(b.x-a.x)/l1,uy=(b.y-a.y)/l1,vx=(c.x-b.x)/l2,vy=(c.y-b.y)/l2;
                double turn=Math.acos(Math.max(-1,Math.min(1,ux*vx+uy*vy)));
                if(sign*(ux*vy-uy*vx)<=0 || turn<=Math.PI/6+1e-9 || turn>=Math.PI-1e-6){ring.add(b);continue;}
                double tangent=Math.min(radius*Math.tan(turn/2),Math.min(l1,l2)*.45),r=tangent/Math.tan(turn/2);
                Coordinate start=new Coordinate(b.x-ux*tangent,b.y-uy*tangent);
                double cx=start.x-sign*uy*r,cy=start.y+sign*ux*r,angle=Math.atan2(start.y-cy,start.x-cx);
                int steps=Math.max(2,(int)Math.ceil(turn/(2*Math.acos(Math.max(-1,1-.02/r)))));
                for(int j=0;j<=steps;j++){double t=angle+sign*turn*j/steps;ring.add(new Coordinate(cx+r*Math.cos(t),cy+r*Math.sin(t)));}
            }
            ring.add(ring.get(0));
            LinearRing[] holes=new LinearRing[polygon.getNumInteriorRing()];for(int i=0;i<holes.length;i++)holes[i]=(LinearRing)polygon.getInteriorRingN(i);
            Polygon rounded=GF.createPolygon(GF.createLinearRing(ring.toArray(new Coordinate[0])),holes);
            output.add(rounded.isValid()?intersection(rounded,polygon):polygon);
        }
        return union(output);
    }
    /** Replace a short sampled convex bend by the intersection of its end tangents.
     * Filleting that single corner avoids a scallop at every sampled road vertex.
     * The caller clips the result to the original safe inset. */
    private static List<Coordinate> coalesceBends(List<Coordinate> points,double orientation){
        List<Coordinate> pts=new ArrayList<>(points);
        for(int pass=0;pass<points.size();pass++){
            boolean replaced=false;int n=pts.size();if(n<5)break;
            for(int start=0;start<n;start++){
                Coordinate before=pts.get((start+n-1)%n),first=pts.get(start),next=pts.get((start+1)%n);
                if(before.distance(first)<6 || first.distance(next)>3)continue;
                double total=0,length=0,sign=0;int end=start;
                for(int step=0;step<n-2;step++){
                    int i=(start+step)%n;Coordinate a=pts.get((i+n-1)%n),b=pts.get(i),c=pts.get((i+1)%n);
                    double ux=b.x-a.x,uy=b.y-a.y,vx=c.x-b.x,vy=c.y-b.y;
                    double turn=Math.atan2(ux*vy-uy*vx,ux*vx+uy*vy);
                    if(Math.abs(turn)<1e-6 || (sign!=0 && Math.signum(turn)!=sign))break;
                    sign=Math.signum(turn);total+=turn;end=i;
                    if(b.distance(c)>3)break;
                    length+=b.distance(c);if(length>12)break;
                }
                if(Math.signum(total)!=orientation || end==start || length>12 || Math.abs(total)<=Math.PI/6+1e-9 || Math.abs(total)>Math.PI*.85)continue;
                Coordinate last=pts.get(end),after=pts.get((end+1)%n);
                double ux=first.x-before.x,uy=first.y-before.y,vx=after.x-last.x,vy=after.y-last.y;
                double cross=ux*vy-uy*vx;if(Math.abs(cross)<1e-9)continue;
                double t=((last.x-first.x)*vy-(last.y-first.y)*vx)/cross;
                Coordinate corner=new Coordinate(first.x+t*ux,first.y+t*uy);
                if(corner.distance(first)>12 || corner.distance(last)>12)continue;
                List<Coordinate> merged=new ArrayList<>();merged.add(corner);
                for(int i=(end+1)%n;i!=start;i=(i+1)%n)merged.add(pts.get(i));
                pts=merged;replaced=true;break;
            }
            if(!replaced)break;
        }
        return pts;
    }
    public static double width(Polygon p) { return new MinimumDiameter(p).getLength(); }
    public static long mix(long x) { x=(x^(x>>>30))*0xbf58476d1ce4e5b9L; x=(x^(x>>>27))*0x94d049bb133111ebL; return x^(x>>>31); }
    public static long geometryId(Geometry g) {
        Geometry n=g.copy();n.normalize();String text=n.toText();long hash=0xcbf29ce484222325L;
        for(int i=0;i<text.length();i++){hash^=text.charAt(i);hash*=0x100000001b3L;}
        return mix(hash);
    }
}
