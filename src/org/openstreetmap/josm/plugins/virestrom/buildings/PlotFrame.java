package org.openstreetmap.josm.plugins.virestrom.buildings;

/** Right-handed frame: u along the frontage, v pointing into the lot. Everything is placed in (u,v). */
public final class PlotFrame {
    public final Vec2 o, u, v;
    public PlotFrame(Vec2 origin, Vec2 uDir) { o = origin; u = uDir.norm(); v = u.left(); }
    public Vec2 toLocal(Vec2 w) { Vec2 d = w.sub(o); return new Vec2(d.dot(u), d.dot(v)); }
    public Vec2 toWorld(double a, double b) { return new Vec2(o.x + u.x * a + v.x * b, o.y + u.y * a + v.y * b); }
    public Vec2 toWorld(Vec2 p) { return toWorld(p.x, p.y); }
}
