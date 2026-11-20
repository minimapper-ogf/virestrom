package org.openstreetmap.josm.plugins.virestrom.tagging;

import java.awt.*;
import java.util.*;
import java.util.List;
import javax.swing.*;
import javax.swing.table.AbstractTableModel;
import org.openstreetmap.josm.plugins.virestrom.tagging.TagSettings.*;

/** Per-type profiles keep an apartment's own resident/unit assumptions in a random mix. */
public final class TagEditor extends JPanel {
    private final TagSettings settings;
    private final Map<Profile,ProfilePanel> panels=new IdentityHashMap<>();
    private final CardLayout cards=new CardLayout();private final JPanel profileCards=new JPanel(cards);
    private final JComboBox<Profile> profileChoice=new JComboBox<>();
    private final Types typeModel=new Types();private final JTable types=new WeightDragTable(typeModel,2);
    private final JTextArea globalAdded=new JTextArea(5,38);
    private final Map<String,JTextField> address=new LinkedHashMap<>();
    private final JTextField first=new JTextField(12),increment=new JTextField(8);
    private final WeightChart mixChart;
    public TagEditor(TagSettings settings,String detectedStreet){
        super(new BorderLayout(8,8));this.settings=settings;
        mixChart=new WeightChart(()->settings.profiles.size(),i->settings.profiles.get(i).type,i->settings.profiles.get(i).weight,
            (i,w)->settings.profiles.get(i).weight=w,()->{typeModel.fireTableDataChanged();},()->!types.isEditing()||types.getCellEditor().stopCellEditing());
        JTabbedPane tabs=new JTabbedPane();JPanel mix=new JPanel(new BorderLayout(8,8));
        types.putClientProperty("terminateEditOnFocusLost",Boolean.TRUE);types.setRowHeight(27);
        types.getColumnModel().getColumn(1).setCellEditor(new DefaultCellEditor(new JComboBox<>(Use.values())));
        types.getColumnModel().getColumn(2).setCellEditor(new DistributionEditor.WeightEditor());
        types.getColumnModel().getColumn(2).setCellRenderer(new DistributionEditor.WeightRenderer());
        mix.add(new JLabel("<html>Choose independently for each building. Weights are relative: house 2 + apartments 8 means 20% / 80%.<br>Draw on the chart or drag the weight bars; right-drag erases. Double-click a bar for exact entry. Each type has its own profile.</html>"),BorderLayout.NORTH);
        JScrollPane typeScroll=new JScrollPane(types);typeScroll.setColumnHeaderView(types.getTableHeader());mix.add(typeScroll,BorderLayout.CENTER);JPanel footer=new JPanel(new BorderLayout());footer.add(mixChart,BorderLayout.CENTER);
        JButton add=new JButton("Add building type"),only=new JButton("Use only selected type");JPanel actions=new JPanel(new FlowLayout(FlowLayout.LEFT));actions.add(add);actions.add(only);footer.add(actions,BorderLayout.SOUTH);mix.add(footer,BorderLayout.SOUTH);
        only.addActionListener(e->{finishTypes();int row=types.getSelectedRow();if(row<0)return;for(int i=0;i<settings.profiles.size();i++)settings.profiles.get(i).weight=i==row?10:0;typeModel.fireTableDataChanged();mixChart.repaint();});
        add.addActionListener(e->{String type=JOptionPane.showInputDialog(this,"Building tag value (for example church, hangar or greenhouse):");if(type==null)return;type=type.trim();
            if(!type.matches("[a-z][a-z0-9_:-]*")){JOptionPane.showMessageDialog(this,"Use a lowercase tag value with underscores, such as greenhouse.");return;}
            for(Profile p:settings.profiles)if(p.type.equals(type)){JOptionPane.showMessageDialog(this,"That building type already exists.");return;}
            if(settings.profiles.size()>=100){JOptionPane.showMessageDialog(this,"At most 100 building profiles are supported.");return;}
            Profile p=new Profile(type,Use.BASIC,0);settings.profiles.add(p);addProfile(p);typeModel.fireTableDataChanged();profileChoice.setSelectedItem(p);mixChart.repaint();});
        tabs.addTab("Building type chances",mix);
        JPanel profiles=new JPanel(new BorderLayout(6,6));JPanel choose=new JPanel(new FlowLayout(FlowLayout.LEFT));choose.add(new JLabel("Configure type:"));choose.add(profileChoice);profiles.add(choose,BorderLayout.NORTH);profiles.add(profileCards,BorderLayout.CENTER);
        for(Profile p:settings.profiles)addProfile(p);
        profileChoice.addActionListener(e->{Profile p=(Profile)profileChoice.getSelectedItem();if(p!=null){cards.show(profileCards,p.type);panels.get(p).updateUse();}});tabs.addTab("Profiles",profiles);
        JPanel addresses=new JPanel(new BorderLayout(8,8));JPanel grid=new JPanel(new GridLayout(0,2,8,8));
        for(String key:Arrays.asList("city","postcode","street","country","state")){JTextField field=new JTextField(settings.address.getOrDefault("addr:"+key,""),22);if(key.equals("street")&&field.getText().isEmpty())field.setText(detectedStreet);address.put("addr:"+key,field);grid.add(new JLabel("Address "+key));grid.add(field);}
        first.setText(settings.firstNumber);increment.setText(Long.toString(settings.increment));grid.add(new JLabel("First house number (blank skips)"));grid.add(first);grid.add(new JLabel("Increment per tagged building (0 repeats)"));grid.add(increment);
        JPanel top=new JPanel(new BorderLayout());top.add(new JLabel("<html>Blank address fields preserve existing values. House numbers advance only for eligible buildings.<br>Added tags: one key=value per line. Blank adds no extra tags; existing names and other unrelated tags are preserved.</html>"),BorderLayout.NORTH);top.add(grid,BorderLayout.CENTER);addresses.add(top,BorderLayout.NORTH);
        globalAdded.setText(settings.addedTags);JPanel extra=new JPanel(new BorderLayout());extra.setBorder(BorderFactory.createTitledBorder("Added tags for all types (profile tags override these)"));extra.add(new JScrollPane(globalAdded));addresses.add(extra,BorderLayout.CENTER);tabs.addTab("Address and added tags",addresses);
        add(tabs,BorderLayout.CENTER);setPreferredSize(new Dimension(900,650));
    }
    private void addProfile(Profile p){ProfilePanel panel=new ProfilePanel(p);panels.put(p,panel);profileCards.add(panel,p.type);profileChoice.addItem(p);}
    private void finishTypes(){if(types.isEditing()&&!types.getCellEditor().stopCellEditing())throw new IllegalArgumentException("Finish editing the building type.");}
    public TagSettings read(){finishTypes();for(Profile p:settings.profiles)panels.get(p).read();settings.addedTags=globalAdded.getText();settings.firstNumber=first.getText().trim();
        try{settings.increment=Long.parseLong(increment.getText().trim());}catch(NumberFormatException ex){throw new IllegalArgumentException("House-number increment must be a whole number.");}
        settings.address.clear();for(Map.Entry<String,JTextField> e:address.entrySet())settings.address.put(e.getKey(),e.getValue().getText().trim());settings.validate();return settings;
    }
    private final class ProfilePanel extends JPanel {
        final Profile profile;final DistributionEditor levels,residents,employees;
        final JSpinner unitArea,height;final JCheckBox estimate,existing;
        final JComboBox<DensityUnit> density=new JComboBox<>(DensityUnit.values());final JTextArea added=new JTextArea(4,35);final JLabel explanation=new JLabel();
        ProfilePanel(Profile p){super(new BorderLayout(5,5));profile=p;
            levels=new DistributionEditor("Levels (whole numbers; add values above 10 if needed)",p.levels);
            residents=new DistributionEditor("Residents (per building, or independently per apartment)",p.residents);
            employees=new DistributionEditor("Employee density (add values to widen the curve)",p.employees);
            unitArea=new JSpinner(new SpinnerNumberModel(p.unitArea,.01,1000000.0,5));height=new JSpinner(new SpinnerNumberModel(p.floorHeight,.01,100.0,.1));
            estimate=new JCheckBox("Estimate employees for business profiles",p.estimateEmployees);existing=new JCheckBox("Only when an employees tag already exists or is in Added tags",p.existingEmployeesOnly);density.setSelectedItem(p.densityUnit);
            JTabbedPane tabs=new JTabbedPane();JPanel levelPanel=new JPanel(new BorderLayout());levelPanel.add(levels);JPanel floor=new JPanel(new FlowLayout(FlowLayout.LEFT));floor.add(new JLabel("Height per level (m)"));floor.add(height);levelPanel.add(floor,BorderLayout.SOUTH);tabs.addTab("Levels and height",levelPanel);
            JPanel people=new JPanel(new BorderLayout());people.add(residents);JPanel unit=new JPanel(new FlowLayout(FlowLayout.LEFT));unit.add(new JLabel("Apartment unit size (m² of total floor area)"));unit.add(unitArea);people.add(unit,BorderLayout.SOUTH);tabs.addTab("Residents and units",people);
            JPanel jobs=new JPanel(new BorderLayout());jobs.add(employees);JPanel jobControls=new JPanel(new GridLayout(0,1));jobControls.add(estimate);jobControls.add(existing);jobControls.add(density);jobs.add(jobControls,BorderLayout.SOUTH);tabs.addTab("Employees",jobs);
            JPanel extras=new JPanel(new BorderLayout());extras.add(new JLabel("<html>One key=value per line. Blank adds nothing extra. No automatic name, employees or ms:ccode placeholders.<br>Building, levels, height, residents and units are controlled by the profile rather than Added tags.</html>"),BorderLayout.NORTH);added.setText(p.addedTags);extras.add(new JScrollPane(added));tabs.addTab("Added tags",extras);
            updateUse();add(explanation,BorderLayout.NORTH);add(tabs);}
        void updateUse(){explanation.setText("<html>building="+profile.type+" · "+profile.use+"<br>Change this profile's calculation mode on the Building type chances tab.</html>");}
        void read(){try{unitArea.commitEdit();height.commitEdit();profile.levels=levels.read();profile.residents=residents.read();profile.employees=employees.read();profile.unitArea=((Number)unitArea.getValue()).doubleValue();profile.floorHeight=((Number)height.getValue()).doubleValue();profile.addedTags=added.getText();profile.estimateEmployees=estimate.isSelected();profile.existingEmployeesOnly=existing.isSelected();profile.densityUnit=(DensityUnit)density.getSelectedItem();profile.validate();}catch(java.text.ParseException ex){throw new IllegalArgumentException(profile.type+": enter valid unit size and floor height.");}catch(IllegalArgumentException ex){throw new IllegalArgumentException(profile.type+": "+ex.getMessage());}}
    }
    private final class Types extends AbstractTableModel {
        public int getRowCount(){return settings.profiles.size();}public int getColumnCount(){return 4;}
        public String getColumnName(int c){return new String[]{"building=","Calculation mode","Weight (0–10)","Chance"}[c];}
        public Class<?> getColumnClass(int c){return c==1?Use.class:c==2?Double.class:String.class;}
        public boolean isCellEditable(int r,int c){return c==1||c==2;}
        public Object getValueAt(int r,int c){Profile p=settings.profiles.get(r);double total=0;for(Profile item:settings.profiles)total+=item.weight;return c==0?p.type:c==1?p.use:c==2?p.weight:String.format(Locale.ROOT,"%.1f%%",total>0?p.weight/total*100:0);}
        public void setValueAt(Object value,int r,int c){Profile p=settings.profiles.get(r);if(c==1)p.use=(Use)value;else try{double weight=Double.parseDouble(value.toString());if(!Double.isFinite(weight)||weight<0||weight>10)return;p.weight=weight;}catch(NumberFormatException ex){return;}fireTableDataChanged();panels.get(p).updateUse();mixChart.repaint();}
    }
}
