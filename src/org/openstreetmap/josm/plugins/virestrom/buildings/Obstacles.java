package org.openstreetmap.josm.plugins.virestrom.buildings;

import java.util.*;

/** Spatial index of things new buildings must keep away from. */
public final class Obstacles {
    public enum Kind {
        BUILDING, ROAD, PATH, WATER;

        public static Kind forHighway(String highway) {
            return Arrays.asList("footway", "path", "steps", "cycleway", "bridleway", "pedestrian", "corridor")
                    .contains(highway) ? PATH : ROAD;
        }
    }
    static final class Item {
        org.locationtech.jts.geom.Geometry geometry;
        final Kind kind; final List<Vec2> pts; final boolean closed; final int group; final double minX, minY, maxX, maxY; int stamp;
        Item(Kind k, List<Vec2> p, boolean c, int g) {
            kind = k; pts = p; closed = c; group = g;
            if (c && p.size()>=3) geometry=BuildingPolygon.polygon(p);
            else geometry=BuildingPolygon.GF.createLineString(p.stream().map(v -> new org.locationtech.jts.geom.Coordinate(v.x,v.y)).toArray(org.locationtech.jts.geom.Coordinate[]::new));
            if(!geometry.isValid()) geometry=BuildingPolygon.GF.toGeometry(geometry.getEnvelopeInternal());
            double a = 1e18, b = 1e18, c2 = -1e18, d = -1e18;
            for (Vec2 v : p) { a = Math.min(a, v.x); b = Math.min(b, v.y); c2 = Math.max(c2, v.x); d = Math.max(d, v.y); }
            minX = a; minY = b; maxX = c2; maxY = d;
        }
    }
    private static final double CELL = 50;
    private final Map<Long, List<Item>> grid = new HashMap<>();
    private final List<Item> big = new ArrayList<>();
    private final Map<Integer,List<Item>> groupItems=new HashMap<>();
    private int stamp = 0;

    private static long key(int cx, int cy) { return ((long) cx << 32) ^ (cy & 0xffffffffL); }

    public void add(Kind kind, List<Vec2> pts, boolean closed, int group) {
        if (pts.size() < 2) return;
        Item it = new Item(kind, pts, closed, group);
        index(it);
    }
    public void add(BuildingPolygon polygon,int group) {
        Item it=new Item(Kind.BUILDING,polygon.outer,true,group);it.geometry=polygon.geometry();index(it);
    }
    private void index(Item it) {
        if(it.group>0)groupItems.computeIfAbsent(it.group,k -> new ArrayList<>()).add(it);
        int x0 = (int) Math.floor(it.minX / CELL), x1 = (int) Math.floor(it.maxX / CELL), y0 = (int) Math.floor(it.minY / CELL), y1 = (int) Math.floor(it.maxY / CELL);
        if ((long) (x1 - x0 + 1) * (y1 - y0 + 1) > 400) { big.add(it); return; }
        for (int x = x0; x <= x1; x++) for (int y = y0; y <= y1; y++) grid.computeIfAbsent(key(x, y), k -> new ArrayList<>()).add(it);
    }

    /** clearance per kind: [building, road, path, water]. Items of ignoreGroup (>0) are skipped. */
    public boolean blocked(List<Vec2> shape, boolean closed, int ignoreGroup, double[] clr, boolean buildingsOnly) {
        double m = Math.max(Math.max(clr[0], clr[1]), Math.max(clr[2], clr[3]));
        double minX = 1e18, minY = 1e18, maxX = -1e18, maxY = -1e18;
        for (Vec2 v : shape) { minX = Math.min(minX, v.x); minY = Math.min(minY, v.y); maxX = Math.max(maxX, v.x); maxY = Math.max(maxY, v.y); }
        minX -= m; minY -= m; maxX += m; maxY += m;
        stamp++;
        List<Item> cand = new ArrayList<>(big);
        for (int x = (int) Math.floor(minX / CELL); x <= (int) Math.floor(maxX / CELL); x++)
            for (int y = (int) Math.floor(minY / CELL); y <= (int) Math.floor(maxY / CELL); y++) {
                List<Item> l = grid.get(key(x, y)); if (l != null) cand.addAll(l);
            }
        for (Item it : cand) {
            if (it.stamp == stamp) continue; it.stamp = stamp;
            if (it.group != 0 && it.group == ignoreGroup) continue;
            if (buildingsOnly && it.kind != Kind.BUILDING) continue;
            double c = clr[it.kind.ordinal()];
            if (it.maxX < minX || it.minX > maxX || it.maxY < minY || it.minY > maxY) continue;
            if (c<0) continue;
            org.locationtech.jts.geom.Geometry g=closed?BuildingPolygon.polygon(shape):BuildingPolygon.GF.createLineString(shape.stream().map(v -> new org.locationtech.jts.geom.Coordinate(v.x,v.y)).toArray(org.locationtech.jts.geom.Coordinate[]::new));
            if (it.geometry.isValid() && g.isValid() && (g.distance(it.geometry)<c || (c==0 && g.intersects(it.geometry)))) return true;
        }
        return false;
    }
    boolean blockedByGroup(org.locationtech.jts.geom.Geometry route,int group,List<Vec2> own) {
        for(Item it:groupItems.getOrDefault(group,Collections.emptyList()))
            if(it.kind==Kind.BUILDING && it.pts!=own && route.intersects(it.geometry))return true;
        return false;
    }

    public boolean blocked(BuildingPolygon polygon,int group,double[] clearance) {
        org.locationtech.jts.geom.Geometry g=polygon.geometry();
        double margin=Arrays.stream(clearance).max().orElse(0);
        org.locationtech.jts.geom.Envelope e=new org.locationtech.jts.geom.Envelope(g.getEnvelopeInternal());e.expandBy(margin);
        Set<Item> candidates=Collections.newSetFromMap(new IdentityHashMap<>());candidates.addAll(big);
        for(int x=(int)Math.floor(e.getMinX()/CELL);x<=(int)Math.floor(e.getMaxX()/CELL);x++)
            for(int y=(int)Math.floor(e.getMinY()/CELL);y<=(int)Math.floor(e.getMaxY()/CELL);y++) {
                List<Item> items=grid.get(key(x,y));if(items!=null)candidates.addAll(items);
            }
        for(Item it:candidates) {
            if(!it.geometry.isValid()) continue;
            if(group>0 && it.group==group) {
                if(g.intersection(it.geometry).getArea()>1e-6) return true;
            } else {
                double c=clearance[it.kind.ordinal()];if(c<0)continue;
                if(g.distance(it.geometry)<c || (c==0 && g.intersection(it.geometry).getArea()>1e-6)) return true;
            }
        }
        return false;
    }

}
