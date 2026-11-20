package org.openstreetmap.josm.plugins.virestrom.neighbourhood;

import java.awt.event.ActionEvent;
import org.openstreetmap.josm.actions.JosmAction;
import org.openstreetmap.josm.data.osm.DataSet;
import org.openstreetmap.josm.gui.MainApplication;

public final class NeighbourhoodAction extends JosmAction {
    public static final String DETAILS = "Generate Area Details";
    public static final String ADDRESSING = "Automatic Addressing";
    private final boolean addressing;

    public NeighbourhoodAction(boolean addressing) {
        super(addressing ? ADDRESSING : DETAILS, addressing ? "dialogs/propertiesdialog" : "presets/landmark/tree_row",
                addressing ? "Review street numbering and add building addresses" : "Draw parking and trees, or review neighbourhood details within an area",
                null, true, addressing ? "virestrom-addressing" : "virestrom-area-details", true);
        this.addressing = addressing;
    }

    @Override public void actionPerformed(ActionEvent event) {
        DataSet data = MainApplication.getLayerManager().getEditDataSet();
        if (data != null && !data.isLocked() && MainApplication.getMap() != null)
            ReviewDialog.open(data,addressing);
    }

    @Override protected void updateEnabledState() {
        DataSet data = MainApplication.getLayerManager().getEditDataSet();
        setEnabled(data != null && !data.isLocked());
    }
}
