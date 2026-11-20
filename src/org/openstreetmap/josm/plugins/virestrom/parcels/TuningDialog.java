package org.openstreetmap.josm.plugins.virestrom.parcels;

import org.openstreetmap.josm.plugins.virestrom.buildings.Units;

import javax.swing.*;
import java.awt.*;
import java.util.*;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** Schema-driven settings dialog with presets. Swing only. */
public final class TuningDialog {
    private TuningDialog() {}

    /** Returns the chosen settings (a copy), or null if cancelled. presets is edited in place; savePresets is called when it changes. */
    public static Tuning show(Component parent, String title, Tuning current, List<Tuning> presets, Units u, String info, Runnable savePresets) {
        Tuning.Schema schema = current.schema;
        Map<String, Supplier<String>> read = new LinkedHashMap<>(); Map<String, Consumer<String>> write = new LinkedHashMap<>();
        Map<String, JPanel> panels = new LinkedHashMap<>(); JTabbedPane tabs = new JTabbedPane();
        for (Tuning.Param p : schema.params) {
            JPanel panel = panels.computeIfAbsent(p.group, g -> { JPanel pn = new JPanel(new GridLayout(0, 2, 8, 6)); pn.setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8)); return pn; });
            String unit = p.type == Tuning.Type.LENGTH ? " (" + u.len() + ")" : p.type == Tuning.Type.LAND ? " (" + u.land() + ")" : p.type == Tuning.Type.FARLEN ? " (" + u.far() + ")" : p.type == Tuning.Type.PERCENT ? " (%)" : "";
            JLabel lab = new JLabel(p.label + unit); if (!p.tip.isEmpty()) lab.setToolTipText(p.tip);
            panel.add(lab);
            String cur = current.str(p.key);
            switch (p.type) {
                case BOOL: { JCheckBox cb = new JCheckBox(); cb.setToolTipText(p.tip); panel.add(cb);
                    read.put(p.key, () -> String.valueOf(cb.isSelected())); write.put(p.key, v -> cb.setSelected(Boolean.parseBoolean(v))); break; }
                case CHOICE: { JComboBox<String> cb = new JComboBox<>(p.choices); cb.setToolTipText(p.tip); panel.add(cb);
                    read.put(p.key, () -> (String) cb.getSelectedItem()); write.put(p.key, v -> cb.setSelectedItem(v)); break; }
                case LENGTH: case LAND: case FARLEN: {
                    JTextField tf = new JTextField(); tf.setToolTipText(p.tip); panel.add(tf);
                    final Tuning.Type ty = p.type;
                    read.put(p.key, () -> { double d = Double.parseDouble(tf.getText().trim()); return String.valueOf(ty == Tuning.Type.LENGTH ? u.lenFromDisplay(d) : ty == Tuning.Type.LAND ? u.landFromDisplay(d) : u.farFromDisplay(d)); });
                    write.put(p.key, v -> { double m = Double.parseDouble(v); tf.setText(Units.fmt(Math.round((ty == Tuning.Type.LENGTH ? u.lenToDisplay(m) : ty == Tuning.Type.LAND ? u.landToDisplay(m) : u.farToDisplay(m)) * 100) / 100.0)); }); break; }
                case PERCENT: case NUMBER: { JTextField tf = new JTextField(); tf.setToolTipText(p.tip); panel.add(tf);
                    read.put(p.key, () -> String.valueOf(Double.parseDouble(tf.getText().trim()))); write.put(p.key, v -> tf.setText(Units.fmt(Double.parseDouble(v)))); break; }
                default: { JTextField tf = new JTextField(); tf.setToolTipText(p.tip); panel.add(tf); read.put(p.key, tf::getText); write.put(p.key, tf::setText); }
            }
            try { write.get(p.key).accept(cur); } catch (RuntimeException ignored) { write.get(p.key).accept(p.def); }
        }
        for (Map.Entry<String, JPanel> e : panels.entrySet()) { JPanel wrap = new JPanel(new BorderLayout()); wrap.add(e.getValue(), BorderLayout.NORTH); tabs.addTab(e.getKey(), new JScrollPane(wrap)); }

        final String NONE = "(current settings)";
        JComboBox<String> presetBox = new JComboBox<>(); JLabel desc = new JLabel(" ");
        Runnable fill = () -> { presetBox.removeAllItems(); presetBox.addItem(NONE); for (Tuning t : presets) presetBox.addItem(t.name); };
        fill.run();
        presetBox.addActionListener(a -> {
            int i = presetBox.getSelectedIndex(); if (i <= 0) { desc.setText(" "); return; }
            Tuning t = presets.get(i - 1); desc.setText("<html><i>" + t.description + "</i></html>");
            for (Tuning.Param p : schema.params) try { write.get(p.key).accept(t.str(p.key)); } catch (RuntimeException ignored) { }
        });
        JButton save = new JButton("Save as preset..."), del = new JButton("Delete preset");
        save.addActionListener(a -> {
            String n = JOptionPane.showInputDialog(parent, "Preset name:", "Save preset", JOptionPane.PLAIN_MESSAGE); if (n == null || n.trim().isEmpty()) return;
            try {
                Tuning t = new Tuning(schema, n.trim()); for (Map.Entry<String, Supplier<String>> e : read.entrySet()) t.values.put(e.getKey(), e.getValue().get());
                presets.removeIf(x -> x.name.equals(t.name)); presets.add(t); savePresets.run(); fill.run(); presetBox.setSelectedItem(t.name);
            } catch (NumberFormatException ex) { JOptionPane.showMessageDialog(parent, "Fix the invalid number first.", "Preset", JOptionPane.ERROR_MESSAGE); }
        });
        del.addActionListener(a -> { int i = presetBox.getSelectedIndex(); if (i > 0 && presets.size() > 1) { presets.remove(i - 1); savePresets.run(); fill.run(); } });

        JPanel top = new JPanel(new BorderLayout(6, 4)); JPanel row = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
        row.add(new JLabel("Preset:")); row.add(presetBox); row.add(save); row.add(del);
        top.add(row, BorderLayout.NORTH); top.add(desc, BorderLayout.CENTER); if (info != null) top.add(new JLabel("<html>" + info + "</html>"), BorderLayout.SOUTH);
        JPanel root = new JPanel(new BorderLayout(6, 6)); root.add(top, BorderLayout.NORTH); root.add(tabs, BorderLayout.CENTER); root.setPreferredSize(new Dimension(720, 560));

        while (true) {
            if (JOptionPane.showConfirmDialog(parent, root, title, JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE) != JOptionPane.OK_OPTION) return null;
            try {
                Tuning res = new Tuning(schema, "Custom"); for (Map.Entry<String, Supplier<String>> e : read.entrySet()) res.values.put(e.getKey(), e.getValue().get());
                return res;
            } catch (NumberFormatException ex) { JOptionPane.showMessageDialog(parent, "One of the numeric fields is not a valid number.", title, JOptionPane.ERROR_MESSAGE); }
        }
    }
}
