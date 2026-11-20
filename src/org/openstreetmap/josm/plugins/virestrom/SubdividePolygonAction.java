package org.openstreetmap.josm.plugins.virestrom;

import org.locationtech.jts.geom.*;
import org.openstreetmap.josm.actions.JosmAction;
import org.openstreetmap.josm.command.Command;
import org.openstreetmap.josm.command.DeleteCommand;
import org.openstreetmap.josm.command.SequenceCommand;
import org.openstreetmap.josm.data.UndoRedoHandler;
import org.openstreetmap.josm.data.osm.*;
import org.openstreetmap.josm.gui.MainApplication;
import org.openstreetmap.josm.gui.Notification;
import org.openstreetmap.josm.plugins.virestrom.buildings.LocalFrame;
import org.openstreetmap.josm.plugins.virestrom.buildings.Units;
import org.openstreetmap.josm.plugins.virestrom.buildings.Vec2;
import org.openstreetmap.josm.plugins.virestrom.parcels.*;
import org.openstreetmap.josm.spi.preferences.Config;
import org.openstreetmap.josm.tools.Shortcut;

import java.awt.event.KeyEvent;
import java.util.*;

/**
 * Subdivides block outlines into land parcels. All geometry runs in a metric plane rotated to the survey grid
 * (see parcels.ParcelSplitter), so angled PLSS, snapping and lot shapes behave the same at any rotation.
 * Select: block polygon(s) + road(s) [+ optional survey=baseline way, survey=centre node].
 */
public class SubdividePolygonAction extends JosmAction {

    public SubdividePolygonAction() {
        super("Subdivide Land Parcels", "subdivide_land", "Procedurally subdivide polygons into land parcels (angled survey grids, ribbon lots, irregular parcels)",
                Shortcut.registerShortcut("tools:subdivide_land_parcels", "Subdivide Land Parcels", KeyEvent.VK_L, Shortcut.CTRL_SHIFT), true);
    }

