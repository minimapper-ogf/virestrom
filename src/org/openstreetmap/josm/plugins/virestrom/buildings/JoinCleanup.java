package org.openstreetmap.josm.plugins.virestrom.buildings;

import java.util.*;
import org.locationtech.jts.geom.*;

/** Local seam cleanup only; never takes a convex hull or selects a largest component. */
final class JoinCleanup {
    private JoinCleanup(){}
    static Polygon clean(Polygon source,double threshold,double budgetPercent) {
        if(threshold<=0||budgetPercent<=0||source.getNumInteriorRing()>0)return source;
        Polygon result=source;double budget=source.getArea()*budgetPercent/100;
        for(int pass=0;pass<128;pass++) {
            List<Vec2> ring=BuildingPolygon.points(result.getExteriorRing());boolean changed=false;
            for(int i=0;i<ring.size()&&ring.size()>3;i++) {
                int n=ring.size();Vec2 before=ring.get((i+n-1)%n),a=ring.get(i),b=ring.get((i+1)%n),after=ring.get((i+2)%n);
                if(a.dist(b)<threshold) {
                    Vec2 intersection=intersection(before,a,b,after);
                    if(intersection!=null&&Math.max(intersection.dist(a),intersection.dist(b))<=threshold*1.5) {
                        List<Vec2> candidate=new ArrayList<>();
                        for(int k=0;k<n;k++){if(k==i)candidate.add(intersection);else if(k!=(i+1)%n)candidate.add(ring.get(k));}
                        Polygon accepted=accept(candidate,source,budget);
                        if(accepted!=null){result=accepted;changed=true;break;}
                    }
                }
                // Fill a shallow rectangular nick whose endpoints lie on the same substantial wall.
                if(n>4 && a.dist(after)>threshold && Math.max(Geom.pointSeg(b,a,after),Geom.pointSeg(ring.get((i+2)%n),a,after))<=threshold) {
                    Vec2 end=ring.get((i+3)%n);
                    if(Geom.pointSeg(b,a,end)<=threshold && Geom.pointSeg(after,a,end)<=threshold && a.dist(end)>threshold) {
                        Vec2 incoming=a.sub(before).norm(),baseline=end.sub(a).norm();
                        if(Math.abs(incoming.cross(baseline))<1e-7) {
                            List<Vec2> candidate=new ArrayList<>();for(int k=0;k<n;k++)if(k!=(i+1)%n&&k!=(i+2)%n)candidate.add(ring.get(k));
                            Polygon accepted=accept(candidate,source,budget);if(accepted!=null){result=accepted;changed=true;break;}
                        }
                    }
                }
                // A small triangular tooth/recess can be flattened only when both adjoining walls
                // already follow the replacement line. Never turn long orthogonal walls into diagonals.
                Vec2 baseline=b.sub(before).norm();
                Vec2 previous=ring.get((i+n-2)%n);
                if(Geom.pointSeg(a,before,b)<=threshold
                    && Math.abs(before.sub(previous).norm().cross(baseline))<1e-7
                    && Math.abs(after.sub(b).norm().cross(baseline))<1e-7) {
                    List<Vec2> candidate=new ArrayList<>(ring);candidate.remove(i);
                    Polygon accepted=accept(candidate,source,budget);
                    if(accepted!=null){result=accepted;changed=true;break;}
                }
            }
            if(!changed)break;
        }
        return result;
    }
    private static Polygon accept(List<Vec2> points,Polygon original,double budget){
        try {
            Polygon candidate=BuildingPolygon.polygon(points);
            if(candidate.isEmpty()||!candidate.isValid()||candidate.getNumInteriorRing()>0||candidate.getArea()<=0)return null;
            if(candidate.symDifference(original).getArea()>budget+1e-8)return null;
            return candidate;
        }catch(TopologyException|IllegalArgumentException ex){return null;}
    }
    private static Vec2 intersection(Vec2 a,Vec2 b,Vec2 c,Vec2 d){
        Vec2 u=b.sub(a),v=d.sub(c);double cross=u.cross(v);if(Math.abs(cross)<1e-10)return null;
        return a.add(u.mul(c.sub(a).cross(v)/cross));
    }
}
