package org.openstreetmap.josm.plugins.virestrom.rural;

import java.util.*;
import org.locationtech.jts.algorithm.Orientation;
import org.locationtech.jts.geom.*;
import org.locationtech.jts.geom.util.AffineTransformation;
import org.locationtech.jts.algorithm.Distance;
import org.locationtech.jts.simplify.DouglasPeuckerSimplifier;

import static org.openstreetmap.josm.plugins.virestrom.rural.RuralGeometry.*;

/** Small grassy turning aprons and occasional meadow extensions beside woodlots. */
final class IndianaWoodMeadow {
    private IndianaWoodMeadow(){}

    static Geometry create(Geometry groves,Geometry farmland,long seed,Runnable check){
        List<Geometry> patches=new ArrayList<>();
        for(Polygon grove:polygons(groves)){
            check.run();
            Random random=new Random(mix(geometryId(grove)^seed));
            Coordinate[] ring=grove.getExteriorRing().getCoordinates();
            List<Geometry> bays=turningBays(grove,farmland);
            patches.addAll(bays);
            boolean ccw=Orientation.isCCW(ring);
            if(random.nextDouble()<.23){
                Polygon extension=extension(ring,ccw,random);
                if(extension!=null){
                    for(Polygon patch:polygons(intersection(farmland,extension)))
                        if(patch.getArea()>.54*extension.getArea() && patch.isWithinDistance(grove,.3)
                                && bays.stream().noneMatch(bay->bay.isWithinDistance(patch,5)))
                            patches.add(patch);
                }
            }
        }
        return union(patches);
    }

    static List<Geometry> turningBays(Polygon grove,Geometry farmland){
        Coordinate[] ring=grove.getExteriorRing().getCoordinates();
        double tolerance=Math.min(3.5,Math.sqrt(grove.getArea())*.025);
        LineString guide=(LineString)DouglasPeuckerSimplifier.simplify(grove.getExteriorRing(),tolerance);
        Geometry hull=guide.convexHull();
        if(!(hull instanceof Polygon))return List.of();
        Set<Coordinate> lips=new HashSet<>(Arrays.asList(hull.getCoordinates()));
        Coordinate[] guiding=guide.getCoordinates();
        Map<Coordinate,Integer> index=new HashMap<>();
        for(int i=0;i<guiding.length-1;i++)index.put(guiding[i],i);
        List<Integer> anchors=new ArrayList<>();
        int size=ring.length-1;
        for(int i=0;i<size;i++)if(lips.contains(ring[i]) && index.containsKey(ring[i]))anchors.add(i);
        List<Geometry> bays=new ArrayList<>();
        for(int i=0;i<anchors.size();i++){
            int first=anchors.get(i),last=anchors.get((i+1)%anchors.size());
            Coordinate a=ring[first],b=ring[last];
            double mouth=a.distance(b);
            if(mouth<18 || mouth>210)continue;
            List<Coordinate> recess=new ArrayList<>();
            double depth=0;
            for(int j=(first+1)%size;j!=last;j=(j+1)%size){
                depth=Math.max(depth,Distance.pointToSegment(ring[j],a,b));
                recess.add(ring[j]);
            }
            if(depth<Math.max(5.5,.095*mouth))continue;
            int ia=index.get(a),ib=index.get(b),n=guiding.length-1;
            Coordinate before=guiding[(ia+n-1)%n],after=guiding[(ib+1)%n];
            Geometry sweep=sweep(a,b,before,after,recess);
            if(sweep.isEmpty())continue;
            Geometry gap=areal(difference(sweep,grove));
            if(gap.getArea()<75 || gap.getArea()>grove.getArea()*.65)continue;
            List<Polygon> pieces=polygons(intersection(farmland,gap));
            if(pieces.size()==1 && pieces.get(0).getArea()>.92*gap.getArea())bays.add(pieces.get(0));
        }
        bays.sort(Comparator.comparingDouble(Geometry::getArea).reversed());
        return bays.subList(0,Math.min(bays.size(),grove.getArea()>13_000?2:1));
    }

    private static Geometry sweep(Coordinate a,Coordinate b,Coordinate before,Coordinate after,List<Coordinate> recess){
        double mouth=a.distance(b),lengthA=a.distance(before),lengthB=b.distance(after);
        if(lengthA==0 || lengthB==0)return empty();
        double ux=(a.x-before.x)/lengthA,uy=(a.y-before.y)/lengthA;
        double vx=(after.x-b.x)/lengthB,vy=(after.y-b.y)/lengthB;
        double dx=(b.x-a.x)/mouth,dy=(b.y-a.y)/mouth;
        if(ux*dx+uy*dy<-.10 || vx*dx+vy*dy<-.10)return empty();
        // The control points extend the two field edges so the new edge meets them tangentially.
        double tangent=mouth*.42;
        Coordinate c1=new Coordinate(a.x+ux*tangent,a.y+uy*tangent);
        Coordinate c2=new Coordinate(b.x-vx*tangent,b.y-vy*tangent);
        List<Coordinate> outline=new ArrayList<>();
        for(int i=0;i<=10;i++){
            double t=i/10.0,u=1-t;
            outline.add(new Coordinate(u*u*u*a.x+3*u*u*t*c1.x+3*u*t*t*c2.x+t*t*t*b.x,
                    u*u*u*a.y+3*u*u*t*c1.y+3*u*t*t*c2.y+t*t*t*b.y));
        }
        for(int i=recess.size()-1;i>=0;i--)outline.add(recess.get(i));
        outline.add(a);
        Polygon meadow=GF.createPolygon(outline.toArray(new Coordinate[0]));
        return meadow.isValid()?meadow:empty();
    }

    private static Polygon extension(Coordinate[] ring,boolean ccw,Random random){
        List<Integer> sides=new ArrayList<>();
        for(int i=1;i<ring.length;i++)if(ring[i-1].distance(ring[i])>=24)sides.add(i);
        if(sides.isEmpty())return null;
        int i=sides.get(random.nextInt(sides.size()));
        Coordinate a=ring[i-1],b=ring[i];
        // Rotate the local positive-y side away from the grove.
        if(ccw){Coordinate swap=a;a=b;b=swap;}
        double length=a.distance(b),angle=Math.atan2(b.y-a.y,b.x-a.x);
        double width=Math.min(65,length*(.76+.40*random.nextDouble()));
        double depth=16+random.nextDouble()*23;
        Coordinate middle=pointAlong(a,b,.40+.20*random.nextDouble());
        Polygon shape=IndianaEdges.meadow(new Envelope(-width/2,width/2,-4,depth),false,true,random);
        return (Polygon)AffineTransformation.rotationInstance(angle)
                .compose(AffineTransformation.translationInstance(middle.x,middle.y)).transform(shape);
    }

    private static Coordinate pointAlong(Coordinate a,Coordinate b,double fraction){
        return new Coordinate(a.x+(b.x-a.x)*fraction,a.y+(b.y-a.y)*fraction);
    }
}
