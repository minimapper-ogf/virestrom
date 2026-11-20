package org.openstreetmap.josm.plugins.virestrom.buildings;

import java.util.*;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.Polygon;
import org.locationtech.jts.geom.TopologyException;
import org.locationtech.jts.geom.prep.PreparedGeometry;
import org.locationtech.jts.geom.prep.PreparedGeometryFactory;
import org.locationtech.jts.operation.buffer.BufferParameters;
import org.locationtech.jts.operation.overlayng.OverlayNGRobust;

/**
 * Procedural building generator. Works entirely in local metres. Every building, driveway and shed is
 * laid out in a PlotFrame (u along the street, v into the lot). Compound sections can turn independently
 * while fitting and setbacks retain the actual frontage frame.
 */
public final class Generator {

    public static final class Options {
        public boolean roadMode = true;
        public String side = "Both";            // Both / Left / Right
        public String lotFront = "Nearest road"; // Nearest road / Longest edge / Random edge
        public int attach = 0, drive = 0, outbuilding = 0, fence = 0; // 0 = style, 1 = never, 2 = always (attach: 1 detached, 2 attached)
        public double sizeScale = 1.0;
        public long seed = System.nanoTime();
        public java.util.function.BooleanSupplier cancelled = () -> Thread.currentThread().isInterrupted();
    }

    private interface Region { boolean contains(List<Vec2> pts, double margin); double rearLimit(double u); }

    private static final class Unit {
        List<Vec2> frame, world; double u0, u1, v0, v1; boolean attL, attR; int gid, index;
    }
    private static final class Ctx {
        PlotFrame fr; Region region; double vLine, uLo, uHi;
    }

    private final HouseStyle st; private final Options opt; private final Random rnd; private final Obstacles obs;
    private final List<Inputs.Road> frontRoads, connectRoads;
    private final Plan plan = new Plan();
    private final double[] clr;
    private final Map<String, String> bTags, drvTags, accTags, fenceTags;
    private final int[][] groups;
    private int nextGid = 1, candidates;
    private boolean rowCorner;
    private PreparedGeometry placementArea;

    public Generator(HouseStyle st, Options opt, Obstacles obs, List<Inputs.Road> frontRoads, List<Inputs.Road> connectRoads) {
        this.st = st; this.opt = opt; this.obs = obs; this.frontRoads = frontRoads; this.connectRoads = connectRoads;
        st.validate();
        plan.precise=st.compound();
        this.rnd = new Random(opt.seed);
        double road = opt.roadMode ? Math.max(1.0, st.num("road.rowOffset") - 0.2) : 1.0;
        this.clr = new double[]{st.num("clr.building"), road, 1.0, 2.0};
        bTags = HouseStyle.parseTags(st.str("tag.building")); drvTags = HouseStyle.parseTags(st.str("drv.tags"));
        accTags = HouseStyle.parseTags(st.str("acc.tags")); fenceTags = HouseStyle.parseTags(st.str("fence.tags"));
        groups = st.groupTable();
    }

    private boolean stop() {
        if(opt.cancelled.getAsBoolean()) {plan.cancelled=true;return true;}
        if(candidates>=st.num("search.buildings")) {plan.reason("search: per-run building candidate limit reached");return true;}
        return false;
    }

    // ------------------------------------------------------------------ sampling helpers
    private double lerp(double a, double b) { if (b < a) { double t = a; a = b; b = t; } return a + rnd.nextDouble() * (b - a); }

    private int sampleGroup() {
        if (opt.attach == 1) return 1;
        int total = 0;
        for (int[] g : groups) if (opt.attach != 2 || g[0] >= 2) total += g[1];
        if (total == 0) return 2 + rnd.nextInt(5);
        int r = rnd.nextInt(total);
        for (int[] g : groups) { if (opt.attach == 2 && g[0] < 2) continue; if ((r -= g[1]) < 0) return g[0]; }
        return 1;
    }
    private boolean attachmentActive() {
        if (opt.attach == 1) return false; if (opt.attach == 2) return true;
        for (int[] g : groups) if (g[0] >= 2) return true; return false;
    }
    private HouseStyle.Form pickForm() {
        double tot = 0; for (HouseStyle.Form f : st.forms) if (f.enabled) tot += f.weight;
        if (tot <= 0) return null;
        double r = rnd.nextDouble() * tot;
        for (HouseStyle.Form f : st.forms) if (f.enabled && (r -= f.weight) < 0) return f;
        return st.forms.get(0);
    }
    /** [width, depth] of one unit. */
    private double[] dims(HouseStyle.Form f) {
        double sample = st.compound() && st.str("area.distribution").equals("Triangular") ? (rnd.nextDouble()+rnd.nextDouble())/2 : rnd.nextDouble();
        double lower=st.num("fp.areaMin"),upper=st.num("fp.areaMax");
        if(st.compound()){double[] limits=st.areaBounds(1);lower=Math.max(lower,limits[0]);upper=Math.min(upper,limits[1]);}
        double area = (lower + sample*(upper-lower)) * (st.compound()?1:f.areaScale) * opt.sizeScale;
        if(!Double.isFinite(area)||area<=0)throw new IllegalArgumentException("Area and size scale produce a non-finite or zero footprint area");
        double w = Math.sqrt(area / lerp(f.ratioMin, f.ratioMax)), d = area / w;
        double mw = st.num("fp.maxWidth"), md = st.num("fp.maxDepth");
        if (mw > 0 && w > mw) { w = mw; d = area / w; }
        if (md > 0 && d > md) { d = md; if (st.compound()) w=area/d; }
        if(!Double.isFinite(w)||!Double.isFinite(d)||Math.min(w,d)<st.num("valid.epsilon"))
            throw new IllegalArgumentException("Footprint dimensions fall outside numerical stability limits; check area, ratios and caps");
        return new double[]{w, d, area};
    }
    private boolean chance(double pct) { return rnd.nextDouble() * 100 < pct; }

