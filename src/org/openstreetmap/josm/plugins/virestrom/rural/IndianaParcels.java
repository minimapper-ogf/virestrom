package org.openstreetmap.josm.plugins.virestrom.rural;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Random;
import org.locationtech.jts.geom.*;
import org.locationtech.jts.geom.util.AffineTransformation;
import org.locationtech.jts.geom.util.LineStringExtracter;
import org.locationtech.jts.operation.distance.DistanceOp;
import org.locationtech.jts.operation.overlay.snap.GeometrySnapper;
import org.locationtech.jts.operation.overlayng.OverlayNG;
import org.locationtech.jts.precision.GeometryPrecisionReducer;

import static org.openstreetmap.josm.plugins.virestrom.rural.RuralGeometry.*;

/** A temporary road-front survey. Only landscape features derived from it are mapped. */
final class IndianaParcels {
    static final double ACRE=4046.8564224;
    private static final PrecisionModel GRID=new PrecisionModel(1000);
    private final AffineTransformation local,world;
    private final Geometry roads,frontage,water;
    private final double frontageReach,areaScale;
    private final List<Geometry> fieldHints=new ArrayList<>();
    private final Random random;
    private final Runnable check;

    static final class Parcel {
        final Polygon shape;
        final List<Parcel> neighbors=new ArrayList<>();
        int holding=-1;
        Parcel(Polygon shape){this.shape=shape;}
    }

    private static final class Edge {
        final Parcel a,b;
        final LineString line;
        Edge(Parcel a,Parcel b,LineString line){this.a=a;this.b=b;this.line=line;}
    }

    static final class Plan {
        final List<Parcel> parcels;
        final List<LineString> holdingEdges;
        final List<Coordinate> junctions;
        Plan(List<Parcel> parcels,List<LineString> holdingEdges,List<Coordinate> junctions){
            this.parcels=parcels;this.holdingEdges=holdingEdges;this.junctions=junctions;
        }
    }

    IndianaParcels(Polygon face,Geometry roads,Geometry water,double roadInset,double angle,Random random,Runnable check){
        this(face,roads,water,roadInset,angle,random,check,80*ACRE);
    }

    IndianaParcels(Polygon face,Geometry roads,Geometry water,double roadInset,double angle,Random random,Runnable check,double targetArea){
        areaScale=targetArea/(80*ACRE);
        Coordinate origin=face.getEnvelopeInternal().centre();
        local=AffineTransformation.translationInstance(-origin.x,-origin.y)
                .compose(AffineTransformation.rotationInstance(-angle));
        world=AffineTransformation.rotationInstance(angle)
                .compose(AffineTransformation.translationInstance(origin.x,origin.y));
        this.roads=local.transform(roads);
        frontageReach=roadInset+5;
        frontage=this.roads.buffer(frontageReach,4);
        this.water=local.transform(water);
        this.random=random;
        this.check=check;
    }

    Plan generate(Geometry ground,List<LineString> farmAccess,Geometry farmyards){
        return generate(ground,farmAccess,farmyards,List.of());
    }

