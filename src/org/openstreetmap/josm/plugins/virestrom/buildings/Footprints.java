package org.openstreetmap.josm.plugins.virestrom.buildings;

import java.util.*;

/** Footprint shapes built in plot (u,v) space so they are always square to the street. */
final class Footprints {
    private Footprints() {}

    /** CCW rectangle: edge 0 = front (bottom), 1 = right, 2 = rear (top), 3 = left. */
    static List<Vec2> rect(double u0, double v0, double u1, double v1) {
        return new ArrayList<>(Arrays.asList(new Vec2(u0, v0), new Vec2(u1, v0), new Vec2(u1, v1), new Vec2(u0, v1)));
    }

    private static double lerp(Random r, double a, double b) { return a + r.nextDouble() * (b - a); }

    /**
     * Adds up to three notches (inward) or bumps (outward, e.g. porches, bays) on DISTINCT eligible edges.
     * Each cut keeps a margin from the corners that is at least as large as its depth, so cuts on
     * neighbouring edges can never collide. Returns the input unchanged if nothing valid was produced.
     */
    static List<Vec2> mods(List<Vec2> poly, boolean[] eligible, HouseStyle.Form f, double cap, Random r) {
        int n = poly.size();
        List<Integer> cand = new ArrayList<>();
        for (int i = 0; i < n; i++) if (eligible[i]) cand.add(i);
        Collections.shuffle(cand, r);
        int cuts = 1 + r.nextInt(3);
        double[] angs = f.angleList();
        Map<Integer, List<Vec2>> ins = new HashMap<>();
        for (int idx : cand) {
            if (ins.size() >= cuts) break;
            Vec2 a = poly.get(idx), b = poly.get((idx + 1) % n);
            double len0 = a.dist(b);
            Vec2 dir = b.sub(a).mul(1 / len0), nrm = dir.left();
            double dep=0, taper=0, len=0, start=0;
            boolean fits=false;
            for (int attempt=0; attempt<16; attempt++) {
                double dMax=Math.min(f.cutDepthMax,cap);
                if (dMax < f.cutDepthMin || dMax<=0) break;
                dep=lerp(r,f.cutDepthMin,dMax);
                double margin=Math.max(f.minCut,dep)+0.01;
                double th=angs[r.nextInt(angs.length)];
                taper=th>=89.9?0:dep/Math.tan(Math.toRadians(th));
                double minLen=Math.max(f.minCut,2*taper+1),maxLen=len0-2*margin;
                if(maxLen<minLen) continue;
                len=lerp(r,minLen,maxLen);start=margin+r.nextDouble()*(len0-2*margin-len);
                fits=true;break;
            }
            if(!fits) continue;
            double sign = r.nextDouble() < f.bumpShare ? -1 : 1;
            Vec2 s0 = a.add(dir.mul(start)), s1 = s0.add(dir.mul(len)), off = nrm.mul(sign * dep);
            ins.put(idx, Arrays.asList(s0, s0.add(off).add(dir.mul(taper)), s1.add(off).sub(dir.mul(taper)), s1));
        }
        if (ins.isEmpty()) return poly;
        List<Vec2> out = new ArrayList<>();
        for (int i = 0; i < n; i++) { out.add(poly.get(i)); if (ins.containsKey(i)) out.addAll(ins.get(i)); }
        return Geom.isSimple(out) ? out : poly;
    }
}