    // ------------------------------------------------------------------ ROAD MODE
    /** Use the standard street placement, limiting its output to the selected outlines. */
    public Plan runRoadsInAreas(List<Inputs.Road> roads, List<Inputs.Lot> areas) {
        List<Geometry> boundaries = new ArrayList<>();
        for (Inputs.Lot area : areas) {
            if (stop()) return plan;
            List<Vec2> ring = Geom.clean(area.ring, 0.02);
            if (ring.size() >= 3) {
                Polygon polygon = BuildingPolygon.polygon(ring);
                if (polygon.isValid() && polygon.getArea() >= 4) {
                    boundaries.add(polygon);
                    continue;
                }
            }
            plan.skippedNoFit++;
            plan.reason("street placement: invalid or undersized area outline");
        }
        if (boundaries.isEmpty()) return plan;
        placementArea = PreparedGeometryFactory.prepare(OverlayNGRobust.union(boundaries));
        try {
            return runRoads(roads);
        } finally {
            placementArea = null;
        }
    }

    public Plan runRoads(List<Inputs.Road> roads) {
        for (Inputs.Road rd : roads) {
            if (rd.pts.size() < 2) continue;
            double[] cum = new double[rd.pts.size()];
            for (int i = 1; i < cum.length; i++) cum[i] = cum[i - 1] + rd.pts.get(i - 1).dist(rd.pts.get(i));
            double len = cum[cum.length - 1];
            for (int side : new int[]{1, -1}) {
                if (opt.side.equals("Left") && side != 1) continue;
                if (opt.side.equals("Right") && side != -1) continue;
                double gMax = st.num("gap.max"), s = rnd.nextDouble() * gMax, prevGap = s;
                while (s < len) {
                    if (stop()) return plan;
                    HouseStyle.Form f = pickForm(); if (f == null) return plan;
                    double[] dm = dims(f); double w = dm[0], d = dm[1];
                    if (s + w > len) break;
                    int n = Math.max(1, Math.min(sampleGroup(), (int) Math.floor((len - s) / w + 1e-9)));
                    double[] ch;
                    while (true) { ch = chord(rd.pts, cum, s, s + n * w, side); if (n == 1 || ch[3] <= st.num("row.maxBend")) break; n--; plan.reason("row split: road bend exceeds configured tolerance"); }
                    double gap = lerp(st.num("gap.min"), gMax);
                    roadGroup(rd, f, w, d, n, side, ch, gap, prevGap);
                    s += n * w + gap; prevGap = gap;
                }
            }
        }
        return plan;
    }

    private Vec2 pointAt(List<Vec2> pts, double[] cum, double s) {
        for (int i = 0; i + 1 < pts.size(); i++) if (s <= cum[i + 1] || i + 2 == pts.size()) {
            double sl = cum[i + 1] - cum[i], t = sl < 1e-9 ? 0 : Math.max(0, Math.min(1, (s - cum[i]) / sl));
            return pts.get(i).add(pts.get(i + 1).sub(pts.get(i)).mul(t));
        }
        return pts.get(pts.size() - 1);
    }
    /** returns {Ax, Ay, towardLotDeviation, maxAbsDeviation, Bx, By} of the chord between arc positions s0 and s1. */
    private double[] chord(List<Vec2> pts, double[] cum, double s0, double s1, int side) {
        Vec2 a = pointAt(pts, cum, s0), b = pointAt(pts, cum, s1), d = b.sub(a).norm();
        List<Vec2> samples = new ArrayList<>();
        for (double s = s0; s <= s1; s += 3) samples.add(pointAt(pts, cum, s));
        for (int i = 0; i < pts.size(); i++) if (cum[i] > s0 && cum[i] < s1) samples.add(pts.get(i));
        double toward = 0, abs = 0;
        for (Vec2 p : samples) { double c = d.cross(p.sub(a)); toward = Math.max(toward, side * c); abs = Math.max(abs, Math.abs(c)); }
        return new double[]{a.x, a.y, toward, abs, b.x, b.y};
    }