    Plan generate(Geometry ground,List<LineString> farmAccess,Geometry farmyards,List<Geometry> hints){
        fieldHints.clear();
        for(Geometry hint:hints)fieldHints.add(local.transform(hint));
        if(frontage.isEmpty())return new Plan(List.of(),List.of(),List.of());
        List<Parcel> parcels=new ArrayList<>();
        Geometry yards=local.transform(farmyards);
        List<LineString> access=new ArrayList<>();
        for(LineString line:farmAccess)access.add((LineString)local.transform(line));
        for(Polygon block:polygons(GeometryPrecisionReducer.reduce(local.transform(ground),GRID))){
            if(block.getArea()<8*ACRE || !hasFrontage(block))continue;
            List<LineString> blockAccess=new ArrayList<>();
            for(LineString lane:access)if(block.covers(lane.getEndPoint()))blockAccess.add(lane);
            divide(block,blockAccess,yards,parcels,0);
        }

        List<Edge> edges=new ArrayList<>();
        for(int i=0;i<parcels.size();i++){
            check.run();
            Parcel a=parcels.get(i);
            for(int j=i+1;j<parcels.size();j++){
                Parcel b=parcels.get(j);
                if(!a.shape.getEnvelopeInternal().intersects(b.shape.getEnvelopeInternal()))continue;
                Geometry[] snapped=GeometrySnapper.snap(a.shape.getExteriorRing(),b.shape.getExteriorRing(),.005);
                Geometry shared=OverlayNG.overlay(snapped[0],snapped[1],OverlayNG.INTERSECTION,GRID);
                List<LineString> lines=new ArrayList<>();
                LineStringExtracter.getLines(shared,lines);
                if(shared.getLength()<18)continue;
                a.neighbors.add(b);
                b.neighbors.add(a);
                for(LineString line:lines)if(line.getLength()>1)edges.add(new Edge(a,b,line));
            }
        }

        List<Parcel> owners=new ArrayList<>();
        for(LineString lane:access){
            Point house=lane.getEndPoint();
            for(Parcel parcel:parcels)if(parcel.holding<0 && parcel.shape.covers(house)){
                parcel.holding=owners.size();
                owners.add(parcel);
                break;
            }
        }
        // Grow contiguous holdings from head houses, and fill gaps with off-block owners.
        int nextHolding=owners.size();
        for(Parcel head:owners)grow(head,1+(random.nextDouble()<.35?1:0));
        List<Parcel> unassigned=new ArrayList<>(parcels);
        Collections.shuffle(unassigned,random);
        for(Parcel parcel:unassigned)if(parcel.holding<0){
            parcel.holding=nextHolding++;
            grow(parcel,random.nextInt(3));
        }

        List<LineString> boundaries=new ArrayList<>();
        List<Coordinate> junctions=new ArrayList<>();
        for(Edge edge:edges){
            if(edge.a.holding!=edge.b.holding)boundaries.add((LineString)world.transform(edge.line));
            for(Coordinate end:List.of(edge.line.getCoordinateN(0),edge.line.getCoordinateN(edge.line.getNumPoints()-1))){
                Point point=GF.createPoint(end);
                if(frontage.covers(point))continue;
                int meeting=0;
                for(Parcel parcel:parcels){
                    if(parcel.shape.getEnvelopeInternal().distance(new Envelope(end))<.03
                            && parcel.shape.isWithinDistance(point,.03))meeting++;
                    if(meeting==3)break;
                }
                Coordinate corner=world.transform(end,new Coordinate());
                if(meeting>=3 && junctions.stream().noneMatch(p->p.distance(corner)<.1))junctions.add(corner);
            }
        }
        List<Parcel> worldParcels=new ArrayList<>();
        Geometry blockEdge=local.transform(ground.getBoundary());
        for(Parcel parcel:parcels){
            Polygon[] lots=backLots(parcel.shape,access,yards);
            if(lots.length>1){
                Geometry shared=OverlayNG.overlay(lots[0].getExteriorRing(),lots[1].getExteriorRing(),OverlayNG.INTERSECTION,GRID);
                List<LineString> lines=new ArrayList<>();
                LineStringExtracter.getLines(shared,lines);
                for(LineString line:lines)
                    for(Point end:List.of(line.getStartPoint(),line.getEndPoint()))
                        if(!frontage.covers(end) && !blockEdge.isWithinDistance(end,.1))
                            junctions.add(world.transform(end.getCoordinate(),new Coordinate()));
            }
            for(Polygon lot:lots){
                Parcel mapped=new Parcel((Polygon)world.transform(lot));
                mapped.holding=parcel.holding;
                worldParcels.add(mapped);
            }
        }
        return new Plan(worldParcels,boundaries,junctions);
    }

