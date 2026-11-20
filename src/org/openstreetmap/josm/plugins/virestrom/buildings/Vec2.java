package org.openstreetmap.josm.plugins.virestrom.buildings;

/** Immutable 2D vector in local metres (x = east, y = north). */
public final class Vec2 {
    public final double x, y;
    public Vec2(double x, double y) { this.x = x; this.y = y; }
    public Vec2 add(Vec2 o) { return new Vec2(x + o.x, y + o.y); }
    public Vec2 sub(Vec2 o) { return new Vec2(x - o.x, y - o.y); }
    public Vec2 mul(double k) { return new Vec2(x * k, y * k); }
    public double dot(Vec2 o) { return x * o.x + y * o.y; }
    public double cross(Vec2 o) { return x * o.y - y * o.x; }
    public double len() { return Math.hypot(x, y); }
    public double dist(Vec2 o) { return Math.hypot(x - o.x, y - o.y); }
    public Vec2 norm() { double l = len(); return l < 1e-12 ? new Vec2(1, 0) : new Vec2(x / l, y / l); }
    /** Rotate +90 degrees (left normal). */
    public Vec2 left() { return new Vec2(-y, x); }
    public Vec2 rotate(double a) {
        double c = Math.cos(a), s = Math.sin(a);
        return new Vec2(x * c - y * s, x * s + y * c);
    }
    @Override public String toString() { return String.format("(%.2f, %.2f)", x, y); }
}
