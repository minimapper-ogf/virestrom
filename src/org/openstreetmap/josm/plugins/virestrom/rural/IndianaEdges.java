package org.openstreetmap.josm.plugins.virestrom.rural;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.LineString;
import org.locationtech.jts.geom.Envelope;
import org.locationtech.jts.simplify.DouglasPeuckerSimplifier;
import org.locationtech.jts.geom.Polygon;

import static org.openstreetmap.josm.plugins.virestrom.rural.RuralGeometry.GF;
import static org.openstreetmap.josm.plugins.virestrom.rural.RuralGeometry.mix;

/** Seeded, spatially correlated offsets in metres, with the original joins held in place. */
final class IndianaEdges {
    private IndianaEdges() {}

    static double noise(double distance,double spacing,long seed) {
        double position=distance/spacing;
        long index=(long)Math.floor(position);
        double t=position-index;
        double blend=t*t*(3-2*t);
        return sample(seed,index)*(1-blend)+sample(seed,index+1)*blend;
    }

    private static double sample(long seed,long index) {
        return (mix(seed+index*0x9e3779b97f4a7c15L)>>>11)*0x1.0p-52-1;
    }

    static LineString wander(LineString guide,double amplitude,double spacing,long seed) {
        List<Coordinate> detail=new ArrayList<>();
        Coordinate[] points=guide.getCoordinates();
        detail.add(points[0]);
        for(int i=1;i<points.length;i++)
            appendSegment(detail,points[i-1],points[i],amplitude,spacing,mix(seed+i));
        return (LineString)DouglasPeuckerSimplifier.simplify(GF.createLineString(detail.toArray(new Coordinate[0])),.24);
    }

    private static void appendSegment(List<Coordinate> detail,Coordinate a,Coordinate b,double amplitude,double spacing,long seed) {
        double length=a.distance(b);
        if(length==0)return;
        double normalX=(a.y-b.y)/length,normalY=(b.x-a.x)/length;
        int count=(int)Math.ceil(length/(spacing*.48));
        double cap=Math.min(amplitude,length*.075);
        double taper=Math.min(spacing*.8,length*.33);
        for(int i=1;i<count;i++){
            double d=length*i/count, t=d/length;
            double fade=Math.min(1,Math.min(d,length-d)/taper);
            double offset=cap*fade*(.78*noise(d,spacing,seed)+.22*noise(d,spacing*.43,~seed));
            detail.add(new Coordinate(a.x+t*(b.x-a.x)+normalX*offset,a.y+t*(b.y-a.y)+normalY*offset));
        }
        detail.add(b);
    }

    static Polygon woodlot(Polygon outline,double scale,Random random) {
        Coordinate[] ring=outline.getExteriorRing().getCoordinates();
        int count=ring.length-1;
        int skewed=random.nextDouble()<.72?random.nextInt(count):-1;
        Coordinate[] corners=new Coordinate[count];
        for(int i=0;i<count;i++){
            double movement=Math.min(scale*(i==skewed?.16:.055),.21*shorterSide(ring,i));
            corners[i]=new Coordinate(ring[i].x+movement*(2*random.nextDouble()-1),
                    ring[i].y+movement*(2*random.nextDouble()-1));
        }
        int pocket=random.nextInt(count), softCorner=random.nextInt(count), softened=0;
        List<Coordinate> detail=new ArrayList<>();
        for(int i=0;i<count;i++){
            Coordinate a=corners[i],b=corners[(i+1)%count];
            if(i==softCorner)softened=detail.size();
            detail.add(a);
            double length=a.distance(b);
            if(length<18)continue;
            if(i==pocket && length>34){
                double start=.20+.30*random.nextDouble(), depth=Math.min(scale*.095,length*.12);
                detail.add(offset(a,b,start,0));
                detail.add(offset(a,b,start+.09,depth*(random.nextBoolean()?1:-1)));
                detail.add(offset(a,b,start+.25,0));
            }else{
                int samples=length>115?3:length>53?2:1;
                double amplitude=Math.min(scale*.047,length*.082);
                for(int j=1;j<=samples;j++){
                    double position=(j+(random.nextDouble()-.5)*.44)/(samples+1);
                    detail.add(offset(a,b,position,amplitude*(2*random.nextDouble()-1)));
                }
            }
        }
        detail=softenRing(detail,softened,Math.min(10,scale*.085));
        return polygon(detail,outline);
    }

    static Polygon homesiteLot(double left,double right,double depth,Random random){
        double width=right-left;
        double drift=Math.min(18,width*.17);
        double leftRear=left+drift*(random.nextDouble()-.36);
        double rightRear=right-drift*(random.nextDouble()-.36);
        double skew=Math.min(25,depth*.15)*(2*random.nextDouble()-1);
        double turn=Math.min(14,Math.min(width,depth)*.16);
        Coordinate a=new Coordinate(rightRear,depth-skew*.5);
        Coordinate b=new Coordinate(leftRear,depth+skew*.5);
        List<Coordinate> points=new ArrayList<>();
        points.add(new Coordinate(left,-4));
        points.add(new Coordinate(right,-4));
        Coordinate rightFront=points.get(1),leftFront=points.get(0);
        if(random.nextDouble()<.40){
            Coordinate step=new Coordinate(right+drift*.27,depth*(.40+.20*random.nextDouble()));
            points.add(step);
            rightFront=step;
        }
        appendCorner(points,rightFront,a,b,turn);
        appendCorner(points,a,b,leftFront,turn*.67);
        return polygon(points,(Polygon)GF.toGeometry(new Envelope(left,right,-4,depth)));
    }

