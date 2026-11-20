package org.openstreetmap.josm.plugins.virestrom.buildings;

import javax.swing.*;
import java.awt.*;
import java.util.*;
import java.util.List;

/** Style dialog entry point and body-form editing. No JOSM dependency. */
public final class StyleEditorDialog {
    private StyleEditorDialog() {}

    /** Returns the edited copy, or null if cancelled. */
    public static HouseStyle edit(Component parent, HouseStyle original, Units units) {
        StyleEditorPanel panel=new StyleEditorPanel(original,units);
        try {
            while(JOptionPane.showConfirmDialog(parent,panel,"Building style — size, shape and preview",JOptionPane.OK_CANCEL_OPTION,JOptionPane.PLAIN_MESSAGE)==JOptionPane.OK_OPTION) {
                try{return panel.readStyle();}
                catch(IllegalArgumentException ex){JOptionPane.showMessageDialog(parent,ex.getMessage(),"Check this setting",JOptionPane.ERROR_MESSAGE);}
            }
            return null;
        } finally {panel.close();}
    }

    static String displayMeasure(HouseStyle.Type type, String stored, Units units) {
        double value=Double.parseDouble(stored);
        return Units.fmtEditable(type==HouseStyle.Type.LENGTH ? units.lenToDisplay(value) : units.areaToDisplay(value));
    }

    static String readMeasure(HouseStyle.Type type, String text, String original, Units units) {
        double displayed=Double.parseDouble(text.trim());
        double initialDisplay=Double.parseDouble(displayMeasure(type,original,units));
        // Preserve the exact stored value when unchanged, avoiding conversion drift at validation bounds.
        if(displayed==initialDisplay)return original;
        return String.valueOf(type==HouseStyle.Type.LENGTH ? units.lenFromDisplay(displayed) : units.areaFromDisplay(displayed));
    }

    private static double readLength(JTextField field,double original,Units units) {
        return Double.parseDouble(readMeasure(HouseStyle.Type.LENGTH,field.getText(),String.valueOf(original),units));
    }

    static HouseStyle.Form editForm(Component parent, HouseStyle.Form f, Units u, boolean legacy) {
        while (true) {
            JTextField name = new JTextField(f.name), w = new JTextField(Units.fmtEditable(f.weight)), r0 = new JTextField(Units.fmtEditable(f.ratioMin)), r1 = new JTextField(Units.fmtEditable(f.ratioMax)),
                scale = new JTextField(Units.fmtEditable(f.areaScale * 100)), sh = new JTextField(Units.fmtEditable(f.shapeChance * 100)),
                cut = new JTextField(Units.fmtEditable(u.lenToDisplay(f.minCut))), d0 = new JTextField(Units.fmtEditable(u.lenToDisplay(f.cutDepthMin))),
                d1 = new JTextField(Units.fmtEditable(u.lenToDisplay(f.cutDepthMax))), bump = new JTextField(Units.fmtEditable(f.bumpShare * 100)), ang = new JTextField(f.angles);
            JCheckBox en = new JCheckBox("Enabled", f.enabled);
            JPanel p = new JPanel(new GridLayout(0, 2, 8, 6));
            p.add(new JLabel("Name:")); p.add(name); p.add(new JLabel("")); p.add(en); p.add(new JLabel("Weight (relative frequency):")); p.add(w);
            p.add(new JLabel("Depth/width ratio min:")); p.add(r0); p.add(new JLabel("Depth/width ratio max:")); p.add(r1);
            p.add(new JLabel("Proportions explained:"));p.add(new JLabel("<html>0.5 = broad, 1 = square, 2 = narrow/deep.<br>Depth goes back from the street.</html>"));
            w.setToolTipText("Relative frequency compared with other enabled body forms; the main editor shows the normalized shares.");
            if(legacy) {
            p.add(new JLabel("Size scale (%):")); p.add(scale);
            p.add(new JLabel("Chance of notches/bumps (%):")); p.add(sh);
            p.add(new JLabel("Min cut length & corner margin (" + u.len() + "):")); p.add(cut);
            p.add(new JLabel("Cut depth min (" + u.len() + "):")); p.add(d0); p.add(new JLabel("Cut depth max (" + u.len() + "):")); p.add(d1);
            p.add(new JLabel("Share sticking OUT: porches, bays (%):")); p.add(bump);
            p.add(new JLabel("Wall angles, degrees (e.g. 90,45,22.5):")); p.add(ang);
            }
            if (JOptionPane.showConfirmDialog(parent, p, "Edit Form", JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE) != JOptionPane.OK_OPTION) return null;
            try {
                f.name = name.getText().trim(); f.enabled = en.isSelected(); f.weight = Double.parseDouble(w.getText().trim());
                f.ratioMin = Double.parseDouble(r0.getText().trim()); f.ratioMax = Double.parseDouble(r1.getText().trim());
                if(legacy) {
                f.areaScale = Double.parseDouble(scale.getText().trim()) / 100; f.shapeChance = Double.parseDouble(sh.getText().trim()) / 100;
                f.minCut = readLength(cut,f.minCut,u); f.cutDepthMin = readLength(d0,f.cutDepthMin,u);
                f.cutDepthMax = readLength(d1,f.cutDepthMax,u); f.bumpShare = Double.parseDouble(bump.getText().trim()) / 100; f.angles = ang.getText().trim();
                }
                if (f.ratioMin <= 0 || f.ratioMax < f.ratioMin || f.cutDepthMax<f.cutDepthMin || f.weight<0 || f.shapeChance<0 || f.shapeChance>1 || f.bumpShare<0 || f.bumpShare>1 || !Double.isFinite(f.weight+f.ratioMin+f.ratioMax+f.areaScale)) throw new NumberFormatException();
                return f;
            } catch (NumberFormatException ex) { JOptionPane.showMessageDialog(parent, "Please enter valid numbers (ratios must be > 0).", "Edit Form", JOptionPane.ERROR_MESSAGE); }
        }
    }
}
