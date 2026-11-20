package org.openstreetmap.josm.plugins.virestrom;
import java.awt.event.KeyEvent;
import java.util.*;
import javax.swing.JOptionPane;
import org.openstreetmap.josm.actions.JosmAction;
import org.openstreetmap.josm.data.osm.*;
import org.openstreetmap.josm.gui.MainApplication;
import org.openstreetmap.josm.plugins.virestrom.rural.*;
import org.openstreetmap.josm.tools.Shortcut;
/** Selected roads define the network; mapped areas retain their exclusion role. */
public class SplitAction extends JosmAction {
    public SplitAction(){super("Fill Landuse Within Roads","split_icon","Fill road-enclosed blocks with meadow or farmland",
        Shortcut.registerShortcut("tools:indianasplitter","Fill Landuse Within Roads",KeyEvent.VK_I,Shortcut.ALT_CTRL),true);}
    @Override public void actionPerformed(java.awt.event.ActionEvent e){
        DataSet ds=MainApplication.getLayerManager().getEditDataSet();
        if(ds==null || ds.isLocked() || MainApplication.getMap()==null)return;
        List<OsmPrimitive> roads=new ArrayList<>();
        for(Way w:ds.getSelectedWays())if(w.hasKey("highway") && !"yes".equals(w.get("area")) && !w.isDeleted() && !w.isIncomplete())roads.add(w);
        roads.sort(Comparator.comparing(RuralInputReader::id));
        if(roads.isEmpty()){JOptionPane.showMessageDialog(MainApplication.getMainFrame(),"Select roads enclosing one or more blocks. Open boundaries are never guessed closed. Mapped areas and buildings are protected automatically.");return;}
        List<OsmPrimitive> exclusions=new ArrayList<>();
        for(OsmPrimitive p:ds.getSelected())if(p.isTagged() && RuralInputReader.role(p)==null
                && p.getReferrers().stream().noneMatch(parent->parent instanceof Relation && ((Relation)parent).isMultipolygon() && RuralInputReader.role(parent)!=null)
                && (p instanceof Way && ((Way)p).isClosed() || p instanceof Relation && ((Relation)p).isMultipolygon())){
            int choice=JOptionPane.showOptionDialog(MainApplication.getMainFrame(),RuralInputReader.id(p)+" "+p.getKeys()+"\nChoose this selected area's role.",
                "Selection role",JOptionPane.DEFAULT_OPTION,JOptionPane.QUESTION_MESSAGE,null,new String[]{"Reference only","Protect as exclusion","Cancel"},"Reference only");
            if(choice<0 || choice==2)return;if(choice==1)exclusions.add(p);
        }
        RuralDialog.show(ds,roads,exclusions);
    }
}
