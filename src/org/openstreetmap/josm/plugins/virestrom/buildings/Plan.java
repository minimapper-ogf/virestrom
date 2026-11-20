package org.openstreetmap.josm.plugins.virestrom.buildings;

import java.util.*;

/** Output of the generator: pure geometry in local metres, no JOSM objects. */
public final class Plan {
    public static final class RoadHit {
        public final Object road; public final int seg; public final double t; public final Vec2 pt;
        public RoadHit(Object road, int seg, double t, Vec2 pt) { this.road = road; this.seg = seg; this.t = t; this.pt = pt; }
    }
    public static final class PlanWay {
        public final List<Vec2> pts; public final boolean closed; public final Map<String, String> tags; public final String kind;
        public final Map<Integer, RoadHit> anchors = new HashMap<>();
        PlanWay(String kind, List<Vec2> pts, boolean closed, Map<String, String> tags) { this.kind = kind; this.pts = pts; this.closed = closed; this.tags = tags; }
    }
    public static final class PlanBuilding {
        public final BuildingPolygon polygon;
        public final Map<String, String> tags;
        PlanBuilding(BuildingPolygon p, Map<String, String> tags) { polygon=p; this.tags=new LinkedHashMap<>(tags); }
    }
    public final List<PlanBuilding> polygons = new ArrayList<>();
    public final Map<String,Integer> reasons = new TreeMap<>();
    public int simpleBuildings, compoundBuildings, additions, angledSections, courtyardEligible, courtyardRequested, courtyards, fallbacks, outsidePreferred;
    public boolean cancelled, precise;
    void reason(String text) { if(reasons.size()>=128 && !reasons.containsKey(text))text="Other rejections (report limit reached)";reasons.merge(text, 1, Integer::sum); }
    public String report() {
        StringBuilder s = new StringBuilder(summary()).append("\nSimple: ").append(simpleBuildings).append("; compound: ").append(compoundBuildings)
            .append("; additions: ").append(additions).append("; angled sections: ").append(angledSections)
            .append("\nCourtyard eligible/requested/emitted: ").append(courtyardEligible).append('/').append(courtyardRequested).append('/').append(courtyards)
            .append("; simpler fallbacks: ").append(fallbacks).append("; outside preferred size: ").append(outsidePreferred);
        for (Map.Entry<String,Integer> e : reasons.entrySet()) s.append("\n").append(e.getValue()).append(" × ").append(e.getKey());
        return s.toString();
    }
    void building(BuildingPolygon p, Map<String,String> tags) {
        if (p.holes.isEmpty()) add("building", p.outer, true, tags); else polygons.add(new PlanBuilding(p,tags));
        buildings++;
    }
    public final List<PlanWay> ways = new ArrayList<>();
    public int buildings, driveways, outbuildings, fences, skippedBlocked, skippedNoFit;
    PlanWay add(String kind, List<Vec2> pts, boolean closed, Map<String, String> tags) { PlanWay w = new PlanWay(kind, pts, closed, tags); ways.add(w); return w; }
    public String summary() {
        return (cancelled ? "Cancelled; " : "") + buildings + " buildings (" + compoundBuildings + " compound, " + courtyards + " courtyards, " + fallbacks + " fallbacks, " + outsidePreferred + " size adjustments), " + driveways + " driveways, " + outbuildings + " outbuildings, " + fences + " fence/wall segments"
            + ((skippedBlocked + skippedNoFit) > 0 ? " (skipped " + skippedBlocked + " blocked, " + skippedNoFit + " that did not fit)" : "");
    }
}