    private void roadGroup(Inputs.Road rd, HouseStyle.Form f, double w, double d, int n, int side, double[] ch, double gap, double prevGap) {
        Vec2 a = new Vec2(ch[0], ch[1]), b = new Vec2(ch[4], ch[5]), dir = b.sub(a).norm();
        PlotFrame fr = side == 1 ? new PlotFrame(a, dir) : new PlotFrame(b, dir.mul(-1));
        double off = st.num("road.rowOffset") + ch[2], fs = lerp(st.num("set.frontMin"), st.num("set.frontMax"));
        double vf = off + fs, span = n * w;
        double uLo = side == 1 ? -prevGap / 2 : -gap / 2, uHi = side == 1 ? span + gap / 2 : span + prevGap / 2;
        double lotDepth = lerp(st.num("lot.depthMin"), st.num("lot.depthMax"));
        Ctx c = new Ctx(); c.fr = fr; c.vLine = off; c.uLo = uLo; c.uHi = uHi;
        c.region = new Region() {
            public boolean contains(List<Vec2> pts, double m) {
                for (Vec2 p : pts) { Vec2 l = fr.toLocal(p); if (l.x < uLo + m || l.x > uHi - m || l.y > off + lotDepth - m) return false; } return true; }
            public double rearLimit(double u) { return off + lotDepth; }
        };
        int gid = nextGid++;
        List<Unit> kept = new ArrayList<>();
        for (int k = 0; k < n; k++) {
            if(stop())return;
            rowCorner=n>1 && (k==0 || k==n-1);
            List<Vec2> rect = Footprints.rect(k * w, vf, (k + 1) * w, vf + d);
            if (n == 1 && !st.compound() && st.num("rot.jitter") > 0) {
                double j = Math.toRadians((rnd.nextDouble() * 2 - 1) * st.num("rot.jitter"));
                rect = Geom.rotateAbout(rect, Geom.centroid(rect), j);
            }
            boolean[] el = n == 1 ? new boolean[]{true, true, true, true} : new boolean[]{true, false, true, false};
            Unit u = tryFootprint(fr, rect, el, f, 0.35 * Math.min(w, d), gid, st.compound() ? Footprints.rect(n==1?uLo:k*w, vf, n==1?uHi:(k+1)*w, off+lotDepth-st.num("set.rearMin")) : null, w*d, n>1);
            if (u == null) continue;
            u.index = k; kept.add(u);
        }
        if(kept.isEmpty())return;
        for (int i = 0; i < kept.size(); i++) {
            Unit u = kept.get(i);
            u.attL = i > 0 && kept.get(i - 1).index == u.index - 1;
            u.attR = i + 1 < kept.size() && kept.get(i + 1).index == u.index + 1;
        }
        List<double[]> gates = new ArrayList<>();
        for (Unit u : kept) {
            Ctx uc = new Ctx(); uc.fr = fr; uc.vLine = off; uc.uLo = u.index == 0 ? uLo : u.index * w; uc.uHi = u.index == n - 1 ? uHi : (u.index + 1) * w;
            final Ctx base = c; final double lo = uc.uLo, hi = uc.uHi;
            uc.region = new Region() {
                public boolean contains(List<Vec2> pts, double m) {
                    for (Vec2 p : pts) { Vec2 l = fr.toLocal(p); if (l.x < lo + m || l.x > hi - m || l.y > off + lotDepth - m) return false; } return true; }
                public double rearLimit(double uu) { return base.region.rearLimit(uu); }
            };
            gates.add(extras(u, uc));
        }
        frontWall(fr, off, uLo, uHi, gates);
    }

    // ------------------------------------------------------------------ footprint validation / emit
    /** Validate a candidate footprint (with and without shape mods) and register it. ring = lot ring in world coords or null. */
    private Unit tryFootprint(PlotFrame fr, List<Vec2> base, boolean[] elig, HouseStyle.Form f, double cap, int gid, List<Vec2> lotRingFrame, double target, boolean attached) {
        if (st.compound()) return tryCompound(fr, base, f, gid, lotRingFrame, target, attached);
        candidates++;
        List<Vec2> shaped = base;
        if (rnd.nextDouble() < f.shapeChance) {
            shaped = Footprints.mods(base, elig, f, cap, rnd);
            if (lotRingFrame != null && shaped != base && !Geom.insideTol(shaped, lotRingFrame, 0.01)) shaped = base;
        }
        boolean blockedSomewhere = false;
        for (List<Vec2> cand : shaped == base ? Collections.singletonList(base) : Arrays.asList(shaped, base)) {
            List<Vec2> world = new ArrayList<>();
            for (Vec2 p : cand) world.add(fr.toWorld(p));
            if (placementArea != null && !placementArea.covers(BuildingPolygon.polygon(world))) continue;
            if (obs.blocked(world, true, gid, clr, false)) { blockedSomewhere = true; continue; }
            Unit u = new Unit(); u.frame = cand; u.world = world; u.gid = gid;
            u.u0 = 1e18; u.u1 = -1e18; u.v0 = 1e18; u.v1 = -1e18;
            for (Vec2 p : cand) { u.u0 = Math.min(u.u0, p.x); u.u1 = Math.max(u.u1, p.x); u.v0 = Math.min(u.v0, p.y); u.v1 = Math.max(u.v1, p.y); }
            obs.add(Obstacles.Kind.BUILDING, world, true, gid);
            plan.add("building", world, true, bTags); plan.buildings++;plan.simpleBuildings++;
            return u;
        }
        if (blockedSomewhere) plan.skippedBlocked++; else plan.skippedNoFit++;
        return null;
    }

