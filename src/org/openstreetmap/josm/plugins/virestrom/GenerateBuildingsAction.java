package org.openstreetmap.josm.plugins.virestrom;

import org.openstreetmap.josm.actions.JosmAction;
import org.openstreetmap.josm.command.Command;
import org.openstreetmap.josm.command.SequenceCommand;
import org.openstreetmap.josm.data.UndoRedoHandler;
import org.openstreetmap.josm.data.osm.*;
import org.openstreetmap.josm.gui.MainApplication;
import org.openstreetmap.josm.gui.Notification;
import org.openstreetmap.josm.plugins.virestrom.buildings.*;
import org.openstreetmap.josm.spi.preferences.Config;
import org.openstreetmap.josm.tools.Shortcut;

import javax.swing.*;
import java.awt.*;
import java.awt.event.KeyEvent;
import java.util.*;
import java.util.List;

/**
 * Generates buildings, row houses, driveways, outbuildings and front walls from a data-driven HouseStyle.
 * Geometry lives in the .buildings package (pure Java, no JOSM); this class is only UI + JOSM plumbing.
 */
public class GenerateBuildingsAction extends JosmAction {

    private static final String P = "virestrom.bld.";

    private enum Placement {
        ROADS("Along selected roads"),
        AREAS("Along streets within selected areas"),
        LOTS("One building per lot");

        private final String label;

        Placement(String label) {
            this.label = label;
        }

        @Override public String toString() {
            return label;
        }
    }

    public GenerateBuildingsAction() {
        super("Generate Buildings", "building", "Generates procedural buildings inside selected areas or along roads",
                Shortcut.registerShortcut("tools:generate_buildings", "Generate Buildings", KeyEvent.VK_Q, Shortcut.CTRL_SHIFT), true);
    }

    private static String pref(String k, String d) { return Config.getPref().get(P + k, d); }
    private static void put(String k, String v) { Config.getPref().put(P + k, v); }

