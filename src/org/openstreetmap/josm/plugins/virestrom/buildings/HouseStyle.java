package org.openstreetmap.josm.plugins.virestrom.buildings;

import java.io.UnsupportedEncodingException;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.util.*;

/**
 * A data-driven building style. Every tunable lives in the PARAMS schema, so adding a parameter is one line
 * and the editor, serialisation and presets pick it up automatically. All lengths are stored in metres.
 */
public final class HouseStyle {

    public enum Type { LENGTH, AREA, PERCENT, NUMBER, BOOL, TEXT, CHOICE }

    public static final class Param {
        public final String key, group, label, def, tip; public final Type type; public final String[] choices;
        Param(String group, String key, String label, Type type, String def, String tip, String... choices) {
            this.group = group; this.key = key; this.label = label; this.type = type; this.def = def; this.tip = tip; this.choices = choices;
        }
    }

    /** One weighted main-body proportion profile. Legacy also stores facade settings here;
     * Compound starting silhouettes and growth are configured separately in body.families. */
    public static final class Form {
        public String name = "Form"; public boolean enabled = true; public double weight = 1;
        public double ratioMin = 0.8, ratioMax = 1.2;     // depth / width of the main body
        public double areaScale = 1.0;
        public double shapeChance = 0.3;                  // chance of adding notches / bumps
        public double minCut = 2.0;                       // min notch/bump length AND margin from corners (m)
        public double cutDepthMin = 0.6, cutDepthMax = 1.8;
        public double bumpShare = 0.3;                    // share of cuts that stick OUT (porches, bays)
        public String angles = "90,45";                   // allowed wall angles in degrees
        public Form copy() { Form f = new Form(); f.name = name; f.enabled = enabled; f.weight = weight; f.ratioMin = ratioMin;
            f.ratioMax = ratioMax; f.areaScale = areaScale; f.shapeChance = shapeChance; f.minCut = minCut;
            f.cutDepthMin = cutDepthMin; f.cutDepthMax = cutDepthMax; f.bumpShare = bumpShare; f.angles = angles; return f; }
        public double[] angleList() {
            List<Double> l = new ArrayList<>();
            for (String s : angles.split("[,; ]+")) try { double a = Double.parseDouble(s); if (a >= 15 && a <= 90) l.add(a); } catch (NumberFormatException ignored) { }
            if (l.isEmpty()) l.add(90.0);
            double[] r = new double[l.size()]; for (int i = 0; i < r.length; i++) r[i] = l.get(i); return r;
        }
        @Override public String toString() { return String.format("%s  (weight %.1f, depth/width %.2f-%.2f, shapes %.0f%%)%s", name, weight, ratioMin, ratioMax, shapeChance * 100, enabled ? "" : "  [off]"); }
    }

