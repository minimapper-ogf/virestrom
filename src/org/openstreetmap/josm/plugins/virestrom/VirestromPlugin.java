package org.openstreetmap.josm.plugins.virestrom;

import javax.swing.SwingUtilities;
import org.openstreetmap.josm.gui.MainApplication;
import org.openstreetmap.josm.gui.MainMenu;
import org.openstreetmap.josm.gui.MapFrame;
import org.openstreetmap.josm.plugins.Plugin;
import org.openstreetmap.josm.plugins.PluginInformation;
import org.openstreetmap.josm.plugins.virestrom.neighbourhood.NeighbourhoodAction;

public class VirestromPlugin extends Plugin {

    public VirestromPlugin(PluginInformation info) {
        super(info);
        GenerateTagsAction tagsAction = new GenerateTagsAction();
        GenerateAdminTagsAction adminAction = new GenerateAdminTagsAction();
        GenerateBuildingsAction buildingsAction = new GenerateBuildingsAction();
        SplitAction splitAction = new SplitAction();
        FillAreaAction fillAreaAction = new FillAreaAction();
        DivideWayAction divideWayAction = new DivideWayAction();
        SubdividePolygonAction subdivideAction = new SubdividePolygonAction(); // <--- Added Action

        SwingUtilities.invokeLater(() -> {
            MainMenu menu = MainApplication.getMenu();

            menu.add(menu.toolsMenu, tagsAction);
            MainApplication.getToolbar().register(tagsAction);

            menu.add(menu.toolsMenu, adminAction);
            MainApplication.getToolbar().register(adminAction);

            menu.add(menu.toolsMenu, buildingsAction);
            MainApplication.getToolbar().register(buildingsAction);

            menu.add(menu.toolsMenu, splitAction);
            MainApplication.getToolbar().register(splitAction);

            menu.add(menu.toolsMenu, fillAreaAction);
            MainApplication.getToolbar().register(fillAreaAction);

            menu.add(menu.toolsMenu, divideWayAction);
            MainApplication.getToolbar().register(divideWayAction);

            for (boolean addressing : new boolean[]{false, true}) {
                NeighbourhoodAction action = new NeighbourhoodAction(addressing);
                menu.add(menu.toolsMenu, action);
                MainApplication.getToolbar().register(action);
            }

            menu.add(menu.toolsMenu, subdivideAction); // <--- Added Menu Item
            MainApplication.getToolbar().register(subdivideAction); // <--- Added Toolbar Icon
        });
    }

    @Override
    public void mapFrameInitialized(MapFrame oldFrame, MapFrame newFrame) {
        if (newFrame != null) {
            newFrame.addToggleDialog(new PopulationStatisticsDialog());
        }
    }
}