    private Unit tryCompound(PlotFrame fr,List<Vec2> base,HouseStyle.Form f,int gid,List<Vec2> envelope,double target,boolean attached) {
        if (placementArea != null) {
            List<Vec2> worldEnvelope = new ArrayList<>();
            for (Vec2 point : envelope) worldEnvelope.add(fr.toWorld(point));
            if (!placementArea.intersects(BuildingPolygon.polygon(worldEnvelope))) return null;
        }
        candidates++;
        double[] allowed=st.areaBounds(opt.sizeScale);
        double min=allowed[0],max=allowed[1];
        double preferredMin=st.num("fp.areaMin")*opt.sizeScale,preferredMax=st.num("fp.areaMax")*opt.sizeScale;
        if(target>=st.num("court.areaMin")) plan.courtyardEligible++;
        boolean court=target>=st.num("court.areaMin") && chance(st.num("court.chance"));
        if(court) plan.courtyardRequested++;
        int attempts=(int)st.num("search.layouts");
        boolean simpler=st.str("area.fit").equals("Simpler");
        double originalTarget=target;boolean collided=false;
        double availableArea=BuildingPolygon.polygon(envelope).getArea();
        for(int attempt=0;attempt<attempts+(simpler?1:0);attempt++) {
            if(opt.cancelled.getAsBoolean()) {plan.cancelled=true;return null;}
            boolean flexible=st.str("area.rangeMode").equals("Target") && attempt>=Math.max(1,attempts*3/4);
            if(flexible) {
                // Try the requested size first, then explore the explicitly allowed flexibility.
                double fitMax=Math.max(min,Math.min(max,availableArea));
                target=rnd.nextDouble()<0.75?lerp(min,Math.max(min,Math.min(preferredMin,fitMax))):lerp(min,fitMax);
            } else if(attempt>0 && st.str("area.fit").equals("Resample")) target=lerp(Math.max(min,preferredMin),Math.min(max,preferredMax));
            CompoundFootprints.Result result=CompoundFootprints.create(st,f,target,base,attached,envelope,rnd,plan,attempt==attempts,court && target>=st.num("court.areaMin"),opt.cancelled,rowCorner);
            if(result==null) continue;
            BuildingPolygon local=result.polygon;
            double area=local.area();
            if(area<min-1e-6 || area>max+1e-6 || Math.abs(area-target)>Math.max(1e-6,target*st.num("area.tolerance")/100)) {
                plan.reason("area: final net footprint outside requested range/target");continue;
            }
            BuildingPolygon world=local.world(fr);
            if (placementArea != null && !placementArea.covers(world.geometry())) {
                plan.reason("fit: complete footprint extends outside selected areas");
                continue;
            }
            if(obs.blocked(world,gid,clr)) {collided=true;plan.reason("collision: complete footprint blocked");continue;}
            Unit u=new Unit();u.frame=local.outer;u.world=world.outer;u.gid=gid;
            org.locationtech.jts.geom.Envelope e=local.geometry().getEnvelopeInternal();
            u.u0=e.getMinX();u.u1=e.getMaxX();u.v0=e.getMinY();u.v1=e.getMaxY();
            obs.add(world,gid);plan.building(world,bTags);
            if(result.additions>0) plan.compoundBuildings++; else plan.simpleBuildings++;
            plan.additions+=result.additions;plan.angledSections+=result.angled;
            if(!local.holes.isEmpty()) plan.courtyards++;
            if(result.fallback) plan.fallbacks++;
            if(area<preferredMin-1e-6 || area>preferredMax+1e-6){plan.outsidePreferred++;plan.reason("size: used configured flexibility outside preferred range");}
            if(attached) plan.reason("row: frontage and party-wall axes retained; rear growth constrained to unit slot");
            return u;
        }
        if(collided)plan.skippedBlocked++;else plan.skippedNoFit++;plan.reason("search exhausted: no valid layout for target "+Math.round(originalTarget)+" m²");return null;
    }

    // ------------------------------------------------------------------ driveway / outbuilding / fence
    private double[] extras(Unit u, Ctx c) {
        double[] gate = drive(u, c);
        accessory(u, c);
        if (gate == null) {
            double mid = (u.u0 + u.u1) / 2, gw = st.num("fence.gate");
            gate = new double[]{mid - gw / 2, mid + gw / 2};
        }
        return gate;
    }