    static Polygon meadow(Envelope bounds,boolean alongX,boolean positive,Random random){
        Polygon outline=(Polygon)GF.toGeometry(bounds);
        Coordinate[] ring=outline.getExteriorRing().getCoordinates();
        double scale=Math.min(bounds.getWidth(),bounds.getHeight());
        double contact=alongX?(positive?bounds.getMinX():bounds.getMaxX())
                :(positive?bounds.getMinY():bounds.getMaxY());
        Coordinate[] corners=new Coordinate[4];
        for(int i=0;i<corners.length;i++){
            Coordinate p=ring[i];
            double movement=(alongX?p.x:p.y)==contact?0:scale*.15;
            corners[i]=new Coordinate(p.x+movement*(2*random.nextDouble()-1),
                    p.y+movement*(2*random.nextDouble()-1));
        }
        List<Coordinate> detail=new ArrayList<>();
        for(int i=0;i<corners.length;i++){
            double radius=scale*(.10+.14*random.nextDouble());
            appendCorner(detail,corners[(i+3)%4],corners[i],corners[(i+1)%4],radius);
        }
        return polygon(detail,outline);
    }

    static Polygon yard(Polygon outline,Envelope footprint,double sign,double margin,Random random){
        Coordinate[] ring=outline.getExteriorRing().getCoordinates();
        List<Coordinate> detail=new ArrayList<>();
        int corner=-1;
        double backDepth=Double.NEGATIVE_INFINITY;
        for(int i=0;i<ring.length-1;i++){
            Coordinate p=ring[i];
            if(sign*p.y<8){
                detail.add(p);
                continue;
            }
            double movement=Math.min(margin*.36,.24*shorterSide(ring,i));
            detail.add(new Coordinate(p.x+movement*(2*random.nextDouble()-1),
                    p.y+movement*.64*(2*random.nextDouble()-1)));
            if(sign*p.y>backDepth){corner=i;backDepth=sign*p.y;}
        }
        if(corner>=0)detail=softenRing(detail,corner,Math.min(7,margin*.35));
        Polygon shaped=polygon(detail,outline);
        return shaped.covers(GF.toGeometry(footprint))?shaped:outline;
    }

    static LineString gentleCorners(LineString guide,double amount){
        Coordinate[] points=guide.getCoordinates();
        List<Coordinate> detail=new ArrayList<>();
        detail.add(points[0]);
        for(int i=1;i<points.length-1;i++)
            appendCorner(detail,points[i-1],points[i],points[i+1],amount);
        detail.add(points[points.length-1]);
        return GF.createLineString(detail.toArray(new Coordinate[0]));
    }

    private static List<Coordinate> softenRing(List<Coordinate> input,int corner,double amount){
        List<Coordinate> detail=new ArrayList<>();
        for(int i=0;i<input.size();i++){
            if(i==corner)appendCorner(detail,input.get((i+input.size()-1)%input.size()),
                    input.get(i),input.get((i+1)%input.size()),amount);
            else detail.add(input.get(i));
        }
        return detail;
    }

    private static void appendCorner(List<Coordinate> detail,Coordinate previous,Coordinate corner,Coordinate next,double amount){
        double lengthA=corner.distance(previous),lengthB=corner.distance(next);
        if(lengthA==0 || lengthB==0){detail.add(corner);return;}
        double trim=Math.min(amount,.30*Math.min(lengthA,lengthB));
        Coordinate a=offset(corner,previous,trim/lengthA,0),b=offset(corner,next,trim/lengthB,0);
        detail.add(a);
        detail.add(new Coordinate((a.x+2*corner.x+b.x)/4,(a.y+2*corner.y+b.y)/4));
        detail.add(b);
    }

    private static Polygon polygon(List<Coordinate> detail,Polygon fallback){
        detail.add(detail.get(0));
        Polygon patch=GF.createPolygon(detail.toArray(new Coordinate[0]));
        return patch.isValid()?patch:fallback;
    }

    private static double shorterSide(Coordinate[] ring,int index){
        Coordinate previous=ring[(index+ring.length-2)%(ring.length-1)];
        return Math.min(ring[index].distance(previous),ring[index].distance(ring[index+1]));
    }

    private static Coordinate offset(Coordinate a,Coordinate b,double position,double sideways){
        double dx=b.x-a.x,dy=b.y-a.y,length=a.distance(b);
        if(length==0)return a;
        return new Coordinate(a.x+position*dx-sideways*dy/length,a.y+position*dy+sideways*dx/length);
    }
}
