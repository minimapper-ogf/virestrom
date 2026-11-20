package org.openstreetmap.josm.plugins.virestrom.buildings;

import java.util.ArrayList;
import java.util.List;

/** Built-in starter styles. Duplicate and edit them in the Style Editor; add more here as territories grow. */
public final class StylePresets {
    private StylePresets() {}

    public static List<HouseStyle> all() {
        List<HouseStyle> l = new ArrayList<>();

        HouseStyle mw = new HouseStyle("US Midwest - large lots (original behaviour)");
        mw.description = "Detached houses on big suburban/rural lots with driveways and sheds.";
        mw.set("fp.areaMin", "117").set("fp.areaMax", "143").set("road.rowOffset", "6").set("set.frontMin", "10").set("set.frontMax", "18")
          .set("gap.min", "17").set("gap.max", "24").set("set.sideMin", "3").set("set.sideMax", "8").set("set.rearMin", "8")
          .set("lot.depthMin", "40").set("lot.depthMax", "70").set("drv.mode", "Mixed").set("acc.chance", "40").set("acc.sizeMin", "2.4").set("acc.sizeMax", "3.7");
        mw.form("Deep", 1, 2.4, 3.0, 0.8, 2.4, 0.6, 2.4, 0.3, "90")
          .form("60s ranch", 1, 0.62, 0.8, 0.45, 1.8, 0.6, 2.4, 0.3, "90")
          .form("Square", 1, 0.9, 1.1, 0.3, 2.4, 0.6, 2.4, 0.3, "90,45");
        l.add(mw);

        HouseStyle tract = new HouseStyle("US Suburban - tract homes");
        tract.description = "Smaller lots, front garage driveways, modest setbacks.";
        tract.set("fp.areaMin", "130").set("fp.areaMax", "190").set("road.rowOffset", "7").set("set.frontMin", "6").set("set.frontMax", "9")
             .set("gap.min", "4").set("gap.max", "7").set("set.sideMin", "1.5").set("set.sideMax", "3").set("set.rearMin", "5")
             .set("drv.mode", "Mixed").set("drv.width", "3.2").set("acc.chance", "25");
        tract.form("Two-story", 1, 0.8, 1.2, 0.4, 2.4, 0.6, 1.8, 0.4, "90,45").form("Ranch", 1, 0.5, 0.75, 0.5, 2.4, 0.6, 1.8, 0.3, "90");
        l.add(tract);

        HouseStyle latam = new HouseStyle("Latin America - compact lots (mostly detached, some rows)");
        latam.description = "Narrow deep lots, buildings near the street behind a front wall with a gate, occasional terraces of 2-6 units.";
        latam.set("fp.areaMin", "60").set("fp.areaMax", "110").set("fp.maxWidth", "8").set("road.rowOffset", "5.5")
             .set("set.frontMin", "1.5").set("set.frontMax", "3.5").set("gap.min", "0.8").set("gap.max", "2.5")
             .set("set.sideMin", "0.4").set("set.sideMax", "1.2").set("set.rearMin", "3").set("fp.fillLot", "true")
             .set("lot.depthMin", "18").set("lot.depthMax", "30").set("att.groups", "1:50,2:15,3:15,4:10,6:10")
             .set("drv.mode", "None").set("acc.chance", "10").set("acc.sizeMin", "2").set("acc.sizeMax", "3")
             .set("fence.mode", "Front").set("fence.tags", "barrier=wall").set("fence.gate", "2.8").set("row.maxBend", "1.2");
        latam.form("Casa", 1, 1.6, 2.6, 0.35, 1.5, 0.5, 1.2, 0.7, "90");
        l.add(latam);

        HouseStyle terrace = new HouseStyle("Europe - terraced rows");
        terrace.description = "Long runs of narrow, deep units sharing party walls; small front gardens, no driveways.";
        terrace.set("fp.areaMin", "55").set("fp.areaMax", "75").set("road.rowOffset", "5").set("set.frontMin", "2").set("set.frontMax", "4")
               .set("gap.min", "6").set("gap.max", "14").set("set.sideMin", "1").set("set.sideMax", "2").set("set.rearMin", "6")
               .set("att.groups", "4:25,6:30,8:25,10:20").set("drv.mode", "None").set("acc.chance", "15").set("acc.sizeMin", "2").set("acc.sizeMax", "3")
               .set("fence.mode", "Front").set("fence.gate", "1").set("lot.depthMin", "22").set("lot.depthMax", "32").set("row.maxBend", "1.5");
        terrace.form("Terrace unit", 1, 1.6, 2.2, 0.3, 1.2, 0.5, 0.9, 1.0, "90,45");
        l.add(terrace);
        l.addAll(compoundPresets());
        return l;
    }
    public static List<HouseStyle> compoundPresets() {
        List<HouseStyle> l=new ArrayList<>();
        HouseStyle american=compound("American suburban — restrained","Residential",110,190,"0:55,1:35,2:10");
        american.set("body.families","rectangle:40,L:25,free:35").set("angle.mode","Orthogonal").set("angle.chance","0")
            .set("detail.chance","35").set("recess.chance","0").set("chamfer.chance","0").set("drv.mode","Mixed").set("acc.chance","25");l.add(american);
        HouseStyle modern=compound("Modern European detached","Residential",100,200,"0:45,1:40,2:15");
        modern.set("angle.chance","10").set("detail.chance","15").set("recess.chance","5");l.add(modern);
        HouseStyle varied=compound("Luxembourg-inspired detached — varied","Residential",110,210,"0:20,1:25,2:25,3:20,4:10");
        varied.set("angle.chance","35").set("angle.weights","0:60,-10:10,10:10,-25:7.5,25:7.5,-40:2.5,40:2.5").set("detail.chance","45").set("detail.outward","80");l.add(varied);
        HouseStyle expanded=compound("Luxembourg-inspired — expanded over time","Residential",150,300,"1:15,2:20,3:25,4:25,5:15");
        expanded.set("body.families","L:15,T:10,U:5,compound:30,free:40").set("add.earlier","65")
            .set("angle.chance","45").set("angle.weights","0:45,-10:12.5,10:12.5,-25:10,25:10,-40:5,40:5").set("body.shareMin","40").set("body.shareMax","60").set("detail.chance","25");l.add(expanded);
        HouseStyle terrace=compound("European terraces — frontage-led","Residential",60,100,"0:30,1:45,2:25");
        terrace.set("att.groups","3:20,4:30,6:30,8:20").set("body.families","free:100").set("add.sides","rear:100")
            .set("body.shareMin","65").set("body.shareMax","80").set("detail.chance","15").set("recess.chance","0")
            .set("row.maxBend","0.7").set("angle.mode","Context").set("set.frontMin","2").set("set.frontMax","4");l.add(terrace);
        HouseStyle compact=compound("Commercial — compact street frontage","Commercial",250,650,"0:20,1:30,2:30,3:20");
        compact.set("court.chance","0.5").set("court.areaMin","450").set("set.frontMin","1").set("set.frontMax","3");l.add(compact);
        HouseStyle offices=compound("Commercial — offices and compound buildings","Commercial",400,1600,"0:15,1:20,2:25,3:25,4:15");
        offices.set("court.chance","1").set("court.areaMin","650").set("add.widthMin","4").set("add.depthMin","4")
            .set("lot.depthMin","65").set("lot.depthMax","100");l.add(offices);
        HouseStyle hall=compound("Industrial — simple hall","Industrial",500,2500,"0:60,1:30,2:10");
        hall.set("body.families","rectangle:45,free:55").set("angle.chance","5").set("detail.chance","10")
            .set("recess.chance","0").set("chamfer.chance","0").set("lot.depthMin","80").set("lot.depthMax","140");
        hall.forms.get(0).ratioMin=1.5;hall.forms.get(0).ratioMax=3;l.add(hall);
        HouseStyle factory=compound("Industrial — expanded workshop/factory","Industrial",600,3000,"1:10,2:15,3:20,4:20,5:20,6:15");
        factory.set("body.families","compound:45,free:55").set("add.earlier","65").set("angle.chance","20")
            .set("body.shareMin","25").set("body.shareMax","45").set("add.shareMin","5").set("add.shareMax","30")
            .set("add.widthMin","4").set("add.depthMin","4").set("recess.chance","65").set("recess.count","6")
            .set("recess.widthMax","18").set("recess.depthMax","10").set("detail.chance","40").set("detail.count","6")
            .set("lot.depthMin","100").set("lot.depthMax","160");l.add(factory);
        american.description="Indiana reference: a mixture of simple bodies and substantial orthogonal wings, with restrained facade detail. Starting values, not measured frequencies.";
        modern.description="Germany / Swiss residential references: compact bodies, modest additions and restrained rotation. Use terraces for attached streets.";
        varied.description="Luxembourg reference: simple bodies mixed with substantial L and stepped footprints; occasional angled wings, mostly outward detail.";
        expanded.description="Older expanded buildings: a dominant main body with successive side/rear wings. Keep local detail low so expansions carry the silhouette.";
        return l;
    }
    private static HouseStyle compound(String name,String category,double min,double max,String counts) {
        HouseStyle s=new HouseStyle(name);
        s.description="Configurable compound sections; artistic starting values. Finished net ground area, including additions and subtracting courtyards.";
        s.set("engine","Compound").set("schema.version","3").set("category",category)
            .set("fp.areaMin",String.valueOf(min)).set("fp.areaMax",String.valueOf(max)).set("add.counts",counts)
            .set("area.fit","Simpler").set("area.rangeMode","Target").set("valid.wallMin","0.6").set("detail.depthMin","0.8").set("chamfer.min","0.8").set("drv.mode","None").set("acc.chance","0")
            .set("fence.mode","None").set("gap.min","8").set("gap.max","15")
            .set("lot.depthMin","50").set("lot.depthMax","80").set("tag.building","building="+category.toLowerCase(java.util.Locale.ROOT));
        s.form("Main body",1,0.7,1.7,0,2,0.5,2,0.8,"90");return s;
    }

}
