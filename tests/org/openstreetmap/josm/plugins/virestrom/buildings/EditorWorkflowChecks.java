package org.openstreetmap.josm.plugins.virestrom.buildings;

import java.awt.Component;
import java.awt.Container;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.nio.file.*;
import java.util.*;
import java.util.List;
import javax.imageio.ImageIO;
import javax.swing.*;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.Polygon;

/** Interaction and geometry regressions for the guided editor, target sizing, and clean joins. */
final class EditorWorkflowChecks {
    static void run() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            for(boolean imperial:new boolean[]{false,true})for(HouseStyle original:Arrays.asList(StylePresets.all().get(0),StylePresets.compoundPresets().get(2))) {
                StyleEditorPanel panel=new StyleEditorPanel(original,new Units(imperial));
                try {
                    HouseStyle saved=panel.readStyle();
                    GenerationChecks.check(saved.num("valid.epsilon")==original.num("valid.epsilon"),"actual guided editor saves tolerance unchanged in both units");
                    GenerationChecks.check(saved.num("fp.areaMin")==original.num("fp.areaMin")&&saved.num("fp.areaMax")==original.num("fp.areaMax"),"actual guided editor preserves preferred size");
                    GenerationChecks.check(saved.str("engine").equals(original.str("engine")),"editor does not silently convert legacy styles");
                    GenerationChecks.check(saved.str("add.counts").equals(original.str("add.counts")),"probability table retains distribution");
                    GenerationChecks.check(panel.control("add.counts") instanceof WeightedChoiceEditor,"wings use table instead of raw syntax");
                    GenerationChecks.check(panel.control("att.groups") instanceof WeightedChoiceEditor,"attached groups use table");
                    GenerationChecks.check(panel.control("fp.areaMin") instanceof JTextField,"preferred minimum is directly editable");
                    String minimum=StyleEditorDialog.displayMeasure(HouseStyle.Type.AREA,"170.123456789",new Units(imperial));
                    ((JTextField)panel.control("fp.areaMin")).setText(minimum);panel.setValue("fp.areaMax","220");
                    GenerationChecks.check(Math.abs(panel.readStyle().num("fp.areaMin")-170.123456789)<1e-10,"editing preferred area works with unit conversion");
                    panel.load(StylePresets.compoundPresets().get(0));
                    GenerationChecks.check(panel.readStyle().compound()&&panel.readStyle().str("category").equals("Residential"),"starting point loads usable compound settings");
                    if(!imperial&&original.compound()) {
                        panel.load(original);panel.setSize(panel.getPreferredSize());layout(panel);layout(panel);
                        StylePreview.Canvas canvas=findCanvas(panel);canvas.samples=StylePreview.samples(original,42,false);
                        GenerationChecks.check(panel.control("fp.areaMin").getWidth()>60,"size field gets a usable width");
                        JViewport viewport=(JViewport)SwingUtilities.getAncestorOfClass(JViewport.class,panel.control("fp.areaMin"));
                        GenerationChecks.check(viewport.getView().getPreferredSize().width<=viewport.getExtentSize().width,"main style page fits without horizontal clipping");
                        try {
                            render(panel,"validation/style-editor.png");panel.showPage(1);layout(panel);layout(panel);render(panel,"validation/style-editor-wings.png");
                        }
                        catch(java.io.IOException ex){throw new RuntimeException(ex);}
                    }
                } finally {panel.close();}
            }
            WeightedChoiceEditor weights=new WeightedChoiceEditor("add.counts","0:1,2:3");
            GenerationChecks.check(Math.abs(weights.share(0)-25)<1e-9&&Math.abs(weights.share(1)-75)<1e-9,"relative weights show normalized shares");
            GenerationChecks.check(weights.read().equals("0:1,2:3"),"weighted rows serialize compatibly");
            WeightedChoiceEditor optional=new WeightedChoiceEditor("detail.counts","");GenerationChecks.check(optional.read().isEmpty(),"automatic count selection survives editor");
            weights.load("1:1,1:2");try{weights.read();throw new AssertionError("duplicate choices accepted");}catch(IllegalArgumentException expected){GenerationChecks.check(true,"duplicate choices produce actionable error");}
            weights.load("three:1");try{weights.read();throw new AssertionError("text count accepted");}catch(IllegalArgumentException expected){GenerationChecks.check(expected.getMessage().contains("whole numbers"),"table errors explain counts without exposing storage syntax");}
            for(HouseStyle.Param param:HouseStyle.PARAMS)GenerationChecks.check(!StyleHelp.help(param).trim().isEmpty(),"every control has an explanation: "+param.key);
        });
        sizePolicies();joins();previews();
    }
    private static void render(StyleEditorPanel panel,String path) throws java.io.IOException {
        BufferedImage image=new BufferedImage(panel.getWidth(),panel.getHeight(),BufferedImage.TYPE_INT_RGB);Graphics2D graphics=image.createGraphics();panel.paint(graphics);graphics.dispose();ImageIO.write(image,"png",Path.of(path).toFile());
    }
    private static void layout(Container container){container.doLayout();for(Component child:container.getComponents())if(child instanceof Container)layout((Container)child);}
    private static StylePreview.Canvas findCanvas(Container container){
        for(Component child:container.getComponents()){if(child instanceof StylePreview.Canvas)return (StylePreview.Canvas)child;if(child instanceof Container){StylePreview.Canvas found=findCanvas((Container)child);if(found!=null)return found;}}
        return null;
    }
    private static void sizePolicies() {
        HouseStyle style=GenerationChecks.complex().set("add.counts","0:1").set("fp.areaMin","200").set("fp.areaMax","200")
            .set("set.frontMin","1").set("set.frontMax","1").set("set.sideMin","1").set("set.sideMax","1").set("set.rearMin","1")
            .set("area.rangeMode","Strict").set("area.rangeFlex","30").set("search.layouts","80");
        Plan strict=GenerationChecks.lot(style,Footprints.rect(0,0,15,15),101);GenerationChecks.check(strict.buildings==0,"strict range refuses a site smaller than target");
        HouseStyle flexible=style.copy().set("area.rangeMode","Target");Plan soft=GenerationChecks.lot(flexible,Footprints.rect(0,0,15,15),101);
        GenerationChecks.check(soft.buildings==1&&soft.outsidePreferred==1,"target mode fits a smaller building within explicit flexibility: "+soft.report());
        GenerationChecks.area(soft,flexible);double area=GenerationChecks.buildings(soft).get(0).area();GenerationChecks.check(area>=140-1e-6&&area<200,"target result respects 30% allowance");
        HouseStyle hard=flexible.copy().set("area.hardMin","180");GenerationChecks.check(GenerationChecks.lot(hard,Footprints.rect(0,0,15,15),101).buildings==0,"absolute minimum remains firm in Target mode");
        HouseStyle conflict=flexible.copy().set("area.hardMax","150");try{conflict.validate();throw new AssertionError("non-overlapping size controls accepted");}catch(IllegalArgumentException expected){GenerationChecks.check(true,"conflicting size preferences explain failure");}
        HouseStyle normal=flexible.copy().set("fp.areaMin","150").set("fp.areaMax","190");Plan roomy=GenerationChecks.road(normal,102);GenerationChecks.check(roomy.buildings>0&&roomy.outsidePreferred==0,"roomy sites aim inside preferred range first");
        GenerationChecks.check(HouseStyle.parse(normal.serialize()).str("area.rangeMode").equals("Target"),"soft size policy persists");
        GenerationChecks.check(HouseStyle.parse("name=Existing&p.engine=Compound").str("area.rangeMode").equals("Strict"),"existing styles retain strict sizing");
    }
    private static void joins() {
        Polygon base=BuildingPolygon.polygon(Footprints.rect(0,0,12,10));
        // Root lies within the main body's rear wall; an angled wing must not expose its rotated back corners.
        for(double degrees:new double[]{-55,-30,-12,0,12,30,55}) {
            double angle=Math.toRadians(degrees);Polygon wing=CompoundFootprints.flushWing(3,8,new Vec2(6,10),0,angle,0.3);
            GenerationChecks.check(wing!=null&&wing.isValid(),"flush wing valid at "+degrees);
            Geometry below=wing.difference(base).intersection(BuildingPolygon.polygon(Footprints.rect(-30,-30,40,10)));
            GenerationChecks.check(below.getArea()<1e-8,"no exposed back-corner triangles below attachment wall");
            GenerationChecks.check(base.union(wing) instanceof Polygon,"flush union remains one building");
        }
        Polygon tooth=BuildingPolygon.polygon(Arrays.asList(new Vec2(0,0),new Vec2(4,0),new Vec2(4.2,-0.15),new Vec2(4.4,0),new Vec2(10,0),new Vec2(10,10),new Vec2(0,10)));
        Polygon cleaned=JoinCleanup.clean(tooth,0.8,1);
        GenerationChecks.check(cleaned.symDifference(BuildingPolygon.polygon(Footprints.rect(0,0,10,10))).getArea()<1e-8,"tiny triangle removed without changing the main body");
        Polygon nick=BuildingPolygon.polygon(Arrays.asList(new Vec2(0,0),new Vec2(3,0),new Vec2(3,0.2),new Vec2(5,0.2),new Vec2(5,0),new Vec2(10,0),new Vec2(10,10),new Vec2(0,10)));
        Polygon flat=JoinCleanup.clean(nick,0.8,1);GenerationChecks.check(Math.abs(flat.getArea()-100)<1e-8,"shallow nick fills to a straight wall");
        Polygon l=BuildingPolygon.polygon(Arrays.asList(new Vec2(0,0),new Vec2(12,0),new Vec2(12,5),new Vec2(6,5),new Vec2(6,14),new Vec2(0,14)));
        GenerationChecks.check(JoinCleanup.clean(l,0.8,1).equalsTopo(l),"substantial L wing is preserved");
        GenerationChecks.check(JoinCleanup.clean(tooth,0,1).equalsExact(tooth),"cleanup can be disabled");
        Polygon limited=JoinCleanup.clean(tooth,0.8,0.0001);GenerationChecks.check(limited.symDifference(tooth).getArea()<=tooth.getArea()*0.000001+1e-8,"cleanup respects its area budget");
        Polygon donut=new BuildingPolygon(Footprints.rect(0,0,20,20),Collections.singletonList(Footprints.rect(5,5,10,10))).geometry();GenerationChecks.check(JoinCleanup.clean(donut,1,2).equalsExact(donut),"cleanup never edits courtyard rings");
    }
    private static void previews() {
        HouseStyle style=StylePresets.compoundPresets().get(2);
        List<StylePreview.Sample> first=StylePreview.samples(style,42,false),repeat=StylePreview.samples(style,42,false);
        GenerationChecks.check(first.size()==6&&repeat.size()==6,"six preview examples");
        for(int i=0;i<6;i++) {
            GenerationChecks.check(!first.get(i).polygons.isEmpty(),"starter preview produces usable geometry");
            GenerationChecks.check(first.get(i).polygons.get(0).geometry().equalsExact(repeat.get(i).polygons.get(0).geometry()),"fixed seed makes visual comparisons reproducible");
        }
        List<StylePreview.Sample> street=StylePreview.samples(StylePresets.compoundPresets().get(4),43,true);GenerationChecks.check(street.size()==1&&street.get(0).polygons.size()>2,"street preview includes attached arrangement");
        GenerationChecks.check(StylePreview.samples(style,42,false,new Units(true)).get(0).label.contains("sq ft"),"preview area labels follow display units");
        HouseStyle bounded=style.copy().set("fp.areaMin","100").set("fp.areaMax","200").set("area.hardMin","175");
        for(StylePreview.Sample sample:StylePreview.samples(bounded,44,false))for(BuildingPolygon polygon:sample.polygons)GenerationChecks.check(polygon.area()>=175-1e-6,"preview respects absolute area boundaries");
    }
}