    private void grow(Parcel root,int additions){
        List<Parcel> frontier=new ArrayList<>(root.neighbors);
        double acres=root.shape.getArea()/ACRE;
        for(int i=0;i<additions;i++){
            double capacity=(340*areaScale-acres)*ACRE;
            frontier.removeIf(p->p.holding>=0 || p.shape.getArea()>capacity);
            if(frontier.isEmpty())break;
            Parcel next=Collections.min(frontier,Comparator.comparingDouble(p->p.shape.distance(root.shape)
                    + p.shape.getCentroid().distance(root.shape.getCentroid())));
            next.holding=root.holding;
            acres+=next.shape.getArea()/ACRE;
            for(Parcel neighbor:next.neighbors)if(!frontier.contains(neighbor))frontier.add(neighbor);
        }
    }

    private boolean hasFrontage(Polygon parcel){
        return intersection(parcel.buffer(frontageReach,4),roads).getLength()>=46;
    }

    private void divide(Polygon parcel,List<LineString> access,Geometry yards,List<Parcel> parcels,int depth){
        check.run();
        Envelope bounds=parcel.getEnvelopeInternal();
        double acres=parcel.getArea()/ACRE;
        double minimum=areaScale*(access.size()>1?33:39);
        if(depth<9 && acres>Math.max(minimum*2,areaScale*(access.size()>1?74:96+random.nextDouble()*42))){
            boolean alongWidth=bounds.getWidth()>=bounds.getHeight();
            for(boolean acrossX:new boolean[]{alongWidth,!alongWidth}){
                double low=acrossX?bounds.getMinX():bounds.getMinY();
                double high=acrossX?bounds.getMaxX():bounds.getMaxY();
                double middle=low+(high-low)*(.40+.20*random.nextDouble());
                double homes=houseDivision(access,acrossX,middle,high-low);
                double preferred=preferredCut(parcel,acrossX,low,high,middle);
                for(double at:new double[]{homes,preferred,middle,low+.34*(high-low),low+.66*(high-low)}){
                    if(!Double.isFinite(at) || at<low+45 || at>high-45)continue;
                    Polygon[] children=cut(parcel,acrossX,at,access,yards,minimum,true);
                    if(children==null)continue;
                    for(Polygon child:children){
                        List<LineString> occupied=new ArrayList<>();
                        for(LineString lane:access)if(child.covers(lane.getEndPoint()))occupied.add(lane);
                        divide(child,occupied,yards,parcels,depth+1);
                    }
                    return;
                }
            }
        }
        parcels.add(new Parcel(parcel));
    }

    // Pull the survey toward nearby field edges while retaining frontage and minimum-area checks.
    private double preferredCut(Polygon parcel,boolean acrossX,double low,double high,double middle){
        double span=high-low,best=.30*span,edge=Double.NaN;
        for(Geometry hint:fieldHints){
            if(!hint.intersects(parcel))continue;
            Envelope box=hint.getEnvelopeInternal();
            double start=acrossX?box.getMinX():box.getMinY();
            double end=acrossX?box.getMaxX():box.getMaxY();
            for(double candidate:new double[]{start,end}){
                double distance=Math.abs(candidate-middle);
                if(candidate>low+.22*span && candidate<high-.22*span && distance<best){
                    best=distance;
                    edge=candidate;
                }
            }
        }
        if(!Double.isFinite(edge))return Double.NaN;
        return edge+.12*(middle-edge)+(.5-random.nextDouble())*Math.min(40,.08*span);
    }

    private double houseDivision(List<LineString> access,boolean acrossX,double middle,double span){
        if(access.size()==1){
            Coordinate house=access.get(0).getEndPoint().getCoordinate();
            double side=random.nextBoolean()?1:-1;
            return (acrossX?house.x:house.y)+side*Math.max(65,span*(.14+.18*random.nextDouble()));
        }
        List<Double> fronts=new ArrayList<>();
        for(LineString lane:access)fronts.add(acrossX?lane.getCoordinateN(0).x:lane.getCoordinateN(0).y);
        Collections.sort(fronts);
        double best=Double.NaN,score=Double.POSITIVE_INFINITY;
        for(int i=1;i<fronts.size();i++){
            double gap=fronts.get(i)-fronts.get(i-1);
            if(gap<95)continue;
            double candidate=fronts.get(i-1)+gap*(.28+.44*random.nextDouble());
            double cost=Math.abs(candidate-middle)-.20*gap;
            if(cost<score){score=cost;best=candidate;}
        }
        return best;
    }

