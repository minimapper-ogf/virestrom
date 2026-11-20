package org.openstreetmap.josm.plugins.virestrom.neighbourhood;

import java.awt.*;
import java.awt.event.*;
import java.util.*;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import javax.swing.*;
import javax.swing.table.AbstractTableModel;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.Geometry;
import org.openstreetmap.josm.actions.mapmode.MapMode;
import org.openstreetmap.josm.command.Command;
import org.openstreetmap.josm.data.Bounds;
import org.openstreetmap.josm.data.UndoRedoHandler;
import org.openstreetmap.josm.data.coor.LatLon;
import org.openstreetmap.josm.data.osm.*;
import org.openstreetmap.josm.data.osm.event.DataSetListenerAdapter;
import org.openstreetmap.josm.gui.*;
import org.openstreetmap.josm.gui.layer.MainLayerManager;
import org.openstreetmap.josm.spi.preferences.Config;
import org.openstreetmap.josm.plugins.virestrom.neighbourhood.AddressPlanner.*;
import org.openstreetmap.josm.plugins.virestrom.neighbourhood.ReviewPlan.*;

final class ReviewDialog extends JDialog {
    private static final String PREF = "virestrom.neighbourhood.";
    private static ReviewDialog open;
    private static final long serialVersionUID = 1L;

    private enum Decision { KEEP, REJECT }
    private static final class Choice<T> {
        final T value;
        final String label;
        Choice(T value, String label) { this.value = value; this.label = label; }
        @Override public String toString() { return label; }
    }

    private final DataSet source;
    private final MapFrame mapFrame;
    private final MapView map;
    private final boolean addressing;
    private final Map<String,Decision> decisions = new HashMap<>();
    private final Map<String,Edit> edits = new HashMap<>();
    private final Map<String,Direction> directions = new HashMap<>();
    private final Set<String> separate = new HashSet<>();
    private final Set<Category> enabled = EnumSet.allOf(Category.class);
    private final ReviewOverlay overlay = new ReviewOverlay();
    private final Rows rows = new Rows();
    private final JTable table = new JTable(rows);
    private final JLabel summary = new JLabel(" ");
    private final JTextArea reason = new JTextArea(4,40);
    private final JButton apply = new JButton("Apply"), preview = new JButton("Preview"), stop = new JButton("Stop preview");
    private final JButton inspect = new JButton("Edit"), zoom = new JButton("Zoom to selection"), editDone = new JButton("Done");
    private final JComboBox<DirectDetailPlanner.Tool> drawing = new JComboBox<>(DirectDetailPlanner.Tool.values());
    private final JComboBox<String> curbLayout = new JComboBox<>(new String[]{"Parallel","Perpendicular"});
    private final JSpinner rowSpacing = new JSpinner(new SpinnerNumberModel(8.0,2.0,100.0,.5));
    private final JSpinner brushRadius = new JSpinner(new SpinnerNumberModel(18.0,2.0,150.0,1.0));
    private final JSpinner brushDensity = new JSpinner(new SpinnerNumberModel(35,1,200,1));
    private List<List<LatLon>> treeLine = List.of(), brushDraft = List.of();
    private final List<List<LatLon>> paintStrokes = new ArrayList<>();
    private LatLon lotEntrance;
    private boolean paintingBrush;
    private final JComboBox<Choice<PrimitiveId>> area = new JComboBox<>();
    private final JComboBox<String> mode = new JComboBox<>(new String[]{"Area","Selected named street"});
    private final JComboBox<Scheme> scheme = new JComboBox<>(Scheme.values());
    private final JComboBox<Choice<String>> streets = new JComboBox<>();
    private final JCheckBox confirm = new JCheckBox("Confirm origins and starting values");
    private final JCheckBox swap = new JCheckBox("Swap sides");
    private final JCheckBox partial = new JCheckBox("Use explicit starts for partial out-and-back runs");
    private final JSpinner left = new JSpinner(new SpinnerNumberModel(1,1,1000000,1));
    private final JSpinner right = new JSpinner(new SpinnerNumberModel(2,1,1000000,1));
    private final JSpinner interval = new JSpinner(new SpinnerNumberModel(10.0,1.0,1000.0,1.0));
    private final JSpinner rarity = new JSpinner(new SpinnerNumberModel(1,0,12,1));
    private final JSpinner treeCap = new JSpinner(new SpinnerNumberModel(1,0,12,1));
    private final JSpinner hedgeCap = new JSpinner(new SpinnerNumberModel(1,0,12,1));
    private final JCheckBox alternatives = new JCheckBox("Show alternatives");
    private final JCheckBox guides = new JCheckBox("Show yard guides");
    private boolean modestTown = true;
    private final JCheckBox finish = new JCheckBox("Allow a modest tree at approved sites");
    private final JPanel inspector = new JPanel(new BorderLayout());
    private final JPanel pickTools = new JPanel(new FlowLayout(FlowLayout.LEFT,6,0));
    private final JButton finishPick = new JButton("Finish outline");
    private final JButton undoVertex = new JButton("Undo vertex");
    private final AtomicLong sourceRevision = new AtomicLong();
    private final javax.swing.Timer debounce, lockWatch;
    private final DataSetListenerAdapter listener;
    private final MainLayerManager.ActiveLayerChangeListener layerListener;
    private final MouseAdapter mouse;
    private final KeyEventDispatcher keys;
    private final Set<PrimitiveId> selectedStreets = new LinkedHashSet<>();
    private final List<LatLon> sketch = new ArrayList<>();
    private List<LatLon> maskVertices = List.of();
    private ReviewPlan plan;
    private DataSet detached;
    private PrimitiveId cachedMask;
    private List<LatLon> cachedVertices = List.of();
    private Set<PrimitiveId> cachedRoads = Set.of();
    private long detachedRevision = -1, revision = -1, generation;
    private boolean busy, closed, loading, inspecting, stale = true;
    private String selectOnRefresh;
    private SwingWorker<Loaded,Void> worker;
    private PickMode pickMode;
    private MapMode previousMode;
    private Consumer<List<LatLon>> picked;
    private int pickCount;
    private boolean snap, closePolygon;

    private static final class Loaded {
        final DataSet data;
        final ReviewPlan plan;
        Loaded(DataSet data, ReviewPlan plan) { this.data = data; this.plan = plan; }
    }

    static void open(DataSet data, boolean addressing) {
        if (open != null) open.dispose();
        open = new ReviewDialog(data,addressing);
        open.setVisible(true);
        if (open.scopePresent()) open.request();
    }

    private ReviewDialog(DataSet source, boolean addressing) {
        super(MainApplication.getMainFrame(),addressing ? NeighbourhoodAction.ADDRESSING : NeighbourhoodAction.DETAILS,false);
        this.source = source;
        this.addressing = addressing;
        mapFrame = MainApplication.getMap();
        map = mapFrame.mapView;
        overlay.kept = this::kept;
        overlay.rejected = g -> decisions.get(g.key) == Decision.REJECT;
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);