    private double[] drive(Unit u, Ctx c) {
        String mode = st.str("drv.mode");
        if (opt.drive == 1) return null;
        if (opt.drive == 2 && mode.equals("None")) mode = "Front";
        if (mode.equals("None")) return null;
        if (opt.drive != 2 && !chance(st.num("drv.chance"))) return null;
        double dw = st.num("drv.width"), minLen = st.num("drv.minLen"), gw = Math.max(st.num("fence.gate"), dw + 0.4);
        List<String> order = new ArrayList<>();
        if (mode.equals("Front")) order.add("Front");
        else if (mode.equals("Side")) { order.add("Side"); order.add("Front"); }
        else if (rnd.nextBoolean()) { order.add("Side"); order.add("Front"); } else { order.add("Front"); order.add("Side"); }
        for (String type : order) {
            double uD, eV;
            if (type.equals("Front")) {
                double mid = (u.u0 + u.u1) / 2, half = Math.max(0, (u.u1 - u.u0 - dw) / 2);
                uD = mid + (rnd.nextDouble() * 2 - 1) * 0.3 * half;
                double[] ch = Geom.chordY(u.frame, uD); eV = ch == null ? u.v0 : ch[0];
            } else {
                boolean l = !u.attL, r = !u.attR; if (!l && !r) continue;
                boolean left = l && (!r || rnd.nextBoolean());
                uD = left ? u.u0 - 0.7 - dw / 2 : u.u1 + 0.7 + dw / 2;
                eV = u.v0 + 0.6 * (u.v1 - u.v0);
            }
            if (eV - c.vLine < minLen) continue;
            Vec2 m = c.fr.toWorld(uD, c.vLine), e = c.fr.toWorld(uD, eV), mid = c.fr.toWorld(uD, (c.vLine + eV) / 2);
            if (!c.region.contains(Arrays.asList(e, mid), dw / 2 + 0.2)) continue;
            if (obs.blocked(Arrays.asList(m, e), false, u.gid, new double[]{0.5, -1, -1, -1}, true)) continue;
            if (st.compound()) {
                // Trim endpoint so touching the facade is permitted; crossing any wing is not.
                Vec2 stop=e.sub(e.sub(m).norm().mul(0.02));
                org.locationtech.jts.geom.Geometry path=BuildingPolygon.GF.createLineString(new org.locationtech.jts.geom.Coordinate[]{
                    new org.locationtech.jts.geom.Coordinate(m.x,m.y),new org.locationtech.jts.geom.Coordinate(stop.x,stop.y)});
                if (BuildingPolygon.polygon(u.world).intersects(path)) { plan.reason("driveway: final footprint obstructs route");continue; }
            }
            List<Vec2> pts = new ArrayList<>();
            Plan.RoadHit hit = null;
            if (st.bool("drv.connect")) {
                double best = 60;
                for (Inputs.Road rd : connectRoads) {
                    Geom.Hit h = Geom.nearestOnPolyline(rd.pts, m);
                    if (h != null && h.dist < best) { best = h.dist; hit = new Plan.RoadHit(rd.ref, h.seg, h.t, h.pt); }
                }
            }
            if (hit != null) pts.add(hit.pt);
            if (hit == null || hit.pt.dist(m) > 0.5) pts.add(m);
            pts.add(e);
            if(st.compound()) {
                List<Vec2> checkPath=new ArrayList<>(pts);
                Vec2 before=checkPath.get(checkPath.size()-2);
                checkPath.set(checkPath.size()-1,e.sub(e.sub(before).norm().mul(0.02)));
                org.locationtech.jts.geom.Geometry route=BuildingPolygon.GF.createLineString(checkPath.stream().map(p -> new org.locationtech.jts.geom.Coordinate(p.x,p.y)).toArray(org.locationtech.jts.geom.Coordinate[]::new));
                if(route.intersects(BuildingPolygon.polygon(u.world)) || obs.blocked(checkPath,false,u.gid,new double[]{0.5,-1,-1,-1},true) || obs.blockedByGroup(route,u.gid,u.world)) {
                    plan.reason("driveway: complete road connection crosses a building");continue;
                }
            }
            if (placementArea != null && !placementArea.covers(line(pts))) continue;
            Plan.PlanWay w = plan.add("driveway", pts, false, drvTags);
            if (hit != null) w.anchors.put(0, hit);
            plan.driveways++;
            return new double[]{uD - gw / 2, uD + gw / 2};
        }
        return null;
    }

    private void accessory(Unit u, Ctx c) {
        if (opt.outbuilding == 1) return;
        if (opt.outbuilding != 2 && !chance(st.num("acc.chance"))) return;
        double sMin = st.num("acc.sizeMin"), sMax = st.num("acc.sizeMax");
        for (int attempt = 0; attempt < 10; attempt++) {
            double a = lerp(sMin, sMax), b = lerp(sMin, sMax);
            double uc = u.u1 - u.u0 > a ? lerp(u.u0 + a / 2, u.u1 - a / 2) : (u.u0 + u.u1) / 2;
            double rear = c.region.rearLimit(uc);
            if (Double.isNaN(rear)) continue;
            double vMin = u.v1 + 1.5 + b / 2, vMax = rear - 1.0 - b / 2;
            if (vMax < vMin) continue;
            double vc = lerp(vMin, vMax);
            List<Vec2> poly = new ArrayList<>(Arrays.asList(c.fr.toWorld(uc - a / 2, vc - b / 2), c.fr.toWorld(uc + a / 2, vc - b / 2),
                c.fr.toWorld(uc + a / 2, vc + b / 2), c.fr.toWorld(uc - a / 2, vc + b / 2)));
            if (!c.region.contains(poly, 0.8)
                    || (placementArea != null && !placementArea.covers(BuildingPolygon.polygon(poly)))) continue;
            int gid = nextGid++;
            if (obs.blocked(poly, true, gid, new double[]{1.0, -1, -1, 1.0}, false)) continue;
            obs.add(Obstacles.Kind.BUILDING, poly, true, gid);
            plan.add("outbuilding", poly, true, accTags); plan.outbuildings++;
            return;
        }
    }

    private void frontWall(PlotFrame fr, double vLine, double uA, double uB, List<double[]> gates) {
        boolean on = opt.fence == 2 || (opt.fence == 0 && st.str("fence.mode").equals("Front"));
        if (!on || (opt.fence != 2 && !chance(st.num("fence.chance")))) return;
        List<double[]> g = new ArrayList<>(gates); g.sort(Comparator.comparingDouble(x -> x[0]));
        double cur = uA;
        for (double[] x : g) { if (x[0] - cur > 0.3) wallPiece(fr, vLine, cur, Math.min(x[0], uB)); cur = Math.max(cur, x[1]); }
        if (uB - cur > 0.3) wallPiece(fr, vLine, cur, uB);
    }
    private void wallPiece(PlotFrame fr, double v, double a, double b) {
        List<Vec2> points = new ArrayList<>(Arrays.asList(fr.toWorld(a, v), fr.toWorld(b, v)));
        if (placementArea != null && !placementArea.covers(line(points))) return;
        plan.add("fence", points, false, fenceTags); plan.fences++;
    }

