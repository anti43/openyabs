/*
 This file is part of YaBS.

 YaBS is free software: you can redistribute it and/or modify
 it under the terms of the GNU General Public License as published by
 the Free Software Foundation, either version 3 of the License, or
 (at your option) any later version.

 YaBS is distributed in the hope that it will be useful,
 but WITHOUT ANY WARRANTY; without even the implied warranty of
 MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 GNU General Public License for more details.

 You should have received a copy of the GNU General Public License
 along with YaBS.  If not, see <http://www.gnu.org/licenses/>.
 */
package mpv5.ui.modern;

import java.awt.Component;
import java.awt.Dimension;
import java.awt.event.FocusAdapter;
import java.awt.event.FocusEvent;
import java.awt.event.KeyAdapter;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;
import javax.swing.BorderFactory;
import javax.swing.DefaultListCellRenderer;
import javax.swing.DefaultListModel;
import javax.swing.JList;
import javax.swing.JPopupMenu;
import javax.swing.JScrollPane;
import javax.swing.JTextField;
import javax.swing.ListSelectionModel;
import javax.swing.Timer;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import mpv5.logging.Log;
import mpv5.ui.modern.ModernTheme;

/**
 * Suggestions while typing: a list below a text field. Arrow keys choose, Enter
 * or a click takes the entry, Escape closes the list. Enter without an entry
 * chosen with the arrow keys is left to the field (a barcode scanner sends the
 * code and Enter: that books right away).
 *
 * @param <T> the type of the entries
 */
public final class Suggest<T> {

    private final JTextField field;
    private final Function<String, List<T>> query;
    private final Consumer<T> chosen;
    private final DefaultListModel<T> model = new DefaultListModel<T>();
    private final JList<T> list = new JList<T>(model);
    private final JPopupMenu popup = new JPopupMenu();
    private final Timer typing;
    private boolean quiet;

    /**
     * @param field
     * @param query the entries for a text (a few)
     * @param html the text of an entry in the list (HTML without the html tag)
     * @param chosen called with the entry taken
     */
    public Suggest(JTextField field, Function<String, List<T>> query, Function<T, String> html, Consumer<T> chosen) {
        this.field = field;
        this.query = query;
        this.chosen = chosen;
        typing = new Timer(220, e -> update());
        typing.setRepeats(false);
        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        list.setFocusable(false);
        list.setCellRenderer(new DefaultListCellRenderer() {
            private static final long serialVersionUID = 1L;

            @Override
            @SuppressWarnings("unchecked")
            public Component getListCellRendererComponent(JList<?> l, Object value, int index, boolean sel, boolean focus) {
                super.getListCellRendererComponent(l, "<html>" + html.apply((T) value) + "</html>", index, sel, false);
                setBorder(ModernTheme.padding(4, 8));
                return this;
            }
        });
        list.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                int i = list.locationToIndex(e.getPoint());
                if (i >= 0) {
                    take(model.get(i));
                }
            }
        });
        JScrollPane sp = new JScrollPane(list, JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED, JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
        sp.setBorder(BorderFactory.createEmptyBorder());
        popup.setFocusable(false);
        popup.setBorder(BorderFactory.createLineBorder(ModernTheme.border()));
        popup.add(sp);

        field.getDocument().addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                changed();
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                changed();
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
                changed();
            }
        });
        field.addKeyListener(new KeyAdapter() {
            @Override
            public void keyPressed(KeyEvent e) {
                if (!popup.isVisible()) {
                    if (e.getKeyCode() == KeyEvent.VK_DOWN && !field.getText().trim().isEmpty()) {
                        update();
                        e.consume();
                    }
                    return;
                }
                int i = list.getSelectedIndex();
                switch (e.getKeyCode()) {
                    case KeyEvent.VK_DOWN:
                        list.setSelectedIndex(Math.min(model.size() - 1, i + 1));
                        list.ensureIndexIsVisible(list.getSelectedIndex());
                        e.consume();
                        break;
                    case KeyEvent.VK_UP:
                        list.setSelectedIndex(Math.max(0, i - 1));
                        list.ensureIndexIsVisible(list.getSelectedIndex());
                        e.consume();
                        break;
                    case KeyEvent.VK_ENTER:
                        if (i >= 0) {
                            take(model.get(i));
                            e.consume();
                        } else {
                            hide();
                        }
                        break;
                    case KeyEvent.VK_ESCAPE:
                        hide();
                        e.consume();
                        break;
                    default:
                }
            }
        });
        field.addFocusListener(new FocusAdapter() {
            @Override
            public void focusLost(FocusEvent e) {
                hide();
            }
        });
    }

    /**
     * Sets the text without showing suggestions
     */
    public void setText(String text) {
        quiet = true;
        try {
            field.setText(text);
        } finally {
            quiet = false;
        }
        hide();
    }

    public void hide() {
        typing.stop();
        popup.setVisible(false);
    }

    private void changed() {
        if (!quiet) {
            typing.restart();
        }
    }

    private void take(T value) {
        hide();
        chosen.accept(value);
    }

    private void update() {
        String text = field.getText().trim();
        if (text.isEmpty() || !field.isShowing() || !field.hasFocus()) {
            hide();
            return;
        }
        List<T> hits;
        try {
            hits = query.apply(text);
        } catch (RuntimeException e) {
            Log.Debug(this, e);
            return;
        }
        model.clear();
        for (T h : hits) {
            model.addElement(h);
        }
        if (model.isEmpty()) {
            hide();
            return;
        }
        list.clearSelection();
        int rows = Math.min(8, model.size());
        int rowHeight = list.getCellRenderer().getListCellRendererComponent(list, model.get(0), 0, false, false)
                .getPreferredSize().height;
        Dimension d = list.getPreferredSize();
        int width = Math.min(ModernTheme.px(560), Math.max(field.getWidth(), d.width + ModernTheme.px(24)));
        popup.setPopupSize(width, rows * rowHeight + 4);
        popup.show(field, 0, field.getHeight());
        field.requestFocusInWindow();
    }
}