    @Override
    public void actionPerformed(java.awt.event.ActionEvent e) {
        DataSet ds = MainApplication.getLayerManager().getEditDataSet();
        if (ds == null) return;

        List<Way> polyWays = new ArrayList<>(), roadWays = new ArrayList<>(), baseWays = new ArrayList<>(); Node survey = null;
        for (OsmPrimitive p : ds.getSelected()) {
            if (p instanceof Node) { String s = p.get("survey"); if ("centre".equalsIgnoreCase(s) || "center".equalsIgnoreCase(s)) survey = (Node) p; continue; }
            if (!(p instanceof Way) || p.isDeleted() || ((Way) p).getNodesCount() < 2) continue;
            Way w = (Way) p; String sv = w.get("survey");
            if (!w.isClosed() && ("baseline".equalsIgnoreCase(sv) || "meridian".equalsIgnoreCase(sv))) baseWays.add(w);
            else if (w.hasKey("highway") || !w.isClosed()) roadWays.add(w);
            else if (w.getNodesCount() >= 4) polyWays.add(w);
        }
        if (polyWays.isEmpty()) {
            javax.swing.JOptionPane.showMessageDialog(MainApplication.getMainFrame(), "Select one or more closed block outlines (plus the roads around them).", "Subdivide Land Parcels", javax.swing.JOptionPane.WARNING_MESSAGE);
            return;
        }

        // ---- local metric frame
        double sLat = 0, sLon = 0; int cnt = 0;
        for (Way w : polyWays) for (Node n : w.getNodes()) if (n.isLatLonKnown()) { sLat += n.lat(); sLon += n.lon(); cnt++; }
        if (cnt == 0) return;
        LocalFrame fr = new LocalFrame(sLat / cnt, sLon / cnt);
        GeometryFactory gf = new GeometryFactory();
        Map<Way, Polygon> polys = new LinkedHashMap<>();
        for (Way w : polyWays) { Polygon p = polygonOf(w, fr); if (p != null) polys.put(w, p); }
        if (polys.isEmpty()) return;
        List<LineString> roadLines = new ArrayList<>(); List<List<Coordinate>> roadCoords = new ArrayList<>(), baseCoords = new ArrayList<>(), polyCoords = new ArrayList<>();
        for (Way w : roadWays) { LineString l = lineOf(w, fr); if (l != null) { roadLines.add(l); roadCoords.add(Arrays.asList(l.getCoordinates())); } }
        for (Way w : baseWays) { LineString l = lineOf(w, fr); if (l != null) baseCoords.add(Arrays.asList(l.getCoordinates())); }
        for (Polygon p : polys.values()) polyCoords.add(Arrays.asList(p.getExteriorRing().getCoordinates()));
        Geometry roadsWorld = roadLines.isEmpty() ? null : gf.createMultiLineString(roadLines.toArray(new LineString[0]));

        // ---- detect grid direction for the dialog
        double autoTheta; String src;
        if (!baseCoords.isEmpty()) { autoTheta = ParcelSplitter.dominantAngle(baseCoords); src = "survey baseline"; }
        else if (!roadCoords.isEmpty()) { autoTheta = ParcelSplitter.dominantAngle(roadCoords); src = "selected roads"; }
        else { autoTheta = ParcelSplitter.dominantAngle(polyCoords); src = "polygon edges"; }
        String info = "Selected: " + polys.size() + " block(s), " + roadLines.size() + " road(s)" + (survey != null ? ", survey point found" : "")
            + ".<br>Detected grid rotation: <b>" + String.format("%.1f", GridXform.toBearingDeg(autoTheta)) + "&deg;</b> clockwise from north (from " + src + ").";

        // ---- dialog
        Tuning.Schema schema = TuningPresets.SUBDIVIDE;
        List<Tuning> presets = TuningStore.loadPresets(schema, TuningPresets::subdivide);
        Tuning last = TuningStore.loadLast(schema, presets.get(0));
        Units units = new Units("Imperial".equals(Config.getPref().get("virestrom.parcel.units", "Imperial")));
        javax.swing.JComboBox<String> unitBox = new javax.swing.JComboBox<>(new String[]{"Imperial", "Metric"});
        unitBox.setSelectedItem(units.imperial ? "Imperial" : "Metric");
        if (javax.swing.JOptionPane.showConfirmDialog(MainApplication.getMainFrame(), unitBox, "Display units (acres/feet/miles or ha/m/km)", javax.swing.JOptionPane.OK_CANCEL_OPTION) != javax.swing.JOptionPane.OK_OPTION) return;
        Config.getPref().put("virestrom.parcel.units", (String) unitBox.getSelectedItem());
        units = new Units("Imperial".equals(unitBox.getSelectedItem()));
        Tuning t = TuningDialog.show(MainApplication.getMainFrame(), "Subdivide Land Parcels", last, presets, units, info, () -> TuningStore.savePresets(schema, presets));
        if (t == null) return;
        TuningStore.saveLast(t);

        // ---- grid frame
        double theta; Coordinate originWorld = null;
        String lastGrid = Config.getPref().get("virestrom.parcel.lastGrid", "");
        if (t.str("grid.origin").equals(TuningPresets.ORIGIN_LAST) && !lastGrid.isEmpty()) {
            try { String[] q = lastGrid.split(","); Vec2 o = fr.toLocal(Double.parseDouble(q[0]), Double.parseDouble(q[1])); originWorld = new Coordinate(o.x, o.y); theta = Double.parseDouble(q[2]); }
            catch (RuntimeException ex) { originWorld = null; theta = autoTheta; }
        } else theta = t.str("grid.angleMode").equals(TuningPresets.ANGLE_MANUAL) ? GridXform.fromBearingDeg(t.num("grid.angle")) : autoTheta;
        if (!(t.str("grid.origin").equals(TuningPresets.ORIGIN_LAST) && originWorld != null)) theta += GridXform.fromBearingDeg(t.num("grid.offset"));
        if (originWorld == null) {
            if (survey != null && survey.isLatLonKnown()) { Vec2 o = fr.toLocal(survey.lat(), survey.lon()); originWorld = new Coordinate(o.x, o.y); }
            else {   // south-west corner of all blocks, measured in the grid's own axes
                GridXform tmp = new GridXform(0, 0, theta); double mx = 1e18, my = 1e18;
                for (Polygon p : polys.values()) for (Coordinate c : p.getCoordinates()) { Coordinate g = tmp.toGrid(c); mx = Math.min(mx, g.x); my = Math.min(my, g.y); }
                originWorld = tmp.toWorld(new Coordinate(mx, my));
            }
        }
        GridXform gx = new GridXform(originWorld.x, originWorld.y, theta);
        Vec2 oll = new Vec2(originWorld.x, originWorld.y);
        Config.getPref().put("virestrom.parcel.lastGrid", fr.lat(oll) + "," + fr.lon(oll) + "," + theta);

        // ---- split
        ParcelSplitter.Cfg cfg = ParcelSplitter.Cfg.fromSubdivide(t);
        Random rnd = new Random(System.nanoTime());
        Geometry roadsGrid = roadsWorld == null ? null : gx.toGrid(roadsWorld);
        JosmGeo.Pool pool = new JosmGeo.Pool(ds, fr);
        for (Way w : polys.keySet()) for (Node n : w.getNodes()) pool.seed(n);   // lot corners that coincide with the block outline reuse its nodes
        int lots = 0;
        for (Map.Entry<Way, Polygon> en : polys.entrySet()) {
            Polygon pg = (Polygon) gx.toGrid(en.getValue());
            ParcelSplitter sp = new ParcelSplitter(cfg, rnd, roadsGrid);
            List<Polygon> parts = sp.split(pg);
            parts = sp.lShapeMerge(parts, t.num("merge.chance") / 100, Math.max(1.1, t.num("merge.growth")));
            parts = sp.applySetback(parts, roadsGrid, t.num("road.setback"));
            List<Polygon> world = new ArrayList<>(); for (Polygon q : parts) world.add((Polygon) gx.toWorld(q));
            Geometry prot = roadsWorld == null ? en.getValue().getBoundary() : en.getValue().getBoundary().union(roadsWorld);
            world = OrganicEdges.apply(world, prot, t.num("wob.amp"), t.num("wob.len"), t.num("wob.fade"), rnd.nextLong());
            Map<String, String> tags = Tuning.tags(t.str("out.tags"));
            for (Polygon q : world) if (pool.polygonWay(q, tags)) lots++;
        }
        List<Command> cmds = pool.finish(polys.keySet());
        UndoRedoHandler.getInstance().add(new SequenceCommand("Subdivide Land Parcels", cmds));
        new Notification("Subdivide Land Parcels: " + lots + " parcels created (grid rotation " + String.format("%.1f", GridXform.toBearingDeg(theta)) + "\u00b0)").show();
    }

    private static Polygon polygonOf(Way w, LocalFrame fr) { return JosmGeo.polygon(w, fr); }
    private static LineString lineOf(Way w, LocalFrame fr) { return JosmGeo.line(w, fr); }
}