    public static final List<Param> PARAMS = new ArrayList<>();
    private static final Map<String, Param> BY_KEY = new HashMap<>();
    private static void p(String g, String k, String l, Type t, String d, String tip, String... c) { Param x = new Param(g, k, l, t, d, tip, c); PARAMS.add(x); BY_KEY.put(k, x); }
    static {
        p("Identity", "schema.version", "Style schema version", Type.NUMBER, "3", "");
        p("Identity", "category", "Category", Type.CHOICE, "Residential", "", "Residential", "Commercial", "Industrial");
        p("Identity", "engine", "Geometry engine", Type.CHOICE, "Legacy", "Existing styles stay on Legacy. Duplicate before converting.", "Legacy", "Compound");
        p("Area & body", "area.rangeMode", "Size range behavior", Type.CHOICE, "Strict", "", "Target", "Strict");
        p("Area & body", "area.rangeFlex", "Size flexibility outside preferred range", Type.PERCENT, "15", "");
        p("Area & body", "area.hardMin", "Absolute area minimum (0 = none)", Type.AREA, "0", "");
        p("Area & body", "area.hardMax", "Absolute area maximum (0 = none)", Type.AREA, "0", "");
        p("Validation & search", "valid.featureMin", "Remove join remnants smaller than", Type.LENGTH, "0.8", "Applies to accidental section joins before intentional detail; 0 disables cleanup");
        p("Validation & search", "valid.cleanupBudget", "Join cleanup area budget", Type.PERCENT, "1", "Maximum symmetric area change, followed by full validation");
        p("Area & body", "area.distribution", "Area distribution", Type.CHOICE, "Uniform", "", "Uniform", "Triangular");
        p("Area & body", "area.tolerance", "Target area tolerance", Type.PERCENT, "2", "");
        p("Area & body", "area.fit", "Fit policy", Type.CHOICE, "Skip", "", "Skip", "Simpler", "Resample");
        p("Area & body", "body.shareMin", "Main body area share min", Type.PERCENT, "45", "");
        p("Area & body", "body.shareMax", "Main body area share max", Type.PERCENT, "75", "");
        p("Area & body", "body.families", "Starting families (name:weight)", Type.TEXT, "rectangle:20,L:15,T:10,U:5,compound:20,free:30", "rectangle has zero major additions; L/T/U establish section relationships then permit further growth.");
        p("Major additions", "add.counts", "Addition counts (count:weight)", Type.TEXT, "0:20,1:25,2:25,3:15,4:10,5:5", "");
        p("Major additions", "add.chance", "Per addition chance", Type.PERCENT, "100", "");
        p("Major additions", "add.shareMin", "Net new area share min", Type.PERCENT, "10", "");
        p("Major additions", "add.shareMax", "Net new area share max", Type.PERCENT, "35", "");
        p("Major additions", "add.widthMin", "Width min", Type.LENGTH, "2.5", "");
        p("Major additions", "add.widthMax", "Width max (0 = no cap)", Type.LENGTH, "0", "");
        p("Major additions", "add.depthMin", "Depth min", Type.LENGTH, "2", "");
        p("Major additions", "add.depthMax", "Depth max (0 = no cap)", Type.LENGTH, "0", "");
        p("Major additions", "add.ratioMin", "Depth/width min", Type.NUMBER, "0.5", "");
        p("Major additions", "add.ratioMax", "Depth/width max", Type.NUMBER, "2.5", "");
        p("Attachment & growth", "add.earlier", "Attach to earlier addition chance", Type.PERCENT, "45", "");
        p("Attachment & growth", "add.maxGeneration", "Maximum growth generation", Type.NUMBER, "5", "");
        p("Attachment & growth", "add.sides", "Front/side/rear weights", Type.TEXT, "front:10,side:45,rear:45", "");
        p("Attachment & growth", "add.corner", "Corner attachment chance", Type.PERCENT, "40", "");
        p("Attachment & growth", "add.positionMin", "Edge position min", Type.PERCENT, "0", "");
        p("Attachment & growth", "add.positionMax", "Edge position max", Type.PERCENT, "100", "");
        p("Attachment & growth", "add.sharedMin", "Minimum shared attachment span", Type.LENGTH, "1.5", "");
        p("Attachment & growth", "add.connectorMin", "Minimum connector width", Type.LENGTH, "1.5", "");
        p("Section angles", "angle.mode", "Section deflection mode", Type.CHOICE, "Weighted", "", "Orthogonal", "Weighted", "Continuous", "Context");
        p("Section angles", "angle.weights", "Signed deflections (degrees:weight)", Type.TEXT, "0:70,-15:5,15:5,-30:5,30:5,-45:5,45:5", "0 continues parent axes. Context aligns sections to the observed placement frontage.");
        p("Section angles", "angle.min", "Continuous deflection min (degrees)", Type.NUMBER, "-55", "");
        p("Section angles", "angle.max", "Continuous deflection max (degrees)", Type.NUMBER, "55", "");
        p("Section angles", "angle.chance", "Turn chance", Type.PERCENT, "35", "");
        p("Section angles", "angle.reflect", "Reflection chance", Type.PERCENT, "50", "");
        p("Major recesses", "recess.chance", "Chance per building", Type.PERCENT, "15", "");
        p("Major recesses", "recess.count", "Maximum count", Type.NUMBER, "3", "");
        p("Major recesses", "recess.widthMin", "Width min", Type.LENGTH, "3", "");
        p("Major recesses", "recess.widthMax", "Width max", Type.LENGTH, "8", "");
        p("Major recesses", "recess.depthMin", "Depth min", Type.LENGTH, "2", "");
        p("Major recesses", "recess.depthMax", "Depth max", Type.LENGTH, "5", "");
        p("Local details", "detail.chance", "Chance per building", Type.PERCENT, "40", "");
        p("Local details", "detail.count", "Maximum count", Type.NUMBER, "3", "");
        p("Local details", "detail.widthMin", "Width min", Type.LENGTH, "2", "");
        p("Local details", "detail.widthMax", "Width max", Type.LENGTH, "4", "");
        p("Local details", "detail.depthMin", "Depth min", Type.LENGTH, "0.4", "");
        p("Local details", "detail.depthMax", "Depth max", Type.LENGTH, "2", "");
        p("Local details", "detail.outward", "Outward share", Type.PERCENT, "80", "");
        p("Local details", "detail.sides", "Eligible sides (comma separated)", Type.TEXT, "front,side,rear", "");
        p("Local details", "detail.scale", "Detail sizing", Type.CHOICE, "Absolute", "", "Absolute", "Proportional");
        p("Local details", "detail.proportion", "Proportional size (% of sqrt area)", Type.PERCENT, "12", "Sampled lengths are clamped to the absolute width/depth ranges.");
        p("Corners", "chamfer.chance", "Chamfer chance", Type.PERCENT, "10", "");
        p("Corners", "chamfer.count", "Maximum chamfers", Type.NUMBER, "2", "");
        p("Corners", "chamfer.min", "Chamfer size min", Type.LENGTH, "0.5", "");
        p("Corners", "chamfer.max", "Chamfer size max", Type.LENGTH, "2", "");
        p("Corners", "chamfer.angleMin", "Minimum eligible corner (degrees)", Type.NUMBER, "60", "");
        p("Corners", "chamfer.angleMax", "Maximum eligible corner (degrees)", Type.NUMBER, "120", "");
        p("Courtyards", "court.chance", "Enclosed courtyard chance", Type.PERCENT, "0", "Once per size-eligible building; separate from open U-shaped recesses.");
        p("Courtyards", "court.count", "Maximum holes", Type.NUMBER, "1", "");
        p("Courtyards", "court.areaMin", "Minimum eligible finished area", Type.AREA, "400", "");
        p("Courtyards", "court.sizeMin", "Hole side min", Type.LENGTH, "4", "");
        p("Courtyards", "court.sizeMax", "Hole side max", Type.LENGTH, "10", "");
        p("Courtyards", "court.thickness", "Minimum surrounding thickness", Type.LENGTH, "3", "");
        p("Validation & search", "valid.wallMin", "Minimum wall length", Type.LENGTH, "0.25", "");
        p("Validation & search", "valid.wingMin", "Minimum final wing width", Type.LENGTH, "2", "");
        p("Validation & search", "valid.cornerMin", "Minimum corner angle (degrees)", Type.NUMBER, "20", "");
        p("Validation & search", "valid.epsilon", "Numerical tolerance", Type.LENGTH, "0.001", "Allowed 0.000001\u20130.01 m. Area epsilon is 0.000001 square metres.");
        p("Validation & search", "search.layouts", "Layout attempts", Type.NUMBER, "24", "");
        p("Validation & search", "search.additions", "Attempts per addition", Type.NUMBER, "16", "");
        p("Validation & search", "search.report", "Show detailed generation report", Type.BOOL, "false", "");
        p("Connections", "connector.chance", "Deliberate connector chance", Type.PERCENT, "0", "Short narrow links between a parent and a substantial wing");
        p("Connections", "connector.lengthMin", "Connector length min", Type.LENGTH, "1", "");
        p("Connections", "connector.lengthMax", "Connector length max", Type.LENGTH, "3", "");
        p("Building orientation", "orientation.mode", "Whole-building orientation", Type.CHOICE, "Frontage", "Attached rows retain their coordinated frontage", "Frontage", "Weighted", "Continuous");
        p("Building orientation", "orientation.weights", "Relative angles (degrees:weight)", Type.TEXT, "0:80,-10:10,10:10", "Independent of section deflections; relative to actual road or lot frontage");
        p("Building orientation", "orientation.min", "Continuous orientation min (degrees)", Type.NUMBER, "-15", "");
        p("Building orientation", "orientation.max", "Continuous orientation max (degrees)", Type.NUMBER, "15", "");
        p("Local details", "detail.counts", "Count weights (blank = uniform 1 to max)", Type.TEXT, "", "Explicit zero counts are supported");
        p("Major recesses", "recess.counts", "Count weights (blank = uniform 1 to max)", Type.TEXT, "", "");
        p("Major recesses", "recess.sides", "Eligible sides (comma separated)", Type.TEXT, "front,side,rear", "");
        p("Major recesses", "recess.positionMin", "Edge position min", Type.PERCENT, "0", "");
        p("Major recesses", "recess.positionMax", "Edge position max", Type.PERCENT, "100", "");
        p("Validation & search", "search.buildings", "Maximum building candidates per run", Type.NUMBER, "5000", "Practical limit 1–50000; cancellation remains available");
        p("Corners", "chamfer.faceMin", "Chamfer face angle min (degrees)", Type.NUMBER, "30", "Angle to the incoming wall, independent of section deflection");
        p("Corners", "chamfer.faceMax", "Chamfer face angle max (degrees)", Type.NUMBER, "60", "");
        p("Rows", "row.cornerFamilies", "End-unit family weights (blank = normal)", Type.TEXT, "", "Applied to the ends of attached groups; party walls remain protected");
        String F = "Footprint", L = "Lot & setbacks", A = "Attachment", D = "Driveway", Y = "Yard & tags";
        p(F, "fp.areaMin", "Footprint area min", Type.AREA, "110", "Ground area of one unit");
        p(F, "fp.areaMax", "Footprint area max", Type.AREA, "160", "");
        p(F, "fp.maxWidth", "Max width (0 = none)", Type.LENGTH, "0", "Caps the width along the street; area is kept by going deeper");
        p(F, "fp.maxDepth", "Max depth (0 = none)", Type.LENGTH, "0", "Caps the depth into the lot");
        p(F, "fp.fillLot", "Fill lot width (lot mode)", Type.BOOL, "false", "Buildings fill the buildable lot instead of floating as a rectangle (compact/urban lots)");
        p(L, "road.rowOffset", "Road centre to lot line", Type.LENGTH, "6", "Road mode only: half road + sidewalk/verge");
        p(L, "set.frontMin", "Front setback min", Type.LENGTH, "7", "Lot line to front wall");
        p(L, "set.frontMax", "Front setback max", Type.LENGTH, "12", "");
        p(L, "set.sideMin", "Side setback min", Type.LENGTH, "1.5", "Lot mode only");
        p(L, "set.sideMax", "Side setback max", Type.LENGTH, "3", "");
        p(L, "set.rearMin", "Rear setback min", Type.LENGTH, "4", "Lot mode only");
        p(L, "gap.min", "Gap between groups min", Type.LENGTH, "6", "Road mode: space between buildings (or rows)");
        p(L, "gap.max", "Gap between groups max", Type.LENGTH, "12", "");
        p(L, "lot.depthMin", "Virtual lot depth min", Type.LENGTH, "30", "Road mode: how far back sheds may go");
        p(L, "lot.depthMax", "Virtual lot depth max", Type.LENGTH, "45", "");
        p(L, "rot.jitter", "Random rotation +/- (deg)", Type.NUMBER, "0", "Only for single detached buildings");
        p(L, "row.maxBend", "Row max road bend", Type.LENGTH, "1.5", "Rows are cut short where the road bends further than this");
        p(A, "att.groups", "Group sizes (size:weight, ...)", Type.TEXT, "1:100", "1 = detached, 2 = semi-detached, 3+ = rows. Example 1:50,2:20,4:20,6:10");
        p(D, "drv.mode", "Driveway", Type.CHOICE, "Mixed", "", "None", "Front", "Side", "Mixed");
        p(D, "drv.chance", "Driveway chance", Type.PERCENT, "100", "");
        p(D, "drv.width", "Driveway width", Type.LENGTH, "3.5", "");
        p(D, "drv.minLen", "Min driveway length", Type.LENGTH, "3", "No driveway if the front yard is shorter than this");
        p(D, "drv.tags", "Driveway tags (k=v;k=v)", Type.TEXT, "highway=service;service=driveway", "");
        p(D, "drv.connect", "Connect to road", Type.BOOL, "true", "Insert a junction node into the road way");
        p(Y, "acc.chance", "Shed / outbuilding chance", Type.PERCENT, "30", "");
        p(Y, "acc.sizeMin", "Outbuilding size min", Type.LENGTH, "2.5", "");
        p(Y, "acc.sizeMax", "Outbuilding size max", Type.LENGTH, "4", "");
        p(Y, "acc.tags", "Outbuilding tags", Type.TEXT, "building=shed", "");
        p(Y, "fence.mode", "Front wall / fence", Type.CHOICE, "None", "", "None", "Front");
        p(Y, "fence.chance", "Fence chance", Type.PERCENT, "100", "");
        p(Y, "fence.tags", "Fence tags", Type.TEXT, "barrier=wall", "");
        p(Y, "fence.gate", "Gate gap width", Type.LENGTH, "3", "0 = no gap");
        p(Y, "tag.building", "Building tags", Type.TEXT, "tobetagged=yes", "Applied to every building (use the Create Building Tags tool afterwards)");
        p(Y, "clr.building", "Clearance to other buildings", Type.LENGTH, "1", "");
    }
    public static Param param(String key) { return BY_KEY.get(key); }

