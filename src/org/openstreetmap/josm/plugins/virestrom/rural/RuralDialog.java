package org.openstreetmap.josm.plugins.virestrom.rural;

import java.awt.*;
import java.awt.event.*;
import java.util.*;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ThreadLocalRandom;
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
    private static final double SQUARE_METRES_PER_ACRE=4046.8564224;
    private static RuralDialog open;
    private final DataSet source;
    private final RuralInput.Mode mode;
    private final List<OsmPrimitive> masks, explicitExclusions;
    private final MapView map;
    private final RuralOverlay overlay=new RuralOverlay();
    private final RuralSession session=new RuralSession();
    private final JComboBox<Kind> output=new JComboBox<>();
    private final JComboBox<Layout> layout=new JComboBox<>(Layout.values());
    private final JComboBox<String> units=new JComboBox<>(new String[]{"Metric","Imperial"});
    private final JSpinner inset=new JSpinner(new SpinnerNumberModel(6.0,0.0,500.0,.5));
    private final JSpinner clearance=new JSpinner(new SpinnerNumberModel(.5,0.0,100.0,.1));
    private final JSpinner radius=new JSpinner(new SpinnerNumberModel(5.0,0.0,500.0,.5));
    private final JSpinner minArea=new JSpinner(new SpinnerNumberModel(100.0,0.0,1000000.0,10.0));
    private final JSpinner fieldArea=new JSpinner(new SpinnerNumberModel(1.0,.01,10000.0,.1));
    private final JSpinner groupArea=new JSpinner(new SpinnerNumberModel(6.0,.01,50000.0,.5));
    private static final String PASS_PREF="virestrom.fill.passamaqueets.";
    private String coverPrefix(){return selectedLayout()==Layout.PASSAMAQUEETS?PASS_PREF:"virestrom.fill.grouped.";}
    private String plotKey(){return (selectedLayout()==Layout.PASSAMAQUEETS?PASS_PREF:"virestrom.fill.patchwork.")+"fieldArea";}
    private final List<CoverRow> coverRows=new ArrayList<>();
    private final JPanel coverList=new JPanel();
    private final JLabel fieldAreaLabel=new JLabel(), groupAreaLabel=new JLabel(), outputLabel=new JLabel("Output");
    private final JPanel groupControls=new JPanel(new BorderLayout(6,6));
    private final JSpinner yardScale=new JSpinner(new SpinnerNumberModel(100,25,200,5));
    private final JSpinner farmHomes=new JSpinner(new SpinnerNumberModel(RuralSettings.DEFAULT_INDIANA.farmHomes,0,100,5));
    private final JSpinner woodedBanks=new JSpinner(new SpinnerNumberModel(65,0,100,5));
    private final JSpinner woodlots=new JSpinner(new SpinnerNumberModel(RuralSettings.DEFAULT_INDIANA.woodlots,0,100,5));
    private final JSpinner dividers=new JSpinner(new SpinnerNumberModel(45,0,100,5));
    private final JLabel layoutDescription=new JLabel();
    private final JPanel outputRow=new JPanel(new GridLayout(1,2,8,0));
    private final JPanel fieldAreaRow=new JPanel(new GridLayout(1,2,8,0));
    private final IndianaControls indianaControls=new IndianaControls();
    private final Map<Way,RuralInput.Role> guides=new LinkedHashMap<>();
    private final JLabel guideCount=new JLabel("No guides");
    private final JPanel passPanel=new JPanel(new GridLayout(0,2,8,6));
    private final JSpinner straightness=new JSpinner(new SpinnerNumberModel(RuralSettings.DEFAULT_PASS.straightness,0,100,5));
    private final JSpinner angleVariation=new JSpinner(new SpinnerNumberModel(RuralSettings.DEFAULT_PASS.angle,0,45,1));
    private final JSpinner treeRows=new JSpinner(new SpinnerNumberModel(RuralSettings.DEFAULT_PASS.treeRows,0,100,5));
    private final JSpinner minOpening=new JSpinner(new SpinnerNumberModel(1500.,0.,null,100.));
    private final JSpinner maxOpening=new JSpinner(new SpinnerNumberModel(5500.,0.,null,100.));
    private final JLabel minOpeningLabel=new JLabel(),maxOpeningLabel=new JLabel();
    private final JTabbedPane settingsTabs=new JTabbedPane();
    private final JCheckBox showLots=new JCheckBox("Show lot outlines");
    private final JCheckBox rounding=new JCheckBox("Small corner rounding",true);
    private boolean imperial;
    private final JTextArea status=new JTextArea(5,70);
    private final JButton preview=new JButton("Preview / refresh"),reshuffle=new JButton("Reshuffle"),apply=new JButton("Apply");
    private final Candidates model=new Candidates();
    private final JTable table=new JTable(model);
    private final DataSetListenerAdapter listener;
    private final javax.swing.Timer layerTimer;
    private final MouseAdapter mouse;
    private SwingWorker<Result,Void> worker;
    private boolean loading,busy,closed,lastActive=true;
    private Kind continuousOutput,patchworkOutput;
    private LocalFrame frame;
    private final java.util.concurrent.atomic.AtomicLong sourceRevision=new java.util.concurrent.atomic.AtomicLong();
    private long acceptedSourceRevision=-1;
    private long layoutSeed;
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
        open=new RuralDialog(source,masks,exclusions,mode);open.setVisible(true);open.request(false);
    }
    private RuralDialog(DataSet source,List<OsmPrimitive> masks,List<OsmPrimitive> exclusions,RuralInput.Mode mode) {
        super(MainApplication.getMainFrame(),mode.title,false);
        this.mode=mode;this.source=source;this.masks=new ArrayList<>(masks);this.explicitExclusions=new ArrayList<>(exclusions);map=MainApplication.getMap().mapView;
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        coverList.setLayout(new BoxLayout(coverList,BoxLayout.Y_AXIS));
        JScrollPane coverScroll=new JScrollPane(coverList);
        coverScroll.setPreferredSize(new Dimension(0,122));
        groupAreaLabel.setLabelFor(groupArea);
        groupArea.setToolTipText("Target area for runs of neighboring fields with the same tags.");
        JPanel groupSize=new JPanel(new GridLayout(1,2,8,0));
        groupSize.add(groupAreaLabel);groupSize.add(groupArea);
        JButton addCover=new JButton("Add tag group");
        addCover.addActionListener(e->{addCoverRow("",0);coverChanged();});
        JPanel coverHelp=new JPanel(new BorderLayout(6,0));
        coverHelp.add(new JLabel("Tags (key=value; key=value) and relative weight"),BorderLayout.CENTER);
        coverHelp.add(addCover,BorderLayout.EAST);
        JPanel coverHeader=new JPanel(new BorderLayout(6,6));
        coverHeader.add(groupSize,BorderLayout.NORTH);coverHeader.add(coverHelp,BorderLayout.SOUTH);
        groupControls.add(coverHeader,BorderLayout.NORTH);groupControls.add(coverScroll,BorderLayout.CENTER);
        JPanel styleGrid=new JPanel(new GridLayout(0,2,8,7));
        if(mode==RuralInput.Mode.AREA)row(styleGrid,"Layout",layout);
        row(styleGrid,"Display units",units);
        JPanel stylePanel=new JPanel(new BorderLayout(6,7));
        stylePanel.setBorder(BorderFactory.createTitledBorder("Choose the layout"));
        stylePanel.add(styleGrid,BorderLayout.CENTER);
        stylePanel.add(layoutDescription,BorderLayout.SOUTH);

        JPanel placement=new JPanel(new GridLayout(0,2,8,7));
        row(placement,"Road inset (m / ft)",inset);
        row(placement,"Exclusion clearance (m / ft)",clearance);
        JPanel placementTab=new JPanel(new BorderLayout());placementTab.add(placement,BorderLayout.NORTH);

        outputLabel.setLabelFor(output);outputRow.add(outputLabel);outputRow.add(output);
        fieldAreaLabel.setLabelFor(fieldArea);fieldAreaRow.add(fieldAreaLabel);fieldAreaRow.add(fieldArea);
        fieldArea.setToolTipText("Area of each starting plot. Smaller plots allow finer detail before neighboring plots merge.");
        row(indianaControls.lots,"Yard scale (%)",yardScale);
        row(indianaControls.lots,"Homes with farmland (%)",farmHomes);
        row(indianaControls.banks,"Wooded banks (%)",woodedBanks);
        row(indianaControls.woods,"Woodlot frequency (%)",woodlots);
        row(indianaControls.lots,"Field divider frequency (%)",dividers);
        indianaControls.lots.add(indianaControls.separate);
        indianaControls.addTab("Sketch guides",guidePanel());
        yardScale.setToolTipText("Scale the yard margins around existing houses and outbuildings.");
        farmHomes.setToolTipText("Approximate share of road-front homes that anchor farmland. Other homes get residential lots, with meadow on larger properties.");
        woodedBanks.setToolTipText("Increase how often drains and rivers have woods. Zero gives grassy or open banks.");
        woodlots.setToolTipText("Zero disables random woodlots. Wood guides and wooded banks still apply.");
        dividers.setToolTipText("How often holding boundaries get short grassy margins. Dividers stay at least 350 ft from road centerlines.");
        JPanel landscape=new JPanel();
        landscape.setLayout(new BoxLayout(landscape,BoxLayout.Y_AXIS));
        landscape.add(outputRow);landscape.add(fieldAreaRow);
        landscape.add(groupControls);landscape.add(indianaControls);
        JPanel landscapeTab=new JPanel(new BorderLayout());landscapeTab.add(landscape,BorderLayout.NORTH);

        JPanel extra=new JPanel(new GridLayout(0,2,8,7));
        row(extra,"Rounding radius (m / ft)",radius);
        row(extra,"Minimum patch area (m² / ft²)",minArea);
        JPanel options=new JPanel(new BorderLayout(6,6));options.add(rounding,BorderLayout.NORTH);
        options.add(extra,BorderLayout.CENTER);
        rounding.setToolTipText("Round exposed corners inward in Continuous Fill.");
        JPanel optionsTab=new JPanel(new BorderLayout());optionsTab.add(options,BorderLayout.NORTH);
        row(passPanel,"Edge straightness (%)",straightness);
        row(passPanel,"Angle variation (± degrees)",angleVariation);
        row(passPanel,"Field tree row frequency (%)",treeRows);
        straightness.setToolTipText("100 keeps straight cuts and sharp corners. Lower values increase bends and rounding.");
        angleVariation.setToolTipText("Maximum rotation either side of the local field alignment.");
        treeRows.setToolTipText("Chance of a narrow wood polygon along an internal farmland division. Zero disables rows.");
        minOpeningLabel.setLabelFor(minOpening);maxOpeningLabel.setLabelFor(maxOpening);
        passPanel.add(minOpeningLabel);passPanel.add(minOpening);
        passPanel.add(maxOpeningLabel);passPanel.add(maxOpening);
        minOpening.setToolTipText("Target clearing area including the house. Set both sizes to zero to disable.");
        maxOpening.setToolTipText("The house and its exclusion clearance always remain protected.");
        passPanel.setBorder(BorderFactory.createEmptyBorder(8,8,8,8));
        settingsTabs.addTab("Placement",placementTab);
        settingsTabs.addTab("Land cover",landscapeTab);
        settingsTabs.addTab("More settings",optionsTab);
        for(Component tab:settingsTabs.getComponents())if(tab instanceof JPanel)
            ((JPanel)tab).setBorder(BorderFactory.createEmptyBorder(8,8,8,8));
        load();
        settingsTabs.setSelectedIndex(1);
        JPanel settings=new JPanel(new BorderLayout(7,10));
        settings.add(stylePanel,BorderLayout.NORTH);settings.add(settingsTabs,BorderLayout.CENTER);
        JPanel tools=new JPanel(new FlowLayout(FlowLayout.LEFT));tools.add(preview);tools.add(reshuffle);
        reshuffle.setToolTipText("Generate another arrangement with the current settings.");
        JButton toggleBlock=new JButton(mode==RuralInput.Mode.ROADS?"Toggle selected block":"Toggle selected area");tools.add(toggleBlock);
        tools.add(showLots);
        showLots.setToolTipText("Draw the inferred lots as purple outlines on the preview.");
        showLots.addActionListener(e->{overlay.showLots=showLots.isSelected();map.repaint();});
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
        layout.addActionListener(e->{
            if(loading)return;
            loading=true;loadPatchwork();updateLayout();loading=false;
            settingsTabs.setSelectedIndex(1);save();invalidate("Layout changed. Refresh preview.");
        });
        javax.swing.event.ChangeListener numberChanged=e->{if(!loading){save();invalidate("Settings changed. Refresh preview.");}};
        inset.addChangeListener(numberChanged);clearance.addChangeListener(numberChanged);radius.addChangeListener(numberChanged);minArea.addChangeListener(numberChanged);
        indianaControls.listen(numberChanged);
        for(JSpinner spinner:List.of(straightness,angleVariation,treeRows,minOpening,maxOpening))
            spinner.addChangeListener(numberChanged);
        fieldArea.addChangeListener(numberChanged);groupArea.addChangeListener(numberChanged);
        yardScale.addChangeListener(numberChanged);farmHomes.addChangeListener(numberChanged);woodedBanks.addChangeListener(numberChanged);woodlots.addChangeListener(numberChanged);dividers.addChangeListener(numberChanged);
        units.addActionListener(e->{boolean next=units.getSelectedIndex()==1;if(next==imperial)return;
            loading=true;double factor=next?1/.3048:.3048;
            for(JSpinner spinner:Arrays.asList(inset,clearance,radius))spinner.setValue(number(spinner)*factor);
            for(JSpinner spinner:List.of(minArea,minOpening,maxOpening))spinner.setValue(number(spinner)*factor*factor);
            double areaFactor=next?10_000/SQUARE_METRES_PER_ACRE:SQUARE_METRES_PER_ACRE/10_000;
            for(JSpinner spinner:Arrays.asList(fieldArea,groupArea))spinner.setValue(number(spinner)*areaFactor);
            indianaControls.display(next,indianaControls.values());
            imperial=next;updateAreaLabels();
            loading=false;save();});
        preview.addActionListener(e->request(false));reshuffle.addActionListener(e->request(true));apply.addActionListener(e->apply());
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
    private JPanel guidePanel(){
        JPanel panel=new JPanel(new BorderLayout());
        panel.add(new JLabel("<html>Select untagged closed ways inside the outline on the map, then assign them below and refresh.<br>"
                +"Sketches suggest locations. Features can cross their edges or leave gaps. Remove temporary sketches before uploading.</html>"),BorderLayout.NORTH);
        JPanel actions=new JPanel(new FlowLayout(FlowLayout.LEFT));
        JButton woods=new JButton("Favor woods here"),fields=new JButton("Favor fields here"),clear=new JButton("Clear guides");
        woods.addActionListener(e->assignGuides(RuralInput.Role.WOOD_GUIDE));
        fields.addActionListener(e->assignGuides(RuralInput.Role.LOT_GUIDE));
        clear.addActionListener(e->{guides.clear();guideCount.setText("No guides");invalidate("Guides cleared. Refresh preview.");});
        actions.add(woods);actions.add(fields);actions.add(clear);actions.add(guideCount);
        panel.add(actions,BorderLayout.CENTER);
        return panel;
    }
    private void assignGuides(RuralInput.Role role){
        Collection<Way> selected=source.getSelectedWays();
        if(selected.isEmpty() || selected.stream().anyMatch(w->masks.contains(w) || w.hasKeys()
                || !w.isClosed() || !w.getReferrers().isEmpty())){
            status.setText("Select only standalone untagged closed ways, leaving the fill outline unselected.");
            return;
        }
        selected.forEach(w->guides.put(w,role));
        int woods=Collections.frequency(guides.values(),RuralInput.Role.WOOD_GUIDE);
        guideCount.setText(woods+" woods, "+(guides.size()-woods)+" fields");
        invalidate("Guides changed. Refresh preview.");
    }
    private static void row(JPanel panel,String text,JComponent field){
        JLabel label=new JLabel(text);label.setLabelFor(field);panel.add(label);panel.add(field);
    }
    private double number(JSpinner spinner){return ((Number)spinner.getValue()).doubleValue();}
    private Layout selectedLayout(){return mode==RuralInput.Mode.AREA?(Layout)layout.getSelectedItem():Layout.CONTINUOUS;}
    private double fieldAreaUnit(){return imperial?SQUARE_METRES_PER_ACRE:10_000;}
    private void updateAreaLabels(){
        String unitsLabel=imperial?" (acres)":" (ha)";
        fieldAreaLabel.setText((selectedLayout().grouped()?"Starting plot size":"Typical plot size")+unitsLabel);
        groupAreaLabel.setText("Typical group size"+unitsLabel);
        String areaUnit=imperial?" (ft²)":" (m²)";
        minOpeningLabel.setText("Minimum opening size"+areaUnit);
        maxOpeningLabel.setText("Maximum opening size"+areaUnit);
    }
    private void updateLayout(){
        Layout chosen=selectedLayout();
        updateAreaLabels();
        boolean grouped=chosen.grouped(), indiana=chosen==Layout.INDIANA;
        boolean patchwork=chosen==Layout.PATCHWORK || grouped;
        output.removeAllItems();output.addItem(Kind.MEADOW);output.addItem(Kind.CROP);
        if(patchwork)output.addItem(Kind.ORCHARD);
        output.setSelectedItem(patchwork?patchworkOutput:continuousOutput);
        outputRow.setVisible(!grouped && !indiana);
        fieldAreaRow.setVisible(patchwork);
        groupControls.setVisible(grouped);
        indianaControls.setVisible(indiana);
        showLots.setVisible(indiana);
        if(chosen==Layout.PASSAMAQUEETS){
            if(settingsTabs.indexOfComponent(passPanel)<0)settingsTabs.addTab("Fields & houses",passPanel);
        }else settingsTabs.remove(passPanel);
        settingsTabs.setEnabledAt(2,chosen==Layout.CONTINUOUS);
        if(!settingsTabs.isEnabledAt(settingsTabs.getSelectedIndex()))settingsTabs.setSelectedIndex(1);
        switch(chosen){
            case INDIANA:layoutDescription.setText("Road-front yards, wooded banks and farmland shaped by the road grid.");break;
            case PASSAMAQUEETS:layoutDescription.setText("Use Fields & houses to adjust curves, tree rows and house clearings.");break;
            case GROUPED:layoutDescription.setText("Assign tag groups to plots and join adjoining plots with the same tags.");break;
            case PATCHWORK:layoutDescription.setText("Stepped and staggered plots with locally aligned cuts.");break;
            default:layoutDescription.setText("Fill each connected area around the mapped features.");
        }
    }
    private final class CoverRow extends JPanel {
        final JTextField tags=new JTextField(25);
        final JSlider weight=new JSlider(0,100);
        CoverRow(String text,int initialWeight){
            super(new BorderLayout(8,0));
            tags.setText(text);
            tags.getAccessibleContext().setAccessibleName("Tags");
            tags.setToolTipText("Example: landuse=orchard; trees=apple");
            weight.setValue(initialWeight);
            weight.getAccessibleContext().setAccessibleName("Area weight");
            weight.setToolTipText("Relative area weight. Zero excludes this tag group.");
            JLabel value=new JLabel(String.format("%3d",initialWeight));
            JPanel weightControl=new JPanel(new BorderLayout(5,0));
            weightControl.add(weight,BorderLayout.CENTER);weightControl.add(value,BorderLayout.EAST);
            JButton remove=new JButton("Remove");
            remove.addActionListener(e->{
                coverRows.remove(this);coverList.remove(this);coverList.revalidate();coverList.repaint();coverChanged();
            });
            JPanel actions=new JPanel(new BorderLayout(8,0));
            actions.add(weightControl,BorderLayout.CENTER);actions.add(remove,BorderLayout.EAST);
            add(tags,BorderLayout.CENTER);add(actions,BorderLayout.EAST);
            setMaximumSize(new Dimension(Integer.MAX_VALUE,getPreferredSize().height));
            tags.getDocument().addDocumentListener(new javax.swing.event.DocumentListener(){
                @Override public void insertUpdate(javax.swing.event.DocumentEvent e){coverChanged();}
                @Override public void removeUpdate(javax.swing.event.DocumentEvent e){coverChanged();}
                @Override public void changedUpdate(javax.swing.event.DocumentEvent e){coverChanged();}
            });
            weight.addChangeListener(e->{
                value.setText(String.format("%3d",weight.getValue()));
                coverChanged();
            });
        }
    }
    private void addCoverRow(String text,int weight){
        CoverRow row=new CoverRow(text,weight);
        coverRows.add(row);coverList.add(row);coverList.revalidate();coverList.repaint();
    }
    private void coverChanged(){
        if(loading)return;
        save();invalidate("Tag groups changed. Refresh preview.");
    }
    private Map<Map<String,String>,Integer> coverWeights(){
        Map<Map<String,String>,Integer> result=new LinkedHashMap<>();
        for(int i=0;i<coverRows.size();i++){
            CoverRow row=coverRows.get(i);
            if(row.tags.getText().isBlank() && row.weight.getValue()==0)continue;
            try{
                result.merge(RuralSettings.parseCoverTags(row.tags.getText()),row.weight.getValue(),Integer::sum);
            }catch(IllegalArgumentException ex){
                if(row.weight.getValue()>0)throw new IllegalArgumentException("Tag group "+(i+1)+". "+ex.getMessage());
            }
        }
        return result;
    }
    private RuralSettings settings(Map<Map<String,String>,Integer> areaWeights){
        double factor=imperial?.3048:1;
        return new RuralSettings((Kind)output.getSelectedItem(),number(inset)*factor,rounding.isSelected(),number(radius)*factor,
                number(clearance)*factor,number(minArea)*factor*factor,selectedLayout(),
                number(fieldArea)*fieldAreaUnit(),number(groupArea)*fieldAreaUnit(),areaWeights,
                new IndianaOptions((int)number(yardScale),(int)number(woodedBanks),(int)number(woodlots),(int)number(dividers),(int)number(farmHomes),
                        indianaControls.values(),indianaControls.separate.isSelected()),
                selectedLayout()==Layout.PASSAMAQUEETS?new PassamaqueetsOptions((int)number(straightness),
                        (int)number(angleVariation),(int)number(treeRows),number(minOpening)*factor*factor,
                        number(maxOpening)*factor*factor):RuralSettings.DEFAULT_PASS);
    }
    private void load(){
        loading=true;
        continuousOutput=Kind.MEADOW;patchworkOutput=Kind.CROP;
        try{continuousOutput=Kind.valueOf(Config.getPref().get("virestrom.fill.output","MEADOW"));}catch(IllegalArgumentException ignored){}
        if(continuousOutput!=Kind.MEADOW && continuousOutput!=Kind.CROP)continuousOutput=Kind.MEADOW;
        try{patchworkOutput=Kind.valueOf(Config.getPref().get("virestrom.fill.patchwork.output","CROP"));}catch(IllegalArgumentException ignored){}
        if(!List.of(Kind.CROP,Kind.MEADOW,Kind.ORCHARD).contains(patchworkOutput))patchworkOutput=Kind.CROP;
        if(mode==RuralInput.Mode.AREA)try{
            layout.setSelectedItem(Layout.valueOf(Config.getPref().get("virestrom.fill.area.layout","CONTINUOUS")));
        }catch(IllegalArgumentException ignored){}
        inset.setValue(Config.getPref().getDouble("virestrom.fill.inset",6));clearance.setValue(Config.getPref().getDouble("virestrom.fill.clearance",.5));
        radius.setValue(Config.getPref().getDouble("virestrom.fill.radius",5));minArea.setValue(Config.getPref().getDouble("virestrom.fill.minArea",100));rounding.setSelected(Config.getPref().getBoolean("virestrom.fill.rounding",true));
        imperial=Config.getPref().getBoolean("virestrom.fill.imperial",false);units.setSelectedIndex(imperial?1:0);
        if(imperial){for(JSpinner spinner:Arrays.asList(inset,clearance,radius))spinner.setValue(number(spinner)/.3048);minArea.setValue(number(minArea)/(.3048*.3048));}
        PassamaqueetsOptions defaults=RuralSettings.DEFAULT_PASS;
        straightness.setValue(Math.max(0,Math.min(100,Config.getPref().getInt(PASS_PREF+"straightness",defaults.straightness))));
        angleVariation.setValue(Math.max(0,Math.min(45,Config.getPref().getInt(PASS_PREF+"angle",defaults.angle))));
        treeRows.setValue(Math.max(0,Math.min(100,Config.getPref().getInt(PASS_PREF+"treeRows",defaults.treeRows))));
        double areaUnit=imperial?.3048*.3048:1;
        minOpening.setValue(Config.getPref().getDouble(PASS_PREF+"minOpening",defaults.minOpening)/areaUnit);
        maxOpening.setValue(Config.getPref().getDouble(PASS_PREF+"maxOpening",defaults.maxOpening)/areaUnit);
        indianaControls.load(imperial);
        loadPercent(yardScale,"yardScale",RuralSettings.DEFAULT_INDIANA.yardScale,25,200);
        loadPercent(farmHomes,"farmHomes",RuralSettings.DEFAULT_INDIANA.farmHomes,0,100);
        loadPercent(woodedBanks,"woodedBanks",RuralSettings.DEFAULT_INDIANA.woodedBanks,0,100);
        int legacyWoodlots=(int)Math.round(RuralSettings.DEFAULT_INDIANA.woodlots
                *number(woodedBanks)/RuralSettings.DEFAULT_INDIANA.woodedBanks);
        loadPercent(woodlots,"woodlots",legacyWoodlots,0,100);
        loadPercent(dividers,"dividers",RuralSettings.DEFAULT_INDIANA.dividers,0,100);
        loadPatchwork();updateLayout();loading=false;
    }
    private void loadPatchwork(){
        loadArea(fieldArea,plotKey(),RuralSettings.DEFAULT_FIELD_AREA);
        loadArea(groupArea,coverPrefix()+"groupArea",RuralSettings.DEFAULT_GROUP_AREA);
        coverRows.clear();
        coverList.removeAll();
        List<List<String>> savedRows=Config.getPref().getListOfLists(coverPrefix()+"coverRows",null);
        if(savedRows!=null){
            for(List<String> row:savedRows)if(row.size()==2)try{
                addCoverRow(row.get(0),Math.max(0,Math.min(100,Integer.parseInt(row.get(1)))));
            }catch(NumberFormatException ignored){}
        }else if(selectedLayout()==Layout.PASSAMAQUEETS){
            addCoverRow("natural=wood",65);
            addCoverRow("landuse=farmland",35);
        }else if(RuralSettings.LEGACY_KINDS.stream().anyMatch(kind->Config.getPref().get(legacyWeightKey(kind),null)!=null)){
            for(Kind kind:RuralSettings.LEGACY_KINDS)
                addCoverRow(RuralSettings.tagText(kind.tags()),Math.max(0,Math.min(100,
                        Config.getPref().getInt(legacyWeightKey(kind),RuralSettings.LEGACY_WEIGHTS.get(kind)))));
        }else{
            addCoverRow("",100);
        }
        coverList.revalidate();coverList.repaint();
    }
    private void loadPercent(JSpinner spinner,String key,int fallback,int min,int max){
        int saved=Config.getPref().getInt("virestrom.fill.indiana."+key,fallback);
        spinner.setValue(Math.max(min,Math.min(max,saved)));
    }
    private void loadArea(JSpinner spinner,String key,double fallback){
        double saved=Config.getPref().getDouble(key,fallback);
        spinner.setValue((Double.isFinite(saved) && saved>0?saved:fallback)/fieldAreaUnit());
    }
    private static String legacyWeightKey(Kind kind){return "virestrom.fill.grouped.weight."+kind.name();}
    private void save(){
        if(selectedLayout()==Layout.PASSAMAQUEETS && number(minOpening)>number(maxOpening))return;
        RuralSettings s=settings(Map.of());
        if(s.layout==Layout.PASSAMAQUEETS){
            Config.getPref().putInt(PASS_PREF+"straightness",s.pass.straightness);
            Config.getPref().putInt(PASS_PREF+"angle",s.pass.angle);
            Config.getPref().putInt(PASS_PREF+"treeRows",s.pass.treeRows);
            Config.getPref().putDouble(PASS_PREF+"minOpening",s.pass.minOpening);
            Config.getPref().putDouble(PASS_PREF+"maxOpening",s.pass.maxOpening);
        }
        Config.getPref().putBoolean("virestrom.fill.imperial",imperial);
        if(mode==RuralInput.Mode.AREA)Config.getPref().put("virestrom.fill.area.layout",s.layout.name());
        if(s.indiana(mode)){
            indianaControls.save();
            Config.getPref().putInt("virestrom.fill.indiana.yardScale",s.indiana.yardScale);
            Config.getPref().putInt("virestrom.fill.indiana.farmHomes",s.indiana.farmHomes);
            Config.getPref().putInt("virestrom.fill.indiana.woodedBanks",s.indiana.woodedBanks);
            Config.getPref().putInt("virestrom.fill.indiana.woodlots",s.indiana.woodlots);
            Config.getPref().putInt("virestrom.fill.indiana.dividers",s.indiana.dividers);
        }else if(s.patchwork(mode)){
            Config.getPref().putDouble(plotKey(),s.fieldArea);
            if(s.grouped(mode)){
                Config.getPref().putDouble(coverPrefix()+"groupArea",s.groupArea);
                List<List<String>> rows=new ArrayList<>();
                for(CoverRow row:coverRows)rows.add(Arrays.asList(row.tags.getText(),Integer.toString(row.weight.getValue())));
                Config.getPref().putListOfLists(coverPrefix()+"coverRows",rows);
            }else{
                patchworkOutput=s.output;Config.getPref().put("virestrom.fill.patchwork.output",s.output.name());
            }
        }else{
            continuousOutput=s.output;Config.getPref().put("virestrom.fill.output",s.output.name());
        }
        Config.getPref().putDouble("virestrom.fill.inset",s.roadInset);Config.getPref().putDouble("virestrom.fill.clearance",s.clearance);
        Config.getPref().putDouble("virestrom.fill.radius",s.radius);Config.getPref().putDouble("virestrom.fill.minArea",s.minArea);Config.getPref().putBoolean("virestrom.fill.rounding",s.rounding);}
    private void invalidate(String message) {session.invalidate();if(worker!=null)worker.cancel(true);busy=false;overlay.stale=true;status.setText(message);updateButtons();map.repaint();}
    private void reviewChanged() {session.reviewChanged();if(worker!=null)worker.cancel(true);busy=false;status.setText(session.plan.summary()+session.plan.areaMix()+"\n"+RuralValidator.vertexReport(session.plan));updateButtons();map.repaint();}
    private void updateButtons(){
        boolean active=MainApplication.getLayerManager().getEditDataSet()==source && !source.isLocked();
        boolean ready=!busy && active && session.canApply();
        apply.setEnabled(ready && session.plan.candidates().stream().anyMatch(c->c.keep));preview.setEnabled(active);
        reshuffle.setVisible(selectedLayout()!=Layout.CONTINUOUS);reshuffle.setEnabled(active);
    }
    private Block selectedBlock() {
        if(session.plan==null)return null;int row=table.getSelectedRow();
        if(row<0 || row>=model.rows.size()) {status.setText("Select a piece in the preview table first.");return null;}
        long id=model.rows.get(row).blockId;for(Block b:session.plan.blocks)if(b.id==id)return b;return null;
    }
    private void request(boolean newLayout) {
        if(closed || source.isLocked() || MainApplication.getLayerManager().getEditDataSet()!=source)return;
        if(worker!=null)worker.cancel(true);
        final long requestStarted=System.nanoTime();
        RuralSettings settings;
        try{
            settings=settings(selectedLayout().grouped()?coverWeights():Map.of());
        }catch(IllegalArgumentException ex){
            invalidate(ex.getMessage());return;
        }
        save();
        if(settings.grouped(mode) && settings.weights.values().stream().noneMatch(weight->weight>0)){
            invalidate("Set at least one area weight above zero.");return;
        }
        session.invalidate();overlay.stale=true;RuralSession.Ticket ticket=session.begin();
        RuralInputReader.Snapshot snapshot;
        long snapshotRevision;
        source.getReadLock().lock();
        try {
            snapshotRevision=sourceRevision.get();
            snapshot=new RuralInputReader.Snapshot(source,masks,explicitExclusions,mode,settings.weights.keySet(),settings.indiana(mode)?guides:Map.of());
        } catch(RuntimeException ex){busy=false;status.setText("Cannot snapshot selected boundaries: "+ex.getMessage());updateButtons();map.repaint();return;} finally {source.getReadLock().unlock();}
        if(newLayout && settings.partitioned(mode))layoutSeed=ThreadLocalRandom.current().nextLong();
        long seed=layoutSeed;
        busy=true;updateButtons();status.setText(mode==RuralInput.Mode.ROADS?"Discovering road blocks and protected features… Previous preview retained until success.":"Inspecting selected area and nearby roads and protected features… Previous preview retained until success.");
        worker=new SwingWorker<Result,Void>() {
            @Override protected Result doInBackground() {
                Result result=new Result();RuralEngine engine=new RuralEngine(this::isCancelled);
                result.read=snapshot.read();result.plan=engine.generate(result.read.input,settings,seed);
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
                        StringBuilder message=new StringBuilder(result.plan.input.summary()).append('\n').append(result.plan.summary()).append(result.plan.areaMix()).append('\n').append(RuralValidator.vertexReport(result.plan))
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
        @Override public Object getValueAt(int row,int col){Candidate c=rows.get(row);return col==0?c.keep:col==1?Long.toHexString(c.blockId):col==2?c.label():col==3?Math.round(c.geometry.getArea()):c.provenance;}
        @Override public boolean isCellEditable(int row,int col){return col==0 && session.canApply() && !rows.get(row).blocked;}
        @Override public void setValueAt(Object value,int row,int col){rows.get(row).keep=(Boolean)value;reviewChanged();fireTableRowsUpdated(row,row);}
    }
}