    @Override
    public void actionPerformed(java.awt.event.ActionEvent e) {
        DataSet ds = MainApplication.getLayerManager().getEditDataSet();
        if (ds == null) return;

        // ---- classify the selection: open ways / highways are roads, other closed ways are lots
        List<Way> roadWays = new ArrayList<>(), lotWays = new ArrayList<>();
        for (OsmPrimitive p : ds.getSelected()) {
            if (!(p instanceof Way) || p.isDeleted()) continue;
            Way w = (Way) p;
            if (w.getNodesCount() < 2) continue;
            if (w.hasKey("highway") || !w.isClosed()) roadWays.add(w); else if (w.getNodesCount() >= 4) lotWays.add(w);
        }
        if (roadWays.isEmpty() && lotWays.isEmpty()) {
            JOptionPane.showMessageDialog(MainApplication.getMainFrame(), "Select roads (to build along them) or closed lot areas (to build inside them).",
                    "Generate Buildings", JOptionPane.WARNING_MESSAGE);
            return;
        }

        roadWays.sort(Comparator.comparingLong(Way::getUniqueId));
        lotWays.sort(Comparator.comparingLong(Way::getUniqueId));
        // ---- dialog
        List<HouseStyle> styles;
        try {styles=StyleStore.load();} catch(IllegalArgumentException ex) {JOptionPane.showMessageDialog(MainApplication.getMainFrame(),ex.getMessage(),"Invalid saved style",JOptionPane.ERROR_MESSAGE);return;}
        JComboBox<String> styleBox = new JComboBox<>();
        JComboBox<String> categoryBox=new JComboBox<>(new String[]{"Residential","Commercial","Industrial"});
        categoryBox.setSelectedItem(pref("category","Residential"));
        List<HouseStyle> visible=new ArrayList<>();
        JLabel descLabel = new JLabel(" ");
        Runnable refresh = () -> {
            Object sel = styleBox.getSelectedItem(); styleBox.removeAllItems();
            visible.clear();
            for (HouseStyle s : styles) if(s.str("category").equals(categoryBox.getSelectedItem())) {visible.add(s);styleBox.addItem(s.name);}
            styleBox.setSelectedItem(sel != null ? sel : pref("style", styles.get(0).name));
            if (styleBox.getSelectedIndex() < 0 && styleBox.getItemCount()>0) styleBox.setSelectedIndex(0);
        };
        categoryBox.addActionListener(a -> refresh.run());
        refresh.run();
        styleBox.addActionListener(a -> { int i = styleBox.getSelectedIndex(); descLabel.setText(i >= 0 ? "<html><div style='width:560px'><i>" + visible.get(i).description + "</i></div></html>" : " "); });
        if(!visible.isEmpty()) descLabel.setText("<html><div style='width:560px'><i>"+visible.get(0).description+"</i></div></html>");

        JComboBox<String> unitsBox = new JComboBox<>(new String[]{"Metric", "Imperial"}); unitsBox.setSelectedItem(pref("units", "Metric"));
        Component frame = MainApplication.getMainFrame();
        JButton edit = new JButton("Edit style…"), dup = new JButton("Duplicate"), del = new JButton("Delete"), imp = new JButton("Import..."), exp = new JButton("Export..."), rst = new JButton("Add missing built-ins");
        edit.addActionListener(a -> { int i = styleBox.getSelectedIndex(); if (i < 0) return;
            HouseStyle r = StyleEditorDialog.edit(frame, visible.get(i), new Units("Imperial".equals(unitsBox.getSelectedItem())));
            if (r != null) { styles.set(styles.indexOf(visible.get(i)), r); categoryBox.setSelectedItem(r.str("category")); StyleStore.save(styles); styleBox.setSelectedItem(null); refresh.run(); styleBox.setSelectedItem(r.name); } });
        dup.addActionListener(a -> { int i = styleBox.getSelectedIndex(); if (i < 0) return; HouseStyle c = visible.get(i).copy(); c.name += " (copy)"; styles.add(c); StyleStore.save(styles); refresh.run(); styleBox.setSelectedItem(c.name); });
        del.addActionListener(a -> { int i = styleBox.getSelectedIndex(); if (i < 0 || styles.size() < 2) return;
            if (JOptionPane.showConfirmDialog(frame, "Delete style '" + visible.get(i).name + "'?", "Delete", JOptionPane.YES_NO_OPTION) == JOptionPane.YES_OPTION) { styles.remove(visible.get(i)); StyleStore.save(styles); styleBox.setSelectedItem(null); refresh.run(); } });
        imp.addActionListener(a -> { JTextArea ta = new JTextArea(8, 50); ta.setLineWrap(true);
            if (JOptionPane.showConfirmDialog(frame, new JScrollPane(ta), "Paste exported style line(s), one per line", JOptionPane.OK_CANCEL_OPTION) == JOptionPane.OK_OPTION) {
                try {
                    List<HouseStyle> imported=new ArrayList<>();
                    for(String line:ta.getText().split("\\R")) if(!line.trim().isEmpty()) imported.add(HouseStyle.parse(line));
                    styles.addAll(imported);StyleStore.save(styles);
                    if(!imported.isEmpty())categoryBox.setSelectedItem(imported.get(0).str("category"));
                    refresh.run();
                } catch(IllegalArgumentException ex) { JOptionPane.showMessageDialog(frame,ex.getMessage(),"Invalid style import",JOptionPane.ERROR_MESSAGE); } } });
        exp.addActionListener(a -> { int i = styleBox.getSelectedIndex(); if (i < 0) return; JTextArea ta = new JTextArea(visible.get(i).serialize(), 8, 50); ta.setLineWrap(true); ta.selectAll();
            JOptionPane.showMessageDialog(frame, new JScrollPane(ta), "Copy this line to share the style", JOptionPane.PLAIN_MESSAGE); });
        rst.addActionListener(a -> { int n = StyleStore.restoreBuiltIns(styles); StyleStore.save(styles); refresh.run(); JOptionPane.showMessageDialog(frame, n + " built-in style(s) added."); });
        JButton create=new JButton("New style…");
        create.addActionListener(a -> {
            HouseStyle starting=null;
            for(HouseStyle preset:StylePresets.compoundPresets())if(preset.str("category").equals(categoryBox.getSelectedItem())){starting=preset.copy();break;}
            if(starting==null)return;
            starting.name="New "+starting.str("category").toLowerCase(Locale.ROOT)+" style";
            HouseStyle result=StyleEditorDialog.edit(frame,starting,new Units("Imperial".equals(unitsBox.getSelectedItem())));
            if(result!=null){styles.add(result);StyleStore.save(styles);categoryBox.setSelectedItem(result.str("category"));refresh.run();styleBox.setSelectedItem(result.name);}
        });
        JPopupMenu manage=new JPopupMenu();
        for(JButton action:new JButton[]{del,imp,exp,rst}){JMenuItem item=new JMenuItem(action.getText());item.addActionListener(a -> action.doClick());manage.add(item);}
        JButton more=new JButton("Manage styles ▾");more.addActionListener(a -> manage.show(more,0,more.getHeight()));
        JPanel styleBtns = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
        for (JButton b : new JButton[]{create, edit, dup, more}) styleBtns.add(b);

        JComboBox<Placement> modeBox = new JComboBox<>();
        if (!roadWays.isEmpty()) modeBox.addItem(Placement.ROADS);
        if (!lotWays.isEmpty()) {
            modeBox.addItem(Placement.AREAS);
            modeBox.addItem(Placement.LOTS);
        }
        String fillPreference = lotWays.size() == 1 ? "fillSingleArea" : "fillMultipleAreas";
        if (roadWays.isEmpty()) {
            boolean fill = Config.getPref().getBoolean(P + fillPreference, lotWays.size() == 1);
            modeBox.setSelectedItem(fill ? Placement.AREAS : Placement.LOTS);
        }
        modeBox.setEnabled(modeBox.getItemCount() > 1);
        JComboBox<String> sideBox = new JComboBox<>(new String[]{"Both", "Left", "Right"}); sideBox.setSelectedItem(pref("side", "Both"));
        JComboBox<String> frontBox = new JComboBox<>(new String[]{"Nearest road", "Longest edge", "Random edge"}); frontBox.setSelectedItem(pref("front", "Nearest road"));
        String[] attachOpts = {"Use style", "Force detached", "Force attached (rows)"};
        String[] toggleOpts = {"Use style", "Never", "Always"};
        JComboBox<String> attachBox = new JComboBox<>(attachOpts), driveBox = new JComboBox<>(toggleOpts), accBox = new JComboBox<>(toggleOpts), fenceBox = new JComboBox<>(toggleOpts);
        attachBox.setSelectedIndex(Integer.parseInt(pref("attach", "0"))); driveBox.setSelectedIndex(Integer.parseInt(pref("drive", "0")));
        accBox.setSelectedIndex(Integer.parseInt(pref("acc", "0"))); fenceBox.setSelectedIndex(Integer.parseInt(pref("fence", "0")));
        JTextField scaleField = new JTextField(pref("scale", "100")), seedField = new JTextField(pref("seed", ""));
        seedField.setToolTipText("Leave blank for random; reuse a number to reproduce the same layout");

        JLabel sizeSummary=new JLabel();
        Runnable updateSize=() -> {
            int i=styleBox.getSelectedIndex();
            if(i<0||i>=visible.size()){sizeSummary.setText("Choose a style");return;}
            HouseStyle selected=visible.get(i);Units displayUnits=new Units("Imperial".equals(unitsBox.getSelectedItem()));
            String policy=selected.compound()?(selected.str("area.rangeMode").equals("Target")?"preferred; "+selected.str("area.rangeFlex")+"% fit flexibility":"strict"):"legacy sizing";
            sizeSummary.setText(Units.fmt(displayUnits.areaToDisplay(selected.num("fp.areaMin")))+"–"+Units.fmt(displayUnits.areaToDisplay(selected.num("fp.areaMax")))+" "+displayUnits.area()+" ("+policy+")");
        };
        styleBox.addActionListener(a -> updateSize.run());unitsBox.addActionListener(a -> updateSize.run());updateSize.run();
        JPanel styleGrid=new JPanel(new GridLayout(0,2,8,7));
        styleGrid.add(new JLabel("Building category"));styleGrid.add(categoryBox);
        styleGrid.add(new JLabel("Style"));styleGrid.add(styleBox);
        styleGrid.add(new JLabel("Preferred footprint area"));styleGrid.add(sizeSummary);
        styleGrid.add(new JLabel("Display units"));styleGrid.add(unitsBox);
        JPanel stylePanel=new JPanel(new BorderLayout(5,7));stylePanel.setBorder(BorderFactory.createTitledBorder("1  Choose the buildings"));stylePanel.add(styleGrid,BorderLayout.CENTER);stylePanel.add(styleBtns,BorderLayout.SOUTH);

        JPanel placement=new JPanel(new GridLayout(0,2,8,7));
        placement.add(new JLabel("Building placement"));placement.add(modeBox);
        placement.add(new JLabel("Road side"));placement.add(sideBox);
        placement.add(new JLabel("Lot frontage"));placement.add(frontBox);
        placement.add(new JLabel("Detached / attached override"));placement.add(attachBox);
        JPanel extras=new JPanel(new GridLayout(0,2,8,7));
        extras.add(new JLabel("Driveways"));extras.add(driveBox);
        extras.add(new JLabel("Sheds / outbuildings"));extras.add(accBox);
        extras.add(new JLabel("Front walls / fences"));extras.add(fenceBox);
        JTabbedPane runTabs=new JTabbedPane();runTabs.addTab("2  Placement",placement);runTabs.addTab("Optional extras",extras);
        JPanel runSettings=new JPanel(new GridLayout(0,2,8,7));
        runSettings.add(new JLabel("Area scale for this run (%)"));runSettings.add(scaleField);
        runSettings.add(new JLabel("Seed (blank = random)"));runSettings.add(seedField);
        scaleField.setToolTipText("100 uses the style's preferred area. 150 multiplies area by 1.5; it does not multiply each length by 1.5.");
        sideBox.setToolTipText("Choose which side of the street to build on.");frontBox.setToolTipText("Sets the frontage in one-building-per-lot mode.");
        JPanel center=new JPanel(new BorderLayout(5,10));center.add(runTabs,BorderLayout.CENTER);center.add(runSettings,BorderLayout.SOUTH);
        JPanel root=new JPanel(new BorderLayout(7,12));root.setBorder(BorderFactory.createEmptyBorder(8,8,8,8));root.add(stylePanel,BorderLayout.NORTH);root.add(center,BorderLayout.CENTER);root.add(descLabel,BorderLayout.SOUTH);
        Runnable updateMode=() -> {boolean lots=modeBox.getSelectedItem()==Placement.LOTS;sideBox.setEnabled(!lots);frontBox.setEnabled(lots);};
        modeBox.addActionListener(a -> updateMode.run());updateMode.run();

        if (JOptionPane.showConfirmDialog(frame, root, "Generate Buildings", JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE) != JOptionPane.OK_OPTION) return;

        double scalePct;
        try { scalePct = Double.parseDouble(scaleField.getText().trim()); if (!Double.isFinite(scalePct) || scalePct <= 0) throw new NumberFormatException(); }
        catch (NumberFormatException ex) { JOptionPane.showMessageDialog(frame, "Size scale must be a positive number.", "Error", JOptionPane.ERROR_MESSAGE); return; }
        long seed = System.nanoTime();
        if (!seedField.getText().trim().isEmpty()) try { seed = Long.parseLong(seedField.getText().trim()); } catch (NumberFormatException ex) { seed = seedField.getText().trim().hashCode(); }

        if(styleBox.getSelectedIndex()<0) {JOptionPane.showMessageDialog(frame,"Add a built-in or import a style for this category.");return;}
        HouseStyle style = visible.get(styleBox.getSelectedIndex()).copy();
        try {style.validate();} catch(IllegalArgumentException ex) {JOptionPane.showMessageDialog(frame,ex.getMessage());return;}
        put("category",style.str("category"));
        Placement selectedPlacement = (Placement) modeBox.getSelectedItem();
        boolean roadMode = selectedPlacement == Placement.ROADS;
        if (roadWays.isEmpty()) {
            Config.getPref().putBoolean(P + fillPreference, selectedPlacement == Placement.AREAS);
        }
        put("style", style.name); put("mode", selectedPlacement.name().toLowerCase(Locale.ROOT)); put("side", (String) sideBox.getSelectedItem()); put("front", (String) frontBox.getSelectedItem());
        put("attach", "" + attachBox.getSelectedIndex()); put("drive", "" + driveBox.getSelectedIndex()); put("acc", "" + accBox.getSelectedIndex());
        put("fence", "" + fenceBox.getSelectedIndex()); put("scale", scaleField.getText().trim()); put("seed", seedField.getText().trim()); put("units", (String) unitsBox.getSelectedItem());

        Generator.Options o = new Generator.Options();
        o.roadMode = selectedPlacement != Placement.LOTS; o.side = (String) sideBox.getSelectedItem(); o.lotFront = (String) frontBox.getSelectedItem();
        o.attach = attachBox.getSelectedIndex(); o.drive = driveBox.getSelectedIndex(); o.outbuilding = accBox.getSelectedIndex(); o.fence = fenceBox.getSelectedIndex();
        o.sizeScale = scalePct / 100.0; o.seed = seed;

        List<Way> activeLots = roadMode ? Collections.<Way>emptyList() : lotWays;
        if (roadMode && roadWays.isEmpty()) return;
        if (!roadMode && lotWays.isEmpty()) return;

        // ---- local metric frame centred on the selection
        double sLat = 0, sLon = 0, minLat = 90, maxLat = -90, minLon = 180, maxLon = -180; int cnt = 0;
        List<Way> all = new ArrayList<>(roadWays); all.addAll(lotWays);
        for (Way w : all) for (Node n : w.getNodes()) {
            if (!n.isLatLonKnown()) continue;
            sLat += n.lat(); sLon += n.lon(); cnt++;
            minLat = Math.min(minLat, n.lat()); maxLat = Math.max(maxLat, n.lat()); minLon = Math.min(minLon, n.lon()); maxLon = Math.max(maxLon, n.lon());
        }
        if (cnt == 0) return;
        LocalFrame fr = new LocalFrame(sLat / cnt, sLon / cnt);

        // ---- obstacles from existing data
        Obstacles obs = new Obstacles();
        List<Inputs.Road> nearbyRoads = new ArrayList<>();
        double dLat = 150 / fr.metresPerDegLat(), dLon = dLat / Math.max(0.2, Math.cos(Math.toRadians(sLat / cnt)));
        Set<Way> lotSet = new HashSet<>(lotWays);
        Set<Way> relationMembers=new HashSet<>();
        for(Relation relation:ds.searchRelations(new BBox(minLon-dLon,minLat-dLat,maxLon+dLon,maxLat+dLat))) {
            if(relation.isDeleted()||relation.isIncomplete()||!relation.isMultipolygon()||(!relation.hasKey("building")&&!relation.hasKey("tobetagged"))) continue;
            try {
                org.openstreetmap.josm.tools.Pair<List<MultipolygonBuilder.JoinedPolygon>,List<MultipolygonBuilder.JoinedPolygon>> rings=MultipolygonBuilder.joinWays(relation);
                for(MultipolygonBuilder.JoinedPolygon outer:rings.a) {
                    List<Vec2> shell=joinedRing(outer,fr);
                    List<List<Vec2>> holes=new ArrayList<>();
                    for(MultipolygonBuilder.JoinedPolygon inner:rings.b) {
                        List<Vec2> hole=joinedRing(inner,fr);
                        if(new BuildingPolygon(shell,Collections.emptyList()).geometry().covers(new BuildingPolygon(hole,Collections.emptyList()).geometry())) holes.add(hole);
                    }
                    obs.add(new BuildingPolygon(shell,holes),0);
                }
                for(RelationMember member:relation.getMembers())if(member.isWay())relationMembers.add(member.getWay());
            } catch(RuntimeException ex) {
                // Malformed existing relations are conservatively handled by their closed outer ways.
                for(RelationMember member:relation.getMembers())if(member.isWay()&&member.getRole().equals("outer")&&member.getWay().isClosed()) {
                    obs.add(Obstacles.Kind.BUILDING,closedRing(toLocal(member.getWay(),fr)),true,0);
                }
            }
        }
        for (Way w : ds.searchWays(new BBox(minLon - dLon, minLat - dLat, maxLon + dLon, maxLat + dLat))) {
            if (w.isDeleted() || w.isIncomplete() || relationMembers.contains(w) || lotSet.contains(w) || w.getNodesCount() < 2) continue;
            List<Vec2> pts = toLocal(w, fr);
            if (pts.size() < 2) continue;
            if (w.isClosed() && (w.hasKey("building") || w.hasKey("tobetagged"))) obs.add(Obstacles.Kind.BUILDING, closedRing(pts), true, 0);
            else if (w.hasKey("highway")) {
                String h = w.get("highway");
                if ("driveway".equals(w.get("service"))) continue;
                boolean path = Arrays.asList("footway", "path", "steps", "cycleway", "bridleway", "pedestrian", "corridor", "track").contains(h);
                obs.add(path ? Obstacles.Kind.PATH : Obstacles.Kind.ROAD, pts, false, 0);
                if (!path) nearbyRoads.add(new Inputs.Road(w, pts));
            } else if ("water".equals(w.get("natural")) || w.hasKey("waterway") || "reservoir".equals(w.get("landuse")) || "basin".equals(w.get("landuse")))
                obs.add(Obstacles.Kind.WATER, w.isClosed() ? closedRing(pts) : pts, w.isClosed(), 0);
        }

        List<Inputs.Road> selRoads = new ArrayList<>();
        for (Way w : roadWays) selRoads.add(new Inputs.Road(w, toLocal(w, fr)));
        if (selectedPlacement == Placement.AREAS) {
            if (selRoads.isEmpty() && nearbyRoads.isEmpty()) {
                new Notification("No streets found near the selected areas. Select an area near mapped streets.").show();
                return;
            }
            nearbyRoads.sort(Comparator.comparingLong(road -> ((Way) road.ref).getUniqueId()));
        }
        List<Inputs.Road> frontRoads = selRoads.isEmpty() ? nearbyRoads : selRoads;

        List<Inputs.Lot> lots = new ArrayList<>();
        OsmWriter writer = new OsmWriter(ds, fr);
        for (Way w : activeLots) {
            lots.add(new Inputs.Lot(w,closedRing(toLocal(w,fr))));
            for(Node n:w.getNodes()) if(n.isLatLonKnown()) writer.seed(fr.toLocal(n.lat(),n.lon()),n);
        }
        java.util.concurrent.atomic.AtomicBoolean cancel=new java.util.concurrent.atomic.AtomicBoolean();
        o.cancelled=cancel::get;
        Generator gen=new Generator(style,o,obs,frontRoads,frontRoads);
        JDialog progress=new JDialog(MainApplication.getMainFrame(),"Generating buildings",true);
        JButton cancelButton=new JButton("Cancel");
        cancelButton.addActionListener(a -> {cancel.set(true);cancelButton.setEnabled(false);});
        progress.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
        progress.addWindowListener(new java.awt.event.WindowAdapter() {
            @Override public void windowClosing(java.awt.event.WindowEvent e) {cancel.set(true);}
        });
        JPanel progressPanel=new JPanel(new BorderLayout(8,8));
        progressPanel.setBorder(BorderFactory.createEmptyBorder(16,16,16,16));
        progressPanel.add(new JLabel("Generating and validating footprints…"),BorderLayout.CENTER);
        progressPanel.add(cancelButton,BorderLayout.SOUTH);progress.add(progressPanel);progress.pack();progress.setLocationRelativeTo(frame);
        new SwingWorker<Plan,Void>() {
            @Override protected Plan doInBackground() {
                switch (selectedPlacement) {
                    case ROADS: return gen.runRoads(selRoads);
                    case AREAS: return gen.runRoadsInAreas(frontRoads, lots);
                    default: return gen.runLots(lots);
                }
            }
            @Override protected void done() {
                progress.dispose();
                try {
                    Plan plan=get();
                    if(cancel.get()) {new Notification("Building generation cancelled; dataset unchanged.").show();return;}
                    List<Command> commands=writer.write(plan);
                    if(!commands.isEmpty()) UndoRedoHandler.getInstance().add(new SequenceCommand("Generate Buildings ("+style.name+")",commands));
                    new Notification("Generate Buildings: "+plan.summary()+" [seed "+o.seed+"]").show();
                    if(style.bool("search.report")) {
                        JTextArea report=new JTextArea("Seed: "+o.seed+"\n"+plan.report(),22,90);report.setEditable(false);
                        JOptionPane.showMessageDialog(frame,new JScrollPane(report),"Generation report",JOptionPane.INFORMATION_MESSAGE);
                    }
                } catch(Exception ex) {JOptionPane.showMessageDialog(frame,"Generation failed: "+ex.getMessage(),"Generate Buildings",JOptionPane.ERROR_MESSAGE);}
            }
        }.execute();
        progress.setVisible(true);
    }

    private static List<Vec2> joinedRing(MultipolygonBuilder.JoinedPolygon joined,LocalFrame fr) {
        List<Vec2> out=new ArrayList<>();for(Node n:joined.getNodes()) {
            if(!n.isLatLonKnown())throw new IllegalArgumentException("Incomplete relation ring");
            out.add(fr.toLocal(n.lat(),n.lon()));
        }
        return closedRing(out);
    }

    private static List<Vec2> toLocal(Way w, LocalFrame fr) {
        List<Vec2> pts = new ArrayList<>();
        for (Node n : w.getNodes()) if (n.isLatLonKnown()) pts.add(fr.toLocal(n.lat(), n.lon()));
        return pts;
    }
    /** drop the duplicated closing vertex */
    private static List<Vec2> closedRing(List<Vec2> pts) {
        List<Vec2> r = new ArrayList<>(pts);
        if (r.size() > 1 && r.get(0).dist(r.get(r.size() - 1)) < 1e-6) r.remove(r.size() - 1);
        return r;
    }
}
