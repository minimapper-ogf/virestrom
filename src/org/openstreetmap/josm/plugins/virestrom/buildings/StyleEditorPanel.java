package org.openstreetmap.josm.plugins.virestrom.buildings;

import java.awt.*;
import java.util.*;
import java.util.List;
import javax.swing.*;
import javax.swing.event.*;

/** Guided editor with all parameters accessible and advanced controls kept out of the first steps. */
final class StyleEditorPanel extends JPanel {
    private final Units units;
    private HouseStyle template;
    private final JTextField name,description;
    private final JTextField search=new JTextField(20);
    private final LinkedHashMap<String,Binding> bindings=new LinkedHashMap<>();
    private final List<Section> sections=new ArrayList<>();
    private final CardLayout cards=new CardLayout();
    private final JPanel pages=new JPanel(cards);
    private final JList<String> navigation=new JList<>(StyleHelp.PAGES);
    private final DefaultListModel<HouseStyle.Form> forms=new DefaultListModel<>();
    private final StylePreview preview;
    private final JLabel engineNote=new JLabel();

    StyleEditorPanel(HouseStyle original,Units units) {
        super(new BorderLayout(8,8));this.units=units;template=original.copy();
        setBorder(BorderFactory.createEmptyBorder(10,10,10,10));name=new JTextField(original.name,28);description=new JTextField(original.description,28);
        JPanel identity=new JPanel(new GridLayout(0,2,8,5));identity.add(new JLabel("Style name"));identity.add(name);identity.add(new JLabel("Description"));identity.add(description);
        List<HouseStyle> starters=StylePresets.compoundPresets();JComboBox<String> starter=new JComboBox<>();
        for(HouseStyle style:starters)starter.addItem(style.str("category")+" · "+style.name);
        for(int i=0;i<starters.size();i++)if(starters.get(i).str("category").equals(original.str("category"))){starter.setSelectedIndex(i);break;}
        for(int i=0;i<starters.size();i++)if(starters.get(i).name.equals(original.name)){starter.setSelectedIndex(i);break;}
        JButton use=new JButton("Use starting point");use.setToolTipText("Replace the unsaved settings with this preset; keep your style name and description.");
        use.addActionListener(e -> load(starters.get(starter.getSelectedIndex())));
        JPanel startingPoint=new JPanel(new BorderLayout(6,0));startingPoint.add(starter,BorderLayout.CENTER);startingPoint.add(use,BorderLayout.EAST);
        identity.add(new JLabel("Start from a convincing preset"));identity.add(startingPoint);
        JPanel header=new JPanel(new BorderLayout(5,5));header.add(identity,BorderLayout.NORTH);
        JPanel find=new JPanel(new BorderLayout(6,0));find.add(new JLabel("Find a setting"),BorderLayout.WEST);find.add(search,BorderLayout.CENTER);
        JButton clear=new JButton("Clear");clear.addActionListener(e -> search.setText(""));JPanel findActions=new JPanel(new FlowLayout(FlowLayout.RIGHT,4,0));JToggleButton showPreview=new JToggleButton("Hide preview",true);findActions.add(clear);findActions.add(showPreview);find.add(findActions,BorderLayout.EAST);header.add(find,BorderLayout.SOUTH);add(header,BorderLayout.NORTH);
        Map<String,JPanel> pagePanels=new LinkedHashMap<>();
        for(String page:StyleHelp.PAGES){JPanel panel=new JPanel();panel.setLayout(new BoxLayout(panel,BoxLayout.Y_AXIS));panel.setBorder(BorderFactory.createEmptyBorder(8,8,8,8));
            JLabel intro=paragraph(StyleHelp.description(page),480);intro.setBorder(BorderFactory.createEmptyBorder(0,0,12,0));panel.add(intro);pagePanels.put(page,panel);
            JScrollPane scroll=new JScrollPane(panel);scroll.getVerticalScrollBar().setUnitIncrement(20);pages.add(scroll,page);
        }
        JPanel first=pagePanels.get(StyleHelp.PAGES[0]);first.add(engineNote);
        List<HouseStyle.Param> ordered=new ArrayList<>(HouseStyle.PARAMS);
        ordered.sort(Comparator.comparingInt((HouseStyle.Param p) -> groupOrder(StyleHelp.group(p))).thenComparingInt(StyleHelp::priority));
        Map<String,Section> groups=new LinkedHashMap<>();
        for(HouseStyle.Param param:ordered){String page=StyleHelp.page(param),title=StyleHelp.group(param),id=page+"/"+title;
            Section section=groups.get(id);
            if(section==null){boolean open=title.equals("Target building size")||(title.equals("Style identity")&&!original.compound())||title.equals("Main shape")||title.equals("Major additions")||title.equals("Section angles")||title.equals("Local details")||title.equals("Lot & setbacks");section=new Section(page,title,open);groups.put(id,section);sections.add(section);pagePanels.get(page).add(section);}
            Binding binding=new Binding(param,original.str(param.key));bindings.put(param.key,binding);section.members.add(binding);section.contents.add(binding.row);
        }
        for(Section section:sections){
            for(Binding binding:new ArrayList<>(section.members)) {
                String key=binding.param.key;
                String partner=key.endsWith("Min")?key.substring(0,key.length()-3)+"Max":key.endsWith(".min")?key.substring(0,key.length()-3)+"max":"";
                Binding to=bindings.get(partner);
                if(to!=null&&section.members.contains(to)&&binding.param.type==to.param.type)pair(binding,to,section);
            }
            section.contents.add(Box.createVerticalStrut(5));
        }
        JPanel formPage=pagePanels.get(StyleHelp.PAGES[6]);for(HouseStyle.Form form:original.forms)forms.addElement(form.copy());
        JList<HouseStyle.Form> list=new JList<>(forms);
        list.setCellRenderer(new DefaultListCellRenderer(){
            @Override public Component getListCellRendererComponent(JList<?> view,Object value,int index,boolean selected,boolean focus){
                HouseStyle.Form f=(HouseStyle.Form)value;double total=0;for(int j=0;j<forms.size();j++)if(forms.get(j).enabled)total+=forms.get(j).weight;
                String text=f.name+" · depth/frontage "+Units.fmt(f.ratioMin)+"–"+Units.fmt(f.ratioMax)+" · "+String.format(Locale.ROOT,"%.1f%%",total>0&&f.enabled?100*f.weight/total:0)+(f.enabled?"":" (disabled)");
                return super.getListCellRendererComponent(view,text,index,selected,focus);
            }
        });
        list.setVisibleRowCount(5);formPage.add(new JScrollPane(list));
        JPanel actions=new JPanel(new FlowLayout(FlowLayout.LEFT));JButton add=new JButton("Add body form"),edit=new JButton("Edit proportions…"),copy=new JButton("Duplicate"),remove=new JButton("Remove");
        add.addActionListener(e -> {HouseStyle.Form f=StyleEditorDialog.editForm(this,new HouseStyle.Form(),units,!compoundSelected());if(f!=null)forms.addElement(f);});
        edit.addActionListener(e -> {int i=list.getSelectedIndex();if(i<0&&forms.size()==1)i=0;if(i>=0){HouseStyle.Form f=StyleEditorDialog.editForm(this,forms.get(i).copy(),units,!compoundSelected());if(f!=null)forms.set(i,f);}});
        copy.addActionListener(e -> {int i=list.getSelectedIndex();if(i>=0){HouseStyle.Form f=forms.get(i).copy();f.name+=" copy";forms.addElement(f);}});
        remove.addActionListener(e -> {int i=list.getSelectedIndex();if(i>=0&&forms.size()>1)forms.remove(i);});
        for(JButton button:new JButton[]{add,edit,copy,remove})actions.add(button);formPage.add(actions);
        JButton proportions=new JButton("Edit body proportions…");proportions.addActionListener(e -> {navigation.setSelectedIndex(6);edit.doClick();});first.add(proportions);
        navigation.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);navigation.setFixedCellHeight(36);navigation.setBorder(BorderFactory.createEmptyBorder(4,4,4,4));
        navigation.addListSelectionListener(e -> {if(!e.getValueIsAdjusting()&&navigation.getSelectedValue()!=null)cards.show(pages,navigation.getSelectedValue());});navigation.setSelectedIndex(0);
        JPanel editing=new JPanel(new BorderLayout(8,0));JScrollPane sidebar=new JScrollPane(navigation);sidebar.setPreferredSize(new Dimension(185,400));editing.add(sidebar,BorderLayout.WEST);editing.add(pages,BorderLayout.CENTER);
        preview=new StylePreview(this::readStyle,units);
        JSplitPane split=new JSplitPane(JSplitPane.HORIZONTAL_SPLIT,editing,preview);split.setResizeWeight(0.69);split.setBorder(BorderFactory.createEmptyBorder());add(split,BorderLayout.CENTER);
        search.getDocument().addDocumentListener(new DocumentListener(){public void insertUpdate(DocumentEvent e){filter();}public void removeUpdate(DocumentEvent e){filter();}public void changedUpdate(DocumentEvent e){filter();}});
        JComboBox<?> engine=(JComboBox<?>)bindings.get("engine").control;engine.addActionListener(e -> updateEngineNote());updateEngineNote();
        Dimension screen=GraphicsEnvironment.isHeadless()?new Dimension(1360,900):Toolkit.getDefaultToolkit().getScreenSize();setPreferredSize(new Dimension(Math.min(1220,screen.width-60),Math.min(780,screen.height-100)));
        split.setDividerLocation(getPreferredSize().width-405);
        showPreview.addActionListener(e -> {preview.setVisible(showPreview.isSelected());showPreview.setText(showPreview.isSelected()?"Hide preview":"Show preview");split.setDividerSize(showPreview.isSelected()?5:0);split.setDividerLocation(showPreview.isSelected()?Math.max(400,getWidth()-405):getWidth());revalidate();});
        if(screen.width<1100)showPreview.doClick();
    }
    private static int groupOrder(String group){
        List<String> order=Arrays.asList("Target building size","Style identity","Main shape","Building envelope","Major additions","Attachment & growth","Connections","Section angles","Local details","Building orientation","Major recesses","Corners","Courtyards","Lot & setbacks","Attachment","Rows","Driveway","Yard & tags","Geometry quality","Search & reports");
        int i=order.indexOf(group);return i<0?100:i;
    }
    private void pair(Binding from,Binding to,Section section) {
        JPanel row=from.row;row.removeAll();
        String label=StyleHelp.label(from.param).replace("Minimum ", "").replace(" min", "").replace("— from", "").trim();
        if(from.param.key.equals("fp.areaMin"))label="Preferred footprint area";
        if(from.param.key.equals("area.hardMin"))label="Absolute area (0 = none)";
        String unit=from.param.type==HouseStyle.Type.LENGTH?units.len():from.param.type==HouseStyle.Type.AREA?units.area():from.param.type==HouseStyle.Type.PERCENT?"%":"";
        JLabel title=new JLabel(label+(unit.isEmpty()?"":" ("+unit+")"));title.setPreferredSize(new Dimension(245,28));
        JPanel fields=new JPanel(new GridBagLayout());Component[] values={new JLabel("From"),from.control,new JLabel(to.param.label.contains("0 =")?"To (0 = none)":"To"),to.control};
        for(int i=0;i<values.length;i++){GridBagConstraints cell=new GridBagConstraints();cell.gridx=i;cell.weightx=i%2==1?1:0;cell.fill=GridBagConstraints.HORIZONTAL;cell.insets=new Insets(0,3,0,3);fields.add(values[i],cell);}
        if(from.control instanceof JTextField)((JTextField)from.control).setColumns(7);if(to.control instanceof JTextField)((JTextField)to.control).setColumns(7);
        JPanel line=new JPanel(new BorderLayout(8,0));line.add(title,BorderLayout.WEST);line.add(fields,BorderLayout.CENTER);row.add(line,BorderLayout.NORTH);
        JLabel help=paragraph(StyleHelp.help(from.param),460);help.setForeground(new Color(90,94,96));help.setFont(help.getFont().deriveFont(11f));row.add(help,BorderLayout.SOUTH);
        section.contents.remove(to.row);to.row=row;
    }
    private static JLabel paragraph(String text,int width){JLabel label=new JLabel("<html><div style='width:"+Math.min(width,350)+"px'>"+StyleHelp.html(text)+"</div></html>");label.setAlignmentX(Component.LEFT_ALIGNMENT);return label;}
    private boolean compoundSelected(){return "Compound".equals(((JComboBox<?>)bindings.get("engine").control).getSelectedItem());}
    private void updateEngineNote(){boolean compound=compoundSelected();engineNote.setText("<html><div style='width:350px'><b>"+(compound?"Compound: target sizing, wings, angles, and join cleanup are active.":"Legacy: historical sizing and form details. Select Compound to use the new controls.")+"</b></div><br></html>");}
    private void filter(){String text=search.getText().trim().toLowerCase(Locale.ROOT);String first=null;
        for(Section section:sections){boolean any=false;Map<JPanel,Boolean> visibleRows=new IdentityHashMap<>();
            for(Binding b:section.members){boolean visible=text.isEmpty()||(StyleHelp.label(b.param)+" "+StyleHelp.help(b.param)+" "+b.param.key+" "+section.title).toLowerCase(Locale.ROOT).contains(text);visibleRows.merge(b.row,visible,(a,c)->a||c);any|=visible;}
            visibleRows.forEach(JPanel::setVisible);section.setVisible(any);section.contents.setVisible(any&&(!text.isEmpty()||section.toggle.isSelected()));if(any&&first==null)first=section.page;
        }
        if(!text.isEmpty()&&first!=null)navigation.setSelectedValue(first,true);pages.revalidate();pages.repaint();
    }
    void load(HouseStyle starter){template=starter.copy();for(Binding binding:bindings.values())binding.load(starter.str(binding.param.key));forms.clear();for(HouseStyle.Form form:starter.forms)forms.addElement(form.copy());updateEngineNote();}
    HouseStyle readStyle(){HouseStyle result=template.copy();result.name=name.getText().trim().isEmpty()?"Unnamed style":name.getText().trim();result.description=description.getText();
        for(Binding binding:bindings.values())try{result.set(binding.param.key,binding.read());}catch(IllegalArgumentException ex){navigation.setSelectedValue(StyleHelp.page(binding.param),true);binding.control.requestFocusInWindow();throw new IllegalArgumentException(StyleHelp.label(binding.param)+": "+ex.getMessage(),ex);}
        result.forms.clear();for(int i=0;i<forms.size();i++)result.forms.add(forms.get(i).copy());result.validate();return result;
    }
    void showPage(int index){navigation.setSelectedIndex(index);}
    void setValue(String key,String value){bindings.get(key).load(value);}
    JComponent control(String key){return bindings.get(key).control;}
    void close(){preview.stop();}
    private final class Binding {
        final HouseStyle.Param param;JPanel row=new JPanel(new BorderLayout(4,3));final JComponent control;String original;
        Binding(HouseStyle.Param param,String value){this.param=param;original=value;
            String unit=param.type==HouseStyle.Type.LENGTH?" ("+units.len()+")":param.type==HouseStyle.Type.AREA?" ("+units.area()+")":param.type==HouseStyle.Type.PERCENT?" (%)":"";
            JLabel label=new JLabel(StyleHelp.label(param)+unit);label.setToolTipText(StyleHelp.help(param));
            if(WeightedChoiceEditor.supports(param.key))control=new WeightedChoiceEditor(param.key,value);
            else if(param.type==HouseStyle.Type.BOOL)control=new JCheckBox("Enabled");
            else if(param.type==HouseStyle.Type.CHOICE)control=new JComboBox<>(param.choices);
            else if(param.key.equals("detail.sides")||param.key.equals("recess.sides"))control=new SideChoices();
            else control=new JTextField(20);
            control.setToolTipText(StyleHelp.help(param));control.getAccessibleContext().setAccessibleName(StyleHelp.label(param));label.setLabelFor(control);
            if(control instanceof WeightedChoiceEditor){row.add(label,BorderLayout.NORTH);row.add(control,BorderLayout.CENTER);}
            else{JPanel line=new JPanel(new BorderLayout(8,0));label.setPreferredSize(new Dimension(245,28));line.add(label,BorderLayout.WEST);line.add(control,BorderLayout.CENTER);row.add(line,BorderLayout.NORTH);}
            JLabel help=paragraph(StyleHelp.help(param),460);help.setForeground(new Color(90,94,96));help.setFont(help.getFont().deriveFont(11f));row.add(help,BorderLayout.SOUTH);row.setBorder(BorderFactory.createEmptyBorder(7,5,9,5));row.setAlignmentX(Component.LEFT_ALIGNMENT);load(value);
            if(param.key.equals("schema.version"))control.setEnabled(false);
        }
        void load(String value){original=value;
            if(control instanceof WeightedChoiceEditor)((WeightedChoiceEditor)control).load(value);
            else if(control instanceof JCheckBox)((JCheckBox)control).setSelected(Boolean.parseBoolean(value));
            else if(control instanceof JComboBox)((JComboBox<?>)control).setSelectedItem(value);
            else if(control instanceof SideChoices)((SideChoices)control).load(value);
            else ((JTextField)control).setText(param.type==HouseStyle.Type.LENGTH||param.type==HouseStyle.Type.AREA?StyleEditorDialog.displayMeasure(param.type,value,units):value);
        }
        String read(){
            if(control instanceof WeightedChoiceEditor)return ((WeightedChoiceEditor)control).read();
            if(control instanceof JCheckBox)return String.valueOf(((JCheckBox)control).isSelected());
            if(control instanceof JComboBox)return String.valueOf(((JComboBox<?>)control).getSelectedItem());
            if(control instanceof SideChoices)return ((SideChoices)control).read();
            String text=((JTextField)control).getText().trim();
            if(param.type==HouseStyle.Type.LENGTH||param.type==HouseStyle.Type.AREA)return StyleEditorDialog.readMeasure(param.type,text,original,units);
            if(param.type==HouseStyle.Type.NUMBER||param.type==HouseStyle.Type.PERCENT)return String.valueOf(Double.parseDouble(text));
            return text;
        }
    }
    private final class Section extends JPanel {
        final String page,title;final JToggleButton toggle;final JPanel contents=new JPanel();final List<Binding> members=new ArrayList<>();
        Section(String page,String title,boolean expanded){super(new BorderLayout());this.page=page;this.title=title;setAlignmentX(Component.LEFT_ALIGNMENT);setBorder(BorderFactory.createCompoundBorder(BorderFactory.createEmptyBorder(0,0,9,0),BorderFactory.createLineBorder(new Color(215,216,211))));
            toggle=new JToggleButton(title,expanded);toggle.setHorizontalAlignment(SwingConstants.LEFT);toggle.setFont(toggle.getFont().deriveFont(Font.BOLD));
            JButton reset=new JButton("Reset section");reset.setToolTipText("Restore only the controls in this section to defaults");reset.addActionListener(e -> {for(Binding binding:members)binding.load(binding.param.def);});
            JPanel head=new JPanel(new BorderLayout());head.add(toggle,BorderLayout.CENTER);head.add(reset,BorderLayout.EAST);add(head,BorderLayout.NORTH);
            contents.setLayout(new BoxLayout(contents,BoxLayout.Y_AXIS));contents.setVisible(expanded);toggle.addActionListener(e -> {contents.setVisible(toggle.isSelected());pages.revalidate();});add(contents,BorderLayout.CENTER);
        }
    }
    private static final class SideChoices extends JPanel {
        final Map<String,JCheckBox> sides=new LinkedHashMap<>();
        SideChoices(){super(new FlowLayout(FlowLayout.LEFT,5,0));for(String side:new String[]{"front","side","rear"}){JCheckBox box=new JCheckBox(side);sides.put(side,box);add(box);}}
        void load(String value){Set<String> selected=new HashSet<>(Arrays.asList(value.split("[,; ]+")));sides.forEach((key,box)->box.setSelected(selected.contains(key)));}
        String read(){List<String> selected=new ArrayList<>();sides.forEach((key,box)->{if(box.isSelected())selected.add(key);});if(selected.isEmpty())throw new IllegalArgumentException("Choose at least one eligible side; use chance 0 to disable details");return String.join(",",selected);}
    }
}
