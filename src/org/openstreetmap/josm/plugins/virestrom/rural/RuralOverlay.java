package org.openstreetmap.josm.plugins.virestrom.rural;

import java.awt.*;
import java.awt.geom.Path2D;
import java.util.*;
import org.locationtech.jts.geom.*;
import org.openstreetmap.josm.data.Bounds;
import org.openstreetmap.josm.data.coor.LatLon;
import org.openstreetmap.josm.gui.MapView;
import org.openstreetmap.josm.gui.layer.MapViewPaintable;
import org.openstreetmap.josm.plugins.virestrom.buildings.*;
import org.openstreetmap.josm.plugins.virestrom.rural.RuralPlan.*;
import org.openstreetmap.josm.plugins.virestrom.rural.RuralSettings.Kind;

/** Temporary map paint only; no layer primitives are added until Apply. */
public final class RuralOverlay implements MapViewPaintable {
    public RuralPlan plan;
    public LocalFrame frame;
    public final Set<String> selected=new HashSet<>();
    public boolean stale;
    boolean showLots;
    public static Color color(Kind kind) {
        switch(kind) {
            case CROP:return new Color(203,185,103);
            case MEADOW:return new Color(134,190,94);
            case ORCHARD:return new Color(92,164,101);
            case WOOD:return new Color(49,113,94);
            case SCREE:return new Color(160,153,142);
            case RESIDENTIAL:return new Color(201,145,129);
            default:return new Color(225,171,50);
        }
    }
    private static Color color(Map<String,String> tags) {
        for(Kind kind:Kind.values())if(tags.equals(kind.tags()))return color(kind);
        float hue=(RuralGeometry.mix(tags.hashCode()) & 0xffff)/65536f;
        return Color.getHSBColor(hue,.43f,.76f);
    }
    @Override public void paint(Graphics2D graphics,MapView view,Bounds bounds) {
        if(plan==null || frame==null) return;
        Graphics2D g=(Graphics2D)graphics.create();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);
            for(Candidate c:plan.candidates()) {
                Path2D path=path(c.geometry,view);Color color=color(c.tags);
                g.setColor(new Color(color.getRed(),color.getGreen(),color.getBlue(),stale?35:c.keep?125:20));g.fill(path);
                g.setColor(selected.contains(c.id)?Color.MAGENTA:c.keep?color.darker():Color.GRAY);
                g.setStroke(c.keep?new BasicStroke(selected.contains(c.id)?3:1.2f):new BasicStroke(1,0,0,10,new float[]{5,5},0));g.draw(path);
                if(!c.keep) {java.awt.Point center=screen(c.geometry.getInteriorPoint().getCoordinate(),view);g.drawString("omitted",center.x,center.y);}
            }
            for(RuralInput.Feature f:plan.input.features) if(f.role==RuralInput.Role.BLOCKED) {
                g.setColor(new Color(190,30,40,55));g.fill(path(f.geometry,view));g.setColor(Color.RED);g.draw(path(f.geometry,view));
            }
            g.setColor(Color.RED);g.setStroke(new BasicStroke(3));
            Geometry diagnostics=plan.input.diagnostics;
            for(int i=0;i<diagnostics.getNumGeometries();i++){
                Coordinate[] cs=diagnostics.getGeometryN(i).getCoordinates();
                if(cs.length>0){java.awt.Point a=screen(cs[0],view),b=screen(cs[cs.length-1],view);g.drawOval(a.x-4,a.y-4,8,8);g.drawOval(b.x-4,b.y-4,8,8);}
                for(int j=1;j<cs.length;j++){java.awt.Point a=screen(cs[j-1],view),b=screen(cs[j],view);g.drawLine(a.x,a.y,b.x,b.y);}
            }
            if(showLots){
                Path2D lots=new Path2D.Double();
                for(Block block:plan.blocks)for(org.locationtech.jts.geom.Polygon lot:block.lotOutlines)
                    lots.append(path(lot,view),false);
                g.setStroke(new BasicStroke(3.5f));
                g.setColor(new Color(255,255,255,stale?105:215));
                g.draw(lots);
                g.setStroke(new BasicStroke(1.65f,BasicStroke.CAP_BUTT,BasicStroke.JOIN_ROUND,10,new float[]{7,4},0));
                g.setColor(new Color(91,44,159,stale?155:255));
                g.draw(lots);
            }
            g.setStroke(new BasicStroke(2,0,0,10,new float[]{8,5},0));g.setColor(stale?Color.RED:new Color(225,125,25));g.draw(path(plan.input.mask,view));
        } finally {g.dispose();}
    }
    private java.awt.Point screen(Coordinate p,MapView view) {Vec2 v=new Vec2(p.x,p.y);return view.getPoint(new LatLon(frame.lat(v),frame.lon(v)));}
    private Path2D path(Geometry geometry,MapView view) {
        Path2D path=new Path2D.Double(Path2D.WIND_EVEN_ODD);
        for(org.locationtech.jts.geom.Polygon p:RuralGeometry.polygons(geometry)) {
            ring(path,p.getExteriorRing(),view);for(int i=0;i<p.getNumInteriorRing();i++) ring(path,p.getInteriorRingN(i),view);
        }
        return path;
    }
    private void ring(Path2D path,LineString ring,MapView view) {
        Coordinate[] cs=ring.getCoordinates();for(int i=0;i+1<cs.length;i++) {java.awt.Point p=screen(cs[i],view);if(i==0) path.moveTo(p.x,p.y);else path.lineTo(p.x,p.y);}path.closePath();
    }
    public Coordinate local(MapView view,int x,int y) {LatLon ll=view.getLatLon(x,y);Vec2 p=frame.toLocal(ll.lat(),ll.lon());return new Coordinate(p.x,p.y);}
    public Candidate hit(Coordinate c) {if(plan==null)return null;org.locationtech.jts.geom.Point p=RuralGeometry.GF.createPoint(c);for(Candidate candidate:plan.candidates()) if(candidate.geometry.covers(p)) return candidate;return null;}
    public Block block(Coordinate c) {if(plan==null)return null;org.locationtech.jts.geom.Point p=RuralGeometry.GF.createPoint(c);for(Block b:plan.blocks) if(b.boundary.covers(p))return b;return null;}
}