    public String name, description = "";
    public final Map<String, String> values = new LinkedHashMap<>();
    public final List<Form> forms = new ArrayList<>();

    public HouseStyle(String name) { this.name = name; }

    public HouseStyle set(String key, String val) { values.put(key, val); return this; }
    public String str(String key) { String v = values.get(key); if (v != null) return v; Param q = BY_KEY.get(key); return q == null ? "" : q.def; }
    public double num(String key) { try { return Double.parseDouble(str(key).trim()); } catch (NumberFormatException e) { return 0; } }
    public boolean bool(String key) { return "true".equalsIgnoreCase(str(key)); }
    public HouseStyle form(String name, double w, double rMin, double rMax, double shapeChance, double minCut, double dMin, double dMax, double bump, String angles) {
        Form f = new Form(); f.name = name; f.weight = w; f.ratioMin = rMin; f.ratioMax = rMax; f.shapeChance = shapeChance;
        f.minCut = minCut; f.cutDepthMin = dMin; f.cutDepthMax = dMax; f.bumpShare = bump; f.angles = angles; forms.add(f); return this;
    }
    public HouseStyle copy() {
        HouseStyle s = new HouseStyle(name); s.description = description; s.values.putAll(values);
        for (Form f : forms) s.forms.add(f.copy()); return s;
    }

