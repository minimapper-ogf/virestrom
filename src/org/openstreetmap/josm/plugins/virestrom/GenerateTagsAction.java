package org.openstreetmap.josm.plugins.virestrom;

import java.awt.event.*;
import java.util.*;
import javax.swing.*;
import org.openstreetmap.josm.actions.JosmAction;
import org.openstreetmap.josm.data.UndoRedoHandler;
import org.openstreetmap.josm.data.osm.*;
import org.openstreetmap.josm.gui.*;
import org.openstreetmap.josm.plugins.virestrom.tagging.*;
import org.openstreetmap.josm.tools.Shortcut;

/** Weighted per-building profiles; all changes are committed in one undo operation. */
public class GenerateTagsAction extends JosmAction {
    public GenerateTagsAction(){super("Create Building Tags","building","Configure building type chances and weighted levels, residents and employees",
        Shortcut.registerShortcut("virestrom:generate","Create Building Tags",KeyEvent.VK_X,Shortcut.CTRL_SHIFT),false);}
    @Override public void actionPerformed(ActionEvent event){
        DataSet ds=MainApplication.getLayerManager().getEditDataSet();if(ds==null||ds.isLocked())return;
        List<OsmPrimitive> selected=new ArrayList<>(ds.getSelected());List<OsmPrimitive> targets=TagEngine.targets(selected);
        if(targets.isEmpty()){JOptionPane.showMessageDialog(MainApplication.getMainFrame(),"Select closed building outlines or building multipolygons. Nodes, roads, open ways and other mapped areas are skipped.");return;}
        TagSettings settings=TagSettings.load();String street="";
        for(OsmPrimitive p:selected)if(p instanceof Way && p.hasKey("highway") && p.hasKey("name") && p.get("name")!=null){street=p.get("name");break;}
        TagEditor editor=new TagEditor(settings,street);
        while(true){
            ExtendedDialog dialog=new ExtendedDialog(MainApplication.getMainFrame(),"Create Building Tags · "+targets.size()+" buildings",new String[]{"Apply","Cancel"});dialog.setContent(editor);dialog.showDialog();if(dialog.getValue()!=1)return;
            try{
                TagSettings chosen=editor.read();
                if(MainApplication.getLayerManager().getEditDataSet()!=ds || ds.isLocked())throw new IllegalStateException("Return to the unlocked source layer before applying.");
                ds.update(()->{
                    TagEngine.Prepared prepared=TagEngine.prepare(ds,selected,chosen,new Random());
                    UndoRedoHandler.getInstance().add(prepared.command);chosen.firstNumber=prepared.nextNumber;chosen.save();
                    new Notification("Tagged "+prepared.count+" buildings in one undo step. Nodes and roads were skipped.").show();
                });return;
            }catch(RuntimeException ex){JOptionPane.showMessageDialog(MainApplication.getMainFrame(),ex.getMessage(),"Building tag settings",JOptionPane.ERROR_MESSAGE);}
        }
    }
}
