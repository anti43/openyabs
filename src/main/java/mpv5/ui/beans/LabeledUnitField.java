package mpv5.ui.beans;

import java.awt.Dimension;
import javax.swing.BoxLayout;
import javax.swing.JLabel;
import javax.swing.JPanel;

/**
 * A label with an editable unit drop down ({@link UnitComboBox}); a drop-in
 * for the {@link LabeledTextField} of the default unit
 */
public class LabeledUnitField extends JPanel {

    private static final long serialVersionUID = 1L;
    private final JLabel label = new JLabel("text");
    private final UnitComboBox box = new UnitComboBox();

    public LabeledUnitField() {
        setOpaque(false);
        setLayout(new BoxLayout(this, BoxLayout.LINE_AXIS));
        label.setPreferredSize(new Dimension(100, 20));
        add(label);
        box.setPreferredSize(new Dimension(100, 22));
        add(box);
    }

    public void set_Label(String text) {
        label.setText(text);
    }

    public void set_Text(String text) {
        box.setText(text);
    }

    public String getText() {
        return box.getText();
    }

    public void setText(String text) {
        box.setText(text);
    }

    public UnitComboBox getComboBox() {
        return box;
    }
}