    // ---- serialisation: one URL-encoded line per style, easy to export / share ----
    private static String enc(String s) { try { return URLEncoder.encode(s, "UTF-8"); } catch (UnsupportedEncodingException e) { return s; } }
    private static String dec(String s) { try { return URLDecoder.decode(s, "UTF-8"); } catch (UnsupportedEncodingException e) { return s; } }

    public String serialize() {
        StringBuilder sb = new StringBuilder("version=3&name=" + enc(name) + "&desc=" + enc(description));
        Map<String,String> persisted=new LinkedHashMap<>();
        for(Param param:PARAMS) persisted.put(param.key,str(param.key));
        persisted.putAll(values);
        for (Map.Entry<String, String> e : persisted.entrySet()) sb.append("&p.").append(enc(e.getKey())).append('=').append(enc(e.getValue()));
        for (Form f : forms) sb.append("&form=").append(enc(String.join("|", enc(f.name), String.valueOf(f.enabled), String.valueOf(f.weight),
            String.valueOf(f.ratioMin), String.valueOf(f.ratioMax), String.valueOf(f.areaScale), String.valueOf(f.shapeChance), String.valueOf(f.minCut),
            String.valueOf(f.cutDepthMin), String.valueOf(f.cutDepthMax), String.valueOf(f.bumpShare), enc(f.angles))));
        return sb.toString();
    }
    public static HouseStyle parse(String line) {
        HouseStyle s = new HouseStyle("Style");boolean named=false;
        for (String kv : line.trim().split("&")) {
            int i = kv.indexOf('='); if (i < 0) continue;
            String k = dec(kv.substring(0, i)), v = dec(kv.substring(i + 1));
            if (k.equals("name")) {s.name = v;named=true;} else if (k.equals("desc")) s.description = v;
            else if (k.startsWith("p.")) s.values.put(k.substring(2), v);
            else if (k.equals("form")) try {
                String[] t = v.split("\\|", -1); Form f = new Form();
                f.name = dec(t[0]); f.enabled = Boolean.parseBoolean(t[1]); f.weight = Double.parseDouble(t[2]); f.ratioMin = Double.parseDouble(t[3]);
                f.ratioMax = Double.parseDouble(t[4]); f.areaScale = Double.parseDouble(t[5]); f.shapeChance = Double.parseDouble(t[6]);
                f.minCut = Double.parseDouble(t[7]); f.cutDepthMin = Double.parseDouble(t[8]); f.cutDepthMax = Double.parseDouble(t[9]);
                f.bumpShare = Double.parseDouble(t[10]); f.angles = dec(t[11]); s.forms.add(f);
            } catch (RuntimeException ex) { throw new IllegalArgumentException("Invalid serialized form: " + v, ex); }
        }
        if(!named || s.name.trim().isEmpty())throw new IllegalArgumentException("A serialized style needs a non-empty name= field");
        s.validate();
        if (s.forms.isEmpty()) s.form("Default", 1, 0.8, 1.3, 0.3, 2, 0.6, 1.8, 0.3, "90");
        return s;
    }

