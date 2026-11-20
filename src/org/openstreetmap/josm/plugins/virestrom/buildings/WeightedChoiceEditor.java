package org.openstreetmap.josm.plugins.virestrom.buildings;

import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.util.*;
import javax.swing.*;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;

/** Edits weighted choices without exposing the persistence syntax in normal use. */
final class WeightedChoiceEditor extends JPanel {
    private final String key;
    private final List<String[]> rows=new ArrayList<>();
    private final Model model=new Model();
    private final JTable table=new JTable(model);
    private final JCheckBox inherit;
    private final boolean optional;

    WeightedChoiceEditor(String key,String value) {
        super(new BorderLayout(4,4));this.key=key;
        optional=key.equals("detail.counts")||key.equals("recess.counts")||key.equals("row.cornerFamilies");
        inherit=new JCheckBox(key.equals("row.cornerFamilies")?"Use the same choices as other units":"Use a random count from 1 to the maximum",value.trim().isEmpty());
        table.setRowHeight(25);table.putClientProperty("terminateEditOnFocusLost",Boolean.TRUE);
        table.getColumnModel().getColumn(0).setPreferredWidth(220);
        table.getColumnModel().getColumn(1).setPreferredWidth(80);
        table.getColumnModel().getColumn(2).setPreferredWidth(70);
        table.getColumnModel().getColumn(0).setCellRenderer(new DefaultTableCellRenderer(){
            @Override public java.awt.Component getTableCellRendererComponent(JTable table,Object value,boolean selected,boolean focus,int row,int column){
                return super.getTableCellRendererComponent(table,label(key,String.valueOf(value)),selected,focus,row,column);
            }
        });
        String[] choices=choices(key);
        if(choices!=null){
            JComboBox<String> combo=new JComboBox<>(choices);
            combo.setRenderer(new DefaultListCellRenderer(){
                @Override public java.awt.Component getListCellRendererComponent(JList<?> list,Object value,int index,boolean selected,boolean focus){return super.getListCellRendererComponent(list,value==null?"":label(key,String.valueOf(value)),index,selected,focus);}
            });
            table.getColumnModel().getColumn(0).setCellEditor(new DefaultCellEditor(combo));
        }
        JScrollPane scroll=new JScrollPane(table);scroll.setColumnHeaderView(table.getTableHeader());scroll.setPreferredSize(new Dimension(380,145));add(scroll,BorderLayout.CENTER);
        JPanel actions=new JPanel(new FlowLayout(FlowLayout.LEFT,4,0));
        JButton add=new JButton("Add choice"),remove=new JButton("Remove"),equal=new JButton("Equal weights");
        add.addActionListener(e -> {inherit.setSelected(false);table.setEnabled(true);rows.add(new String[]{choices==null?"0":choices[0],"1"});model.fireTableDataChanged();});
        remove.addActionListener(e -> {int i=table.getSelectedRow();if(i>=0){rows.remove(i);model.fireTableDataChanged();}});
        equal.addActionListener(e -> {if(table.isEditing())table.getCellEditor().stopCellEditing();for(String[] row:rows)row[1]="1";model.fireTableDataChanged();});
        actions.add(add);actions.add(remove);actions.add(equal);
        JPanel footer=new JPanel(new BorderLayout());footer.add(actions,BorderLayout.NORTH);
        JLabel explanation=new JLabel("<html><div style='width:280px'><small>Relative weights need not add to 100. Share shows the resulting probability.</small></div></html>");
        footer.add(explanation,BorderLayout.SOUTH);add(footer,BorderLayout.SOUTH);
        if(optional){add(inherit,BorderLayout.NORTH);inherit.addActionListener(e -> table.setEnabled(!inherit.isSelected()));}
        load(value);
    }
    static boolean supports(String key) {
        return Arrays.asList("body.families","add.counts","add.sides","angle.weights","orientation.weights","att.groups","detail.counts","recess.counts","row.cornerFamilies").contains(key);
    }
    static String[] choices(String key) {
        if(key.equals("body.families")||key.equals("row.cornerFamilies"))return new String[]{"rectangle","L","T","U","compound","free","courtyard"};
        if(key.equals("add.sides"))return new String[]{"front","side","rear"};
        return null;
    }
    static String label(String key,String value) {
        if(key.equals("body.families")||key.equals("row.cornerFamilies")) {
            switch(value){case "rectangle":return "Simple rectangle";case "L":return "L — corner wing";case "T":return "T — cross wing";case "U":return "U — open court";case "compound":return "Compound / stepped";case "free":return "Free successive growth";case "courtyard":return "Enclosed courtyard";default:return value;}
        }
        if(key.equals("att.groups")){if(value.equals("1"))return "1 — detached";if(value.equals("2"))return "2 — semi-detached";return value+" — attached units";}
        if(key.equals("angle.weights")||key.equals("orientation.weights"))return value+"°";
        if(key.equals("add.sides"))return value.substring(0,1).toUpperCase(Locale.ROOT)+value.substring(1);
        String noun=key.equals("add.counts")?"wing":key.equals("recess.counts")?"recess":"detail";
        return value+" "+noun+(value.equals("1")?"":"s");
    }
    void load(String value) {
        if(table.isEditing())table.getCellEditor().cancelCellEditing();rows.clear();
        if(!value.trim().isEmpty())for(String entry:value.split("[,; ]+")) {
            String[] pair=entry.split(":",-1);rows.add(new String[]{pair[0],pair.length>1?pair[1]:"1"});
        }
        inherit.setSelected(value.trim().isEmpty());table.setEnabled(!optional||!inherit.isSelected());model.fireTableDataChanged();
    }
    String read() {
        if(table.isEditing()&&!table.getCellEditor().stopCellEditing())throw new IllegalArgumentException("Finish editing the selected choice");
        if(optional&&inherit.isSelected())return "";
        Set<String> seen=new HashSet<>();List<String> entries=new ArrayList<>();double total=0;
        for(String[] row:rows) {
            String value=row[0].trim();double weight;
            String[] available=choices(key);
            if(available!=null) {
                if(!Arrays.asList(available).contains(value))throw new IllegalArgumentException("Choose a listed shape or side");
            } else {
                double choice;
                try{choice=Double.parseDouble(value);}catch(NumberFormatException ex){throw new IllegalArgumentException(key.contains("weights")?"Angles must be numbers in degrees":"Counts must be whole numbers");}
                if(!Double.isFinite(choice))throw new IllegalArgumentException("Choice must be a finite number");
                if(!key.contains("weights")) {
                    int min=key.equals("att.groups")?1:0,max=key.equals("att.groups")?128:32;
                    if(choice!=Math.rint(choice)||choice<min||choice>max)throw new IllegalArgumentException("Counts must be whole numbers from "+min+" to "+max);
                }
            }
            try{weight=Double.parseDouble(row[1]);}catch(NumberFormatException ex){throw new IllegalArgumentException("Weight for '"+value+"' must be a number");}
            if(!Double.isFinite(weight)||weight<0)throw new IllegalArgumentException("Weights must be finite and non-negative");
            if(!seen.add(value))throw new IllegalArgumentException("Each choice can appear once: "+value);
            entries.add(value+":"+Units.fmtEditable(weight));total+=weight;
        }
        if(entries.isEmpty()||!Double.isFinite(total)||total<=0)throw new IllegalArgumentException("Add a choice with a positive weight");
        return String.join(",",entries);
    }
    double share(int row) {
        double total=0;for(String[] item:rows)try{total+=Double.parseDouble(item[1]);}catch(NumberFormatException ex){return 0;}
        try{return total>0?Double.parseDouble(rows.get(row)[1])/total*100:0;}catch(NumberFormatException ex){return 0;}
    }
    private final class Model extends AbstractTableModel {
        @Override public int getRowCount(){return rows.size();}
        @Override public int getColumnCount(){return 3;}
        @Override public String getColumnName(int column){return column==0?"Choice":column==1?"Weight":"Share";}
        @Override public boolean isCellEditable(int row,int column){return column<2;}
        @Override public Object getValueAt(int row,int column){return column<2?rows.get(row)[column]:String.format(Locale.ROOT,"%.1f%%",share(row));}
        @Override public void setValueAt(Object value,int row,int column){rows.get(row)[column]=String.valueOf(value);fireTableDataChanged();}
    }
}
