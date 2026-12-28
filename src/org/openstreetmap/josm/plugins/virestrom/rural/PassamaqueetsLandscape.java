package org.openstreetmap.josm.plugins.virestrom.rural;

import java.util.*;
import org.locationtech.jts.geom.*;
import org.locationtech.jts.geom.util.AffineTransformation;
import org.locationtech.jts.geom.util.LineStringExtracter;
import org.locationtech.jts.linearref.LengthIndexedLine;
import org.locationtech.jts.operation.distance.DistanceOp;
import org.openstreetmap.josm.plugins.virestrom.rural.RuralInput.*;
import org.openstreetmap.josm.plugins.virestrom.rural.RuralPlan.*;
import static org.openstreetmap.josm.plugins.virestrom.rural.RuralGeometry.*;

/** Final land-cover edits, after smoothing, so the openings and narrow strips keep their shape. */
final class PassamaqueetsLandscape {
    private final RuralInput input;
    private final RuralSettings settings;
    private final long seed;
    private final Runnable check;

    PassamaqueetsLandscape(RuralInput input,RuralSettings settings,long seed,Runnable check){
        this.input=input;
        this.settings=settings;
        this.seed=seed;
        this.check=check;
    }

    void finish(Block block,List<LineString> divisions){
        List<Feature> homes=new ArrayList<>(), roads=new ArrayList<>();
        List<Geometry> barriers=new ArrayList<>();
        for(Feature f:input.near(block.boundary,180)){
            if(f.role==Role.BUILDING)homes.add(f);
            if((f.role==Role.ROAD || f.role==Role.DRIVE) && !f.area() && RoadBlocks.surface(f.tags)
                    && !Set.of("footway","path","steps","cycleway","bridleway","motorway","trunk")
                            .contains(f.tags.getOrDefault("highway","")))roads.add(f);
            if(f.role==Role.WATER || f.role==Role.WATERWAY || f.role==Role.BLOCKED || f.role==Role.FOREST)
                barriers.add(f.geometry);
        }
        List<Geometry> clearings=new ArrayList<>();
        if(settings.pass.maxOpening>0)for(Feature home:homes){
            check.run();
            if(!block.boundary.covers(home.geometry.getInteriorPoint()) || !IndianaLandscape.isHome(home,homes))continue;
            Random random=new Random(seed^geometryId(home.geometry));
            double area=settings.pass.minOpening+random.nextDouble()*(settings.pass.maxOpening-settings.pass.minOpening);
            clearings.add(opening(home.geometry,area,random));
        }
        Geometry open=areal(intersection(block.boundary,union(clearings)));
        List<Geometry> paths=new ArrayList<>();
        for(Polygon clearing:polygons(open)){
            check.run();
            Geometry path=access(clearing,roads,barriers,block.boundary);
            if(!path.isEmpty())paths.add(path);
        }
        if(clearings.isEmpty() && divisions.isEmpty())return;
        Geometry woodCuts=union(List.of(open,union(paths)));
        List<Candidate> result=new ArrayList<>();
        for(Candidate c:block.candidates){
            check.run();
            boolean wood="wood".equals(c.tags.get("natural")) || "forest".equals(c.tags.get("landuse"));
            Geometry cuts=wood?woodCuts:open;
            Geometry land=cuts.isEmpty()?c.geometry:areal(difference(c.geometry,cuts));
            if(!divisions.isEmpty() && "farmland".equals(c.tags.get("landuse"))){
                Geometry strips=rows(land,divisions,woodCuts);
                if(!strips.isEmpty()){
                    land=areal(difference(land,strips));
                    add(result,block.id,RuralSettings.Kind.WOOD.tags(),strips,"Field tree row");
                }
            }
            add(result,block.id,c.tags,land,c.provenance);
        }
        block.candidates.clear();
        block.candidates.addAll(result);
    }

    private static void add(List<Candidate> out,long id,Map<String,String> tags,Geometry shape,String reason){
        for(Polygon p:polygons(shape))
            out.add(new Candidate(Long.toHexString(id)+"/"+out.size(),id,tags,p,reason));
    }

