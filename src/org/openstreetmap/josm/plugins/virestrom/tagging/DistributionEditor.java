package org.openstreetmap.josm.plugins.virestrom.tagging;

import java.awt.*;
import java.util.*;
import java.util.List;
import javax.swing.*;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.TableCellEditor;
import javax.swing.table.TableCellRenderer;
import org.openstreetmap.josm.plugins.virestrom.tagging.TagSettings.Distribution;

/** Compact histogram plus explicit value/weight/share rows, with editable ranges. */
public final class DistributionEditor extends JPanel {
    private final List<double[]> rows=new ArrayList<>();
    private final Model model=new Model();
    private final JTable table=new WeightDragTable(model,1);
    private final JLabel mean=new JLabel();
    private final WeightChart chart;
    public DistributionEditor(String title,Distribution initial){
        super(new BorderLayout(5,5));setBorder(BorderFactory.createTitledBorder(title));
        for(int i=0;i<initial.values.length;i++)rows.add(new double[]{initial.values[i],initial.weights[i]});
        chart=new WeightChart(()->rows.size(),i->{double v=rows.get(i)[0];return v==Math.rint(v)?Long.toString((long)v):Double.toString(v);},
            i->rows.get(i)[1],(i,w)->rows.get(i)[1]=w,this::refresh,()->!table.isEditing()||table.getCellEditor().stopCellEditing());
        table.putClientProperty("terminateEditOnFocusLost",Boolean.TRUE);table.setRowHeight(25);
        table.getColumnModel().getColumn(1).setCellEditor(new WeightEditor());
        table.getColumnModel().getColumn(1).setCellRenderer(new WeightRenderer());
        JScrollPane scroll=new JScrollPane(table);scroll.setColumnHeaderView(table.getTableHeader());scroll.setPreferredSize(new Dimension(350,175));add(scroll,BorderLayout.CENTER);
        JPanel header=new JPanel(new BorderLayout());header.add(chart,BorderLayout.CENTER);header.add(new JLabel("Drag to draw weights · right-drag erases · double-click bars to type"),BorderLayout.NORTH);header.add(mean,BorderLayout.SOUTH);add(header,BorderLayout.NORTH);
        JButton add=new JButton("Add value"),remove=new JButton("Remove value"),equal=new JButton("Equal weights");
        JPanel buttons=new JPanel(new FlowLayout(FlowLayout.LEFT,5,0));buttons.add(add);buttons.add(remove);buttons.add(equal);add(buttons,BorderLayout.SOUTH);
        add.addActionListener(e->{finish();double value=0;for(double[] row:rows)value=Math.max(value,row[0]+1);rows.add(new double[]{value,1});refresh();});
        remove.addActionListener(e->{finish();int index=table.getSelectedRow();if(index>=0){rows.remove(index);refresh();}});
        equal.addActionListener(e->{finish();for(double[] row:rows)row[1]=1;refresh();});refresh();
    }
    private void finish(){if(table.isEditing()&&!table.getCellEditor().stopCellEditing())throw new IllegalArgumentException("Finish editing the weighted value.");}
    public Distribution read(){finish();double[] values=new double[rows.size()],weights=new double[rows.size()];for(int i=0;i<rows.size();i++){values[i]=rows.get(i)[0];weights[i]=rows.get(i)[1];}return new Distribution(values,weights);}
    private double total(){double sum=0;for(double[] row:rows)sum+=row[1];return sum;}
    private void refresh(){model.fireTableDataChanged();double total=total(),sum=0;for(double[] row:rows)sum+=row[0]*row[1];mean.setText(total>0?String.format(Locale.ROOT,"Mean %.2f · weights 0–10; zero means never",sum/total):"Give at least one value a positive weight");chart.repaint();}
    private final class Model extends AbstractTableModel {
        public int getRowCount(){return rows.size();}public int getColumnCount(){return 3;}
        public String getColumnName(int c){return c==0?"Value":c==1?"Weight (0–10)":"Chance";}
        public Class<?> getColumnClass(int c){return c<2?Double.class:String.class;}
        public boolean isCellEditable(int r,int c){return c<2;}
        public Object getValueAt(int r,int c){double[] row=rows.get(r);return c<2?row[c]:String.format(Locale.ROOT,"%.1f%%",total()>0?row[1]/total()*100:0);}
        public void setValueAt(Object value,int r,int c){try{double number=Double.parseDouble(value.toString());if(!Double.isFinite(number)||number<0||(c==1&&number>10))throw new NumberFormatException();rows.get(r)[c]=number;refresh();}catch(NumberFormatException ex){Toolkit.getDefaultToolkit().beep();}}
    }
    public static final class WeightRenderer extends JProgressBar implements TableCellRenderer {
        public WeightRenderer(){super(0,100);setStringPainted(true);setBorderPainted(false);}
        public Component getTableCellRendererComponent(JTable table,Object value,boolean selected,boolean focus,int row,int column){
            double weight=((Number)value).doubleValue();setValue((int)Math.round(weight*10));setString(String.format(Locale.ROOT,"%.1f",weight));
            setForeground(new Color(84,147,186));setBackground(selected?table.getSelectionBackground():table.getBackground());return this;
        }
    }
    public static final class WeightEditor extends AbstractCellEditor implements TableCellEditor {
        private final JSpinner spinner=new JSpinner(new SpinnerNumberModel(0.0,0.0,10.0,.5));
        public Component getTableCellEditorComponent(JTable table,Object value,boolean selected,int row,int column){spinner.setValue(((Number)value).doubleValue());return spinner;}
        public Object getCellEditorValue(){return spinner.getValue();}
        @Override public boolean stopCellEditing(){try{spinner.commitEdit();}catch(java.text.ParseException ex){return false;}return super.stopCellEditing();}
    }
}
