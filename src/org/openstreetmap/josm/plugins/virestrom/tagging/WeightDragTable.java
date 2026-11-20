package org.openstreetmap.josm.plugins.virestrom.tagging;

import java.awt.*;
import java.awt.event.MouseEvent;
import javax.swing.*;
import javax.swing.table.TableModel;

/** Direct mouse editing of weight bars, shared by profiles and building type chances. */
public final class WeightDragTable extends JTable {
    private final int weightColumn;
    private boolean drawing,erasing;
    private Point previous;
    public WeightDragTable(TableModel model,int weightColumn){
        super(model);this.weightColumn=weightColumn;
        setToolTipText("Click or drag a weight bar: left = 0, right = 10. Drag across rows to paint several weights. Right-drag erases. Double-click or press F2 for exact entry.");
    }
    static double weight(double fraction){return Math.rint(Math.max(0,Math.min(1,fraction))*100)/10;}
    private boolean weightCell(Point point){int column=columnAtPoint(point);return rowAtPoint(point)>=0 && column>=0 && convertColumnIndexToModel(column)==weightColumn;}
    @Override protected void processMouseEvent(MouseEvent event){
        if(event.getID()==MouseEvent.MOUSE_PRESSED && isEnabled() && weightCell(event.getPoint())
                && (SwingUtilities.isLeftMouseButton(event)||SwingUtilities.isRightMouseButton(event))){
            if(isEditing()&&!getCellEditor().stopCellEditing()){event.consume();return;}
            int row=rowAtPoint(event.getPoint()),column=columnAtPoint(event.getPoint());
            if(SwingUtilities.isLeftMouseButton(event) && event.getClickCount()>=2){
                drawing=false;previous=null;
                if(editCellAt(row,column,event) && getEditorComponent()!=null){
                    Component editor=getEditorComponent();
                    if(editor instanceof JSpinner && ((JSpinner)editor).getEditor() instanceof JSpinner.DefaultEditor){
                        JFormattedTextField field=((JSpinner.DefaultEditor)((JSpinner)editor).getEditor()).getTextField();field.requestFocusInWindow();field.selectAll();
                    }else editor.requestFocusInWindow();
                }
            }else{
                requestFocusInWindow();drawing=true;erasing=SwingUtilities.isRightMouseButton(event);previous=event.getPoint();paintWeight(previous,previous);
            }
            event.consume();return;
        }
        if(event.getID()==MouseEvent.MOUSE_RELEASED && drawing){drawing=false;previous=null;event.consume();return;}
        super.processMouseEvent(event);
    }
    @Override protected void processMouseMotionEvent(MouseEvent event){
        if(event.getID()==MouseEvent.MOUSE_DRAGGED && drawing){Point point=event.getPoint();paintWeight(previous,point);previous=point;event.consume();return;}
        if(event.getID()==MouseEvent.MOUSE_MOVED)setCursor(Cursor.getPredefinedCursor(weightCell(event.getPoint())?Cursor.E_RESIZE_CURSOR:Cursor.DEFAULT_CURSOR));
        super.processMouseMotionEvent(event);
    }
    private void paintWeight(Point from,Point to){
        int viewColumn=convertColumnIndexToView(weightColumn);if(viewColumn<0||getRowCount()==0)return;
        int first=rowAtPoint(from),last=rowAtPoint(to);
        if(first<0)first=from.y<0?0:getRowCount()-1;if(last<0)last=to.y<0?0:getRowCount()-1;
        for(int row=Math.min(first,last);row<=Math.max(first,last);row++){
            Rectangle cell=getCellRect(row,viewColumn,false);double y=Math.max(Math.min(from.y,to.y),Math.min(Math.max(from.y,to.y),cell.getCenterY()));
            double t=from.y==to.y?1:(y-from.y)/(to.y-from.y),x=from.x+(to.x-from.x)*t;
            if(isCellEditable(row,viewColumn))getModel().setValueAt(erasing?0.0:weight((x-cell.x)/Math.max(1,cell.width-1)),convertRowIndexToModel(row),weightColumn);
        }
        if(last>=0&&last<getRowCount())setRowSelectionInterval(last,last);
    }
}