    private Polygon[] backLots(Polygon parcel,List<LineString> access,Geometry yards){
        if(parcel.getArea()>=105*areaScale*ACRE && random.nextDouble()<.40){
            Envelope b=parcel.getEnvelopeInternal();
            for(boolean acrossX:new boolean[]{b.getWidth()>=b.getHeight(),b.getWidth()<b.getHeight()}){
                double middle=acrossX?b.centre().x:b.centre().y;
                Polygon[] pair=cut(parcel,acrossX,middle,access,yards,40*areaScale,false);
                if(pair!=null)return pair;
            }
        }
        return new Polygon[]{parcel};
    }

    private Polygon[] cut(Polygon parcel,boolean acrossX,double at,List<LineString> access,Geometry yards,double minimum,boolean bothFrontage){
        Envelope b=parcel.getEnvelopeInternal();
        double low=(acrossX?b.getMinY():b.getMinX())-2;
        double high=(acrossX?b.getMaxY():b.getMaxX())+2;
        List<Coordinate> path=new ArrayList<>();
        Coordinate start=coordinate(acrossX,at,low),end=coordinate(acrossX,at,high);
        path.add(start);
        if(!water.isEmpty()){
            Coordinate bend=waterBend(acrossX,at,low,high);
            if(bend!=null)path.add(bend);
        }
        path.add(end);
        LineString guide=GF.createLineString(path.toArray(new Coordinate[0]));
        for(LineString lane:access)if(guide.isWithinDistance(lane,18))return null;
        if(!yards.isEmpty() && yards.isWithinDistance(guide,6)
                && yards.isWithinDistance(intersection(parcel,guide),6))return null;
        double outside=(acrossX?b.getMinX():b.getMinY())-50;
        path.add(coordinate(acrossX,outside,high));
        path.add(coordinate(acrossX,outside,low));
        path.add(start);
        Polygon half=GF.createPolygon(path.toArray(new Coordinate[0]));
        Geometry left,right;
        try{
            left=OverlayNG.overlay(parcel,half,OverlayNG.INTERSECTION,GRID);
            right=OverlayNG.overlay(parcel,half,OverlayNG.DIFFERENCE,GRID);
        }catch(TopologyException collapsedCut){
            // A cut through a narrow gap beside a homesite can collapse at survey precision.
            return null;
        }
        if(!(left instanceof Polygon) || !(right instanceof Polygon) || left.getArea()<minimum*ACRE
                || right.getArea()<minimum*ACRE || !left.isValid() || !right.isValid())return null;
        boolean leftFront=hasFrontage((Polygon)left),rightFront=hasFrontage((Polygon)right);
        if(bothFrontage?!(leftFront && rightFront):leftFront==rightFront)return null;
        return new Polygon[]{(Polygon)left,(Polygon)right};
    }

    private Coordinate waterBend(boolean acrossX,double at,double low,double high){
        for(double fraction:new double[]{.50,.37,.63,.24,.76}){
            Point sample=GF.createPoint(coordinate(acrossX,at,low+(high-low)*fraction));
            if(!water.isWithinDistance(sample,55))continue;
            Coordinate bank=DistanceOp.nearestPoints(sample,water)[1];
            double cross=acrossX?bank.y:bank.x;
            double shift=(acrossX?bank.x:bank.y)-at;
            if(Math.abs(shift)>8 && cross>low+65 && cross<high-65)
                return coordinate(acrossX,at+Math.max(-43,Math.min(43,shift)),cross);
        }
        return null;
    }

    private static Coordinate coordinate(boolean acrossX,double across,double along){
        return acrossX?new Coordinate(across,along):new Coordinate(along,across);
    }
}
