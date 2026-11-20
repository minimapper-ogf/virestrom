package org.openstreetmap.josm.plugins.virestrom.buildings;

import java.awt.*;
import java.awt.geom.Path2D;
import java.util.*;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.function.Supplier;
import javax.swing.*;
import org.locationtech.jts.geom.Envelope;

/** Seeded geometry preview; no dataset is read or modified. */
final class StylePreview extends JPanel {
    static final class Sample {
        final List<BuildingPolygon> polygons;final String label,detail;final boolean street;
        Sample(List<BuildingPolygon> p,String label,boolean street){this(p,label,street,label);}
        Sample(List<BuildingPolygon> p,String label,boolean street,String detail){polygons=p;this.label=label;this.street=street;this.detail=detail;}
    }
    private final Canvas canvas=new Canvas();
    private final JTextField seed=new JTextField("42",9);
    private final JComboBox<String> mode=new JComboBox<>(new String[]{"Individual footprints","Street segment"});
    private final JLabel status=new JLabel("Preview uses the current unsaved settings.");
    private SwingWorker<List<Sample>,Void> worker;
    StylePreview(Supplier<HouseStyle> reader,Units units) {
        super(new BorderLayout(6,6));setBorder(BorderFactory.createTitledBorder("Try the style"));
        JPanel controls=new JPanel(new GridLayout(0,1,4,4));controls.add(mode);
        JPanel row=new JPanel(new FlowLayout(FlowLayout.LEFT,4,0));row.add(new JLabel("Seed"));row.add(seed);
        JButton refresh=new JButton("Preview"),reroll=new JButton("Reroll");row.add(refresh);row.add(reroll);controls.add(row);
        controls.add(new JLabel("<html><small>Keep the seed to compare edits. Reroll to check variation.<br>Footprints face the top of each tile.</small></html>"));
        add(controls,BorderLayout.NORTH);add(canvas,BorderLayout.CENTER);
        JPanel footer=new JPanel(new BorderLayout());footer.add(status,BorderLayout.NORTH);
        footer.add(new JLabel("<html><div style='width:240px'><small>Flat road / open site only. Real lots, obstacles and setbacks can reject layouts. Nothing is added to JOSM.</small></div></html>"),BorderLayout.SOUTH);add(footer,BorderLayout.SOUTH);
        Runnable update=() -> {
            HouseStyle style;long value;
            try{style=reader.get();value=Long.parseLong(seed.getText().trim());}
            catch(IllegalArgumentException ex){status.setText("<html>"+StyleHelp.html(ex.getMessage())+"</html>");return;}
            if(worker!=null)worker.cancel(true);boolean street=mode.getSelectedIndex()==1;
            status.setText("Generating preview…");
            worker=new SwingWorker<List<Sample>,Void>() {
                @Override protected List<Sample> doInBackground(){return samples(style,value,street,units);}
                @Override protected void done(){
                    if(isCancelled())return;
                    try{canvas.samples=get();canvas.repaint();long failures=canvas.samples.stream().filter(sample -> sample.polygons.isEmpty()).count();
                        status.setText("<html>Seed "+value+" · "+(failures>0?failures+" previews could not fit.<br>Hover the tiles for the rejection reasons.":street?"street arrangement":"six independent examples")+"</html>");}
                    catch(CancellationException ignored){}
                    catch(Exception ex){status.setText("<html>Preview: "+StyleHelp.html(String.valueOf(ex.getCause()!=null?ex.getCause().getMessage():ex.getMessage()))+"</html>");}
                }
            };worker.execute();
        };
        refresh.addActionListener(e -> update.run());reroll.addActionListener(e -> {seed.setText(String.valueOf(new Random().nextLong()));update.run();});
        setPreferredSize(new Dimension(375,610));
    }
    void stop(){if(worker!=null)worker.cancel(true);}
    static List<Sample> samples(HouseStyle style,long seed,boolean street) {return samples(style,seed,street,new Units(false));}
    static List<Sample> samples(HouseStyle style,long seed,boolean street,Units units) {
        style.validate();Random r=new Random(seed);List<Sample> result=new ArrayList<>();
        if(street) {
            HouseStyle bounded=style.copy().set("search.buildings","24");Generator.Options options=new Generator.Options();options.seed=seed;options.side="Left";options.drive=1;options.fence=1;options.outbuilding=1;
            Plan p=new Generator(bounded,options,new Obstacles(),Collections.emptyList(),Collections.emptyList()).runRoads(Collections.singletonList(new Inputs.Road(null,Arrays.asList(new Vec2(0,0),new Vec2(180,0)))));
            List<BuildingPolygon> polygons=new ArrayList<>();for(Plan.PlanWay way:p.ways)if(way.kind.equals("building"))polygons.add(new BuildingPolygon(way.pts,Collections.emptyList()));
            for(Plan.PlanBuilding b:p.polygons)polygons.add(b.polygon);
            result.add(new Sample(polygons,p.buildings+" buildings · "+p.additions+" wings · "+p.fallbacks+" fallbacks",true,detail(p,p.summary())));return result;
        }
        for(int i=0;i<6;i++) {
            if(Thread.currentThread().isInterrupted())break;
            double total=0;for(HouseStyle.Form f:style.forms)if(f.enabled)total+=f.weight;
            if(total<=0)throw new IllegalArgumentException("Enable a body form with positive weight");
            double pick=r.nextDouble()*total;HouseStyle.Form form=style.forms.get(0);
            for(HouseStyle.Form f:style.forms)if(f.enabled&&(pick-=f.weight)<0){form=f;break;}
            double draw=style.str("area.distribution").equals("Triangular")?(r.nextDouble()+r.nextDouble())/2:r.nextDouble();
            double low=style.num("fp.areaMin"),high=style.num("fp.areaMax");
            if(style.compound()){double[] bounds=style.areaBounds(1);low=Math.max(low,bounds[0]);high=Math.min(high,bounds[1]);}
            double target=low+draw*(high-low);
            BuildingPolygon polygon=null;int additions=0;Plan report=new Plan();boolean fallback=false;
            if(style.compound()) {
                boolean court=target>=style.num("court.areaMin")&&r.nextDouble()*100<style.num("court.chance");
                int attempts=(int)style.num("search.layouts");
                for(int a=0;a<attempts+(style.str("area.fit").equals("Simpler")?1:0);a++) {
                    CompoundFootprints.Result candidate=CompoundFootprints.create(style,form,target,Footprints.rect(-20,0,20,40),false,Footprints.rect(-250,0,250,500),r,report,a==attempts,court,()->Thread.currentThread().isInterrupted(),false);
                    if(candidate!=null){polygon=candidate.polygon;additions=candidate.additions;fallback=candidate.fallback;break;}
                    if(Thread.currentThread().isInterrupted())return result;
                }
            } else {
                target*=form.areaScale;double width=Math.sqrt(target/(form.ratioMin+r.nextDouble()*(form.ratioMax-form.ratioMin))),depth=target/width;
                if(style.num("fp.maxWidth")>0&&width>style.num("fp.maxWidth")){width=style.num("fp.maxWidth");depth=target/width;}
                if(style.num("fp.maxDepth")>0)depth=Math.min(depth,style.num("fp.maxDepth"));
                List<Vec2> points=Footprints.rect(0,0,width,depth);
                if(r.nextDouble()<form.shapeChance)points=Footprints.mods(points,new boolean[]{true,true,true,true},form,0.35*Math.min(width,depth),r);
                polygon=new BuildingPolygon(points,Collections.emptyList());
            }
            String label=polygon==null?"No fit — check constraints":Math.round(units.areaToDisplay(polygon.area()))+" "+units.area()+" · "+additions+" wings"+(fallback?" · simpler":"");
            result.add(new Sample(polygon==null?Collections.emptyList():Collections.singletonList(polygon),label,false,detail(report,label)));
        }
        return result;
    }
    private static String detail(Plan report,String label) {
        StringBuilder text=new StringBuilder(label);
        report.reasons.entrySet().stream().sorted((a,b)->Integer.compare(b.getValue(),a.getValue())).limit(5)
            .forEach(entry -> text.append("\n").append(entry.getValue()).append(" × ").append(entry.getKey()));
        if(report.reasons.size()>5)text.append("\nAdditional rejection reasons omitted from preview.");
        return text.toString();
    }
    static final class Canvas extends JPanel {
        List<Sample> samples=Collections.emptyList();
        Canvas(){setToolTipText("Hover a footprint for fit information");setBackground(new Color(247,246,241));setPreferredSize(new Dimension(355,460));}
        @Override public String getToolTipText(java.awt.event.MouseEvent event) {
            if(samples.isEmpty())return "Choose Preview to inspect the current settings";
            boolean street=samples.get(0).street;int cols=street?1:2,rows=(samples.size()+cols-1)/cols;
            int i=Math.min(samples.size()-1,(event.getY()/Math.max(1,getHeight()/rows))*cols+event.getX()/Math.max(1,getWidth()/cols));
            return "<html><div style='width:300px'>"+StyleHelp.html(samples.get(i).detail).replace("\n","<br>")+"</div></html>";
        }
        @Override protected void paintComponent(Graphics graphics){
            super.paintComponent(graphics);Graphics2D g=(Graphics2D)graphics.create();g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);
            if(samples.isEmpty()){g.setColor(Color.DARK_GRAY);g.drawString("Choose Preview to inspect your settings.",15,35);g.dispose();return;}
            boolean street=samples.get(0).street;int cols=street?1:2,rows=(samples.size()+cols-1)/cols;
            int width=getWidth()/cols,height=getHeight()/rows;
            double widest=1,tallest=1;
            for(Sample sample:samples){Envelope extent=new Envelope();for(BuildingPolygon polygon:sample.polygons)extent.expandToInclude(polygon.geometry().getEnvelopeInternal());if(sample.street){extent.expandToInclude(0,0);extent.expandToInclude(180,0);}if(!extent.isNull()){widest=Math.max(widest,extent.getWidth());tallest=Math.max(tallest,extent.getHeight());}}
            for(int i=0;i<samples.size();i++)draw(g,samples.get(i),(i%cols)*width,(i/cols)*height,width,height,widest,tallest);
            g.dispose();
        }
        private void draw(Graphics2D g,Sample sample,int x,int y,int width,int height,double widest,double tallest){
            g.setColor(new Color(224,225,219));g.drawRect(x+2,y+2,width-5,height-5);g.setColor(new Color(40,55,60));
            g.setFont(g.getFont().deriveFont(11f));g.drawString(sample.label,x+9,y+20);
            Envelope bounds=new Envelope();for(BuildingPolygon p:sample.polygons)bounds.expandToInclude(p.geometry().getEnvelopeInternal());
            if(sample.polygons.isEmpty())return;
            if(sample.street){bounds.expandToInclude(0,0);bounds.expandToInclude(180,0);}
            double scale=Math.min((width-26)/widest,(height-52)/tallest);
            double dx=x+13+(width-26-bounds.getWidth()*scale)/2-bounds.getMinX()*scale,dy=y+35-bounds.getMinY()*scale;
            if(sample.street){g.setColor(new Color(190,187,177));g.setStroke(new BasicStroke((float)Math.max(2,6*scale)));g.drawLine((int)dx,(int)dy,(int)(dx+180*scale),(int)dy);}
            for(BuildingPolygon p:sample.polygons){Path2D path=new Path2D.Double(Path2D.WIND_EVEN_ODD);List<List<Vec2>> rings=new ArrayList<>();rings.add(p.outer);rings.addAll(p.holes);
                for(List<Vec2> ring:rings){boolean first=true;for(Vec2 v:ring){if(first){path.moveTo(dx+v.x*scale,dy+v.y*scale);first=false;}else path.lineTo(dx+v.x*scale,dy+v.y*scale);}path.closePath();}
                g.setColor(new Color(91,124,131));g.fill(path);g.setColor(new Color(39,66,73));g.setStroke(new BasicStroke(1));g.draw(path);
            }
        }
    }
}
