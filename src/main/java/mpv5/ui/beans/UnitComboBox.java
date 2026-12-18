package mpv5.ui.beans;

import java.awt.Component;
import java.text.MessageFormat;
import javax.swing.JComboBox;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import mpv5.globals.Messages;
import mpv5.ui.dialogs.Popup;
import mpv5.utils.export.ZugpferdFile;
import mpv5.utils.renderer.LazyCellEditor;

/**
 * An editable drop down for units of measure. It offers units which map to a
 * valid unit code in the e-invoice, but any text can still be typed (the unit
 * is stored as text, as before).
 */
public class UnitComboBox extends JComboBox<String> {

    private static final long serialVersionUID = 1L;

    public UnitComboBox() {
        super(ZugpferdFile.suggestedUnits());
        setEditable(true);
        setSelectedItem("");
    }

    /**
     * @return the text of the field (typed or chosen)
     */
    public String getText() {
        Object o = isEditable() ? getEditor().getItem() : getSelectedItem();
        return o == null ? "" : o.toString().trim();
    }

    public void setText(String text) {
        setSelectedItem(text == null ? "" : text);
    }

    /**
     * @param unit
     * @return the warning for a unit which becomes "C62" in the e-invoice, or
     * null if the unit is known
     */
    public static String unmappedWarning(String unit) {
        if (ZugpferdFile.isMappedUnit(unit)) {
            return null;
        }
        return MessageFormat.format(Messages.POS_UNIT_UNMAPPED.toString(), unit.trim());
    }

    /**
     * Shows the warning for a unit which can not be mapped to an e-invoice unit
     * code (later, so editing is not interrupted)
     *
     * @param parent
     * @param unit
     */
    public static void warnIfUnmapped(final Component parent, String unit) {
        final String w = unmappedWarning(unit);
        if (w != null) {
            SwingUtilities.invokeLater(new Runnable() {
                @Override
                public void run() {
                    Popup.warn(parent, w);
                }
            });
        }
    }

    /**
     * A table cell editor with an editable unit drop down; warns when a typed
     * unit can not be mapped
     */
    public static class CellEditor extends LazyCellEditor {

        private static final long serialVersionUID = 1L;
        private final UnitComboBox box;
        private Object original;
        private JTable table;

        public CellEditor() {
            this(new UnitComboBox());
        }

        private CellEditor(final UnitComboBox box) {
            super(box);
            this.box = box;
            setClickCountToStart(1);
            trackTyping((JTextField) box.getEditor().getEditorComponent());
        }

        @Override
        public Component getTableCellEditorComponent(JTable table, Object value, boolean isSelected, int row, int column) {
            original = value;
            this.table = table;
            Component c = super.getTableCellEditorComponent(table, value, isSelected, row, column);
            box.setText(value == null ? "" : value.toString());
            return c;
        }

        @Override
        public Object getCellEditorValue() {
            return box.getText();
        }

        @Override
        public boolean stopCellEditing() {
            String v = box.getText();
            boolean ok = super.stopCellEditing();
            if (ok && (original == null || !v.equals(original.toString().trim()))) {
                warnIfUnmapped(table, v);
            }
            return ok;
        }
    }
}
