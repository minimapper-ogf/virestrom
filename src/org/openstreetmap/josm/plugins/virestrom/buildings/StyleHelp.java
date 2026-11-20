package org.openstreetmap.josm.plugins.virestrom.buildings;

import java.util.*;

/** User-facing organization and architectural explanations, independent of storage keys. */
final class StyleHelp {
    static final String[] PAGES={"1  Size & character","2  Wings & growth","3  Angles & detail","4  Placement & rows","5  Extras & tags","6  Advanced","7  Body forms"};
    static String page(HouseStyle.Param p) {
        if(p.key.equals("schema.version"))return PAGES[5];
        if(p.key.startsWith("valid.")||p.key.startsWith("search.")||p.key.equals("area.tolerance")||p.key.startsWith("area.hard")||p.key.equals("area.fit"))return PAGES[5];
        if(p.group.equals("Identity")||p.group.equals("Area & body")||p.group.equals("Footprint")||p.key.startsWith("area."))return PAGES[0];
        if(p.group.equals("Major additions")||p.group.equals("Attachment & growth")||p.group.equals("Connections"))return PAGES[1];
        if(p.group.equals("Section angles")||p.group.equals("Building orientation")||p.group.equals("Major recesses")||p.group.equals("Local details")||p.group.equals("Corners")||p.group.equals("Courtyards"))return PAGES[2];
        if(p.group.equals("Lot & setbacks")||p.group.equals("Attachment")||p.group.equals("Rows"))return PAGES[3];
        return PAGES[4];
    }
    static String group(HouseStyle.Param p) {
        if(p.key.startsWith("area.hard")||p.key.equals("area.fit")||p.key.equals("area.tolerance"))return "Area limits & fitting";
        if(p.key.startsWith("area.")||p.key.startsWith("fp.area"))return "Target building size";
        if(p.key.startsWith("fp.max")||p.key.equals("fp.fillLot"))return "Building envelope";
        if(p.group.equals("Area & body"))return "Main shape";
        if(p.group.equals("Identity"))return "Style identity";
        if(p.key.startsWith("valid."))return "Geometry quality";
        if(p.key.startsWith("search."))return "Search & reports";
        return p.group;
    }
    static int priority(HouseStyle.Param p) {
        if(p.key.equals("fp.areaMin"))return -100;
        if(p.key.equals("fp.areaMax"))return -99;
        if(p.key.equals("area.rangeMode"))return -98;
        if(p.key.equals("area.rangeFlex"))return -97;
        return 0;
    }
    static String label(HouseStyle.Param p) {
        switch(p.key){case "fp.areaMin":return "Preferred area — from";case "fp.areaMax":return "Preferred area — to";
            case "area.rangeFlex":return "Fit flexibility beyond range";
            case "body.families":return "Starting shapes";case "add.counts":return "How many substantial additions?";
            case "add.sides":return "Where additions attach";case "att.groups":return "Detached houses or attached rows";
            case "angle.weights":return "Wing deflections";case "orientation.weights":return "Building rotations";
            case "detail.counts":return "Small-detail count choices";case "recess.counts":return "Major-recess count choices";
            case "row.cornerFamilies":return "Shapes for end units";case "area.tolerance":return "Precision around a sampled target";
            case "area.fit":return "When a layout cannot fit";default:return p.label;}
    }
    static String description(String page) {
        if(page.equals(PAGES[0]))return "Start with the ground area, choose how simple or expanded the buildings should be, then preview. Area includes wings and subtracts courtyard holes; it is not total floor area.";
        if(page.equals(PAGES[1]))return "Wings make substantial connected rooms or halls. For a convincing first style, try 0–2 additions; use 3–5 and earlier-parent growth for buildings expanded over time. Keep small facade detail separate.";
        if(page.equals(PAGES[2]))return "Turn a wing without rotating the whole house. Add major recesses or small facade details only when they improve the silhouette. Broad angles work best with substantial, clean attachments.";
        if(page.equals(PAGES[3]))return "Setbacks and gaps control the street, not just individual footprints. Width/depth caps, lot boundaries and obstacles stay firm even when the size range is a preference.";
        if(page.equals(PAGES[4]))return "Extras are separate objects with their own dimensions. Building tags are fully editable; the category never invents detailed uses or businesses.";
        if(page.equals(PAGES[5]))return "Normally leave these settings alone. Join cleanup removes tiny accidental seams before deliberate facade details are applied. Search budgets trade generation time for more fitting attempts.";
        return "Body forms control depth/frontage proportions. 0.5 is broad and shallow, 1 is roughly square, 2 is narrow and deep. Legacy forms also carry the original notch controls; Compound uses the dedicated Wings and Detail pages.";
    }
    static String help(HouseStyle.Param p) {
        switch(p.key) {
            case "fp.areaMin":case "fp.areaMax":return "Ground footprint of one finished building, including all additions and subtracting holes. Set the range here first; a target is sampled for each building.";
            case "area.rangeMode":return "Compound engine: Target tries the preferred range first, then allows the configured size flexibility if fitting fails. Strict: never emit outside the preferred range. Existing saved styles retain Strict.";
            case "area.rangeFlex":return "Compound engine: extra allowance beyond the preferred lower/upper areas, used only in Target mode after attempts at the preferred size. 15% allows a 100–200 m² preference to fit within 85–230 m².";
            case "area.hardMin":case "area.hardMax":return "Compound engine: optional absolute area boundary in either size mode. 0 means no extra boundary. Lot, obstacle and dimensional constraints remain mandatory.";
            case "area.distribution":return "Uniform samples the entire preferred area range evenly. Triangular favors sizes near its middle.";
            case "area.tolerance":return "Numerical accuracy around each sampled target; this is separate from preferred-range flexibility. Usually keep 2%.";
            case "area.fit":return "Skip reports a failed site. Simpler makes one final plain-body attempt. Resample also tries different preferred sizes. Every accepted result still obeys the selected size policy.";
            case "body.families":return "Rectangle deliberately has no wings. L/T/U establish an attachment relationship; Compound and Free allow varied successive growth. Share is a sampling preference, not a guaranteed final population frequency.";
            case "add.counts":return "Choose counts of major wings, not tiny facade cuts. Zero keeps simple buildings. Relative weights 1 and 3 mean a 25%/75% choice. Rectangle has no wings; T/U starting structures use at least two when growth is enabled.";
            case "add.chance":return "Chance of attempting each wing selected by the count table. Keep 100% at first and control simple buildings with the zero-count row; lower values skip some requested wings.";
            case "add.sides":return "Relative choices of front, side or rear attachment in the building's own frontage frame. Front faces the road. Attached units protect party walls and constrain growth to their slot.";
            case "add.maxGeneration":return "Main body is generation 0. Limit 1 allows wings on the body; 2 also permits wings on wings. Zero stops major additions.";
            case "add.positionMin":case "add.positionMax":return "Allowed positions along a parent wall: 0% and 100% are opposite ends, 50% is centered. Corner attachment chance can choose an endpoint instead.";
            case "angle.mode":return "Orthogonal keeps parent axes; Weighted uses the angle table; Continuous samples any value in its range; Context aligns to actual placement frontage. Turn chance is applied separately.";
            case "angle.chance":return "Chance of consulting the deflection settings for each new section. A weighted choice of 0° still gives an aligned wing, so this is not the final percentage of angled buildings.";
            case "orientation.mode":return "Frontage follows the real road/lot. Weighted picks a relative rotation from a table. Continuous samples the whole allowed range. Attached rows retain their common frontage.";
            case "valid.wallMin":return "Reject final wall segments shorter than this. Increase it to prevent tiny segments, but expect more retries. Join cleanup removes small accidental seams before this validation.";
            case "valid.cornerMin":return "Reject very acute corners left by geometry operations. This is a shape-quality limit, not a menu of permitted wing deflections.";
            case "add.shareMin":case "add.shareMax":return "Net new area added by each wing, as a percentage of the final target. Overlap with earlier sections is counted once. A 20% wing on 200 m² adds about 40 m².";
            case "body.shareMin":case "body.shareMax":return "Portion of the finished area belonging to the original main body when wings exist. A smaller share leaves more area for expansions; incompatible shares cause retries.";
            case "add.earlier":return "Chance of attaching a new wing to an earlier wing instead of the main body. Higher values suggest successive historical expansions.";
            case "add.corner":return "Chance of putting the attachment at an end of the wall rather than an interior position. The root is fitted flush to avoid small triangular leftovers.";
            case "angle.weights":case "angle.min":case "angle.max":return "Signed deflection from the parent axes: 0 continues them, negative/positive turns either way. This changes wings, not the entire building.";
            case "orientation.weights":case "orientation.min":case "orientation.max":return "Rotation of the entire detached building relative to the observed road or lot frontage. Attached rows preserve their coordinated frontage.";
            case "detail.outward":return "Percentage of small details that project outward rather than recess inward. This does not control major wings.";
            case "detail.depthMin":return "Smallest deliberate facade projection/recess depth. Use roughly 0.8–1.5 m for visible features; tiny values create busy silhouettes.";
            case "detail.counts":case "recess.counts":return "Optional explicit count distribution. With automatic counts, choose a number from 1 to Maximum count after the building-level chance succeeds. An explicit zero is allowed.";
            case "att.groups":return "1 means detached, 2 semi-detached, 3 or more a terrace. Share is the chance of choosing that group size; one run still uses one category.";
            case "court.chance":return "A deliberate enclosed hole, emitted as a multipolygon. Usually leave off for residential styles; open U-shaped yards are not holes.";
            case "valid.featureMin":return "Largest accidental step/tooth considered tiny at a section join. Applied before intentional facade details. 0 disables cleanup; larger values may suppress subtle joins.";
            case "valid.cleanupBudget":return "Maximum percentage of footprint area that join cleanup may change. The result is still solved and checked for final size, widths, topology and lot fit.";
            case "valid.epsilon":return "Floating-point comparison tolerance in metres, not a visible feature size. Keep 0.001 m unless debugging; do not use this to control cuts.";
            case "engine":return "Compound grows connected sections and supports the new size policy and cleanup. Legacy preserves the original saved-style workflow; duplicate before converting.";
            case "schema.version":return "Storage format metadata. Preserved automatically; it is not an architectural control.";
            default:break;
        }
        if(!p.tip.isEmpty())return p.tip;
        String subject=group(p).toLowerCase(Locale.ROOT);
        if(p.key.endsWith(".chance"))return "Chance from 0 to 100% that this operation is attempted. Zero turns it off. Successful fitting can lower its visible frequency.";
        if(p.type==HouseStyle.Type.PERCENT)return "A percentage from 0 to 100, independently editable for "+subject+". Zero and 100 select the two extremes.";
        if(p.type==HouseStyle.Type.LENGTH)return "Distance for "+subject+", in the displayed units. Values are stored internally in metres. From/to fields define a sampling range; explicit maximum caps remain firm.";
        if(p.type==HouseStyle.Type.AREA)return "Ground area in the displayed square units, stored internally in square metres.";
        if(p.key.contains("tags"))return "OSM tags separated by semicolons, for example building=house;name=Example. These tags do not choose the geometry category.";
        if(p.type==HouseStyle.Type.BOOL)return "Enable or disable this behavior for "+subject+".";
        if(p.type==HouseStyle.Type.NUMBER)return "A numeric setting for "+subject+". Count fields use whole numbers; degree fields are angles and are not converted with length units.";
        if(p.type==HouseStyle.Type.CHOICE)return "Select the behavior for "+subject+". Related ranges remain editable in this section.";
        return "Independent settings for "+subject+". Values are saved with the style and included in export/import.";
    }
    static String html(String s){return s.replace("&","&amp;").replace("<","&lt;").replace(">","&gt;");}
}
