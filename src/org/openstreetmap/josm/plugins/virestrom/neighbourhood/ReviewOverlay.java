package org.openstreetmap.josm.plugins.virestrom.neighbourhood;

import java.awt.*;
import java.awt.geom.Path2D;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;
import org.locationtech.jts.geom.*;
import org.locationtech.jts.geom.Polygon;
import org.locationtech.jts.linearref.LengthIndexedLine;
import org.openstreetmap.josm.data.Bounds;
import org.openstreetmap.josm.data.coor.LatLon;
import org.openstreetmap.josm.gui.MapView;
import org.openstreetmap.josm.plugins.virestrom.buildings.LocalFrame;
import org.openstreetmap.josm.gui.layer.MapViewPaintable;
import org.openstreetmap.josm.plugins.virestrom.neighbourhood.ReviewPlan.*;
import static org.openstreetmap.josm.plugins.virestrom.rural.RuralGeometry.GF;

final class ReviewOverlay implements MapViewPaintable {
    ReviewPlan plan;
    List<Group> visible = List.of();
    List<LatLon> sketch = List.of();
    List<List<LatLon>> brushStrokes = List.of();
    double brushRadius;
    boolean showMask = true;
    LatLon cursor;
    Predicate<Group> kept = g -> false;
    Predicate<Group> rejected = g -> false;
    private List<Group> overview = List.of();
    boolean showGuides;
    Group selected;
    boolean stale;
    String streetKey;

    void refreshOverview() {
        List<Group> result = new ArrayList<>();
        int additional = 0;
        for (Group g : visible) {
            if (g.blocked || rejected.test(g) || g.geometry.isEmpty() || g.key.startsWith("street/")) continue;
            if (g.category == Category.ADDRESS || kept.test(g)
                    || g.category == Category.SITES && g.uses.size() > 0 && !g.informational) result.add(g);
            else if (showGuides && g.category == Category.HEDGES) result.add(g);
            else if (!g.alternative && !g.informational && g.eligible() && additional < 3) {
                result.add(g);
                additional++;
            }
        }
        overview = List.copyOf(result);
    }

