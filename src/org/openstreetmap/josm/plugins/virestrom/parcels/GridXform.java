package org.openstreetmap.josm.plugins.virestrom.parcels;

import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.util.AffineTransformation;

/** World metres <-> grid space. theta = math angle (counter-clockwise from east) of the grid's x axis. */
public final class GridXform {
    public final double ox, oy, theta;
    private final AffineTransformation fwd, back;

    public GridXform(double ox, double oy, double theta) {
        this.ox = ox; this.oy = oy; this.theta = theta;
        fwd = AffineTransformation.translationInstance(-ox, -oy).rotate(-theta);
        back = AffineTransformation.rotationInstance(theta).translate(ox, oy);
    }
    public Geometry toGrid(Geometry g) { return fwd.transform(g); }
    public Geometry toWorld(Geometry g) { return back.transform(g); }
    public Coordinate toGrid(Coordinate c) { double x = c.x - ox, y = c.y - oy, cs = Math.cos(-theta), sn = Math.sin(-theta); return new Coordinate(x * cs - y * sn, x * sn + y * cs); }
    public Coordinate toWorld(Coordinate c) { double cs = Math.cos(theta), sn = Math.sin(theta); return new Coordinate(ox + c.x * cs - c.y * sn, oy + c.x * sn + c.y * cs); }
    /** compass-style rotation shown to the user: degrees clockwise from north, folded to (-45, 45] */
    public static double toBearingDeg(double theta) {
        double d = -Math.toDegrees(theta); d = ((d + 45) % 90 + 90) % 90 - 45; return d == -45 ? 45 : d;
    }
    public static double fromBearingDeg(double bearing) { return -Math.toRadians(bearing); }
}