        JPanel root = new JPanel(new BorderLayout(7,7));
        root.setBorder(BorderFactory.createEmptyBorder(9,9,9,9));
        JPanel north = new JPanel();
        north.setLayout(new BoxLayout(north,BoxLayout.Y_AXIS));
        captureSelection();
        if (addressing && !selectedStreets.isEmpty() && area.getSelectedIndex() < 1) mode.setSelectedIndex(1);
        if (addressing) {
            north.add(scopeControls());
            north.add(addressControls());
        } else north.add(drawingControls());
        north.add(reviewControls());
        root.add(north,BorderLayout.NORTH);

        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.putClientProperty("terminateEditOnFocusLost",Boolean.TRUE);
        table.getColumnModel().getColumn(0).setMaxWidth(55);
        table.getColumnModel().getColumn(1).setPreferredWidth(85);
        table.getColumnModel().getColumn(2).setPreferredWidth(150);
        table.getColumnModel().getColumn(3).setPreferredWidth(280);
        table.getSelectionModel().addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting() && !loading) syncSelection();
        });
        table.addMouseListener(new MouseAdapter() {
            @Override public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2 && selected() != null) openInspector();
            }
        });
        JPanel center = new JPanel(new BorderLayout(6,6));
        center.add(new JScrollPane(table),BorderLayout.CENTER);
        reason.setEditable(false);
        reason.setLineWrap(true);
        reason.setWrapStyleWord(true);
        reason.setFont(summary.getFont());
        JPanel south = new JPanel(new BorderLayout(5,5));
        south.add(new JScrollPane(reason),BorderLayout.NORTH);
        south.add(inspector,BorderLayout.CENTER);
        inspector.setVisible(false);
        JPanel bottom = new JPanel(new BorderLayout(5,5));
        bottom.add(summary,BorderLayout.CENTER);
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT,6,0));
        buttons.add(button("Cancel",this::dispose));
        buttons.add(apply);
        bottom.add(buttons,BorderLayout.EAST);
        south.add(bottom,BorderLayout.SOUTH);
        center.add(south,BorderLayout.SOUTH);
        root.add(center,BorderLayout.CENTER);
        setContentPane(root);

        debounce = new javax.swing.Timer(220,e -> request());
        debounce.setRepeats(false);
        lockWatch = new javax.swing.Timer(250,e -> { if (!active()) dispose(); });
        lockWatch.start();
        listener = new DataSetListenerAdapter(event -> {
            sourceRevision.incrementAndGet();
            SwingUtilities.invokeLater(() -> {
                if (closed) return;
                detached = null;
                invalidate("Map data changed. Preview again before applying.");
            });
        });
        source.addDataSetListener(listener);
        layerListener = event -> SwingUtilities.invokeLater(() -> { if (!active()) dispose(); });
        MainApplication.getLayerManager().addActiveLayerChangeListener(layerListener);
        apply.addActionListener(e -> apply());
        preview.addActionListener(e -> request());
        stop.addActionListener(e -> {
            debounce.stop();
            invalidate("Preview stopped. Narrow the area or preview again.");
        });
        area.addActionListener(e -> {
            if (loading) return;
            maskVertices = List.of();
            lotEntrance = null;
            queue();
        });
        mode.addActionListener(e -> { if (!loading) queue(); });
        finishPick.addActionListener(e -> finishPicking());
        undoVertex.addActionListener(e -> undoPoint());
        inspect.addActionListener(e -> openInspector());
        editDone.addActionListener(e -> { inspecting = false; rebuildInspector(); });
        zoom.addActionListener(e -> zoom());
        mouse = new MouseAdapter() {
            @Override public void mouseClicked(MouseEvent e) {
                if (pickMode != null || e.isConsumed() || !(mapFrame.mapMode instanceof org.openstreetmap.josm.actions.mapmode.SelectAction)) return;
                boolean popup = SwingUtilities.isRightMouseButton(e);
                if (popup && drawingTool() != DirectDetailPlanner.Tool.AREA) return;
                if (!popup && !SwingUtilities.isLeftMouseButton(e)) return;
                Group group = overlay.hit(map,e.getX(),e.getY(),popup);
                if (group == null && popup) group = roadAt(e);
                if (group == null) return;
                select(group.key);
                if (popup) roadsideMenu(group,e);
            }
        };
        map.addMouseListener(mouse);
        map.addTemporaryLayer(overlay);
        keys = e -> {
            if (closed || e.getID() != KeyEvent.KEY_PRESSED) return false;
            if (pickMode != null) {
                if (e.getKeyCode() == KeyEvent.VK_ESCAPE) { endPicking(); return true; }
                if (e.getKeyCode() == KeyEvent.VK_BACK_SPACE || e.getKeyCode() == KeyEvent.VK_Z && e.isControlDown()) {
                    undoPoint();
                    return true;
                }
                if (e.getKeyCode() == KeyEvent.VK_ENTER) { finishPicking(); return true; }
            }
            if (e.getKeyCode() == KeyEvent.VK_ESCAPE && isFocused()) { dispose(); return true; }
            return false;
        };
        KeyboardFocusManager.getCurrentKeyboardFocusManager().addKeyEventDispatcher(keys);
        setMinimumSize(new Dimension(610,430));
        setSize(725,addressing ? 625 : 560);
        Window parent = MainApplication.getMainFrame();
        if (parent != null) setLocation(Math.max(parent.getX(),parent.getX()+parent.getWidth()-getWidth()-18),parent.getY()+92);
        reason.setText(addressing ? "Select an area, draw an area, or select one or more named road ways."
                : "Choose a feature and draw its outline, line, or brush strokes.");
        update();
    }

    private DirectDetailPlanner.Tool drawingTool() {
        return addressing ? DirectDetailPlanner.Tool.AREA : (DirectDetailPlanner.Tool)drawing.getSelectedItem();
    }

    private JPanel drawingControls() {
        JPanel controls = new JPanel();
        controls.setLayout(new BoxLayout(controls,BoxLayout.Y_AXIS));
        JPanel chooser = flow();
        chooser.add(new JLabel("Create"));
        chooser.add(drawing);
        controls.add(chooser);
        JPanel scope = scopeControls();
        controls.add(scope);
        JPanel lot = flow();
        lot.add(button("Pick entrance",() -> beginPicking("Click a mapped road near the lot.",1,true,false,points -> {
            lotEntrance = points.get(0);
            queue();
        })));
        lot.add(button("Clear entrance",() -> { lotEntrance = null; queue(); }));
        controls.add(lot);
        JPanel curb = flow();
        curb.add(new JLabel("Orientation"));
        curb.add(curbLayout);
        controls.add(curb);
        JPanel line = flow();
        line.add(button("Draw line",() -> beginPicking("Click points along the line. Enter finishes and Backspace undoes the last point.",
                0,false,false,points -> {
                    decisions.remove("draw/tree-line");
                    treeLine = List.of(points);
                    queue();
                })));
        line.add(new JLabel("Spacing (m)"));
        line.add(rowSpacing);
        controls.add(line);
        JPanel brush = flow();
        brush.add(button("Paint trees",this::startBrush));
        brush.add(button("Clear strokes",() -> { brushDraft = List.of(); queue(); }));
        brush.add(new JLabel("Radius (m)"));
        brush.add(brushRadius);
        brush.add(new JLabel("Trees per 1,000 m²"));
        brush.add(brushDensity);
        controls.add(brush);
        JPanel contextual = detailControls();
        controls.add(contextual);
        Runnable visibility = () -> {
            DirectDetailPlanner.Tool tool = drawingTool();
            scope.setVisible(!tool.trees());
            lot.setVisible(tool == DirectDetailPlanner.Tool.LOT);
            curb.setVisible(tool == DirectDetailPlanner.Tool.CURB);
            line.setVisible(tool == DirectDetailPlanner.Tool.TREE_LINE);
            brush.setVisible(tool == DirectDetailPlanner.Tool.BRUSH);
            contextual.setVisible(tool == DirectDetailPlanner.Tool.AREA);
            alternatives.setVisible(tool == DirectDetailPlanner.Tool.AREA);
            guides.setVisible(tool == DirectDetailPlanner.Tool.AREA);
        };
        visibility.run();
        drawing.addActionListener(e -> {
            endPicking();
            visibility.run();
            queue();
        });
        curbLayout.addActionListener(e -> queue());
        rowSpacing.addChangeListener(e -> queue());
        brushRadius.addChangeListener(e -> {
            if (paintingBrush) {
                overlay.brushRadius = number(brushRadius);
                map.repaint();
            } else if (drawingTool() == DirectDetailPlanner.Tool.BRUSH) queue();
        });
        brushDensity.addChangeListener(e -> { if (!paintingBrush) queue(); });
        return controls;
    }

    private void startBrush() {
        beginPicking("Drag or click to paint. Enter previews the strokes and Backspace removes the last stroke.",
                0,false,false,points -> { });
        if (pickMode == null) return;
        paintingBrush = true;
        paintStrokes.clear();
        for (List<LatLon> stroke : brushDraft) paintStrokes.add(new ArrayList<>(stroke));
        overlay.brushStrokes = paintStrokes;
        overlay.brushRadius = number(brushRadius);
        finishPick.setText("Preview strokes");
        undoVertex.setText("Undo stroke");
        map.repaint();
    }

    private JPanel scopeControls() {
        JPanel panel = flow();
        if (addressing) panel.add(mode);
        panel.add(area);
        panel.add(button("Use map selection",() -> {
            captureSelection();
            maskVertices = List.of();
            lotEntrance = null;
            if (addressing) mode.setSelectedIndex(selectedStreets.isEmpty() || area.getSelectedIndex() > 0 ? 0 : 1);
            queue();
        }));
        panel.add(button("Draw area",() -> {
            beginPicking("Click the outline vertices. Enter finishes, Backspace undoes a vertex, Escape cancels.",0,false,true,points -> {
                loading = true;
                try {
                    maskVertices = List.copyOf(points);
                    lotEntrance = null;
                    if (drawingTool() != DirectDetailPlanner.Tool.AREA)
                        decisions.keySet().removeIf(key -> key.startsWith("draw/"));
                    area.setSelectedIndex(0);
                    mode.setSelectedIndex(0);
                } finally { loading = false; }
                queue();
            });
        }));
        return panel;
    }

    private JPanel detailControls() {
        JPanel panel = flow();
        panel.add(new JLabel("Preset"));
        JComboBox<String> preset = new JComboBox<>(new String[]{"Modest Town","Custom"});
        preset.setSelectedIndex("Custom".equals(Config.getPref().get(PREF+"preset","Modest Town")) ? 1 : 0);
        modestTown = preset.getSelectedIndex() == 0;
        rarity.setValue(Math.max(0,Math.min(12,Config.getPref().getInt(PREF+"siteCap",1))));
        finish.setSelected(Config.getPref().getBoolean(PREF+"finished",false));
        treeCap.setValue(Math.max(0,Math.min(12,Config.getPref().getInt(PREF+"treeCap",1))));
        hedgeCap.setValue(Math.max(0,Math.min(12,Config.getPref().getInt(PREF+"hedgeCap",1))));
        for (Category category : Category.values()) if (category != Category.ADDRESS
                && !Config.getPref().getBoolean(PREF+"category."+category.name(),true)) enabled.remove(category);
        preset.addActionListener(e -> {
            if (loading) return;
            if (preset.getSelectedIndex() == 0) {
                loading = true;
                rarity.setValue(1);
                finish.setSelected(false);
                loading = false;
            }
            saveDetail(preset);
            queue();
        });
        JToggleButton advanced = new JToggleButton("Advanced");
        JPanel advancedRow = flow();
        advancedRow.add(new JLabel("Maximum optional sites per preview"));
        advancedRow.add(rarity);
        advancedRow.add(finish);
        JPanel plantingLimits = flow();
        plantingLimits.add(new JLabel("Custom tree-row cap"));
        plantingLimits.add(treeCap);
        plantingLimits.add(new JLabel("Custom hedge cap"));
        plantingLimits.add(hedgeCap);
        advancedRow.setVisible(false);
        plantingLimits.setVisible(false);
        advanced.addActionListener(e -> {
            advancedRow.setVisible(advanced.isSelected());
            plantingLimits.setVisible(advanced.isSelected());
        });
        Runnable changed = () -> {
            if (loading) return;
            loading = true;
            preset.setSelectedIndex(1);
            loading = false;
            saveDetail(preset);
            queue();
        };
        rarity.addChangeListener(e -> changed.run());
        treeCap.addChangeListener(e -> changed.run());
        hedgeCap.addChangeListener(e -> changed.run());
        finish.addActionListener(e -> changed.run());
        JButton categories = new JButton("Categories");
        categories.addActionListener(e -> {
            JPopupMenu menu = new JPopupMenu();
            for (Category category : Category.values()) if (category != Category.ADDRESS) {
                JCheckBoxMenuItem item = new JCheckBoxMenuItem(category.label,enabled.contains(category));
                item.addActionListener(a -> {
                    if (item.isSelected()) enabled.add(category); else enabled.remove(category);
                    Config.getPref().putBoolean(PREF+"category."+category.name(),item.isSelected());
                    rebuildRows();
                });
                menu.add(item);
            }
            menu.show(categories,0,categories.getHeight());
        });
        panel.add(categories);
        panel.add(advanced);
        JPanel result = new JPanel();
        result.setLayout(new BoxLayout(result,BoxLayout.Y_AXIS));
        result.add(panel);
        result.add(advancedRow);
        result.add(plantingLimits);
        return result;
    }

    private void saveDetail(JComboBox<String> preset) {
        modestTown = preset.getSelectedIndex() == 0;
        Config.getPref().put(PREF+"preset",(String) preset.getSelectedItem());
        Config.getPref().putInt(PREF+"siteCap",integer(rarity));
        Config.getPref().putInt(PREF+"treeCap",integer(treeCap));
        Config.getPref().putInt(PREF+"hedgeCap",integer(hedgeCap));
        Config.getPref().putBoolean(PREF+"finished",finish.isSelected());
    }

    private JPanel addressControls() {
        JPanel panel = new JPanel();
        panel.setLayout(new BoxLayout(panel,BoxLayout.Y_AXIS));
        JPanel first = flow(), settings = flow(), extra = flow();
        first.add(scheme);
        first.add(confirm);
        first.add(swap);
        settings.add(new JLabel("First number"));
        settings.add(left);
        settings.add(new JLabel("Other side"));
        settings.add(right);
        JLabel intervalLabel = new JLabel("Interval (m)");
        settings.add(intervalLabel);
        settings.add(interval);
        extra.add(partial);
        first.add(button("Reverse",this::reverse));
        first.add(button("Pick start",this::pickStart));
        streets.setPrototypeDisplayValue(new Choice<>("", "All streets in this preview        "));
        streets.addItem(new Choice<>(null,"All streets"));
        streets.addActionListener(e -> { if (!loading) rebuildRows(); });
        settings.add(streets);
        ActionListener changed = e -> {
            boolean distance = scheme.getSelectedItem() == Scheme.DISTANCE;
            boolean loop = scheme.getSelectedItem() == Scheme.LOOP;
            interval.setVisible(distance);
            intervalLabel.setVisible(distance);
            extra.setVisible(loop);
            swap.setText(loop ? "Start on right" : "Swap sides");
            if (!loading) queue();
        };
        scheme.addActionListener(changed);
        confirm.addActionListener(changed);
        swap.addActionListener(changed);
        partial.addActionListener(changed);
        for (JSpinner spinner : List.of(left,right,interval)) spinner.addChangeListener(e -> { if (!loading) queue(); });
        interval.setVisible(false);
        intervalLabel.setVisible(false);
        extra.setVisible(false);
        panel.add(first);
        panel.add(settings);
        panel.add(extra);
        return panel;
    }

    private JPanel reviewControls() {
        JPanel container = new JPanel();
        container.setLayout(new BoxLayout(container,BoxLayout.Y_AXIS));
        JPanel panel = flow();
        panel.add(preview);
        panel.add(stop);
        panel.add(inspect);
        panel.add(zoom);
        if (!addressing) {
            panel.add(alternatives);
            panel.add(guides);
            alternatives.addActionListener(e -> rebuildRows());
            guides.addActionListener(e -> rebuildRows());
        }
        if (addressing) panel.add(button("Skip / restore",() -> {
            Group group = selected();
            if (group == null || !group.key.startsWith("address/") || group.informational) return;
            boolean skipped = decisions.get(group.key) == Decision.REJECT;
            if (skipped) decisions.remove(group.key); else decisions.put(group.key,Decision.REJECT);
            queue();
        }));
        pickTools.add(finishPick);
        pickTools.add(undoVertex);
        pickTools.add(button("Cancel pick",this::endPicking));
        pickTools.setVisible(false);
        container.add(panel);
        container.add(pickTools);
        return container;
    }

    private void captureSelection() {
        loading = true;
        try {
            area.removeAllItems();
            area.addItem(new Choice<>(null,"Select an area"));
            selectedStreets.clear();
            source.getReadLock().lock();
            try {
                List<OsmPrimitive> selected = new ArrayList<>(source.getSelected());
                selected.sort(Comparator.comparingLong(OsmPrimitive::getUniqueId));
                for (OsmPrimitive p : selected) {
                    if (!p.isUsable()) continue;
                    if (p instanceof Way && p.hasKey("highway") && p.hasKey("name") && !p.get("name").isBlank()) selectedStreets.add(p.getPrimitiveId());
                    if (p instanceof Way && ((Way) p).isClosed() || p instanceof Relation && ((Relation)p).isMultipolygon()) {
                        if (p instanceof Way && p.getReferrers().stream().anyMatch(r -> r instanceof Relation
                                && ((Relation) r).isMultipolygon() && selected.contains(r))) continue;
                        String name = p.get("name");
                        area.addItem(new Choice<>(p.getPrimitiveId(),name == null ? "Selected " + p.getType() + " " + p.getUniqueId() : name));
                    }
                }
            } finally { source.getReadLock().unlock(); }
            if (area.getItemCount() > 1) area.setSelectedIndex(1);
        } finally { loading = false; }
    }

    private boolean active() {
        return !closed && MainApplication.getMap() == mapFrame
                && MainApplication.getLayerManager().getEditDataSet() == source
                && MainApplication.getLayerManager().getActiveLayer() == MainApplication.getLayerManager().getEditLayer()
                && !source.isLocked();
    }

    private boolean streetMode() { return addressing && mode.getSelectedIndex() == 1; }
    private boolean scopePresent() {
        if (streetMode()) return !selectedStreets.isEmpty();
        if (drawingTool() == DirectDetailPlanner.Tool.TREE_LINE) return !treeLine.isEmpty();
        if (drawingTool() == DirectDetailPlanner.Tool.BRUSH) return !brushDraft.isEmpty();
        return area.getSelectedIndex() > 0 || !maskVertices.isEmpty();
    }

    private void queue() {
        if (closed) return;
        invalidate(scopePresent() ? "Updating preview…" : drawingTool().trees()
                ? "Draw on the map, then finish the sketch to preview it." : "Select or draw an area to preview.");
        if (scopePresent()) debounce.restart();
    }

    private void invalidate(String text) {
        generation++;
        if (worker != null) worker.cancel(true);
        busy = false;
        stale = true;
        overlay.stale = true;
        reason.setText(text);
        update();
        map.repaint();
    }

    private void request() {
        if (!active() || !scopePresent() || pickMode != null) return;
        debounce.stop();
        if (worker != null) worker.cancel(true);
        long request = ++generation;
        long requestedRevision = sourceRevision.get();
        DataSet cached = detachedRevision == requestedRevision ? detached : null;
        DirectDetailPlanner.Tool tool = drawingTool();
        DirectDetailPlanner.Options placement = tool == DirectDetailPlanner.Tool.AREA ? null
                : new DirectDetailPlanner.Options(tool,tool == DirectDetailPlanner.Tool.BRUSH ? brushDraft : treeLine,
                    number(rowSpacing),number(brushRadius),integer(brushDensity),curbLayout.getSelectedIndex() == 1,lotEntrance);
        PrimitiveId mask = streetMode() || tool.trees() ? null : area.getItemAt(area.getSelectedIndex()).value;
        List<LatLon> vertices = streetMode() ? List.of()
                : tool.trees() ? DirectDetailPlanner.treeContext(placement) : List.copyOf(maskVertices);
        Set<PrimitiveId> roadWays = streetMode() ? Set.copyOf(selectedStreets) : Set.of();
        NeighbourhoodInput cachedInput = cached != null && plan != null && Objects.equals(mask,cachedMask)
                && vertices.equals(cachedVertices) && roadWays.equals(cachedRoads) ? plan.input : null;
        Map<String,Edit> localEdits = new HashMap<>();
        edits.forEach((key,value) -> localEdits.put(key,value.copy()));
        Set<String> skipped = decisions.entrySet().stream().filter(e -> e.getValue() == Decision.REJECT)
                .map(Map.Entry::getKey).collect(Collectors.toUnmodifiableSet());
        Settings addressSettings = new Settings((Scheme) scheme.getSelectedItem(),swap.isSelected(),confirm.isSelected(),
                partial.isSelected(),integer(left),integer(right),number(interval),directions,separate);
        Set<String> explicitKeeps = decisions.entrySet().stream().filter(e -> e.getValue() == Decision.KEEP)
                .map(Map.Entry::getKey).collect(Collectors.toUnmodifiableSet());
        DetailPlanner.Settings detailSettings = new DetailPlanner.Settings(integer(rarity),finish.isSelected(),
                integer(treeCap),integer(hedgeCap),modestTown);
        if (addressing && scheme.getSelectedItem() != Scheme.LOOP && (integer(left) & 1) == (integer(right) & 1)) {
            invalidate("Odd/even schemes need one odd starting number and one even starting number.");
            return;
        }
        stale = true;
        overlay.stale = true;
        busy = true;
        reason.setText("Reading the active layer and calculating the preview…");
        update();
        map.repaint();
        worker = new SwingWorker<Loaded,Void>() {
            @Override protected Loaded doInBackground() throws InterruptedException {
                DataSet data = cached;
                if (data == null) {
                    source.getReadLock().lockInterruptibly();
                    try {
                        if (sourceRevision.get() != requestedRevision) throw new IllegalStateException("Map data changed.");
                        data = NeighbourhoodInput.snapshot(source);
                    } finally { source.getReadLock().unlock(); }
                }
                NeighbourhoodInput input = cachedInput != null ? cachedInput : NeighbourhoodInput.read(data,mask,vertices,roadWays);
                ReviewPlan calculated = addressing ? new AddressPlanner().plan(input,addressSettings,localEdits,skipped)
                        : placement == null ? new DetailPlanner().plan(input,detailSettings,localEdits,explicitKeeps,skipped)
                        : new DirectDetailPlanner().plan(input,placement);
                return new Loaded(data,calculated);
            }
            @Override protected void done() {
                if (closed || request != generation) return;
                busy = false;
                if (!active()) { dispose(); return; }
                if (requestedRevision != sourceRevision.get()) {
                    invalidate("Map data changed. Preview again.");
                    return;
                }
                try {
                    Loaded result = get();
                    detached = result.data;
                    detachedRevision = requestedRevision;
                    cachedMask = mask;
                    cachedVertices = vertices;
                    cachedRoads = roadWays;
                    revision = requestedRevision;
                    plan = result.plan;
                    stale = false;
                    overlay.plan = plan;
                    overlay.stale = false;
                    overlay.showMask = !tool.trees();
                    populateStreets();
                    rebuildRows();
                    if (placement != null && rows.list.size() == 1) select(rows.list.get(0).key);
                    if (selectOnRefresh != null) {
                        select(selectOnRefresh);
                        selectOnRefresh = null;
                    }
                    if (selected() == null) {
                        String message;
                        if (addressing) message = rows.list.isEmpty() ? "No proposals match the selected scope." : "Select a proposal to inspect it.";
                        else if (!accepted().isEmpty()) message = "Select a proposal to inspect it.";
                        else if (rows.list.isEmpty()) message = "No automatic details fit this area. Show alternatives or right-click a road to request a detail.";
                        else message = "No details are ready to apply. Select a row for its requirements or show alternatives.";
                        reason.setText(message + (plan.input.warnings.isEmpty() ? ""
                                : "\nGeometry to review:\n" + String.join("\n",plan.input.warnings)));
                    }
                } catch (ExecutionException ex) {
                    invalidate("Preview failed. " + ex.getCause().getMessage());
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    invalidate("Preview interrupted.");
                }
                update();
            }
        };
        worker.execute();
    }

    private void populateStreets() {
        String selected = filter();
        loading = true;
        try {
            streets.removeAllItems();
            streets.addItem(new Choice<>(null,"All streets"));
            for (StreetNetwork.Street street : plan.streets) {
                String label = street.label() + " · " + street.ways.get(0).id.getUniqueId();
                streets.addItem(new Choice<>(street.key,label));
                if (street.key.equals(selected)) streets.setSelectedIndex(streets.getItemCount()-1);
            }
        } finally { loading = false; }
    }

    private String filter() {
        int index = streets.getSelectedIndex();
        return index < 0 ? null : streets.getItemAt(index).value;
    }

    private void rebuildRows() {
        Group selection = selected();
        String key = selection == null ? null : selection.key;
        String filter = filter();
        loading = true;
        try {
            rows.list = plan == null ? List.of() : plan.groups.stream().filter(g -> g.key.startsWith("draw/") || enabled.contains(g.category))
                    .filter(g -> (filter == null || filter.equals(g.street) || g.choices.containsKey(filter))
                    && (!g.alternative || alternatives.isSelected() && (g.eligible() || g.informational
                            || g.placement != null && g.placement.evidence != Evidence.NONE)
                        || guides.isSelected() && g.category == Category.HEDGES
                        || edits.containsKey(g.key) || decisions.containsKey(g.key))).collect(Collectors.toList());
            rows.fireTableDataChanged();
            if (key != null) select(key);
            overlay.visible = rows.list;
            overlay.showGuides = !addressing && guides.isSelected();
            overlay.refreshOverview();
            overlay.streetKey = filter;
        } finally { loading = false; }
        syncSelection();
    }

    private void syncSelection() {
        Group selection = selected();
        overlay.selected = selection;
        overlay.refreshOverview();
        if (selection != null && !stale) reason.setText(groupDescription(selection));
        rebuildInspector();
        update();
        map.repaint();
    }

    private String groupDescription(Group g) {
        String text = g.reason;
        if (g.outputs.stream().anyMatch(o -> !o.tags.isEmpty())) {
            Map<String,Integer> children = new LinkedHashMap<>();
            for (Output o : g.outputs) children.merge(o.role,1,Integer::sum);
            text += "\n" + children.entrySet().stream().map(e -> e.getValue() == 1 ? e.getKey() : e.getKey()+" × "+e.getValue())
                    .collect(Collectors.joining(" · "));
        }
        return text;
    }

    private Group selected() {
        int row = table.getSelectedRow();
        return row < 0 || row >= rows.list.size() ? null : rows.list.get(row);
    }

    private void select(String key) {
        for (int i = 0; i < rows.list.size(); i++) if (rows.list.get(i).key.equals(key)) {
            table.setRowSelectionInterval(i,i);
            table.scrollRectToVisible(table.getCellRect(i,0,true));
            break;
        }
    }

    private boolean kept(Group group) {
        return (group.key.startsWith("draw/") || enabled.contains(group.category)) && group.eligible()
                && decisions.getOrDefault(group.key,group.autoKeep ? Decision.KEEP : Decision.REJECT) == Decision.KEEP;
    }

    private List<Group> accepted() {
        return plan == null ? List.of() : plan.groups.stream().filter(this::kept).collect(Collectors.toList());
    }

    private void update() {
        boolean ready = active() && !stale && !busy && pickMode == null && revision == sourceRevision.get();
        int count = accepted().size();
        apply.setEnabled(ready && count > 0);
        DirectDetailPlanner.Tool tool = drawingTool();
        if (tool == DirectDetailPlanner.Tool.LOT) apply.setText("Apply lot");
        else if (tool == DirectDetailPlanner.Tool.CURB) apply.setText("Apply parking");
        else if (tool.trees()) {
            long trees = accepted().stream().mapToLong(g -> g.outputs.size()).sum();
            apply.setText("Apply " + trees + (trees == 1 ? " tree" : " trees"));
        } else apply.setText("Apply " + count + (addressing ? count == 1 ? " address" : " addresses"
                : count == 1 ? " proposal" : " proposals"));
        preview.setEnabled(active() && scopePresent() && pickMode == null);
        stop.setVisible(busy);
        inspect.setVisible(drawingTool() == DirectDetailPlanner.Tool.AREA);
        inspect.setEnabled(ready && selected() != null);
        zoom.setEnabled(ready && selected() != null && !selected().geometry.isEmpty());
        if (plan == null || stale) { summary.setText(busy ? "Calculating…" : " "); return; }
        List<Group> counted = addressing ? plan.groups : rows.list;
        long unresolved = counted.stream().filter(g -> enabled.contains(g.category) && g.blocked
                && decisions.get(g.key) != Decision.REJECT).count();
        long skipped = plan.groups.stream().filter(g -> enabled.contains(g.category) && decisions.get(g.key) == Decision.REJECT).count();
        long suggestions = counted.stream().filter(g -> enabled.contains(g.category) && !g.blocked && !g.alternative
                && !g.informational && !kept(g) && decisions.get(g.key) != Decision.REJECT).count();
        summary.setText(count + " kept · " + unresolved + " unresolved · " + skipped + " skipped"
                + (suggestions > 0 ? " · " + suggestions + " suggested" : ""));
    }

    private void openInspector() {
        if (stale || selected() == null || drawingTool() != DirectDetailPlanner.Tool.AREA) return;
        inspecting = true;
        rebuildInspector();
    }

    private void rebuildInspector() {
        inspector.removeAll();
        Group group = selected();
        inspector.setVisible(inspecting && group != null && !stale && drawingTool() == DirectDetailPlanner.Tool.AREA);
        if (!inspector.isVisible()) { inspector.revalidate(); inspector.getParent().revalidate(); return; }
        Edit state = edits.getOrDefault(group.key,new Edit());
        JPanel body = new JPanel();
        body.setLayout(new BoxLayout(body,BoxLayout.Y_AXIS));
        JPanel controls = flow();
        if (group.category == Category.ADDRESS) addressInspector(group,state,controls);
        else detailInspector(group,state,body,controls);
        controls.add(button("Reset",() -> {
            edits.remove(group.key);
            decisions.remove(group.key);
            if (group.street != null && group.key.startsWith("street/")) {
                directions.remove(group.street);
                separate.remove(group.street);
            }
            queue();
        }));
        controls.add(editDone);
        body.add(controls);
        inspector.add(body,BorderLayout.CENTER);
        inspector.revalidate();
        inspector.repaint();
    }

    private void addressInspector(Group group, Edit state, JPanel controls) {
        if (group.key.startsWith("street/")) {
            controls.add(button("Reverse",this::reverse));
            controls.add(button("Pick start",this::pickStart));
            if (group.choices.size() > 1 || group.blocked && group.reason.contains("divided")) {
                controls.add(button("Choose separate run",() -> choose("Number a separate mapped way",group.choices,key -> {
                    StreetNetwork.Street s = currentStreet();
                    separate.add(key);
                    if (s != null && streetMode()) {
                        for (NeighbourhoodInput.Feature way : s.ways) selectedStreets.remove(way.id);
                        for (NeighbourhoodInput.Feature way : s.ways) if (key.equals("street/"+way.key)) selectedStreets.add(way.id);
                    }
                    queue();
                })));
            }
        } else if (!group.informational) {
            if (!group.choices.isEmpty()) controls.add(button("Choose street",() -> choose("Building frontage",group.choices,
                    key -> change(group,e -> e.street = key))));
            controls.add(button("Edit number",() -> {
                String existing = state.number != null ? state.number : group.number;
                String value = JOptionPane.showInputDialog(this,"House number",existing == null ? "" : existing);
                if (value != null) change(group,e -> e.number = value.isBlank() ? null : value.strip());
            }));
        }
    }

    private void detailInspector(Group group, Edit state, JPanel body, JPanel controls) {
        if (!group.uses.isEmpty()) {
            JComboBox<Use> use = new JComboBox<>(group.uses.toArray(new Use[0]));
            use.setSelectedItem(state.use);
            use.addActionListener(e -> change(group,edit -> edit.use = (Use) use.getSelectedItem()));
            controls.add(use);
            controls.add(button("Redraw outline",() -> pick(group,false,true,0,(e,p) -> e.points=p)));
            controls.add(button("Pick entrance",() -> pick(group,true,false,1,(e,p) -> {
                e.entrance=p;
                Set<String> hidden = new HashSet<>(e.hidden);
                hidden.remove("Entrance");
                e.hidden=Set.copyOf(hidden);
            })));
            if (state.use != null && state.use != Use.LEAVE_OPEN) {
                JPanel second = flow();
                second.add(button("Pick second entrance",() -> pick(group,true,false,1,(e,p) -> {
                    e.secondEntrance = p;
                    Set<String> hidden = new HashSet<>(e.hidden);
                    hidden.remove("Second entrance");
                    e.hidden = Set.copyOf(hidden);
                })));
                if (!state.secondEntrance.isEmpty())
                    second.add(button("Remove second entrance",() -> change(group,e -> e.secondEntrance = List.of())));
                body.add(second);
            }
            JComboBox<String> surface = new JComboBox<>(new String[]{"Surface unspecified","grass","gravel","dirt","compacted","paved"});
            surface.setSelectedItem(state.surface == null ? "Surface unspecified" : state.surface);
            surface.addActionListener(e -> change(group,edit -> edit.surface = surface.getSelectedIndex() == 0 ? null : (String) surface.getSelectedItem()));
            controls.add(surface);
        } else switch (group.category) {
            case HEDGES:
                controls.add(button("Redraw rear edge",() -> pick(group,true,false,0,(e,p) -> e.points=p)));
                boolean hasHedge = group.outputs.stream().anyMatch(o -> o.role.equals("Hedge"));
                if (!hasHedge) controls.add(button("Add hedge along guide",() -> {
                    decisions.put(group.key,Decision.KEEP);
                    change(group,e -> {
                        e.hedge = true;
                        Set<String> hidden = new HashSet<>(e.hidden);
                        hidden.remove("Hedge");
                        e.hidden = Set.copyOf(hidden);
                    });
                }));
                if (group.key.startsWith("hedge/shared/")) break;
                controls.add(button("Yard depth",() -> distance(group,"Yard depth beyond building (m)",state.offset,7,1,50)));
                JCheckBox shed = new JCheckBox("Accessory shed","shed".equals(state.treatment));
                shed.addActionListener(e -> change(group,edit -> edit.treatment=shed.isSelected() ? "shed" : null));
                controls.add(shed);
                break;
            case TREES:
                controls.add(button("Pick extent",() -> pick(group,true,false,2,(e,p) -> e.points=p)));
                controls.add(button("Exclude interval",() -> pick(group,true,false,2,(e,p) -> e.excluded=p)));
                controls.add(button("Offset / spacing",() -> treeSpacing(group,state)));
                break;
            case SIDEWALKS: case PARKING:
                controls.add(button("Pick road interval",() -> pick(group,true,false,2,(e,p) -> e.points=p)));
                addTreatment(group,controls);
                break;
            case CONNECTIONS:
                controls.add(button("Pick destination",() -> pick(group,true,false,1,(e,p) -> e.points=p)));
                controls.add(button("Pick waypoint + destination",() -> pick(group,true,false,2,(e,p) -> e.points=p)));
                break;
            default: break;
        }
        if (!group.outputs.isEmpty() || !state.hidden.isEmpty()) {
            JPanel children = flow();
            Set<String> labels = new LinkedHashSet<>(state.hidden);
            for (Output o : group.outputs) labels.add(o.role);
            for (String label : labels) {
                boolean optional = Set.of("Yard divisions","Hedge","Entrance","Second entrance","Tree").contains(label)
                        && (group.category != Category.TREES);
                if (!optional) continue;
                JCheckBox item = new JCheckBox(label,!state.hidden.contains(label));
                item.addActionListener(e -> change(group,edit -> {
                    Set<String> childrenHidden = new HashSet<>(edit.hidden);
                    if (item.isSelected()) childrenHidden.remove(label); else childrenHidden.add(label);
                    edit.hidden = Set.copyOf(childrenHidden);
                }));
                children.add(item);
            }
            if (children.getComponentCount() > 0) body.add(children);
        }
    }

    private void addTreatment(Group group, JPanel panel) {
        Map<String,String> choices = treatments(group);
        for (Map.Entry<String,String> choice : choices.entrySet())
            panel.add(button(choice.getValue(),() -> change(group,e -> e.treatment = choice.getKey())));
    }

    private Map<String,String> treatments(Group group) {
        Map<String,String> choices = new LinkedHashMap<>();
        if (group.category == Category.SIDEWALKS) {
            choices.put("yes","Set sidewalk");
            choices.put("separate","Separate footway");
            choices.put("remove","Remove sidewalk");
        } else if (group.key.startsWith("parking/")) {
            choices.put("parallel","Parallel");
            choices.put("angled","Angled");
            choices.put("perpendicular","Perpendicular");
            choices.put("remove","Remove parking");
        } else if (group.category == Category.TREES) {
            choices.put("plant","Plant this tree row");
            choices.put("remove","Omit proposed tree row");
        }
        return choices;
    }

    private void roadsideMenu(Group group, MouseEvent event) {
        JPopupMenu menu = new JPopupMenu(group.title);
        menu.add(new JLabel("  "+group.title+"  "));
        JMenuItem inspectItem = new JMenuItem("Inspect side and interval");
        LatLon clicked = map.getLatLon(event.getX(),event.getY());
        inspectItem.addActionListener(e -> {
            if (selected() != null && selected().key.equals(group.key)) openInspector();
            else {
                inspecting = true;
                selectOnRefresh = group.key;
                change(group,edit -> edit.points=group.key.startsWith("trees/request/") ? treeInterval(group,clicked) : segmentAt(group,clicked));
            }
        });
        menu.add(inspectItem);
        List<Group> targets = new ArrayList<>();
        targets.add(group);
        if (group.key.startsWith("sidewalk/") || group.key.startsWith("parking/")) {
            String end = group.key.substring(group.key.indexOf('/'));
            String other = (group.category == Category.PARKING ? "sidewalk" : "parking") + end;
            Category counterpart = group.category == Category.SIDEWALKS ? Category.PARKING : Category.SIDEWALKS;
            if (enabled.contains(counterpart)) {
                Group companion = rows.list.stream().filter(g -> g.key.equals(other)).findFirst().orElse(null);
                String side = group.key.endsWith("/left") ? "left" : "right";
                targets.add(companion == null ? roadChoice(other,group.location,side,counterpart,group.geometry) : companion);
            }
        }
        for (Group target : targets) {
            JMenu itemMenu = new JMenu(target.title);
            for (Map.Entry<String,String> choice : treatments(target).entrySet()) {
                JMenuItem item = new JMenuItem(choice.getValue());
                item.addActionListener(e -> {
                    select(target.key);
                    selectOnRefresh = target.key;
                    change(target,edit -> {
                        edit.treatment = choice.getKey();
                        if ("plant".equals(choice.getKey())) {
                            decisions.put(target.key,Decision.KEEP);
                            if (target.key.startsWith("trees/request/") && target.placement == null)
                                edit.points = treeInterval(target,clicked);
                        }
                        if ((target.category == Category.SIDEWALKS || target.category == Category.PARKING) && edit.points.isEmpty())
                            edit.points = segmentAt(target,clicked);
                    });
                });
                itemMenu.add(item);
            }
            menu.add(itemMenu);
        }
        if (enabled.contains(Category.TREES) && group.category != Category.TREES) {
            Group requested = treeRequest(event);
            if (requested != null) {
                JMenuItem plant = new JMenuItem("Plant tree row on " + (requested.key.endsWith("/left") ? "left" : "right") + " side");
                plant.addActionListener(e -> {
                    inspecting = true;
                    selectOnRefresh = requested.key;
                    decisions.put(requested.key,Decision.KEEP);
                    change(requested,edit -> {
                        edit.treatment = "plant";
                        if (edit.points.isEmpty()) edit.points = treeInterval(requested,clicked);
                    });
                });
                menu.add(plant);
            }
        }
        menu.show(map,event.getX(),event.getY());
    }

    private Group roadAt(MouseEvent event) {
        Group road = clickedRoad(event);
        if (road == null) return null;
        if (enabled.contains(Category.SIDEWALKS) || enabled.contains(Category.PARKING)) return road;
        return enabled.contains(Category.TREES) ? treeRequest(road) : null;
    }

    private Group clickedRoad(MouseEvent event) {
        if (addressing || stale || plan == null) return null;
        Coordinate c = NeighbourhoodInput.local(plan.input.frame,map.getLatLon(event.getX(),event.getY()));
        Coordinate pixel = NeighbourhoodInput.local(plan.input.frame,map.getLatLon(event.getX()+11,event.getY()));
        double tolerance = Math.max(2,Math.min(15,c.distance(pixel)));
        Geometry point = org.openstreetmap.josm.plugins.virestrom.rural.RuralGeometry.GF.createPoint(c);
        NeighbourhoodInput.Feature best = null;
        for (NeighbourhoodInput.Feature f : plan.input.near(point,tolerance)) {
            if (!f.road() || !f.surface() || !f.publicAccess()
                    || Set.of("motorway","trunk","service").contains(f.get("highway"))) continue;
            double distance = f.geometry.distance(point);
            if (distance < tolerance) {
                best = f;
                tolerance = distance;
            }
        }
        if (best == null) return null;
        StreetNetwork.Projection hit = new StreetNetwork.Projection((org.locationtech.jts.geom.LineString) best.geometry,c);
        String side = DetailPlanner.side(hit.left);
        Category category = enabled.contains(Category.PARKING) && !enabled.contains(Category.SIDEWALKS) ? Category.PARKING : Category.SIDEWALKS;
        String key = (category == Category.SIDEWALKS ? "sidewalk/" : "parking/")+best.key+"/"+side;
        String location = (best.get("name").isBlank() ? "Unnamed street" : best.get("name"))+" · way "+best.id.getUniqueId();
        return roadChoice(key,location,side,category,best.geometry);
    }

    private Group treeRequest(MouseEvent event) {
        Group road = clickedRoad(event);
        return road == null ? null : treeRequest(road);
    }

    private static Group treeRequest(Group road) {
        return new Group("trees/request" + road.key.substring(road.key.indexOf('/')),road.location,"Tree row on clicked side",
                "Review the verge and shorten the interval as needed.",Category.TREES,road.geometry,List.of(),false,false,List.of());
    }

    private List<LatLon> treeInterval(Group group, LatLon clicked) {
        org.locationtech.jts.linearref.LengthIndexedLine line = new org.locationtech.jts.linearref.LengthIndexedLine(group.geometry);
        double center = line.project(NeighbourhoodInput.local(plan.input.frame,clicked));
        double start = Math.max(2,center-26), end = Math.min(line.getEndIndex()-2,center+26);
        return List.of(NeighbourhoodInput.latLon(plan.input.frame,line.extractPoint(start)),
                NeighbourhoodInput.latLon(plan.input.frame,line.extractPoint(end)));
    }

    private static Group roadChoice(String key, String location, String side, Category category, Geometry geometry) {
        return new Group(key,location,side + (category == Category.SIDEWALKS ? " sidewalk" : " curb parking"),
                "Pick a treatment for this side of the road.",category,geometry,List.of(),false,false,List.of());
    }

    private List<LatLon> segmentAt(Group group, LatLon clicked) {
        String key = group.key.substring(group.key.indexOf('/')+1,group.key.lastIndexOf('/'));
        Coordinate point = NeighbourhoodInput.local(plan.input.frame,clicked);
        NeighbourhoodInput.Feature road = plan.input.near(org.openstreetmap.josm.plugins.virestrom.rural.RuralGeometry.GF.createPoint(point),30)
                .stream().filter(f -> f.key.equals(key)).findFirst().orElse(null);
        if (road == null) return List.of();
        Coordinate[] coordinates = road.geometry.getCoordinates();
        int nearest = 1;
        double best = Double.POSITIVE_INFINITY;
        for (int i = 1; i < coordinates.length; i++) {
            double d = new org.locationtech.jts.geom.LineSegment(coordinates[i-1],coordinates[i]).distance(point);
            if (d < best) { nearest = i; best = d; }
        }
        return List.of(NeighbourhoodInput.latLon(plan.input.frame,coordinates[nearest-1]),
                NeighbourhoodInput.latLon(plan.input.frame,coordinates[nearest]));
    }

    private void distance(Group group, String label, Double value, double fallback, double min, double max) {
        JSpinner field = new JSpinner(new SpinnerNumberModel(value == null ? fallback : value,min,max,.5));
        JPanel panel = flow();
        panel.add(new JLabel(label));
        panel.add(field);
        if (JOptionPane.showConfirmDialog(this,panel,group.title,JOptionPane.OK_CANCEL_OPTION) == JOptionPane.OK_OPTION)
            change(group,e -> e.offset=number(field));
    }

    private void treeSpacing(Group group, Edit state) {
        double currentOffset = group.placement == null ? 5.5 : group.placement.offset;
        double currentSpacing = group.placement == null ? 8 : group.placement.spacing;
        JSpinner offset = new JSpinner(new SpinnerNumberModel(state.offset == null ? currentOffset : state.offset,1.0,35.0,.5));
        JSpinner spacing = new JSpinner(new SpinnerNumberModel(state.spacing == null ? currentSpacing : state.spacing,3.0,30.0,.5));
        JPanel panel = new JPanel(new GridLayout(0,2,6,6));
        panel.add(new JLabel("Offset from centreline (m)")); panel.add(offset);
        panel.add(new JLabel("Between trees (m)")); panel.add(spacing);
        if (JOptionPane.showConfirmDialog(this,panel,group.title,JOptionPane.OK_CANCEL_OPTION) == JOptionPane.OK_OPTION)
            change(group,e -> { e.offset=number(offset); e.spacing=number(spacing); });
    }

    private void choose(String title, Map<String,String> choices, Consumer<String> callback) {
        List<Choice<String>> options = choices.entrySet().stream().map(e -> new Choice<>(e.getKey(),e.getValue())).collect(Collectors.toList());
        if (options.isEmpty()) return;
        Object picked = JOptionPane.showInputDialog(this,title,getTitle(),JOptionPane.PLAIN_MESSAGE,null,options.toArray(),options.get(0));
        if (picked instanceof Choice) callback.accept((String) ((Choice<?>) picked).value);
    }

    private void change(Group group, Consumer<Edit> change) {
        Edit edit = edits.computeIfAbsent(group.key,k -> new Edit());
        change.accept(edit);
        queue();
    }

    private StreetNetwork.Street currentStreet() {
        if (plan == null) return null;
        Group group = selected();
        String key = group != null && group.street != null ? group.street : filter();
        if (key == null && plan.streets.size() == 1) return plan.streets.get(0);
        return plan.streets.stream().filter(s -> s.key.equals(key)).findFirst().orElse(null);
    }

    private StreetNetwork.Street originalStreet(StreetNetwork.Street displayed) {
        if (plan == null || displayed == null) return null;
        return plan.baseStreets.stream().filter(s -> s.key.equals(displayed.key)).findFirst().orElse(displayed);
    }

    private void reverse() {
        StreetNetwork.Street shown = currentStreet(), original = originalStreet(shown);
        if (stale || shown == null || shown.line == null || original.line == null) { reason.setText("Select a connected street run first."); return; }
        Direction current = directions.get(shown.key);
        boolean isReversed = !shown.line.getCoordinateN(0).equals2D(original.line.getCoordinateN(0));
        directions.put(shown.key,new Direction(!isReversed,null));
        if (current != null && current.origin != null) reason.setText("The reversed direction uses its new endpoint as origin.");
        queue();
    }

    private void pickStart() {
        StreetNetwork.Street street = currentStreet(), original = originalStreet(street);
        if (stale || street == null || street.line == null || original.line == null) { reason.setText("Select a connected street run first."); return; }
        beginPicking("Click a starting point on the selected street.",1,true,false,points -> {
            Coordinate point = NeighbourhoodInput.local(plan.input.frame,points.get(0));
            org.locationtech.jts.linearref.LengthIndexedLine index = new org.locationtech.jts.linearref.LengthIndexedLine(original.line);
            double offset = index.project(point);
            boolean reverse = offset > original.line.getLength()/2;
            LatLon origin = NeighbourhoodInput.latLon(plan.input.frame,index.extractPoint(offset));
            directions.put(street.key,new Direction(reverse,origin));
            queue();
        });
    }

    private void zoom() {
        Group group = selected();
        if (plan == null || group == null || group.geometry.isEmpty()) return;
        Coordinate[] cs = group.geometry.getCoordinates();
        Bounds bounds = new Bounds(NeighbourhoodInput.latLon(plan.input.frame,cs[0]));
        for (Coordinate c : cs) bounds.extend(NeighbourhoodInput.latLon(plan.input.frame,c));
        map.zoomTo(bounds);
    }

    private interface PointChange { void apply(Edit edit, List<LatLon> points); }

    private void pick(Group group, boolean snap, boolean polygon, int count, PointChange change) {
        String message = polygon ? "Click outline vertices and press Enter."
                : count == 0 ? "Click two or more points, then press Enter."
                : count == 2 ? "Click the first and second points." : "Click a point on the map.";
        beginPicking(message,count,snap,polygon,p -> change(group,e -> change.apply(e,p)));
    }

    private void beginPicking(String instructions, int count, boolean snap, boolean polygon, Consumer<List<LatLon>> callback) {
        if (!active()) return;
        if (pickMode != null) endPicking();
        debounce.stop();
        if (busy) invalidate("Preview paused while picking geometry.");
        previousMode = mapFrame.mapMode;
        pickMode = new PickMode();
        picked = callback;
        pickCount = count;
        this.snap = snap;
        closePolygon = polygon;
        sketch.clear();
        overlay.sketch = sketch;
        pickTools.setVisible(true);
        finishPick.setText(polygon ? "Finish outline" : "Finish sketch");
        undoVertex.setText("Undo vertex");
        finishPick.setVisible(count == 0);
        undoVertex.setVisible(count != 1);
        if (!mapFrame.selectMapMode(pickMode)) {
            endPicking();
            reason.setText("The temporary map mode could not be started on this layer.");
            return;
        }
        map.requestFocusInWindow();
        reason.setText(instructions + " Escape cancels.");
        update();
    }

    private void undoPoint() {
        if (paintingBrush && !paintStrokes.isEmpty()) paintStrokes.remove(paintStrokes.size()-1);
        else if (!sketch.isEmpty()) sketch.remove(sketch.size()-1);
        map.repaint();
    }

    private void finishPicking() {
        if (paintingBrush) {
            brushDraft = paintStrokes.stream().map(List::copyOf).collect(Collectors.toUnmodifiableList());
            decisions.remove("draw/brush");
            endPicking();
            queue();
            return;
        }
        if (pickMode == null || sketch.size() < (closePolygon ? 3 : pickCount == 0 ? 2 : pickCount)) return;
        if (closePolygon) {
            LatLon first = sketch.get(0);
            try {
                NeighbourhoodInput.sketch(sketch,new org.openstreetmap.josm.plugins.virestrom.buildings.LocalFrame(first.lat(),first.lon()));
            } catch (IllegalArgumentException ex) { reason.setText(ex.getMessage() + " Undo a vertex or cancel the outline."); return; }
        }
        Consumer<List<LatLon>> callback = picked;
        List<LatLon> points = List.copyOf(sketch);
        endPicking();
        callback.accept(points);
    }

    private void endPicking() {
        if (pickMode == null) return;
        PickMode old = pickMode;
        pickMode = null;
        if (mapFrame.mapMode == old && MainApplication.getMap() == mapFrame)
            mapFrame.selectMapMode(previousMode == null ? mapFrame.mapModeSelect : previousMode);
        else {
            map.removeMouseListener(old);
            map.removeMouseMotionListener(old);
            Config.getPref().removePreferenceChangeListener(old);
        }
        sketch.clear();
        paintStrokes.clear();
        paintingBrush = false;
        overlay.brushStrokes = List.of();
        overlay.brushRadius = 0;
        overlay.cursor = null;
        pickTools.setVisible(false);
        if (!closed) {
            Group selected = selected();
            reason.setText(selected == null ? "Preview the selected area or street." : groupDescription(selected));
            update();
        }
        map.repaint();
    }

    private final class PickMode extends MapMode {
        private static final long serialVersionUID = 1L;
        PickMode() { super("Virestrom preview sketch","node/autonode","Pick temporary Virestrom preview geometry",Cursor.getPredefinedCursor(Cursor.CROSSHAIR_CURSOR)); }
        @Override public void enterMode() {
            super.enterMode();
            map.addMouseListener(this);
            map.addMouseMotionListener(this);
        }
        @Override public void exitMode() {
            map.removeMouseListener(this);
            map.removeMouseMotionListener(this);
            super.exitMode();
            if (pickMode == this) SwingUtilities.invokeLater(() -> { if (pickMode == this) endPicking(); });
        }
        private LatLon position(MouseEvent event) {
            if (snap) {
                Node node = map.getNearestNode(event.getPoint(),p -> p.isUsable() && p.getDataSet() == source,false);
                if (node != null && map.getPoint(node).distance(event.getPoint()) <= 13) return node.getCoor();
            }
            return map.getLatLon(event.getX(),event.getY());
        }
        @Override public void mouseMoved(MouseEvent e) { overlay.cursor = position(e); map.repaint(); }
        @Override public void mousePressed(MouseEvent e) {
            if (!paintingBrush || !SwingUtilities.isLeftMouseButton(e)) return;
            overlay.cursor = position(e);
            paintStrokes.add(new ArrayList<>(List.of(overlay.cursor)));
            map.repaint();
        }
        @Override public void mouseDragged(MouseEvent e) {
            if (!paintingBrush || (e.getModifiersEx() & MouseEvent.BUTTON1_DOWN_MASK) == 0 || paintStrokes.isEmpty()) return;
            overlay.cursor = position(e);
            List<LatLon> stroke = paintStrokes.get(paintStrokes.size()-1);
            LatLon last = stroke.get(stroke.size()-1);
            if (map.getPoint(last).distance(e.getPoint()) >= 2) stroke.add(overlay.cursor);
            map.repaint();
        }
        @Override public void mouseClicked(MouseEvent e) {
            if (paintingBrush || !SwingUtilities.isLeftMouseButton(e)) return;
            if (closePolygon && sketch.size() >= 3 && map.getPoint(sketch.get(0)).distance(e.getPoint()) <= 11) {
                finishPicking();
                return;
            }
            LatLon ll = position(e);
            if (sketch.isEmpty() || !sketch.get(sketch.size()-1).equals(ll)) sketch.add(ll);
            e.consume();
            if (pickCount > 0 && sketch.size() == pickCount || pickCount == 0 && e.getClickCount() == 2) finishPicking();
            map.repaint();
        }
    }

    private void apply() {
        if (!active() || busy || stale || plan == null || pickMode != null) return;
        if (table.isEditing() && !table.getCellEditor().stopCellEditing()) return;
        List<Group> accepted = accepted();
        if (accepted.isEmpty()) return;
        DirectDetailPlanner.Tool tool = drawingTool();
        String label = tool == DirectDetailPlanner.Tool.AREA ? getTitle() : "Create " + tool.label.toLowerCase(Locale.ROOT);
        try {
            source.update(() -> {
                if (!active() || sourceRevision.get() != revision)
                    throw new IllegalStateException("The source layer changed. Preview again before applying.");
                Command command = ReviewWriter.prepare(source,plan,accepted,label);
                if (command != null) UndoRedoHandler.getInstance().add(command);
            });
            long unresolved = plan.groups.stream().filter(g -> enabled.contains(g.category) && g.blocked
                    && decisions.get(g.key) != Decision.REJECT).count();
            dispose();
            String message = tool == DirectDetailPlanner.Tool.AREA
                    ? "Applied "+accepted.size()+(addressing ? " building addresses" : " neighbourhood proposals")
                        +(unresolved == 0 ? "." : ". "+unresolved+" unresolved.")
                    : tool.trees() ? "Added " + accepted.stream().mapToLong(g -> g.outputs.size()).sum() + " trees."
                        : tool == DirectDetailPlanner.Tool.LOT ? "Added the parking lot layout." : "Added street-side parking.";
            new Notification(message).show();
        } catch (RuntimeException ex) {
            reason.setText("Could not apply preview. " + ex.getMessage());
        }
    }

    @Override public void dispose() {
        if (!closed) {
            closed = true;
            generation++;
            if (worker != null) worker.cancel(true);
            debounce.stop();
            lockWatch.stop();
            endPicking();
            source.removeDataSetListener(listener);
            MainApplication.getLayerManager().removeActiveLayerChangeListener(layerListener);
            map.removeMouseListener(mouse);
            map.removeTemporaryLayer(overlay);
            KeyboardFocusManager.getCurrentKeyboardFocusManager().removeKeyEventDispatcher(keys);
            map.repaint();
            if (open == this) open = null;
        }
        super.dispose();
    }

    private final class Rows extends AbstractTableModel {
        private static final long serialVersionUID = 1L;
        private List<Group> list = List.of();
        private final String[] columns = {"Keep","Status","Location","Proposal"};
        @Override public int getRowCount() { return list.size(); }
        @Override public int getColumnCount() { return columns.length; }
        @Override public String getColumnName(int column) { return columns[column]; }
        @Override public Class<?> getColumnClass(int column) { return column == 0 ? Boolean.class : String.class; }
        @Override public boolean isCellEditable(int row, int column) { return column == 0 && !stale && list.get(row).eligible(); }
        @Override public Object getValueAt(int row, int column) {
            Group g = list.get(row);
            switch (column) {
                case 0: return kept(g);
                case 1:
                    if (decisions.get(g.key) == Decision.REJECT) return "○ Skipped";
                    if (g.blocked) return "! Blocked";
                    if (kept(g)) return "✓ Kept";
                    if (g.informational) return g.category == Category.HEDGES ? "· Guide only" : "· Existing / run";
                    if (g.alternative) return "◇ Alternative";
                    return "◇ Suggested";
                case 2: return g.location;
                default: return g.title;
            }
        }
        @Override public void setValueAt(Object value, int row, int column) {
            if (!isCellEditable(row,column)) return;
            Group g = list.get(row);
            decisions.put(g.key,Boolean.TRUE.equals(value) ? Decision.KEEP : Decision.REJECT);
            if (addressing || g.placement != null) queue();
            else {
                fireTableRowsUpdated(row,row);
                syncSelection();
            }
        }
    }

    private static JPanel flow() { return new JPanel(new FlowLayout(FlowLayout.LEFT,6,3)); }
    private static JButton button(String label, Runnable action) {
        JButton button = new JButton(label);
        button.addActionListener(e -> action.run());
        return button;
    }
    private static int integer(JSpinner spinner) { return ((Number) spinner.getValue()).intValue(); }
    private static double number(JSpinner spinner) { return ((Number) spinner.getValue()).doubleValue(); }
}