    private static Geometry line(List<Vec2> points) {
        return BuildingPolygon.GF.createLineString(points.stream()
                .map(p -> new Coordinate(p.x, p.y))
                .toArray(Coordinate[]::new));
    }

    // ------------------------------------------------------------------ LOT MODE
    private final class LotRec {
        Inputs.Lot in; List<Vec2> ring; int front; PlotFrame fr; double flen; List<Vec2> ringFrame;
        int idx, leftN = -1, rightN = -1, leftE = -1, rightE = -1; boolean attL, attR; boolean[] attEdge; double minX, minY, maxX, maxY; boolean done;
    }

    public Plan runLots(List<Inputs.Lot> lotsIn) {
        List<LotRec> lots = new ArrayList<>();
        for (Inputs.Lot li : lotsIn) {
            List<Vec2> ring = Geom.ccw(Geom.clean(li.ring, 0.02));
            if (ring.size() < 3 || Geom.signedArea(ring) < 4) continue;
            LotRec L = new LotRec(); L.idx = lots.size(); L.in = li; L.ring = ring; L.attEdge = new boolean[ring.size()];
            L.front = chooseFront(ring);
            Vec2 p0 = ring.get(L.front), p1 = ring.get((L.front + 1) % ring.size());
            L.fr = new PlotFrame(p0, p1.sub(p0)); L.flen = p0.dist(p1);
            L.ringFrame = new ArrayList<>(); for (Vec2 p : ring) L.ringFrame.add(L.fr.toLocal(p));
            L.minX = L.minY = 1e18; L.maxX = L.maxY = -1e18;
            for (Vec2 p : ring) { L.minX = Math.min(L.minX, p.x); L.minY = Math.min(L.minY, p.y); L.maxX = Math.max(L.maxX, p.x); L.maxY = Math.max(L.maxY, p.y); }
            lots.add(L);
        }
        List<List<LotRec>> groupsOut = new ArrayList<>();
        if (attachmentActive()) findNeighbours(lots);
        if (attachmentActive()) {
            for (LotRec L : lots) {
                if (L.done || !(L.leftN < 0 || lots.get(L.leftN).rightN != L.idx)) continue;
                List<LotRec> chain = new ArrayList<>();
                for (LotRec cur = L; cur != null; ) {
                    cur.done = true; chain.add(cur);
                    LotRec nx = cur.rightN >= 0 ? lots.get(cur.rightN) : null;
                    cur = nx != null && !nx.done && nx.leftN == cur.idx ? nx : null;
                }
                groupsOut.addAll(slice(chain));
            }
        }
        for (LotRec L : lots) if (!L.done) { L.done = true; groupsOut.add(new ArrayList<>(Collections.singletonList(L))); }
        for (List<LotRec> g : groupsOut) {
            if (stop()) break;
            lotGroup(g);
        }
        return plan;
    }

    /** cut a chain of neighbouring lots into attached groups of sampled size. */
    private List<List<LotRec>> slice(List<LotRec> chain) {
        List<List<LotRec>> out = new ArrayList<>();
        int i = 0;
        while (i < chain.size()) {
            int n = Math.min(sampleGroup(), chain.size() - i);
            List<LotRec> g = new ArrayList<>(chain.subList(i, i + n));
            for (int j = 0; j < n; j++) {
                LotRec L = g.get(j);
                if (j > 0) { L.attL = true; if (L.leftE >= 0) L.attEdge[L.leftE] = true; }
                if (j < n - 1) { L.attR = true; if (L.rightE >= 0) L.attEdge[L.rightE] = true; }
            }
            out.add(g); i += n;
        }
        return out;
    }

    private int chooseFront(List<Vec2> ring) {
        int n = ring.size(), best = 0; double bestScore = Double.MAX_VALUE;
        for (int i = 0; i < n; i++) {
            Vec2 a = ring.get(i), b = ring.get((i + 1) % n); double len = a.dist(b);
            double score;
            if (opt.lotFront.equals("Random edge")) score = rnd.nextDouble();
            else if (opt.lotFront.equals("Longest edge") || frontRoads.isEmpty()) score = -len;
            else score = roadDist(a.add(b).mul(0.5)) - len * 0.001;
            if (score < bestScore) { bestScore = score; best = i; }
        }
        return best;
    }
    private double roadDist(Vec2 p) {
        double d = Double.MAX_VALUE;
        for (Inputs.Road r : frontRoads) { Geom.Hit h = Geom.nearestOnPolyline(r.pts, p); if (h != null) d = Math.min(d, h.dist); }
        return d;
    }

