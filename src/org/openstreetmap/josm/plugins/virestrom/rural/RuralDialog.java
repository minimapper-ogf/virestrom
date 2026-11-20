package org.openstreetmap.josm.plugins.virestrom.rural;

import java.awt.*;
import java.awt.event.*;
import java.util.*;
import java.util.List;
import java.util.concurrent.CancellationException;
import javax.swing.*;
import javax.swing.table.AbstractTableModel;
import org.openstreetmap.josm.command.SequenceCommand;
import org.openstreetmap.josm.data.UndoRedoHandler;
import org.openstreetmap.josm.data.osm.*;
import org.openstreetmap.josm.data.osm.event.DataSetListenerAdapter;
import org.openstreetmap.josm.gui.*;
import org.openstreetmap.josm.plugins.virestrom.buildings.LocalFrame;
import org.openstreetmap.josm.spi.preferences.Config;
import org.openstreetmap.josm.plugins.virestrom.rural.RuralPlan.*;
import org.openstreetmap.josm.plugins.virestrom.rural.RuralSettings.*;

/** Modeless review controller. Snapshot on EDT, generation off EDT, one guarded Apply. */
public final class RuralDialog extends JDialog {
    private static RuralDialog open;
    private final DataSet source;
    private final RuralInput.Mode mode;
    private final List<OsmPrimitive> masks, explicitExclusions;
    private final MapView map;
    private final RuralOverlay overlay=new RuralOverlay();
    private final RuralSession session=new RuralSession();
    private final JComboBox<Kind> output=new JComboBox<>(Kind.values());
    private final JComboBox<String> units=new JComboBox<>(new String[]{"Metric","Imperial"});
    private final JSpinner inset=new JSpinner(new SpinnerNumberModel(6.0,0.0,500.0,.5));
    private final JSpinner clearance=new JSpinner(new SpinnerNumberModel(.5,0.0,100.0,.1));
    private final JSpinner radius=new JSpinner(new SpinnerNumberModel(5.0,0.0,500.0,.5));
    private final JSpinner minArea=new JSpinner(new SpinnerNumberModel(100.0,0.0,1000000.0,10.0));
    private final JCheckBox rounding=new JCheckBox("Small corner rounding",true);
    private boolean imperial;
    private final JTextArea status=new JTextArea(5,70);
    private final JButton preview=new JButton("Preview / refresh"),apply=new JButton("Apply");
    private final Candidates model=new Candidates();
    private final JTable table=new JTable(model);
    private final DataSetListenerAdapter listener;
    private final javax.swing.Timer layerTimer;
    private final MouseAdapter mouse;
    private SwingWorker<Result,Void> worker;
    private boolean loading,busy,closed,lastActive=true;
    private LocalFrame frame;
    private final java.util.concurrent.atomic.AtomicLong sourceRevision=new java.util.concurrent.atomic.AtomicLong();
    private long acceptedSourceRevision=-1;
    private static final class Result {
        RuralInputReader.Read read;RuralPlan plan;long nanos;
    }
    public static void show(DataSet source,List<OsmPrimitive> masks,List<OsmPrimitive> exclusions) {
        show(source,masks,exclusions,RuralInput.Mode.ROADS);
    }
    public static void showAreas(DataSet source,List<OsmPrimitive> areas){
        show(source,areas,Collections.emptyList(),RuralInput.Mode.AREA);
    }
    private static void show(DataSet source,List<OsmPrimitive> masks,List<OsmPrimitive> exclusions,RuralInput.Mode mode){
        if(open!=null)open.dispose();
        open=new RuralDialog(source,masks,exclusions,mode);open.setVisible(true);open.request();
    }
    private RuralDialog(DataSet source,List<OsmPrimitive> masks,List<OsmPrimitive> exclusions,RuralInput.Mode mode) {
        super(MainApplication.getMainFrame(),mode.title,false);
        this.mode=mode;this.source=source;this.masks=new ArrayList<>(masks);this.explicitExclusions=new ArrayList<>(exclusions);map=MainApplication.getMap().mapView;
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        load();
        JPanel controls=new JPanel(new GridLayout(0,2,8,6));
        controls.add(new JLabel("Output"));controls.add(output);controls.add(new JLabel("Display units (distances / area)"));controls.add(units);
        controls.add(new JLabel("Road inset (m / ft)"));controls.add(inset);
        controls.add(new JLabel("Exclusion clearance (m / ft)"));controls.add(clearance);controls.add(rounding);
        rounding.setToolTipText(mode==RuralInput.Mode.ROADS
            ?"Only road direction changes strictly greater than 30°. Convex corners trim inward; concave corners retain the safe inset. Arc error ≤ 2 cm."
            :"Trim fill-boundary corners strictly greater than 30° inside the selected outline, after reserving roads and before subtracting mapped areas. No margin is added along the outline. Arc error ≤ 2 cm.");
        JToggleButton optional=new JToggleButton("More settings ▸");JPanel options=new JPanel(new GridLayout(0,2,8,6));
        options.add(new JLabel("Rounding radius (m / ft)"));options.add(radius);options.add(new JLabel("Minimum patch area (m² / ft²)"));options.add(minArea);options.setVisible(false);
        optional.addActionListener(e->{options.setVisible(optional.isSelected());pack();});
        JPanel settings=new JPanel();settings.setLayout(new BoxLayout(settings,BoxLayout.Y_AXIS));settings.add(controls);settings.add(optional);settings.add(options);
        JPanel tools=new JPanel(new FlowLayout(FlowLayout.LEFT));tools.add(preview);
        JButton toggleBlock=new JButton(mode==RuralInput.Mode.ROADS?"Toggle selected block":"Toggle selected area");tools.add(toggleBlock);
        toggleBlock.addActionListener(e->{if(!session.canApply())return;Block b=selectedBlock();if(b==null)return;
            boolean keep=b.candidates.stream().noneMatch(c->c.keep);for(Candidate c:b.candidates)if(!c.blocked)c.keep=keep;
            reviewChanged();model.fireTableDataChanged();});
        table.putClientProperty("terminateEditOnFocusLost",Boolean.TRUE);
        table.setSelectionMode(ListSelectionModel.MULTIPLE_INTERVAL_SELECTION);
        JPanel review=new JPanel(new BorderLayout(6,6));review.add(tools,BorderLayout.NORTH);review.add(new JScrollPane(table),BorderLayout.CENTER);
        JLabel help=new JLabel("<html>Click a piece to keep or omit it; select a table row to toggle its whole block.<br>Orange: detected blocks. Red: open/dangling or non-surface roads. Small skipped pieces stay visible.<br>Apply adds kept pieces in one undo step.</html>");if(mode==RuralInput.Mode.AREA)help.setText("<html>The selected outline limits the fill; roads and mapped features are protected automatically.<br>Road inset reserves space along discovered roads. It adds no margin along the outline.<br>Click a piece to keep or omit it. The original outline is preserved. Apply adds kept pieces in one undo step.</html>");
        review.add(help,BorderLayout.SOUTH);
        status.setEditable(false);status.setLineWrap(true);status.setWrapStyleWord(true);
        JButton cancel=new JButton("Cancel");cancel.addActionListener(e->dispose());JPanel buttons=new JPanel(new FlowLayout(FlowLayout.RIGHT));buttons.add(cancel);buttons.add(apply);
        JPanel south=new JPanel(new BorderLayout());south.add(new JScrollPane(status),BorderLayout.CENTER);south.add(buttons,BorderLayout.SOUTH);
        JPanel root=new JPanel(new BorderLayout(10,10));root.setBorder(BorderFactory.createEmptyBorder(10,10,10,10));root.add(settings,BorderLayout.NORTH);root.add(review,BorderLayout.CENTER);root.add(south,BorderLayout.SOUTH);setContentPane(root);
        ActionListener changed=e->{if(!loading){save();invalidate("Settings changed. Refresh preview.");}};
        output.addActionListener(changed);rounding.addActionListener(changed);
        javax.swing.event.ChangeListener numberChanged=e->{if(!loading){save();invalidate("Settings changed. Refresh preview.");}};
        inset.addChangeListener(numberChanged);clearance.addChangeListener(numberChanged);radius.addChangeListener(numberChanged);minArea.addChangeListener(numberChanged);
        units.addActionListener(e->{boolean next=units.getSelectedIndex()==1;if(next==imperial)return;
            loading=true;double factor=next?1/.3048:.3048;
            for(JSpinner spinner:Arrays.asList(inset,clearance,radius))spinner.setValue(number(spinner)*factor);
            minArea.setValue(number(minArea)*factor*factor);imperial=next;loading=false;save();});
        preview.addActionListener(e->request());apply.addActionListener(e->apply());
        listener=new DataSetListenerAdapter(event->{sourceRevision.incrementAndGet();if(!closed) SwingUtilities.invokeLater(()->{if(!closed)invalidate("Map data changed. Refresh preview before applying; all constraints will be rediscovered.");});});source.addDataSetListener(listener);
        mouse=new MouseAdapter() {
            @Override public void mouseClicked(MouseEvent e) {
                if(overlay.plan==null || overlay.frame==null || closed || !session.canApply())return;
                if(!(MainApplication.getMap().mapMode instanceof org.openstreetmap.josm.actions.mapmode.SelectAction)) return;
                org.locationtech.jts.geom.Coordinate point=overlay.local(map,e.getX(),e.getY());Candidate c=overlay.hit(point);
                
                if(!SwingUtilities.isLeftMouseButton(e) || c==null)return;
                int row=model.rows.indexOf(c);
                if(e.isControlDown()) {table.setRowSelectionInterval(row,row);}
                else if(c.blocked) status.setText(c.provenance);
                else {c.keep=!c.keep;reviewChanged();model.fireTableRowsUpdated(row,row);}
                e.consume();map.repaint();
            }
        };
        map.addMouseListener(mouse);map.addTemporaryLayer(overlay);
        layerTimer=new javax.swing.Timer(500,e->{boolean active=MainApplication.getLayerManager().getEditDataSet()==source && !source.isLocked();if(active!=lastActive){lastActive=active;invalidate("Active layer changed. Return to the source layer and refresh the preview.");}});layerTimer.start();
        setMinimumSize(new Dimension(850,590));setSize(1000,700);setLocationRelativeTo(MainApplication.getMainFrame());updateButtons();
    }
    private double number(JSpinner spinner){return ((Number)spinner.getValue()).doubleValue();}
    private RuralSettings settings(){double factor=imperial?.3048:1;return new RuralSettings((Kind)output.getSelectedItem(),number(inset)*factor,rounding.isSelected(),number(radius)*factor,number(clearance)*factor,number(minArea)*factor*factor);}
    private void load(){loading=true;try{
        output.setSelectedItem(Kind.valueOf(Config.getPref().get("virestrom.fill.output","MEADOW")));
    }catch(IllegalArgumentException ignored){}finally{loading=false;}
        inset.setValue(Config.getPref().getDouble("virestrom.fill.inset",6));clearance.setValue(Config.getPref().getDouble("virestrom.fill.clearance",.5));
        radius.setValue(Config.getPref().getDouble("virestrom.fill.radius",5));minArea.setValue(Config.getPref().getDouble("virestrom.fill.minArea",100));rounding.setSelected(Config.getPref().getBoolean("virestrom.fill.rounding",true));
        imperial=Config.getPref().getBoolean("virestrom.fill.imperial",false);units.setSelectedIndex(imperial?1:0);
        if(imperial){for(JSpinner spinner:Arrays.asList(inset,clearance,radius))spinner.setValue(number(spinner)/.3048);minArea.setValue(number(minArea)/(.3048*.3048));}
    }
    private void save(){RuralSettings s=settings();Config.getPref().putBoolean("virestrom.fill.imperial",imperial);Config.getPref().put("virestrom.fill.output",s.output.name());
        Config.getPref().putDouble("virestrom.fill.inset",s.roadInset);Config.getPref().putDouble("virestrom.fill.clearance",s.clearance);
        Config.getPref().putDouble("virestrom.fill.radius",s.radius);Config.getPref().putDouble("virestrom.fill.minArea",s.minArea);Config.getPref().putBoolean("virestrom.fill.rounding",s.rounding);}
    private void invalidate(String message) {session.invalidate();if(worker!=null)worker.cancel(true);busy=false;overlay.stale=true;status.setText(message);updateButtons();map.repaint();}
    private void reviewChanged() {session.reviewChanged();if(worker!=null)worker.cancel(true);busy=false;status.setText(session.plan.summary()+"\n"+RuralValidator.vertexReport(session.plan));updateButtons();map.repaint();}
    private void updateButtons(){
        boolean active=MainApplication.getLayerManager().getEditDataSet()==source && !source.isLocked();
        boolean ready=!busy && active && session.canApply();
        apply.setEnabled(ready && session.plan.candidates().stream().anyMatch(c->c.keep));preview.setEnabled(active);
    }
    private Block selectedBlock() {
        if(session.plan==null)return null;int row=table.getSelectedRow();
        if(row<0 || row>=model.rows.size()) {status.setText("Select a piece in the preview table first.");return null;}
        long id=model.rows.get(row).blockId;for(Block b:session.plan.blocks)if(b.id==id)return b;return null;
    }
    private void request() {
        if(closed || source.isLocked() || MainApplication.getLayerManager().getEditDataSet()!=source)return;
        if(worker!=null)worker.cancel(true);
        final long requestStarted=System.nanoTime();
        RuralSettings settings=settings();save();session.invalidate();overlay.stale=true;RuralSession.Ticket ticket=session.begin();
        RuralInputReader.Snapshot snapshot;
        long snapshotRevision;
        source.getReadLock().lock();
        try {
            snapshotRevision=sourceRevision.get();
            snapshot=new RuralInputReader.Snapshot(source,masks,explicitExclusions,mode);
        } catch(RuntimeException ex){status.setText("Cannot snapshot selected boundaries: "+ex.getMessage());updateButtons();map.repaint();return;} finally {source.getReadLock().unlock();}
        busy=true;updateButtons();status.setText(mode==RuralInput.Mode.ROADS?"Discovering road blocks and protected features… Previous preview retained until success.":"Inspecting selected area and nearby roads and protected features… Previous preview retained until success.");
        worker=new SwingWorker<Result,Void>() {
            @Override protected Result doInBackground() {
                Result result=new Result();RuralEngine engine=new RuralEngine(this::isCancelled);
                result.read=snapshot.read();result.plan=engine.generate(result.read.input,settings);
                result.plan=RuralWriter.rounded(result.plan,result.read.frame);
                result.nanos=System.nanoTime()-requestStarted;return result;
            }
            @Override protected void done() {
                if(!session.current(ticket))return;
                if(sourceRevision.get()!=snapshotRevision) {invalidate("Map changed during generation. Refresh preview.");return;}
                busy=false;
                try {
                    Result result=get();
                    if(result.read!=null)frame=result.read.frame;
                    if(session.publish(ticket,result.plan)) {
                        acceptedSourceRevision=snapshotRevision;
                        overlay.plan=result.plan;overlay.frame=frame;overlay.stale=false;overlay.selected.clear();model.rows=result.plan.candidates();model.fireTableDataChanged();
                        StringBuilder message=new StringBuilder(result.plan.input.summary()).append('\n').append(result.plan.summary()).append('\n').append(RuralValidator.vertexReport(result.plan))
                                .append(String.format(Locale.ROOT,"\nCalculation: %.2f s. ",result.nanos/1e9));
                        for(String warning:result.plan.input.warnings)message.append(warning).append('\n');
                        for(Block b:result.plan.blocks)for(String warning:b.warnings)message.append(mode==RuralInput.Mode.ROADS?"Block ":"Area ").append(Long.toHexString(b.id)).append(": ").append(warning).append('\n');
                        status.setText(message.toString());status.setCaretPosition(0);
                    }
                } catch(CancellationException e) {status.setText("Request cancelled; previous preview retained.");}
                catch(Exception e) {Throwable cause=e.getCause()==null?e:e.getCause();status.setText("Preview failed: "+cause.getMessage()+"\nPrevious preview retained. Refresh or choose a smaller work area.");}
                updateButtons();map.repaint();
            }
        };worker.execute();
    }
    private void apply() {
        if(!session.canApply() || busy || MainApplication.getLayerManager().getEditDataSet()!=source) {status.setText("Refresh the preview before applying.");return;}
        if(table.isEditing() && !table.getCellEditor().stopCellEditing())return;
        try {
            source.update(()->{
                if(sourceRevision.get()!=acceptedSourceRevision) throw new IllegalStateException("Source data changed. Refresh the preview before applying.");
                SequenceCommand command=RuralWriter.prepare(source,frame,session.plan);
                String summary=session.plan.summary();dispose();UndoRedoHandler.getInstance().add(command);new Notification("Landuse fill applied: "+summary).show();
            });
        } catch(RuntimeException e) {status.setText(e.getMessage());}
    }
    @Override public void dispose() {
        if(!closed) {closed=true;session.close();if(worker!=null)worker.cancel(true);source.removeDataSetListener(listener);layerTimer.stop();map.removeMouseListener(mouse);map.removeTemporaryLayer(overlay);map.repaint();if(open==this)open=null;}
        super.dispose();
    }
    private final class Candidates extends AbstractTableModel {
        List<Candidate> rows=new ArrayList<>();
        private final String[] names={"Keep","Block","Landuse","Area (m²)","Source / reason"};
        @Override public int getRowCount(){return rows.size();}
        @Override public int getColumnCount(){return names.length;}
        @Override public String getColumnName(int c){return names[c];}
        @Override public Class<?> getColumnClass(int c){return c==0?Boolean.class:c==3?Long.class:String.class;}
        @Override public Object getValueAt(int row,int col){Candidate c=rows.get(row);return col==0?c.keep:col==1?Long.toHexString(c.blockId):col==2?c.kind.toString():col==3?Math.round(c.geometry.getArea()):c.provenance;}
        @Override public boolean isCellEditable(int row,int col){return col==0 && session.canApply() && !rows.get(row).blocked;}
        @Override public void setValueAt(Object value,int row,int col){rows.get(row).keep=(Boolean)value;reviewChanged();fireTableRowsUpdated(row,row);}
    }
}
