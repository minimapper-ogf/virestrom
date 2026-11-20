package org.openstreetmap.josm.plugins.virestrom;

import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.awt.GridLayout;
import java.text.NumberFormat;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.stream.Collectors;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;
import javax.swing.UIManager;
import org.openstreetmap.josm.data.SystemOfMeasurement;
import org.openstreetmap.josm.data.osm.DataSet;
import org.openstreetmap.josm.data.osm.OsmPrimitive;
import org.openstreetmap.josm.data.osm.PrimitiveId;
import org.openstreetmap.josm.gui.MainApplication;
import org.openstreetmap.josm.gui.dialogs.ToggleDialog;

final class PopulationStatisticsDialog extends ToggleDialog {
    private static final long serialVersionUID = 1L;

    private final JTextField name = value();
    private final JTextField population = value();
    private final JTextField area = value();
    private final JTextField density = value();
    private final JTextArea status = new JTextArea();
    private final JButton count = new JButton("Run count");
    private final SystemOfMeasurement.SoMChangeListener unitsListener =
            (previous, next) -> SwingUtilities.invokeLater(this::displayCount);
    private PopulationStatistics.Result result;
    private SwingWorker<PopulationStatistics.Result, Void> worker;

    PopulationStatisticsDialog() {
        super("Population Statistics", "taginfo", "Count building residents within a selected area", null, 240);
        JPanel fields = new JPanel(new GridLayout(0, 2, 6, 4));
        row(fields, "Relation or area", name);
        row(fields, "Population", population);
        row(fields, "Land area", area);
        row(fields, "Density", density);

        status.setEditable(false);
        status.setLineWrap(true);
        status.setWrapStyleWord(true);
        status.setOpaque(false);
        status.setFont(UIManager.getFont("Label.font"));
        setStatus("Select a boundary relation, multipolygon, or closed way, then click Run count.");

        JScrollPane scroll = new JScrollPane(status);
        scroll.setBorder(BorderFactory.createEmptyBorder());

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.LEADING));
        buttons.add(count);
        count.addActionListener(event -> runCount());

        JPanel content = new JPanel(new BorderLayout(0, 6));
        content.setBorder(BorderFactory.createEmptyBorder(6, 6, 0, 6));
        content.add(fields, BorderLayout.NORTH);
        content.add(scroll, BorderLayout.CENTER);
        content.add(buttons, BorderLayout.SOUTH);
        createLayout(content, false, null);
        SystemOfMeasurement.addSoMChangeListener(unitsListener);
    }

    private void runCount() {
        DataSet data = MainApplication.getLayerManager().getEditDataSet();
        if (data == null) {
            setStatus("Open a map data layer and select one area.");
            return;
        }
        List<PrimitiveId> chosen = data.getSelected().stream().map(OsmPrimitive::getPrimitiveId).collect(Collectors.toList());
        result = null;
        displayCount();
        count.setEnabled(false);
        setStatus("Counting residents and measuring the selected area…");
        worker = new SwingWorker<PopulationStatistics.Result,Void>() {
            @Override protected PopulationStatistics.Result doInBackground() throws InterruptedException {
                data.getReadLock().lockInterruptibly();
                try { return PopulationStatistics.count(data,chosen); }
                finally { data.getReadLock().unlock(); }
            }

            @Override protected void done() {
                if (worker != this || isCancelled()) return;
                worker = null;
                count.setEnabled(true);
                if (MainApplication.getLayerManager().getEditDataSet() != data) {
                    setStatus("The map layer changed. Run the count again for the current layer.");
                    return;
                }
                try {
                    result = get();
                    displayCount();
                    String text = NumberFormat.getIntegerInstance().format(result.buildings)
                            + " buildings with valid resident counts. Land area excludes mapped water and sea identified by the coastline.";
                    if (result.invalidResidents > 0) text += " Skipped invalid resident values: "+result.invalidResidents+".";
                    if (result.invalidGeometry > 0) text += " Skipped invalid building geometry: "+result.invalidGeometry+".";
                    if (result.invalidWater > 0) text += " Skipped invalid water geometry: "+result.invalidWater+".";
                    setStatus(text);
                } catch (ExecutionException ex) {
                    setStatus("Could not count this area. "+ex.getCause().getMessage());
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    setStatus("The count was interrupted.");
                }
            }
        };
        worker.execute();
    }

    private void setStatus(String message) {
        status.setText(message);
        status.setCaretPosition(0);
    }

    private void displayCount() {
        SystemOfMeasurement units = SystemOfMeasurement.getSystemOfMeasurement();
        name.setText(result == null ? "—" : result.name);
        population.setText(result == null ? "—" : NumberFormat.getIntegerInstance().format(result.population));
        area.setText(result == null ? "—" : result.landArea(units));
        density.setText(result == null ? "—" : result.density(units));
    }

    @Override public void destroy() {
        SystemOfMeasurement.removeSoMChangeListener(unitsListener);
        if (worker != null) worker.cancel(true);
        worker = null;
        super.destroy();
    }

    private static JTextField value() {
        JTextField field = new JTextField("—", 5);
        field.setEditable(false);
        return field;
    }

    private static void row(JPanel panel, String label, JTextField field) {
        JLabel title = new JLabel(label);
        title.setLabelFor(field);
        panel.add(title);
        panel.add(field);
    }
}