    private void findNeighbours(List<LotRec> lots) {
        for (int i = 0; i < lots.size(); i++) for (int j = i + 1; j < lots.size(); j++) {
            LotRec A = lots.get(i), B = lots.get(j);
            if(st.compound() && Math.abs(A.fr.u.cross(B.fr.u))*Math.min(A.flen,B.flen)>st.num("row.maxBend")) {
                plan.reason("row split: lot frontage bend exceeds configured tolerance");continue;
            }
            if (A.maxX < B.minX - 0.5 || B.maxX < A.minX - 0.5 || A.maxY < B.minY - 0.5 || B.maxY < A.minY - 0.5) continue;
            for (int ea = 0; ea < A.ring.size(); ea++) {
                if (ea == A.front) continue;
                for (int eb = 0; eb < B.ring.size(); eb++) {
                    if (eb == B.front || !shared(A.ring.get(ea), A.ring.get((ea + 1) % A.ring.size()), B.ring.get(eb), B.ring.get((eb + 1) % B.ring.size()))) continue;
                    Vec2 ma = A.ring.get(ea).add(A.ring.get((ea + 1) % A.ring.size())).mul(0.5), mb = B.ring.get(eb).add(B.ring.get((eb + 1) % B.ring.size())).mul(0.5);
                    boolean aLeft = A.fr.toLocal(ma).x < A.flen / 2, bLeft = B.fr.toLocal(mb).x < B.flen / 2;
                    if (aLeft ? A.leftN < 0 : A.rightN < 0) {
                        if (aLeft) { A.leftN = j; A.leftE = ea; } else { A.rightN = j; A.rightE = ea; }
                    }
                    if (bLeft ? B.leftN < 0 : B.rightN < 0) {
                        if (bLeft) { B.leftN = i; B.leftE = eb; } else { B.rightN = i; B.rightE = eb; }
                    }
                }
            }
        }
    }
    private boolean shared(Vec2 a0, Vec2 a1, Vec2 b0, Vec2 b1) {
        Vec2 da = a1.sub(a0), db = b1.sub(b0); double la = da.len();
        if (la < 0.5 || da.norm().dot(db.norm()) > -0.97) return false;
        Vec2 d = da.mul(1 / la);
        if (Math.abs(d.cross(b0.sub(a0))) > 0.3 || Math.abs(d.cross(b1.sub(a0))) > 0.3) return false;
        double t0 = b0.sub(a0).dot(d), t1 = b1.sub(a0).dot(d);
        return Math.min(la, Math.max(t0, t1)) - Math.max(0, Math.min(t0, t1)) > 1.0;
    }

    private void lotGroup(List<LotRec> g) {
        HouseStyle.Form f = pickForm(); if (f == null) return;
        double[] dm = dims(f);
        double fs = lerp(st.num("set.frontMin"), st.num("set.frontMax")), groupDepth = -1;
        int gid = nextGid++;
        for (LotRec L : g) {
            if(stop())return;
            rowCorner=L.attL!=L.attR;
            double[] d2 = g.size() == 1 ? dims(f) : dm;
            double[] res = lotBuilding(L, f, d2, fs, groupDepth, gid);
            if (res != null && groupDepth < 0 && g.size() > 1) groupDepth = res[0];
        }
    }