    @Override public void paint(Graphics2D graphics, MapView map, Bounds bounds) {
        Graphics2D g = (Graphics2D) graphics.create();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);
            if (!sketch.isEmpty()) {
                g.setColor(Color.CYAN);
                g.setStroke(new BasicStroke(2));
                java.awt.Point previous = null;
                for (LatLon ll : sketch) {
                    java.awt.Point next = map.getPoint(ll);
                    if (previous != null) g.drawLine(previous.x,previous.y,next.x,next.y);
                    g.fillOval(next.x-4,next.y-4,8,8);
                    previous = next;
                }
                if (cursor != null && previous != null) {
                    java.awt.Point next = map.getPoint(cursor);
                    g.drawLine(previous.x,previous.y,next.x,next.y);
                }
            }
            if (brushRadius > 0) paintBrush(g,map);
            if (plan == null || stale) return;
            if (showMask && plan.input.mask != null) {
                g.setColor(new Color(255,186,80));
                dashed(g,2);
                g.draw(path(plan.input.mask,map));
            }
            for (Group group : overview) {
                if (group != selected) paintGroup(g,map,group,false);
            }
            for (StreetNetwork.Street street : plan.streets) {
                if (street.line == null || streetKey != null && !street.key.equals(streetKey)) continue;
                arrow(g,map,street.line,Color.CYAN,street.origin);
                java.awt.Point origin = screen(new LengthIndexedLine(street.line).extractPoint(street.origin),map);
                g.setColor(new Color(20,26,35,225));
                g.fillOval(origin.x-5,origin.y-5,11,11);
                g.setColor(Color.CYAN);
                g.setStroke(new BasicStroke(2));
                g.drawOval(origin.x-4,origin.y-4,9,9);
            }
            if (selected != null && !selected.geometry.isEmpty()) {
                paintGroup(g,map,selected,true);
                if (selected.category == Category.SIDEWALKS || selected.category == Category.PARKING) {
                    if (selected.geometry instanceof LineString) arrow(g,map,(LineString) selected.geometry,Color.WHITE,0);
                }
            }
        } finally { g.dispose(); }
    }

    private void paintBrush(Graphics2D g, MapView map) {
        LatLon reference = cursor != null ? cursor : brushStrokes.isEmpty() ? null : brushStrokes.get(0).get(0);
        if (reference == null) return;
        LocalFrame frame = new LocalFrame(reference.lat(),reference.lon());
        LatLon edge = NeighbourhoodInput.latLon(frame,new Coordinate(brushRadius,0));
        java.awt.Point p = map.getPoint(reference);
        float radius = (float)Math.max(1,p.distance(map.getPoint(edge)));
        g.setStroke(new BasicStroke(radius*2,BasicStroke.CAP_ROUND,BasicStroke.JOIN_ROUND));
        g.setColor(new Color(77,220,197,40));
        for (List<LatLon> stroke : brushStrokes) {
            if (stroke.size() == 1) {
                java.awt.Point centre = map.getPoint(stroke.get(0));
                g.fill(new java.awt.geom.Ellipse2D.Float(centre.x-radius,centre.y-radius,radius*2,radius*2));
                continue;
            }
            Path2D trail = new Path2D.Double();
            boolean first = true;
            for (LatLon point : stroke) {
                java.awt.Point pixel = map.getPoint(point);
                if (first) trail.moveTo(pixel.x,pixel.y); else trail.lineTo(pixel.x,pixel.y);
                first = false;
            }
            g.draw(trail);
        }
        if (cursor != null) {
            g.setStroke(new BasicStroke(1.5f));
            g.setColor(Color.CYAN);
            g.draw(new java.awt.geom.Ellipse2D.Float(p.x-radius,p.y-radius,radius*2,radius*2));
        }
    }

    private void paintGroup(Graphics2D g, MapView map, Group group, boolean highlight) {
        boolean active = kept.test(group);
        boolean gardens = group.category == Category.HEDGES;
        boolean guidesVisible = gardens && (highlight || showGuides);
        if (guidesVisible) {
            dashed(g,highlight ? 1.3f : .8f);
            g.setColor(new Color(190,221,191,highlight ? 145 : 65));
            g.draw(path(group.geometry,map));
            for (Output output : group.outputs) if (output.tags.isEmpty()) g.draw(path(output.geometry,map));
        }
        if (gardens && !highlight && !active) return;
        Color color = highlight ? Color.WHITE : group.blocked ? new Color(250,120,120)
                : group.category == Category.SITES || group.category == Category.INSTITUTIONS ? new Color(246,192,81)
                : group.category == Category.ADDRESS ? new Color(122,230,248) : new Color(117,230,166);
        if (group.category == Category.ADDRESS && group.number != null) {
            java.awt.Point p = screen(group.geometry.getInteriorPoint().getCoordinate(),map);
            String label = group.number;
            int width = g.getFontMetrics().stringWidth(label) + 8;
            g.setColor(new Color(20,26,35,225));
            g.fillRoundRect(p.x-width/2,p.y-9,width,17,7,7);
            g.setColor(color);
            if (highlight) g.drawRoundRect(p.x-width/2,p.y-9,width,17,7,7);
            g.drawString(label,p.x-width/2+4,p.y+4);
            if (!highlight) return;
        }
        float width = highlight ? 3.4f : active ? 2.3f : 1.4f;
        if (active && !group.blocked) g.setStroke(new BasicStroke(width)); else dashed(g,width);
        Path2D outline = path(group.geometry,map);
        if (group.geometry.getDimension() == 2) {
            g.setColor(new Color(color.getRed(),color.getGreen(),color.getBlue(),highlight ? 64 : 26));
            g.fill(outline);
        }
        g.setColor(color);
        if (!gardens && (group.category != Category.TREES || highlight)) g.draw(outline);
        for (Output output : group.outputs) {
            if (output.tags.isEmpty()) continue;
            if (output.target != null) {
                if (highlight && output.first >= 0) {
                    g.setColor(new Color(255,196,84));
                    dashed(g,2);
                    g.draw(path(output.geometry,map));
                    handles(g,map,output.geometry);
                }
                continue;
            }
            if (output.geometry instanceof org.locationtech.jts.geom.Point) {
                java.awt.Point p = screen(output.geometry.getCoordinate(),map);
                g.setColor(new Color(19,28,30,230));
                g.fillOval(p.x-5,p.y-5,10,10);
                g.setColor(color);
                g.drawOval(p.x-4,p.y-4,8,8);
            } else {
                g.setColor(color);
                g.draw(path(output.geometry,map));
                if (highlight && output.geometry instanceof LineString) handles(g,map,output.geometry);
            }
            if (highlight) for (Anchor anchor : output.anchors.values()) {
                java.awt.Point p = screen(anchor.location,map);
                g.setColor(Color.ORANGE);
                g.fillRect(p.x-4,p.y-4,9,9);
            }
        }
    }

    private void handles(Graphics2D g, MapView map, Geometry geometry) {
        for (Coordinate c : geometry.getCoordinates()) {
            java.awt.Point p = screen(c,map);
            g.fillOval(p.x-3,p.y-3,7,7);
        }
    }

    private void arrow(Graphics2D g, MapView map, LineString line, Color color, double origin) {
        LengthIndexedLine indexed = new LengthIndexedLine(line);
        double length = line.getLength()-origin;
        for (double fraction : new double[]{.18,.53,.84}) {
            java.awt.Point a = screen(indexed.extractPoint(origin + Math.max(0,length*fraction-length*.08)),map);
            java.awt.Point b = screen(indexed.extractPoint(origin + Math.min(length,length*fraction+length*.08)),map);
            double dx = b.x-a.x, dy = b.y-a.y, l = Math.hypot(dx,dy);
            if (l < 6) continue;
            dx /= l;
            dy /= l;
            g.setStroke(new BasicStroke(4));
            g.setColor(new Color(25,33,38,210));
            g.drawLine(a.x,a.y,b.x,b.y);
            g.setStroke(new BasicStroke(2));
            g.setColor(color);
            g.drawLine(a.x,a.y,b.x,b.y);
            g.drawLine(b.x,b.y,(int)(b.x-9*dx+5*dy),(int)(b.y-9*dy-5*dx));
            g.drawLine(b.x,b.y,(int)(b.x-9*dx-5*dy),(int)(b.y-9*dy+5*dx));
        }
    }

    Group hit(MapView map, int x, int y, boolean roadMenu) {
        if (plan == null || stale) return null;
        Coordinate local = NeighbourhoodInput.local(plan.input.frame,map.getLatLon(x,y));
        double tolerance = local.distance(NeighbourhoodInput.local(plan.input.frame,map.getLatLon(x+11,y)));
        org.locationtech.jts.geom.Point p = GF.createPoint(local);
        Group nearest = null;
        double score = Double.POSITIVE_INFINITY;
        List<Group> candidates = new ArrayList<>(overview);
        if (!roadMenu && !plan.streets.isEmpty()) {
            for (Group group : visible) if (group.key.startsWith("street/") && !group.blocked)
                candidates.add(group);
        }
        if (selected != null && !candidates.contains(selected)) candidates.add(selected);
        for (Group group : candidates) {
            boolean roadside = group.category == Category.SIDEWALKS || group.key.startsWith("parking/") || group.category == Category.TREES;
            if (group.geometry.isEmpty() || roadMenu && !roadside) continue;
            double d;
            if (group != selected && (group.category == Category.TREES || group.category == Category.HEDGES)) {
                d = kept.test(group) ? group.outputs.stream().filter(o -> !o.tags.isEmpty())
                        .mapToDouble(o -> o.geometry.distance(p)).min().orElse(Double.POSITIVE_INFINITY)
                        : Double.POSITIVE_INFINITY;
                if (showGuides && group.category == Category.HEDGES) {
                    d = Math.min(d,group.geometry.distance(p));
                    for (Output out : group.outputs) if (out.tags.isEmpty()) d = Math.min(d,out.geometry.distance(p));
                }
            } else {
                d = group.geometry.distance(p);
                if (group == selected && group.category == Category.HEDGES)
                    for (Output out : group.outputs) d = Math.min(d,out.geometry.distance(p));
            }
            if (roadMenu) for (Output out : group.outputs) if (out.first >= 0) d = Math.min(d, out.geometry.distance(p));
            if (d > tolerance) continue;
            double ranked = d + (group.key.startsWith("street/") ? tolerance * .35 : 0);
            if (ranked < score) { score = ranked; nearest = group; }
        }
        return nearest;
    }

    private java.awt.Point screen(Coordinate point, MapView map) {
        return map.getPoint(NeighbourhoodInput.latLon(plan.input.frame,point));
    }

    private Path2D path(Geometry geometry, MapView map) {
        Path2D path = new Path2D.Double(Path2D.WIND_EVEN_ODD);
        append(path,geometry,map);
        return path;
    }

    private void append(Path2D path, Geometry geometry, MapView map) {
        if (geometry instanceof Polygon) {
            Polygon p = (Polygon) geometry;
            line(path,p.getExteriorRing(),map,true);
            for (int i = 0; i < p.getNumInteriorRing(); i++) line(path,p.getInteriorRingN(i),map,true);
        } else if (geometry instanceof LineString) {
            line(path,(LineString) geometry,map,false);
        } else if (geometry instanceof org.locationtech.jts.geom.Point) {
            java.awt.Point p = screen(geometry.getCoordinate(),map);
            path.append(new java.awt.geom.Ellipse2D.Double(p.x-4,p.y-4,8,8),false);
        } else for (int i = 0; i < geometry.getNumGeometries(); i++) append(path,geometry.getGeometryN(i),map);
    }

    private void line(Path2D path, LineString line, MapView map, boolean closed) {
        boolean first = true;
        for (Coordinate c : line.getCoordinates()) {
            java.awt.Point p = screen(c,map);
            if (first) path.moveTo(p.x,p.y); else path.lineTo(p.x,p.y);
            first = false;
        }
        if (closed && !first) path.closePath();
    }

    private static void dashed(Graphics2D g, float width) {
        g.setStroke(new BasicStroke(width,BasicStroke.CAP_BUTT,BasicStroke.JOIN_ROUND,10,new float[]{6,4},0));
    }
}