    // Smooth radial variations avoid both rectangular yards and identical circular clearings.
    static Geometry opening(Geometry house,double area,Random random){
        Coordinate center=house.getCentroid().getCoordinate();
        double phase=random.nextDouble()*Math.PI*2, bend=random.nextDouble()*Math.PI*2;
        Coordinate[] ring=new Coordinate[33];
        for(int i=0;i<32;i++){
            double a=i*Math.PI/16;
            double r=1+.16*Math.sin(2*a+phase)+.10*Math.cos(3*a+bend)+.055*Math.sin(5*a-phase);
            ring[i]=new Coordinate(r*Math.cos(a),r*Math.sin(a));
        }
        ring[32]=ring[0];
        Polygon unit=GF.createPolygon(ring);
        double scale=Math.sqrt(area/unit.getArea());
        Geometry shape=new AffineTransformation(scale,0,center.x,0,scale,center.y).transform(unit);
        if(shape.covers(house))return shape;
        // Fit very small targets or elongated homes with a rounded offset instead.
        if(area<=house.getArea())return house;
        double low=0,high=Math.sqrt(area);
        for(int i=0;i<22;i++){
            double radius=(low+high)/2;
            if(house.buffer(radius).getArea()>area)high=radius;
            else low=radius;
        }
        return house.buffer(low);
    }

    private Geometry access(Polygon clearing,List<Feature> roads,List<Geometry> barriers,Polygon boundary){
        List<Feature> nearby=new ArrayList<>();
        for(Feature road:roads){
            if(clearing.isWithinDistance(road.geometry,RuralEngine.corridorWidth(road,settings)))return empty();
            nearby.add(road);
        }
        nearby.sort(Comparator.comparingDouble(r->r.geometry.distance(clearing)));
        Random random=new Random(seed^geometryId(clearing));
        for(Feature road:nearby){
            check.run();
            Coordinate[] ends=DistanceOp.nearestPoints(clearing,road.geometry);
            double length=ends[0].distance(ends[1]);
            double dx=(ends[1].x-ends[0].x)/length,dy=(ends[1].y-ends[0].y)/length;
            double amplitude=Math.min(9,length*.085)*(random.nextBoolean()?1:-1);
            int n=Math.max(6,(int)Math.ceil(length/10));
            Coordinate[] points=new Coordinate[n+1];
            for(int i=0;i<=n;i++){
                double t=(double)i/n;
                double drift=amplitude*Math.sin(Math.PI*t)*Math.sin(2*Math.PI*t+.7);
                points[i]=new Coordinate(ends[0].x+dx*length*t-dy*drift,ends[0].y+dy*length*t+dx*drift);
            }
            LineString route=GF.createLineString(points);
            double inset=RuralEngine.corridorWidth(road,settings);
            if(!boundary.buffer(inset+.01).covers(route))continue;
            Geometry path=route.buffer(2.6+random.nextDouble(),4);
            if(barriers.stream().noneMatch(path::intersects))return path;
        }
        return empty();
    }

    private Geometry rows(Geometry land,List<LineString> divisions,Geometry woodCuts){
        if(land.isEmpty())return empty();
        Geometry interior=(woodCuts.isEmpty()?land:difference(land,woodCuts)).buffer(-5,3);
        if(interior.isEmpty())return empty();
        List<Geometry> strips=new ArrayList<>();
        for(LineString division:divisions){
            check.run();
            if(!division.getEnvelopeInternal().intersects(interior.getEnvelopeInternal()))continue;
            Random random=new Random(seed^geometryId(division));
            if(random.nextDouble()*100>=settings.pass.treeRows)continue;
            List<LineString> parts=new ArrayList<>();
            LineStringExtracter.getLines(intersection(interior,division),parts);
            for(LineString part:parts){
                double length=part.getLength();
                if(length<32)continue;
                double trim=Math.min(12,length*.12);
                Geometry line=new LengthIndexedLine(part).extractLine(trim,length-trim);
                Geometry strip=line.buffer(1.8+random.nextDouble()*1.7,3);
                if(land.contains(strip) && strips.stream().noneMatch(other->other.isWithinDistance(strip,3)))
                    strips.add(strip);
            }
        }
        return union(strips);
    }
}