    /** returns {depthUsed} or null on failure. */
    private double[] lotBuilding(LotRec L, HouseStyle.Form f, double[] dm, double fs, double groupDepth, int gid) {
        int n = L.ring.size();
        double side = lerp(st.num("set.sideMin"), st.num("set.sideMax")), rear = st.num("set.rearMin") * (1 + rnd.nextDouble() * 0.5);
        Vec2 v = L.fr.v;
        List<Vec2> B = L.ring;
        Geometry buildable = st.compound() ? BuildingPolygon.polygon(L.ring) : null;
        if (buildable != null && !buildable.isValid()) return skipLotSetbacks();
        try {
            for (int i = 0; i < n; i++) {
                Vec2 p = L.ring.get(i), q = L.ring.get((i + 1) % n), nrm = q.sub(p).norm().left(), mid = p.add(q).mul(0.5);
                double s;
                if (i == L.front) s = fs;
                else if (L.attEdge[i]) s = 0;
                else {
                    double nv = nrm.dot(v);
                    if (nv > 0.5 && !frontRoads.isEmpty() && roadDist(mid) < 12) s = fs;
                    else if (nv < -0.5) s = rear;
                    else s = side;
                }
                if (buildable != null && s > 0) {
                    // Square-ended bands preserve concavity without introducing round cap edges.
                    Geometry band = BuildingPolygon.GF.createLineString(new Coordinate[]{
                        new Coordinate(p.x, p.y), new Coordinate(q.x, q.y)}).buffer(s, 1, BufferParameters.CAP_SQUARE);
                    buildable = buildable.difference(band);
                    if (buildable.isEmpty()) return skipLotSetbacks();
                }
                if (buildable == null) B = Geom.clipHalfPlane(B, p, nrm, s);
                if (B.size() < 3) break;
            }
            if (buildable != null) {
                if (!(buildable instanceof Polygon) || ((Polygon) buildable).getNumInteriorRing() > 0) {
                    return skipLotSetbacks();
                }
                B = BuildingPolygon.from(buildable).outer;
            }
        } catch (TopologyException | IllegalArgumentException ex) {
            return skipLotSetbacks();
        }
        B = st.compound()?Geom.ccw(B):Geom.ccw(Geom.clean(B, 0.02));
        if (B.size() < 3 || Geom.signedArea(B) < 4) { plan.skippedNoFit++; return null; }
        List<Vec2> BF = new ArrayList<>(); for (Vec2 p : B) BF.add(L.fr.toLocal(p));
        double vLo = 1e18, vHi = -1e18; for (Vec2 p : BF) { vLo = Math.min(vLo, p.y); vHi = Math.max(vHi, p.y); }
        Unit u; double depthUsed;
        if (st.compound() && !L.attL && !L.attR && !st.bool("fp.fillLot")) {
            double center=(BuildingPolygon.polygon(BF).getEnvelopeInternal().getMinX()+BuildingPolygon.polygon(BF).getEnvelopeInternal().getMaxX())/2;
            List<Vec2> anchor=Footprints.rect(center-dm[0]/2,vLo,center+dm[0]/2,vLo+dm[1]);
            u=tryCompound(L.fr,anchor,f,gid,BF,dm[2],false); depthUsed=dm[1];
        } else if (st.compound()) {
            u=tryCompound(L.fr,BF,f,gid,BF,dm[2],true);depthUsed=u==null?dm[1]:u.v1-u.v0;
        } else if (st.bool("fp.fillLot") || L.attL || L.attR) {
            double[] ch = Geom.chordX(BF, vLo + Math.min(1.5, 0.3 * (vHi - vLo)));
            if (ch == null || ch[1] - ch[0] < 1) { plan.skippedNoFit++; return null; }
            double depth = groupDepth > 0 ? groupDepth : dm[2] / (ch[1] - ch[0]);
            double md = st.num("fp.maxDepth"); if (md > 0) depth = Math.min(depth, md);
            depth = Math.max(3, Math.min(depth, vHi - vLo));
            List<Vec2> fp = Geom.clean(Geom.clipHalfPlane(BF, new Vec2(0, vLo + depth), new Vec2(0, -1), 0), 0.02);
            if (fp.size() < 3 || Geom.signedArea(fp) < 6) { plan.skippedNoFit++; return null; }
            boolean[] el = new boolean[fp.size()];
            for (int i = 0; i < el.length; i++) { Vec2 d = fp.get((i + 1) % el.length).sub(fp.get(i)); el[i] = d.len() > 0.1 && Math.abs(d.norm().x) > 0.95; }
            u = tryFootprint(L.fr, fp, el, f, 0.35 * Math.min(depth, ch[1] - ch[0]), gid, BF, dm[2], L.attL || L.attR);
            depthUsed = depth;
        } else {
            u = null; depthUsed = dm[1];
            double w = dm[0], d = dm[1], jit = Math.toRadians((rnd.nextDouble() * 2 - 1) * st.num("rot.jitter"));
            outer:
            for (int shrink = 0; shrink < 14; shrink++, w *= 0.9) {
                if (shrink > 0) { d = dm[2] / w; double md = st.num("fp.maxDepth"); if (md > 0) d = Math.min(d, md); d = Math.min(d, vHi - vLo); }
                for (double vf = vLo; vf + d <= vHi + 1e-6; vf += 0.5) {
                    double[] c0 = Geom.chordX(BF, vf + 1e-4), c1 = Geom.chordX(BF, vf + d - 1e-4);
                    if (c0 == null || c1 == null) continue;
                    double lo = Math.max(c0[0], c1[0]), hi = Math.min(c0[1], c1[1]);
                    if (hi - lo < w + 0.004) continue;
                    double slack = hi - lo - w - 0.004, cu = lo + w / 2 + 0.002 + slack * (0.5 + (rnd.nextDouble() - 0.5) * 0.6);
                    List<Vec2> rect = Footprints.rect(cu - w / 2, vf, cu + w / 2, vf + d);
                    List<Vec2> rot = jit == 0 ? rect : Geom.rotateAbout(rect, Geom.centroid(rect), jit);
                    if (!Geom.insideTol(rot, BF, 0.002)) rot = rect;
                    u = tryFootprint(L.fr, rot, new boolean[]{true, true, true, true}, f, 0.35 * Math.min(w, d), gid, BF, dm[2], L.attL || L.attR);
                    break outer;
                }
            }
            if (u == null) { plan.skippedNoFit++; return null; }
        }
        if (u == null) return null;
        u.attL = L.attL; u.attR = L.attR;
        Ctx c = new Ctx(); c.fr = L.fr; c.vLine = 0; c.uLo = 0; c.uHi = L.flen;
        final LotRec LL = L;
        c.region = new Region() {
            public boolean contains(List<Vec2> pts, double m) {
                if(st.compound()) {
                    org.locationtech.jts.geom.Geometry shape=pts.size()>2?BuildingPolygon.polygon(pts):BuildingPolygon.GF.createLineString(pts.stream().map(p -> new org.locationtech.jts.geom.Coordinate(p.x,p.y)).toArray(org.locationtech.jts.geom.Coordinate[]::new));
                    return BuildingPolygon.polygon(LL.ring).buffer(-m).covers(shape);
                }
                for (Vec2 p : pts) if (!Geom.contains(LL.ring, p) || Geom.distToRing(LL.ring, p) < m) return false; return true; }
            public double rearLimit(double uu) { double[] ch = Geom.chordY(LL.ringFrame, uu); return ch == null ? Double.NaN : ch[1]; }
        };
        double[] gate = extras(u, c);
        frontWall(L.fr, 0, 0, L.flen, Collections.singletonList(gate));
        return new double[]{depthUsed};
    }

    private double[] skipLotSetbacks() {
        plan.reason("fit: setbacks leave an empty, disconnected or invalid buildable lot");
        plan.skippedNoFit++;
        return null;
    }
}
