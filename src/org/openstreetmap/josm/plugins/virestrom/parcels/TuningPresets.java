package org.openstreetmap.josm.plugins.virestrom.parcels;

import java.util.ArrayList;
import java.util.List;

import org.openstreetmap.josm.plugins.virestrom.parcels.Tuning.Type;

/** Parameter schemas and built-in presets for the two parcel tools. */
public final class TuningPresets {
    private TuningPresets() {}

    public static final String GRID = "Survey grid (snapped)", FREE = "Free rectilinear", RIBBON = "Frontage strips (ribbon lots)", VORONOI = "Irregular (Voronoi)";
    public static final String PATCHWORK = "Local field patchwork";
    public static final String ANGLE_AUTO = "Auto (baseline, roads, polygon)", ANGLE_MANUAL = "Manual";
    public static final String ORIGIN_AUTO = "Survey node, else polygon corner", ORIGIN_LAST = "Reuse last run's grid";
    private static final double ACRE = 4046.8564224, MILE = 1609.344, FT = 0.3048;

    public static final Tuning.Schema SUBDIVIDE = new Tuning.Schema("subdivide");
    public static final Tuning.Schema FINISH = new Tuning.Schema("finish");

    static {
        String S = "Lot sizes", P = "Pattern", G = "Survey grid", L = "Liveliness", R = "Roads & output";
        SUBDIVIDE
            .add(S, "size.mean1", "Primary peak mean", Type.LAND, String.valueOf(40 * ACRE), "Typical lot size")
            .add(S, "size.std1", "Primary peak spread (std dev)", Type.LAND, String.valueOf(15 * ACRE), "")
            .add(S, "size.bimodal", "Dual peak (bimodal)", Type.BOOL, "false", "Mix big farms with small acreages")
            .add(S, "size.mean2", "Secondary peak mean", Type.LAND, String.valueOf(10 * ACRE), "")
            .add(S, "size.std2", "Secondary peak spread", Type.LAND, String.valueOf(3 * ACRE), "")
            .add(S, "size.weight1", "Primary peak weight", Type.PERCENT, "70", "")
            .add(S, "size.min", "Smallest lot allowed", Type.LAND, String.valueOf(0.25 * ACRE), "Cuts that would leave anything smaller are rejected")
            .add(P, "pat.type", "Layout pattern", Type.CHOICE, GRID, "Survey grid snaps every cut onto real grid lines so neighbouring blocks line up", GRID, FREE, RIBBON, VORONOI, PATCHWORK)
            .add(P, "cut.axis", "Cut direction", Type.CHOICE, "Auto", "Auto = road frontage / longer side, Alternate = strict x,y,x,y", "Auto", "Alternate", "Random")
            .add(P, "cut.square", "Prefer squarish lots", Type.PERCENT, "80", "Chance to cut across the longer side when no road decides")
            .add(P, "road.bias", "Road frontage bias", Type.PERCENT, "85", "Chance that lots touching a road are cut to get road frontage")
            .add(P, "lot.minWidth", "Narrowest lot allowed", Type.LENGTH, String.valueOf(80 * FT), "Minimum width of any lot")
            .add(P, "lot.maxAspect", "Longest lot : width", Type.NUMBER, "5", "Cuts that would make lots more elongated than this switch direction")
            .add(P, "strip.depth", "Ribbon: strip depth (0 = full)", Type.LENGTH, "0", "Ribbon lots only. Land behind this depth is subdivided normally")
            .add(P, "strip.perp", "Ribbon: perpendicular to curved roads", Type.BOOL, "true", "Strips fan out following the road instead of staying parallel")
            .add(P, "vor.lloyd", "Voronoi: regularity (0-6)", Type.NUMBER, "2", "0 = very irregular, higher = more even cells")
            .add(G, "grid.angleMode", "Grid direction", Type.CHOICE, ANGLE_AUTO, "Auto: a way tagged survey=baseline wins, then the dominant road direction, then the polygon edges", ANGLE_AUTO, ANGLE_MANUAL)
            .add(G, "grid.angle", "Manual rotation (deg clockwise from north)", Type.NUMBER, "0", "0 = ordinary north/south/east/west grid, 30 = whole grid turned 30 deg clockwise")
            .add(G, "grid.offset", "Extra rotation (deg)", Type.NUMBER, "0", "Added on top of Auto or Manual")
            .add(G, "grid.origin", "Grid origin", Type.CHOICE, ORIGIN_AUTO, "Use 'Reuse last run' to continue the exact same grid on the next block", ORIGIN_AUTO, ORIGIN_LAST)
            .add(G, "grid.base", "Base grid size", Type.FARLEN, String.valueOf(MILE), "1 mile = one PLSS section")
            .add(G, "grid.steps", "Cut positions (fractions of base)", Type.TEXT, "1/2,1/4,1/8,1/16,1/24", "Coarse to fine. 1/4 mile = 40 ac, 1/8 = 10 ac, 1/24 = 220 ft")
            .add(G, "grid.tol", "Snap tolerance", Type.PERCENT, "25", "How far a cut may move to reach a grid line, as % of the parcel")
            .add(L, "cut.jitter", "Cut angle jitter (deg)", Type.NUMBER, "0.5", "Random +/- tilt of every cut")
            .add(L, "skew.chance", "Slanted cut chance", Type.PERCENT, "0", "Cuts at an angle make trapezoid lots")
            .add(L, "skew.max", "Slanted cut max angle (deg)", Type.NUMBER, "10", "")
            .add(L, "dog.chance", "Dog-leg boundary chance", Type.PERCENT, "0", "Cut line steps sideways partway, like an old fence line")
            .add(L, "dog.max", "Dog-leg max step", Type.LENGTH, String.valueOf(130 * FT), "")
            .add(L, "merge.chance", "L-shape merge chance", Type.PERCENT, "25", "Chance a lot absorbs a smaller neighbour")
            .add(L, "merge.growth", "L-shape merge max growth (x)", Type.NUMBER, "1.8", "Merged lot may be at most this many times the larger one")
            .add(L, "wob.amp", "Edge wobble amount", Type.LENGTH, "0", "0 = straight boundaries. Wobbles interior boundaries only, shared edges stay shared")
            .add(L, "wob.len", "Edge wobble wavelength", Type.LENGTH, String.valueOf(650 * FT), "")
            .add(L, "wob.fade", "Wobble fade near roads/outer edge", Type.LENGTH, String.valueOf(130 * FT), "")
            .add(R, "road.setback", "Road setback buffer", Type.LENGTH, String.valueOf(25 * FT), "Strip left unclaimed beside selected roads")
            .add(R, "road.tol", "Road contact distance", Type.LENGTH, String.valueOf(40 * FT), "A lot edge this close to a selected road counts as road frontage")
            .add(R, "out.tags", "Lot tags (k=v;k=v)", Type.TEXT, "landuse=farmland", "");

        String F = "Fields", H = "Homesteads", E = "Edges", O = "Obstacles";
        FINISH
            .add(F, "f.mean", "Average field size", Type.LAND, String.valueOf(80 * ACRE), "")
            .add(F, "f.var", "Size variation", Type.PERCENT, "30", "Spread of field sizes as % of the average")
            .add(F, "f.pattern", "Field layout", Type.CHOICE, FREE, "Rectilinear fields follow the road direction, Voronoi gives irregular fields", FREE, VORONOI, PATCHWORK)
            .add(F, "f.minWidth", "Narrowest field", Type.LENGTH, String.valueOf(150 * FT), "")
            .add(F, "f.skew", "Slanted boundary chance", Type.PERCENT, "20", "")
            .add(F, "f.dog", "Dog-leg boundary chance", Type.PERCENT, "10", "")
            .add(F, "f.tags", "Field tags", Type.TEXT, "landuse=farmland", "")
            .add(H, "h.density", "Homesteads per square mile", Type.NUMBER, "2", "Always per square mile, whatever the display units")
            .add(H, "h.size", "Average homestead size", Type.LAND, String.valueOf(2 * ACRE), "")
            .add(H, "h.var", "Homestead size variation", Type.PERCENT, "50", "")
            .add(H, "h.aspect", "Frontage : depth ratio", Type.NUMBER, "1.5", "Above 1 = wider along the road than deep")
            .add(H, "h.slant", "Slanted-side chance", Type.PERCENT, "25", "Makes some homesteads trapezoids instead of rectangles")
            .add(H, "h.spacing", "Min spacing between homesteads", Type.LENGTH, String.valueOf(400 * FT), "")
            .add(H, "h.margin", "Min distance from field corner", Type.LENGTH, String.valueOf(50 * FT), "")
            .add(H, "h.tags", "Homestead tags", Type.TEXT, "landuse=residential", "")
            .add(E, "e.amp", "Edge wobble amount", Type.LENGTH, String.valueOf(16 * FT), "Interior field boundaries only")
            .add(E, "e.len", "Edge wobble wavelength", Type.LENGTH, String.valueOf(500 * FT), "")
            .add(E, "e.fade", "Wobble fade near roads/outer edge", Type.LENGTH, String.valueOf(100 * FT), "")
            .add(E, "e.gap", "Hedgerow gap between fields", Type.LENGTH, "0", "Shrinks every field so a strip is left between neighbours (0 = shared boundary)")
            .add(O, "o.buffer", "Buffer around woods / water", Type.LENGTH, String.valueOf(16 * FT), "")
            .add(O, "o.road", "Road search distance", Type.LENGTH, String.valueOf(50 * FT), "How close a boundary must be to a road to count as frontage");
    }

