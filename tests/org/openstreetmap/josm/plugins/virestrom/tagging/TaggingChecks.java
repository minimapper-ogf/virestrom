package org.openstreetmap.josm.plugins.virestrom.tagging;

import java.util.*;
import java.nio.file.*;
import java.awt.*;
import java.awt.image.BufferedImage;
import javax.imageio.ImageIO;
import javax.swing.*;
import org.openstreetmap.josm.data.osm.*;
import org.openstreetmap.josm.data.coor.LatLon;
import org.openstreetmap.josm.data.Preferences;
import org.openstreetmap.josm.spi.preferences.Config;
import org.openstreetmap.josm.data.projection.*;
import org.openstreetmap.josm.tools.Geometry;
import org.openstreetmap.josm.plugins.virestrom.tagging.TagSettings.*;

public final class TaggingChecks {
    private static int checks;
    private static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);checks++;}
    private static void invalid(Runnable run,String message){try{run.run();throw new AssertionError(message);}catch(IllegalArgumentException expected){checks++;}}
    private static Distribution fixed(double value){return new Distribution(new double[]{value},new double[]{10});}
    private static Profile profile(String type,Use use){Profile p=new Profile(type,use,10);p.levels=fixed(2);p.residents=fixed(3);return p;}
    private static TagSettings only(Profile p){TagSettings s=new TagSettings();s.profiles.add(p);return s;}
    private static Map<String,String> tags(Profile p,double area,Map<String,String> existing){return TagEngine.tags(p,area,existing,Collections.emptyMap(),new Random(29));}
    public static void main(String[] args)throws Exception{
        Preferences prefs=new Preferences();prefs.enableSaveOnPut(false);Config.setPreferencesInstance(prefs);ProjectionRegistry.setProjection(Projections.getProjectionByCode("EPSG:3857"));
        weights();math();commands();persistence();editor();mouseEditing();
        String result="Building tagger: "+checks+" checks passed. Live JOSM interaction review pending.\n";System.out.print(result);Files.writeString(Path.of("validation/building-tagger-results.txt"),result);
    }
    private static void weights(){
        Distribution d=new Distribution(new double[]{0,1,10,50},new double[]{0,2,8,0});Random random=new Random(77);int tens=0;
        for(int i=0;i<50000;i++){double value=d.sample(random);if(value==10)tens++;else if(value!=1)throw new AssertionError("Zero weight sampled");}
        check(Math.abs(tens/50000.0-.8)<.01,"explicit numeric weights produce the requested 20/80 distribution and never sample zero weights");
        check(Math.abs(d.mean()-8.2)<1e-9,"chart mean uses actual normalized weights");
        check(Distribution.parse(d.encode()).encode().equals(d.encode()),"weighted values round-trip without changing the distribution");
        TagSettings s=only(profile("house",Use.HOUSE));s.profiles.get(0).weight=2;Profile apartments=profile("apartments",Use.APARTMENTS);apartments.weight=8;s.profiles.add(apartments);
        random=new Random(13);int houses=0;for(int i=0;i<50000;i++)if(s.sample(random).type.equals("house"))houses++;
        check(Math.abs(houses/50000.0-.2)<.01,"per-building type mix honors a 20% house / 80% apartments choice");
        invalid(()->new Distribution(new double[]{1},new double[]{0}),"all-zero weights rejected");
        invalid(()->new Distribution(new double[]{1,1},new double[]{1,2}),"duplicate values rejected");
        invalid(()->new Distribution(new double[]{1},new double[]{Double.NaN}),"NaN weights rejected");
        invalid(()->new Distribution(new double[]{1},new double[]{11}),"weights above 10 rejected");
        invalid(()->new Distribution(new double[]{Double.POSITIVE_INFINITY},new double[]{1}),"infinite values rejected");
        Profile fractional=profile("house",Use.HOUSE);fractional.levels=fixed(1.5);invalid(fractional::validate,"fractional floors rejected");
        invalid(()->{TagSettings z=only(profile("house",Use.HOUSE));z.profiles.get(0).weight=0;z.validate();},"zero type mix rejected");
    }
    private static void math(){
        Profile p=profile("apartments",Use.APARTMENTS);p.unitArea=100;p.residents=new Distribution(new double[]{1,5},new double[]{5,5});
        Random alternating=new Random(){int index;@Override public double nextDouble(){return index++%2==0?0:.999;}};
        Map<String,String> t=TagEngine.tags(p,300,Collections.emptyMap(),Collections.emptyMap(),alternating);
        check(t.get("building:units").equals("6"),"apartments use footprint × floors / unit area");
        check(t.get("building:residents").equals("18"),"apartment residents sampled per unit and summed, rather than scaling one shared draw");
        check(t.get("height").equals("6.4"),"height follows explicit profile floor height");
        p.levels=fixed(0);t=tags(p,300,Collections.emptyMap());check(t.get("building:units").equals("0")&&t.get("building:residents").equals("0"),"explicit zero levels produce zero apartment units and residents");
        p=profile("house",Use.HOUSE);t=tags(p,100,Collections.emptyMap());check(t.get("building:residents").equals("3")&&t.get("building:units")==null,"house residents are per building, with no apartment units");
        Profile business=profile("industrial",Use.BUSINESS);t=tags(business,1000,Collections.emptyMap());
        check(!t.containsKey("name")&&!t.containsKey("ms:ccode")&&!t.containsKey("employees"),"blank business Added tags introduce no placeholder tags");
        business.addedTags="name=Workshop\nms:ccode=12-345\nnote=a=b";t=tags(business,1000,Collections.emptyMap());
        check(t.get("name").equals("Workshop")&&t.get("note").equals("a=b"),"optional added tags support arbitrary values including equals signs");
        business.estimateEmployees=true;business.employees=fixed(5);business.addedTags="";
        check(!tags(business,1000,Collections.emptyMap()).containsKey("employees"),"employee estimates are opt-in and can require an existing employees key");
        check(tags(business,1000,Collections.singletonMap("employees","xxx")).get("employees").equals("100"),"metric density uses all floors and replaces existing employees when enabled");
        business.densityUnit=DensityUnit.IMPERIAL;check(tags(business,92.90304*3,Collections.singletonMap("employees","1")).get("employees").equals("30"),"imperial density uses exactly 1,000 sqft converted to square metres");
        business.existingEmployeesOnly=false;check(tags(business,92.90304,Collections.emptyMap()).get("employees").equals("10"),"employee density may explicitly create a new employees key");
        business.existingEmployeesOnly=true;business.addedTags="employees=auto";check(tags(business,92.90304,Collections.emptyMap()).get("employees").equals("10"),"profile employees tag enables density calculation");
        business.addedTags="";Map<String,String> extra=Collections.singletonMap("employees","auto");check(TagEngine.tags(business,92.90304,Collections.emptyMap(),extra,new Random()).get("employees").equals("10"),"global employees tag enables density calculation");
        business.estimateEmployees=false;business.addedTags="employees=27";check(tags(business,100,Collections.emptyMap()).get("employees").equals("27"),"literal employee tags work without a density estimate");
        invalid(()->TagSettings.parseTags("bad line"),"malformed extra tag rejected");invalid(()->TagSettings.parseTags("name="),"empty extra value rejected");invalid(()->TagSettings.parseTags("building=office"),"extra tags cannot override sampled type");invalid(()->TagSettings.parseTags("name=A\nname=B"),"duplicate extras rejected");
        Profile tooMany=profile("apartments",Use.APARTMENTS);tooMany.unitArea=.01;invalid(()->tags(tooMany,100000,Collections.emptyMap()),"unbounded per-unit calculation rejected before edits");
    }
    private static Way box(DataSet ds,double x,double y,double width,double height){
        Way w=new Way();java.util.List<Node> nodes=new ArrayList<>();for(double[] p:new double[][]{{x,y},{x+width,y},{x+width,y+height},{x,y+height}}){Node n=new Node(new LatLon(47+p[1]/111200,8+p[0]/76000));ds.addPrimitive(n);nodes.add(n);}nodes.add(nodes.get(0));w.setNodes(nodes);ds.addPrimitive(w);return w;
    }
    private static void commands(){
        DataSet ds=new DataSet();Way one=box(ds,0,0,20,20),two=box(ds,40,0,20,20),road=box(ds,0,50,20,20);road.put("highway","residential");
        one.put("name","Existing name");one.put("employees","19");one.put("addr:country","ZZ");one.put("ms:ccode","keep-me");one.put("building:units","9");
        Way open=new Way();open.setNodes(one.getNodes().subList(0,3));ds.addPrimitive(open);Node node=one.firstNode();node.put("note","unchanged");
        Way forest=box(ds,0,90,20,20);forest.put("landuse","forest");Relation route=new Relation();route.put("type","route");ds.addPrimitive(route);
        java.util.List<OsmPrimitive> selection=Arrays.asList(node,one,two,road,open,forest,route);
        check(TagEngine.targets(selection).size()==2,"only closed building ways selected; nodes roads open ways forest and routes skipped");
        TagSettings s=only(profile("house",Use.HOUSE));s.firstNumber="100";s.increment=2;s.address.put("addr:street","Example Street");s.address.put("addr:country","");
        Map<String,String> original=one.getKeys();TagEngine.Prepared prepared=TagEngine.prepare(ds,selection,s,new Random(7));
        check(one.getKeys().equals(original)&&!two.hasKey("building"),"preparation builds all tag changes without mutation");
        check(prepared.count==2&&prepared.nextNumber.equals("104"),"address increment advances only for tagged buildings");
        check(prepared.command.executeCommand(),"tag operation executes");
        check(one.get("name").equals("Existing name")&&one.get("employees").equals("19")&&one.get("ms:ccode").equals("keep-me"),"unrelated existing business and name tags preserved");
        check(one.get("addr:country").equals("ZZ")&&!one.hasKey("building:units"),"blank address preserves prior value while house conversion clears stale apartment units");
        Set<String> numbers=new HashSet<>(Arrays.asList(one.get("addr:housenumber"),two.get("addr:housenumber")));check(numbers.equals(new HashSet<>(Arrays.asList("100","102"))),"each eligible building receives the next house number");
        check(!node.hasKey("building")&&node.get("note").equals("unchanged")&&!road.hasKey("building"),"nodes and road tags remain untouched");
        prepared.command.undoCommand();check(one.getKeys().equals(original)&&!two.hasKey("building"),"single undo restores all original tags");
        check(prepared.command.executeCommand()&&one.get("building:residents").equals("3"),"redo restores exactly the generated values without rerolling");prepared.command.undoCommand();
        // Fail after a valid candidate has already been prepared; no edits may escape.
        Way zero=box(ds,100,0,0,20);Map<String,String> before=one.getKeys();invalid(()->TagEngine.prepare(ds,Arrays.asList(one,zero),s,new Random()),"invalid footprint aborts the whole operation");check(one.getKeys().equals(before),"preparation failure leaves earlier buildings untouched");
        DataSet multi=new DataSet();Way outer=box(multi,0,0,40,40),inner=box(multi,10,10,10,10);Relation building=new Relation();building.put("type","multipolygon");building.put("building","yes");building.addMember(new RelationMember("outer",outer));building.addMember(new RelationMember("inner",inner));multi.addPrimitive(building);
        check(TagEngine.targets(Arrays.asList(building,outer,inner)).equals(Collections.singletonList(building)),"multipolygon relation tagged once; outer and inner ways skipped");
        Profile apartment=profile("apartments",Use.APARTMENTS);apartment.unitArea=100;TagEngine.Prepared mp=TagEngine.prepare(multi,Arrays.asList(building,outer,inner),only(apartment),new Random(5));
        int expected=Math.max(1,(int)Math.floor(Geometry.computeArea(building)*2/100));mp.command.executeCommand();
        check(Integer.parseInt(building.get("building:units"))==expected&&!outer.isTagged()&&!inner.isTagged(),"multipolygon area subtracts courtyard and puts tags on relation only");
        mp.command.undoCommand();check(building.get("building").equals("yes")&&building.getMembersCount()==2,"multipolygon undo preserves membership and original tags");
    }
    private static void persistence(){
        TagSettings s=only(profile("hangar",Use.BUSINESS));s.profiles.get(0).estimateEmployees=true;s.profiles.get(0).densityUnit=DensityUnit.IMPERIAL;s.profiles.get(0).employees=new Distribution(new double[]{0,15,100},new double[]{1,4,2});s.profiles.get(0).addedTags="name=Hangar\noperator=Example";s.addedTags="source=survey";s.address.put("addr:city","Example City");s.firstNumber="12A";s.increment=0;s.save();TagSettings copy=TagSettings.load();
        check(copy.profiles.size()==1&&copy.profiles.get(0).type.equals("hangar")&&copy.profiles.get(0).employees.encode().equals(s.profiles.get(0).employees.encode()),"custom profiles and wide distributions persist");
        check(copy.profiles.get(0).densityUnit==DensityUnit.IMPERIAL&&copy.profiles.get(0).addedTags.equals(s.profiles.get(0).addedTags)&&copy.firstNumber.equals("12A"),"density unit, extra tags and address settings persist");
        copy.increment=1;invalid(copy::validate,"alphanumeric address requires zero increment");
    }
    private static void editor()throws Exception{
        SwingUtilities.invokeAndWait(()->{
            TagSettings defaults=TagSettings.defaults();defaults.profiles.get(0).weight=2;defaults.profiles.get(1).weight=8;TagEditor editor=new TagEditor(defaults,"");editor.setSize(980,720);layout(editor);
            BufferedImage image=new BufferedImage(980,720,BufferedImage.TYPE_INT_RGB);Graphics2D g=image.createGraphics();editor.paint(g);g.dispose();
            try{ImageIO.write(image,"png",Path.of("validation/building-tagger-types.png").toFile());}catch(java.io.IOException ex){throw new RuntimeException(ex);}
            check(editor.read().profiles.size()==18,"all default type profiles render and validate in the editor");
            Distribution distribution=new Distribution(new double[]{0,1,2,3,4,5,10,25},new double[]{0,2,5,8,5,2,1,0});DistributionEditor curve=new DistributionEditor("Residents per unit",distribution);curve.setSize(460,400);layout(curve);
            BufferedImage histogram=new BufferedImage(460,400,BufferedImage.TYPE_INT_RGB);Graphics2D cg=histogram.createGraphics();curve.paint(cg);cg.dispose();
            try{ImageIO.write(histogram,"png",Path.of("validation/building-tagger-weights.png").toFile());}catch(java.io.IOException ex){throw new RuntimeException(ex);}
            check(curve.read().encode().equals(distribution.encode()),"compact histogram and table preserve edited weighted choices");
        });
    }
    private static void mouseEditing()throws Exception{
        SwingUtilities.invokeAndWait(()->{
            DistributionEditor editor=new DistributionEditor("Draw weights",Distribution.counts(1,1,1,1,1));
            editor.setSize(500,430);layout(editor);WeightChart chart=find(editor,WeightChart.class);WeightDragTable table=find(editor,WeightDragTable.class);
            int left=26,plotWidth=chart.getWidth()-34,base=chart.getHeight()-24,height=chart.getHeight()-32;
            int first=left+plotWidth/10,last=left+9*plotWidth/10;
            stroke(chart,first,base-(int)(height*.2),last,base-(int)(height*.8),false);
            Distribution drawn=editor.read();
            check(Math.abs(drawn.weights[0]-2)<.2 && Math.abs(drawn.weights[4]-8)<.2,"chart strokes set weights directly on a stable 0–10 scale");
            check(drawn.weights[1]>drawn.weights[0]&&drawn.weights[2]>drawn.weights[1]&&drawn.weights[3]>drawn.weights[2],"fast chart motion interpolates every crossed bar");
            stroke(chart,last,base-(int)(height*.5),first,base-(int)(height*.5),false);
            drawn=editor.read();for(double weight:drawn.weights)check(Math.abs(weight-5)<.2,"reverse chart stroke paints each weight consistently");
            stroke(chart,first,base-10,last,base-10,true);invalid(editor::read,"right-drag can erase all weights without inventing a fallback");
            stroke(chart,first,8,first,8,false);check(editor.read().weights[0]==10,"an all-zero chart can be restored with a top-edge click");
            stroke(chart,first,base,first,base,false);invalid(editor::read,"bottom-edge click sets an exact zero weight");
            // Mouse release must end drawing, even when later pointer motion crosses the plot.
            mouse(chart,java.awt.event.MouseEvent.MOUSE_DRAGGED,last,8,java.awt.event.InputEvent.BUTTON1_DOWN_MASK,java.awt.event.MouseEvent.NOBUTTON,0);
            invalid(editor::read,"released chart gesture does not continue editing");
            stroke(chart,first,8,last,8,false);
            Rectangle cell=table.getCellRect(2,1,false);stroke(table,cell.x,cell.y+cell.height/2,cell.x+cell.width-1,cell.y+cell.height/2,false);
            check(editor.read().weights[2]==10,"table weight bars drag horizontally from zero to ten");
            Rectangle a=table.getCellRect(0,1,false),b=table.getCellRect(4,1,false);
            stroke(table,a.x+a.width/2,a.y+a.height/2,b.x+b.width/2,b.y+b.height/2,false);
            for(double weight:editor.read().weights)check(Math.abs(weight-5)<.2,"fast vertical drag edits all crossed weight rows");
            stroke(table,a.x+a.width/2,a.y+a.height/2,a.x+a.width/2,a.y+a.height/2,true);check(editor.read().weights[0]==0,"right-click weight bar clears it");
            mouse(table,java.awt.event.MouseEvent.MOUSE_PRESSED,b.x+b.width/2,b.y+b.height/2,java.awt.event.InputEvent.BUTTON1_DOWN_MASK,java.awt.event.MouseEvent.BUTTON1,2);
            check(table.isEditing()&&table.getEditorComponent() instanceof JSpinner,"double-click retains exact numeric weight entry");
            ((JSpinner)table.getEditorComponent()).setValue(7.5);table.getCellEditor().stopCellEditing();check(editor.read().weights[4]==7.5,"exact numeric edits commit after mouse drawing");
            // Drawing must commit an existing numeric edit first instead of overwriting it later.
            table.editCellAt(0,1);((JSpinner)table.getEditorComponent()).setValue(3.0);stroke(chart,last,8,last,8,false);
            check(editor.read().weights[0]==3 && editor.read().weights[4]==10,"chart gestures finish pending numeric edits before drawing");
            TagSettings settings=TagSettings.defaults();TagEditor types=new TagEditor(settings,"");types.setSize(980,720);layout(types);
            WeightDragTable typeTable=find(types,WeightDragTable.class);WeightChart typeChart=find(types,WeightChart.class);
            Rectangle house=typeTable.getCellRect(0,2,false),apartments=typeTable.getCellRect(1,2,false);
            stroke(typeTable,house.x+(int)(.2*(house.width-1)),house.y+house.height/2,house.x+(int)(.2*(house.width-1)),house.y+house.height/2,false);
            stroke(typeTable,apartments.x+(int)(.8*(apartments.width-1)),apartments.y+apartments.height/2,apartments.x+(int)(.8*(apartments.width-1)),apartments.y+apartments.height/2,false);
            check(Math.abs(types.read().profiles.get(0).weight-2)<.2&&Math.abs(settings.profiles.get(1).weight-8)<.2,"type chance bars support mouse-only 20/80 configuration");
            int width=typeChart.getWidth()-34,n=settings.profiles.size(),x=26+(int)(2.5*width/n);
            stroke(typeChart,x,8,x,8,false);check(types.read().profiles.get(2).weight==10,"building-type chart can enable a previously zero-weight type directly");
            stroke(typeChart,x,8,x,8,true);check(types.read().profiles.get(2).weight==0,"building-type chart can erase a type without typing");
            settings.save();check(TagSettings.load().profiles.get(0).weight==settings.profiles.get(0).weight,"mouse-drawn type chances persist unchanged");
        });
    }
    private static <T> T find(Container root,Class<T> type){
        for(Component child:root.getComponents()){if(type.isInstance(child))return type.cast(child);if(child instanceof Container){T found=find((Container)child,type);if(found!=null)return found;}}return null;
    }
    private static void mouse(Component component,int id,int x,int y,int modifiers,int button,int clicks){component.dispatchEvent(new java.awt.event.MouseEvent(component,id,System.currentTimeMillis(),modifiers,x,y,clicks,false,button));}
    private static void stroke(Component component,int x1,int y1,int x2,int y2,boolean erase){
        int button=erase?java.awt.event.MouseEvent.BUTTON3:java.awt.event.MouseEvent.BUTTON1,mask=erase?java.awt.event.InputEvent.BUTTON3_DOWN_MASK:java.awt.event.InputEvent.BUTTON1_DOWN_MASK;
        mouse(component,java.awt.event.MouseEvent.MOUSE_PRESSED,x1,y1,mask,button,1);
        mouse(component,java.awt.event.MouseEvent.MOUSE_DRAGGED,x2,y2,mask,java.awt.event.MouseEvent.NOBUTTON,0);
        mouse(component,java.awt.event.MouseEvent.MOUSE_RELEASED,x2,y2,0,button,1);
    }
    private static void layout(Container c){c.doLayout();for(Component child:c.getComponents())if(child instanceof Container)layout((Container)child);}
}
