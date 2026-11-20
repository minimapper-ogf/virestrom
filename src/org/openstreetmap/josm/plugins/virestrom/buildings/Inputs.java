package org.openstreetmap.josm.plugins.virestrom.buildings;

import java.util.List;

/** Plain input holders so the generator never touches JOSM classes. */
public final class Inputs {
    private Inputs() {}
    public static final class Road { public final Object ref; public final List<Vec2> pts; public Road(Object ref, List<Vec2> pts) { this.ref = ref; this.pts = pts; } }
    public static final class Lot { public final Object ref; public final List<Vec2> ring; public Lot(Object ref, List<Vec2> ring) { this.ref = ref; this.ring = ring; } }
}