    public static List<Tuning> subdivide() {
        List<Tuning> l = new ArrayList<>();
        Tuning t = new Tuning(SUBDIVIDE, "US example - mixed survey fields");
        t.description = "Large survey-aligned fields mixed with smaller acreages, inspired by US.example.osm. Select surrounding roads for alignment.";
        t.set("size.mean1", 65 * ACRE).set("size.std1", 30 * ACRE).set("size.bimodal", "true")
         .set("size.mean2", 8 * ACRE).set("size.std2", 4 * ACRE).set("size.weight1", 70)
         .set("size.min", ACRE).set("cut.jitter", 0).set("merge.chance", 15).set("lot.minWidth", 25);
        l.add(t);

        t = new Tuning(SUBDIVIDE, "Switzerland example - meadow patchwork");
        t.description = "Smaller meadows and fields in locally aligned groups, with slanted and gently wandering boundaries. Inspired by Switzerland.example.osm.";
        t.set("pat.type", PATCHWORK).set("size.mean1", 40000).set("size.std1", 24000)
         .set("size.bimodal", "true").set("size.mean2", 160000).set("size.std2", 60000).set("size.weight1", 80)
         .set("size.min", 1500).set("lot.minWidth", 18).set("lot.maxAspect", 7).set("cut.square", 55)
         .set("road.bias", 60).set("cut.jitter", 2).set("skew.chance", 35).set("skew.max", 16)
         .set("dog.chance", 8).set("dog.max", 12).set("merge.chance", 15)
         .set("wob.amp", 3.5).set("wob.len", 90).set("wob.fade", 25).set("road.setback", 3)
         .set("out.tags", "landuse=meadow");
        l.add(t);

        t = new Tuning(SUBDIVIDE, "Classic PLSS (like before)");
        t.description = "Rectilinear PLSS-style halving snapped to a 1/24 mile grid. Set the grid direction for angled surveys.";
        l.add(t);

        t = new Tuning(SUBDIVIDE, "Angled PLSS (direction from roads)");
        t.description = "Same grid snapping, but the whole survey is turned to match your selected roads or a survey=baseline way.";
        t.set("grid.angleMode", ANGLE_AUTO).set("cut.jitter", 0.0);
        l.add(t);

        t = new Tuning(SUBDIVIDE, "Lively farm parcels");
        t.description = "Grid-aligned but with slanted cuts, dog-legs, L-shapes and gently wavy interior boundaries.";
        t.set("pat.type", FREE).set("skew.chance", 25).set("skew.max", 12).set("dog.chance", 20).set("merge.chance", 35)
         .set("wob.amp", 5.0).set("cut.jitter", 1.5).set("cut.square", 65);
        l.add(t);

        t = new Tuning(SUBDIVIDE, "Ribbon lots (long narrow strips)");
        t.description = "Narrow strips running back from the road, like French arpent / river lots. Select the road(s).";
        t.set("pat.type", RIBBON).set("size.mean1", 10 * ACRE).set("size.std1", 3 * ACRE).set("size.min", 2 * ACRE)
         .set("lot.minWidth", 40.0).set("merge.chance", 0).set("cut.jitter", 0.0).set("lot.maxAspect", 40);
        l.add(t);

        t = new Tuning(SUBDIVIDE, "Irregular countryside (Voronoi)");
        t.description = "Organic, irregular parcels with no grid at all. Good for old settled land.";
        t.set("pat.type", VORONOI).set("size.mean1", 25 * ACRE).set("size.std1", 8 * ACRE).set("vor.lloyd", 2).set("merge.chance", 0)
         .set("wob.amp", 4.0).set("lot.minWidth", 30.0);
        l.add(t);

        t = new Tuning(SUBDIVIDE, "Small rural acreages");
        t.description = "2-10 acre country lots with road frontage, mixed with a few bigger parcels.";
        t.set("size.mean1", 5 * ACRE).set("size.std1", 2 * ACRE).set("size.bimodal", "true").set("size.mean2", 20 * ACRE)
         .set("size.std2", 6 * ACRE).set("size.weight1", 75).set("size.min", 1 * ACRE).set("grid.steps", "1/8,1/16,1/24").set("lot.minWidth", 45.0);
        l.add(t);
        return l;
    }