    public boolean compound() { return "Compound".equals(str("engine")); }

    /** Preferred range is sampled first; these bounds govern accepted net area in Compound. */
    public double[] areaBounds(double scale) {
        double flex=compound() && str("area.rangeMode").equals("Target")?num("area.rangeFlex")/100:0;
        double min=num("fp.areaMin")*(1-flex),max=num("fp.areaMax")*(1+flex);
        if(num("area.hardMin")>0)min=Math.max(min,num("area.hardMin"));
        if(num("area.hardMax")>0)max=Math.min(max,num("area.hardMax"));
        return new double[]{min*scale,max*scale};
    }

    /** Reject invalid edits/imports rather than silently replacing user values. Unknown keys survive. */
    public void validate() {
        for (Param p : PARAMS) {
            String v = str(p.key);
            if (p.type == Type.CHOICE && !Arrays.asList(p.choices).contains(v))
                throw new IllegalArgumentException(p.label + ": choose " + Arrays.toString(p.choices));
            if (p.type == Type.BOOL && !v.equalsIgnoreCase("true") && !v.equalsIgnoreCase("false"))
                throw new IllegalArgumentException(p.label + ": use true or false");
            if (p.type == Type.NUMBER || p.type == Type.LENGTH || p.type == Type.AREA || p.type == Type.PERCENT) {
                double n;
                try { n = Double.parseDouble(v); } catch (NumberFormatException e) { throw new IllegalArgumentException(p.label + ": enter a number"); }
                if (!Double.isFinite(n) || (n < 0 && !p.key.equals("angle.min") && !p.key.equals("angle.max") && !p.key.equals("orientation.min") && !p.key.equals("orientation.max")))
                    throw new IllegalArgumentException(p.label + ": invalid finite value");
                if (p.type == Type.PERCENT && n > 100) throw new IllegalArgumentException(p.label + ": use 0–100");
            }
            if (p.key.endsWith("Min")) {
                String max = p.key.substring(0, p.key.length() - 3) + "Max";
                if (BY_KEY.containsKey(max) && num(max) != 0 && num(p.key) > num(max))
                    throw new IllegalArgumentException(p.label + " exceeds its maximum");
            }
        }
        if (num("fp.areaMin") <= 0 || num("fp.areaMax") < num("fp.areaMin")) throw new IllegalArgumentException("Footprint area: require 0 < minimum <= maximum");
        double[] allowed=areaBounds(1);
        if(allowed[0]<=0 || allowed[1]<allowed[0] || Math.max(num("fp.areaMin"),allowed[0])>Math.min(num("fp.areaMax"),allowed[1]))throw new IllegalArgumentException("Preferred size and absolute area bounds must overlap; flexibility must be less than 100%");
        if (num("angle.min") > num("angle.max")) throw new IllegalArgumentException("Section angle minimum exceeds maximum");
        if (num("search.layouts") < 1 || num("search.layouts") > 200 || num("search.additions") < 1 || num("search.additions") > 100)
            throw new IllegalArgumentException("Search limits: layouts 1–200; per-addition attempts 1–100");
        for (String k : new String[]{"detail.count", "recess.count", "chamfer.count", "court.count", "add.maxGeneration"})
            if (num(k) > 32 || num(k) != Math.rint(num(k))) throw new IllegalArgumentException(k + ": use an integer from 0 to 32");
        if (num("valid.epsilon") < 0.000001 || num("valid.epsilon") > 0.01) throw new IllegalArgumentException("Numerical tolerance must be 0.000001–0.01 metres");
        if (num("orientation.min")>num("orientation.max")) throw new IllegalArgumentException("Orientation minimum exceeds maximum");
        if (num("search.buildings")<1 || num("search.buildings")>50000 || num("search.buildings")!=Math.rint(num("search.buildings"))) throw new IllegalArgumentException("Building candidate limit must be 1–50000");
        if (num("search.layouts")!=Math.rint(num("search.layouts")) || num("search.additions")!=Math.rint(num("search.additions"))) throw new IllegalArgumentException("Attempt counts must be integers");
        double totalGroupWeight=0;
        for(String entry:str("att.groups").split("[,; ]+")) {
            String[] pair=entry.split(":",-1);
            try {
                int size=Integer.parseInt(pair[0]);double weight=pair.length==1?1:Double.parseDouble(pair[1]);
                if(pair.length>2 || size<1 || size>128 || !Double.isFinite(weight) || weight<0 || weight>100000)throw new NumberFormatException();
                totalGroupWeight+=weight;
            } catch(NumberFormatException ex) {throw new IllegalArgumentException("Group sizes: use sizes 1–128 and weights 0–100000 as size:weight");}
        }
        if(totalGroupWeight<=0 || totalGroupWeight>1000000)throw new IllegalArgumentException("Group weights total must not exceed 1000000");
        int[][] groups=groupTable();
        for(int[] group:groups) if(group[0]>128 || group[1]<=0) throw new IllegalArgumentException("Attached groups must be 1–128 with finite positive weights");
        if (compound()) {
            CompoundFootprints.table(str("orientation.weights"),null,false);
            if(!str("row.cornerFamilies").trim().isEmpty()) CompoundFootprints.table(str("row.cornerFamilies"),new String[]{"rectangle","L","T","U","compound","free","courtyard"},false);
            if(num("chamfer.min")>num("chamfer.max") || num("chamfer.faceMin")<=0 || num("chamfer.faceMax")>=180) throw new IllegalArgumentException("Chamfer sizes must be ordered and face angles between 0 and 180 degrees");
            if(num("valid.wallMin")<4*num("valid.epsilon") || num("valid.wingMin")<4*num("valid.epsilon") || num("add.connectorMin")<4*num("valid.epsilon") || num("valid.cornerMin")<=0 || num("valid.cornerMin")>=180)
                throw new IllegalArgumentException("Wall, wing and connection minima must exceed 4 × numerical tolerance; corner limit must be between 0 and 180 degrees");
            if(!str("detail.counts").trim().isEmpty()) CompoundFootprints.table(str("detail.counts"),null,true);
            if(!str("recess.counts").trim().isEmpty()) CompoundFootprints.table(str("recess.counts"),null,true);
            for(String prefix:new String[]{"detail","recess"}) for(String side:str(prefix+".sides").split("[,; ]+"))
                if(!Arrays.asList("front","side","rear").contains(side)) throw new IllegalArgumentException(prefix+" sides: use front, side, rear");
            CompoundFootprints.table(str("add.counts"), null, true);
            CompoundFootprints.table(str("body.families"), new String[]{"rectangle","L","T","U","compound","free","courtyard"}, false);
            CompoundFootprints.table(str("add.sides"), new String[]{"front","side","rear"}, false);
            CompoundFootprints.table(str("angle.weights"), null, false);
            if (num("body.shareMin") <= 0 || num("add.widthMin") <= 0 || num("add.depthMin") <= 0 || num("add.ratioMin") <= 0)
                throw new IllegalArgumentException("Body share, addition dimensions and aspect ratios must be positive");
        }
        for (Form f : forms) if (!Double.isFinite(f.weight + f.ratioMin + f.ratioMax + f.areaScale + f.shapeChance + f.minCut + f.cutDepthMin + f.cutDepthMax + f.bumpShare)
            || f.weight < 0 || f.ratioMin <= 0 || f.ratioMax < f.ratioMin || f.areaScale <= 0 || f.shapeChance < 0 || f.shapeChance > 1
            || f.minCut < 0 || f.cutDepthMin < 0 || f.cutDepthMax < f.cutDepthMin || f.bumpShare < 0 || f.bumpShare > 1)
            throw new IllegalArgumentException("Invalid range in form " + f.name);
    }

    /** Parse "k=v;k=v" into an ordered map. */
    public static Map<String, String> parseTags(String s) {
        Map<String, String> m = new LinkedHashMap<>();
        for (String part : s.split(";")) { int i = part.indexOf('='); if (i > 0) m.put(part.substring(0, i).trim(), part.substring(i + 1).trim()); }
        return m;
    }
    /** Weighted group-size table from "1:50,2:20". */
    public int[][] groupTable() {
        List<int[]> l = new ArrayList<>();
        for (String part : str("att.groups").split("[,; ]+")) {
            String[] t = part.split(":");
            try { int n = Integer.parseInt(t[0].trim()); double w = t.length > 1 ? Double.parseDouble(t[1].trim()) : 1; if (n >= 1 && w > 0) l.add(new int[]{n, (int) Math.round(w * 100)}); }
            catch (NumberFormatException ignored) { }
        }
        if (l.isEmpty()) l.add(new int[]{1, 100});
        return l.toArray(new int[0][]);
    }
}
