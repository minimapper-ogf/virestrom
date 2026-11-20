package org.openstreetmap.josm.plugins.virestrom;

import java.util.*;
import javax.swing.*;
import org.openstreetmap.josm.actions.JosmAction;
import org.openstreetmap.josm.data.osm.*;
import org.openstreetmap.josm.gui.MainApplication;
import org.openstreetmap.josm.plugins.virestrom.rural.*;

/** Explicit outline mode, independent of the selected-road block workflow. */
public final class FillAreaAction extends JosmAction {
    public FillAreaAction(){super("Fill Landuse Within Area","split_icon","Fill a selected closed outline around mapped roads and areas",null,true);}
    private static boolean area(OsmPrimitive p){
        return !p.isDeleted() && !p.isIncomplete() && (p instanceof Way && ((Way)p).isClosed() && ((Way)p).getNodesCount()>=4
            || p instanceof Relation && ((Relation)p).isMultipolygon());
    }
    @Override public void actionPerformed(java.awt.event.ActionEvent e){
        DataSet ds=MainApplication.getLayerManager().getEditDataSet();
        if(ds==null || ds.isLocked() || MainApplication.getMap()==null)return;
        List<OsmPrimitive> choices=new ArrayList<>(),outlines=new ArrayList<>();
        for(OsmPrimitive p:ds.getSelected())if(area(p)){
            // A selected member of a selected multipolygon is represented by its relation.
            if(p instanceof Way && p.getReferrers().stream().anyMatch(parent->parent instanceof Relation
                    && ((Relation)parent).isMultipolygon() && ds.isSelected(parent)))continue;
            choices.add(p);
            if(p instanceof Way && !p.isTagged() && p.getReferrers().stream().noneMatch(parent->parent instanceof Relation
                    && ((Relation)parent).isMultipolygon() && RuralInputReader.role(parent)!=null))outlines.add(p);
        }
        choices.sort(Comparator.comparing(RuralInputReader::id));
        if(choices.isEmpty()){
            JOptionPane.showMessageDialog(MainApplication.getMainFrame(),"Draw and select a closed outline around the land to fill. Roads do not need to form a closed network; nearby roads, buildings, water and mapped areas are discovered automatically.");return;
        }
        if(outlines.isEmpty()){
            JPanel roles=new JPanel(new java.awt.GridLayout(0,2,8,6));List<JCheckBox> boxes=new ArrayList<>();
            for(OsmPrimitive p:choices){roles.add(new JLabel(RuralInputReader.id(p)+" "+p.getKeys()));JCheckBox box=new JCheckBox("Use as fill boundary");boxes.add(box);roles.add(box);}
            JPanel panel=new JPanel(new java.awt.BorderLayout(8,8));
            panel.add(new JLabel("<html>Choose the fill boundary explicitly. Mapped surface uses remain protected,<br>even when chosen as a boundary. An untagged outline can cover the space around them.</html>"),java.awt.BorderLayout.NORTH);
            panel.add(new JScrollPane(roles),java.awt.BorderLayout.CENTER);
            if(JOptionPane.showConfirmDialog(MainApplication.getMainFrame(),panel,"Choose fill boundary",JOptionPane.OK_CANCEL_OPTION,JOptionPane.PLAIN_MESSAGE)!=JOptionPane.OK_OPTION)return;
            for(int i=0;i<choices.size();i++)if(boxes.get(i).isSelected())outlines.add(choices.get(i));
        }
        if(outlines.isEmpty())return;
        outlines.sort(Comparator.comparing(RuralInputReader::id));RuralDialog.showAreas(ds,outlines);
    }
}
