package org.openstreetmap.josm.plugins.virestrom.tagging;

import java.awt.*;
import java.awt.event.*;
import java.util.Locale;
import java.util.function.*;
import javax.swing.*;

/** Fixed-scale mouse-drawn weights, shared by numeric distributions and building types. */
public final class WeightChart extends JComponent {
    private final IntSupplier count;
    private final IntFunction<String> label;
    private final IntToDoubleFunction value;
    private final BiConsumer<Integer,Double> setValue;
    private final Runnable changed;
    private final BooleanSupplier finishEditing;
    private boolean drawing,erasing;
    private Point previous;
    public WeightChart(IntSupplier count,IntFunction<String> label,IntToDoubleFunction value,
            BiConsumer<Integer,Double> setValue,Runnable changed,BooleanSupplier finishEditing){
        this.count=count;this.label=label;this.value=value;this.setValue=setValue;this.changed=changed;this.finishEditing=finishEditing;
        setPreferredSize(new Dimension(330,110));setCursor(Cursor.getPredefinedCursor(Cursor.CROSSHAIR_CURSOR));
        setToolTipText("Drag to draw weights: top = 10, bottom = 0. Right-drag erases.");
        MouseAdapter mouse=new MouseAdapter(){
            @Override public void mousePressed(MouseEvent e){
                if(!isEnabled() || count.getAsInt()==0 || !(SwingUtilities.isLeftMouseButton(e)||SwingUtilities.isRightMouseButton(e))
                        || !inside(e.getPoint()) || !finishEditing.getAsBoolean())return;
                drawing=true;erasing=SwingUtilities.isRightMouseButton(e);previous=e.getPoint();draw(previous,previous);
            }
            @Override public void mouseDragged(MouseEvent e){if(drawing){draw(previous,e.getPoint());previous=e.getPoint();}}
            @Override public void mouseReleased(MouseEvent e){drawing=false;previous=null;}
        };addMouseListener(mouse);addMouseMotionListener(mouse);
    }
    private Rectangle plot(){return new Rectangle(26,8,Math.max(1,getWidth()-34),Math.max(1,getHeight()-32));}
    private boolean inside(Point point){Rectangle p=plot();return point.x>=p.x && point.x<=p.x+p.width && point.y>=p.y && point.y<=p.y+p.height;}
    private int bin(int x){Rectangle p=plot();return Math.max(0,Math.min(count.getAsInt()-1,(int)((x-p.x)*count.getAsInt()/(double)p.width)));}
    private void draw(Point from,Point to){
        int n=count.getAsInt();if(n==0)return;Rectangle p=plot();int first=bin(from.x),last=bin(to.x);
        // Interpolate every crossed bar so fast strokes do not leave gaps between events.
        for(int i=Math.min(first,last);i<=Math.max(first,last);i++){
            double center=p.x+(i+.5)*p.width/n,x=Math.max(Math.min(from.x,to.x),Math.min(Math.max(from.x,to.x),center));
            double t=from.x==to.x?1:(x-from.x)/(to.x-from.x),y=from.y+(to.y-from.y)*t;
            setValue.accept(i,erasing?0:WeightDragTable.weight((p.y+p.height-y)/p.height));
        }
        changed.run();repaint();
    }
    @Override public String getToolTipText(MouseEvent e){
        if(count.getAsInt()==0 || !inside(e.getPoint()))return "Drag to draw weights: top = 10, bottom = 0. Right-drag erases.";
        int i=bin(e.getX());double total=0;for(int j=0;j<count.getAsInt();j++)total+=value.applyAsDouble(j);
        return String.format(Locale.ROOT,"%s · weight %.1f · %.1f%% chance. Drag to draw; right-drag erases.",label.apply(i),value.applyAsDouble(i),total>0?100*value.applyAsDouble(i)/total:0);
    }
    @Override protected void paintComponent(Graphics graphics){
        super.paintComponent(graphics);Graphics2D g=(Graphics2D)graphics.create();try{
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);Rectangle p=plot();int n=count.getAsInt();g.setFont(getFont().deriveFont(10f));
            // Absolute 0–10 scale keeps the plotted bar under the pointer while dragging.
            for(int tick:new int[]{0,5,10}){int y=p.y+p.height-(int)(p.height*tick/10.0);g.setColor(new Color(150,150,150,70));g.drawLine(p.x,y,p.x+p.width,y);g.setColor(getForeground());g.drawString(Integer.toString(tick),3,y+4);}
            if(n==0)return;double cell=p.width/(double)n;
            for(int i=0;i<n;i++){
                int x=p.x+(int)(i*cell),w=Math.max(1,(int)cell-3),h=(int)Math.round(p.height*value.applyAsDouble(i)/10);
                g.setColor(new Color(74,142,187));g.fillRect(x,p.y+p.height-h,w,h);g.setColor(getForeground());
                if(n<=30||i%Math.max(1,n/15)==0){String text=label.apply(i);int available=Math.max(1,(int)cell-2);while(text.length()>1&&g.getFontMetrics().stringWidth(text)>available)text=text.substring(0,text.length()-1);g.drawString(text,x,p.y+p.height+15);}
            }
        }finally{g.dispose();}
    }
}