    public static List<Tuning> finish() {
        List<Tuning> l = new ArrayList<>();
        Tuning t = new Tuning(FINISH, "US example - fields and farmyards");
        t.description = "Crop fields and road-front farmyards, with subtle field edges. Select woods and water to retain them as exclusions.";
        t.set("f.mean", 35 * ACRE).set("f.var", 55).set("f.minWidth", 25).set("f.skew", 8)
         .set("f.dog", 5).set("e.amp", 2).set("h.density", 5).set("h.tags", "landuse=farmyard");
        l.add(t);
        t = new Tuning(FINISH, "Switzerland example - meadows and farmyards");
        t.description = "Locally aligned meadow fields with small farmyards and gentle edges. Select existing woods and water as exclusions.";
        t.set("f.pattern", PATCHWORK).set("f.mean", 30000).set("f.var", 65).set("f.minWidth", 15)
         .set("f.skew", 35).set("f.dog", 8).set("f.tags", "landuse=meadow")
         .set("e.amp", 3).set("e.len", 90).set("e.fade", 20).set("h.density", 12)
         .set("h.size", 2500).set("h.spacing", 60).set("h.margin", 8).set("h.tags", "landuse=farmyard");
        l.add(t);
        t = new Tuning(FINISH, "Indiana farm block (like before)");
        t.description = "Crop fields with wavy edges and a couple of road-front homesteads per square mile.";
        l.add(t);
        t = new Tuning(FINISH, "Tidy farm block");
        t.description = "Straight, square fields and tidy homesteads.";
        t.set("e.amp", 0.0).set("f.skew", 0).set("f.dog", 0).set("h.slant", 0);
        l.add(t);
        t = new Tuning(FINISH, "Old-country patchwork");
        t.description = "Small irregular fields, lots of wobble, more homesteads.";
        t.set("f.pattern", VORONOI).set("f.mean", 12 * ACRE).set("e.amp", 9.0).set("h.density", 8).set("h.size", 1 * ACRE).set("e.gap", 8.0);
        l.add(t);
        return l;
    }
}
