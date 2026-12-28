package org.openstreetmap.josm.plugins.virestrom.rural;

import java.awt.*;
import java.util.*;
import javax.swing.*;
import org.openstreetmap.josm.plugins.virestrom.rural.RuralSettings.IndianaParameter;
import org.openstreetmap.josm.spi.preferences.Config;
import static org.openstreetmap.josm.plugins.virestrom.rural.RuralSettings.IndianaParameter.*;

/** The spinner values are in display units. Preferences and geometry use metres and square metres. */
final class IndianaControls extends JTabbedPane {
    private static final String PREFIX="virestrom.fill.indiana.";
    private final Map<IndianaParameter,JSpinner> inputs=new EnumMap<>(IndianaParameter.class);
    private final Map<IndianaParameter,JLabel> labels=new EnumMap<>(IndianaParameter.class);
    final JCheckBox separate=new JCheckBox("Keep farm fields separate");
    final JPanel lots=grid(),woods=grid(),banks=grid();
    private boolean imperial;

    IndianaControls(){
        addTab("Lots & fields",lots);
        addTab("Woodlots",woods);
        addTab("Waterways",banks);
        for(IndianaParameter key:IndianaParameter.values()){
            JPanel panel=key.area()?lots:key==GROVE || key==ROADSIDE?woods:banks;
            JLabel label=new JLabel();
            JSpinner spinner=new JSpinner();
            label.setLabelFor(spinner);
            labels.put(key,label);
            inputs.put(key,spinner);
            panel.add(label);
            panel.add(spinner);
        }
        separate.setToolTipText("Create distinct farmland pieces along inferred farm lot boundaries where road frontage permits.");
        inputs.get(GROVE).setToolTipText("Size of scattered woodlots. Guided woods scale with the sketch.");
        inputs.get(ROADSIDE).setToolTipText("Chance of a roadside woodlot when no parcel junction is chosen.");
        inputs.get(FARM).setToolTipText("Approximate area per inferred farm lot. Use Show lot outlines to see the survey.");
        for(IndianaParameter key:new IndianaParameter[]{RIVER,STREAM,DRAIN})
            inputs.get(key).setToolTipText("Typical wooded width per side, measured from the line or shoreline. Zero disables woods for this type.");
        inputs.get(VARIATION).setToolTipText("Zero keeps wooded stretches uniform. Open stretches and shoulders are independent.");
        inputs.get(SHOULDERS).setToolTipText("Chance of adding a wider patch along a large wooded bank.");
    }
    private static JPanel grid(){return new JPanel(new GridLayout(0,4,8,7));}
    private double unit(IndianaParameter key){
        if(key.area())return imperial?IndianaParcels.ACRE:10000;
        return imperial && !key.percent()?.3048:1;
    }
    Map<IndianaParameter,Double> values(){
        Map<IndianaParameter,Double> result=new EnumMap<>(IndianaParameter.class);
        inputs.forEach((key,input)->{
            double value=((Number)input.getValue()).doubleValue()*unit(key);
            result.put(key,Math.max(key.min,Math.min(key.max,value)));
        });
        return result;
    }
    void display(boolean imperial,Map<IndianaParameter,Double> values){
        this.imperial=imperial;
        inputs.forEach((key,input)->{
            double factor=unit(key);
            String suffix=key.area()?(imperial?"acres":"ha"):key.percent()?"%":imperial?"ft":"m";
            labels.get(key).setText(key.label+" ("+suffix+")");
            double step=key.percent()?5:key==HOME?.1:1;
            input.setModel(new SpinnerNumberModel(values.get(key)/factor,key.min/factor,key.max/factor,step));
            input.setEditor(new JSpinner.NumberEditor(input,"0.##"));
        });
    }
    void load(boolean imperial){
        Map<IndianaParameter,Double> values=new EnumMap<>(IndianaParameter.class);
        for(IndianaParameter key:IndianaParameter.values()){
            double saved=Config.getPref().getDouble(PREFIX+key.name(),key.initial);
            values.put(key,saved>=key.min && saved<=key.max?saved:key.initial);
        }
        display(imperial,values);
        separate.setSelected(Config.getPref().getBoolean(PREFIX+"separateFields",false));
    }
    void save(){
        values().forEach((key,value)->Config.getPref().putDouble(PREFIX+key.name(),value));
        Config.getPref().putBoolean(PREFIX+"separateFields",separate.isSelected());
    }
    void listen(javax.swing.event.ChangeListener listener){
        inputs.values().forEach(spinner->spinner.addChangeListener(listener));
        separate.addActionListener(e->listener.stateChanged(new javax.swing.event.ChangeEvent(separate)));
    }
}
