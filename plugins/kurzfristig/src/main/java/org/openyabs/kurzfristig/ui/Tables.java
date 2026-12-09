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
package org.openyabs.kurzfristig.ui;

import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Font;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.Locale;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.ListSelectionModel;
import javax.swing.SwingConstants;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.DefaultTableModel;
import javax.swing.table.TableModel;
import mpv5.ui.modern.ModernTheme;

/**
 * Tables in the style of the YaBS overviews: more air, amounts right-aligned,
 * states in color, a hint instead of an empty table and buttons that are only
 * enabled when a row is selected.
 */
final class Tables {

    static final Color GREEN = new Color(21, 128, 61);
    static final Color AMBER = new Color(180, 83, 9);
    static final Color RED = new Color(185, 28, 28);

    private Tables() {
    }

    /**
     * @return a read-only table model
     */
    static DefaultTableModel model(String... columns) {
        return new DefaultTableModel(columns, 0) {
            private static final long serialVersionUID = 1L;

            @Override
            public boolean isCellEditable(int r, int c) {
                return false;
            }
        };
    }

    /**
     * @return a styled table, one row selectable
     */
    static JTable table(TableModel m) {
        JTable t = new JTable(m);
        ModernTheme.style(t);
        t.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        t.getTableHeader().setReorderingAllowed(false);
        t.setDefaultRenderer(Object.class, new Padded(SwingConstants.LEFT));
        t.getTableHeader().setDefaultRenderer(new Header());
        return ModernTheme.tabLeaves(t);
    }

    /**
     * Right-aligns the columns (amounts, numbers)
     */
    static void right(JTable t, int... columns) {
        for (int c : columns) {
            t.getColumnModel().getColumn(c).setCellRenderer(new Padded(SwingConstants.RIGHT));
            Header h = new Header();
            h.setHorizontalAlignment(SwingConstants.RIGHT);
            t.getColumnModel().getColumn(c).setHeaderRenderer(h);
        }
    }

    /**
     * Relative column widths
     */
    static void widths(JTable t, int... widths) {
        for (int i = 0; i < widths.length && i < t.getColumnCount(); i++) {
            t.getColumnModel().getColumn(i).setPreferredWidth(ModernTheme.px(widths[i]));
        }
    }

    /**
     * Shows a state in color: green for done ("festgeschrieben", "aktiv",
     * "vollständig"), amber for open ("Entwurf", "offen", "fehlt"), gray for
     * inactive
     */
    static void state(JTable t, int column) {
        t.getColumnModel().getColumn(column).setCellRenderer(new Padded(SwingConstants.LEFT) {
            private static final long serialVersionUID = 1L;

            @Override
            public Component getTableCellRendererComponent(JTable table, Object v, boolean sel, boolean focus, int row, int col) {
                super.getTableCellRendererComponent(table, v, sel, focus, row, col);
                String s = v == null ? "" : v.toString().toLowerCase(Locale.GERMAN);
                Color c = s.startsWith("festgeschrieben") || s.startsWith("aktiv") || s.startsWith("vollständig") || s.startsWith("freigegeben")
                        ? GREEN : s.startsWith("entwurf") || s.startsWith("offen") || s.startsWith("fehlt") ? AMBER
                        : s.startsWith("inaktiv") || s.startsWith("beendet") ? ModernTheme.muted() : null;
                if (!sel && c != null) {
                    setForeground(c);
                }
                if (c != null && !s.isEmpty()) {
                    setText("●  " + v);
                    setFont(getFont().deriveFont(Font.BOLD));
                }
                return this;
            }
        });
    }

    /**
     * Enables the buttons only while a row is selected
     */
    static void needsSelection(JTable t, JComponent... buttons) {
        Runnable r = () -> {
            boolean on = t.getSelectedRow() >= 0;
            for (JComponent b : buttons) {
                b.setEnabled(on);
            }
        };
        t.getSelectionModel().addListSelectionListener(e -> r.run());
        t.getModel().addTableModelListener(e -> r.run());
        r.run();
    }

    /**
     * Runs the action on a double click on a row
     */
    static void onDoubleClick(JTable t, Runnable action) {
        t.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2 && t.rowAtPoint(e.getPoint()) >= 0) {
                    action.run();
                }
            }
        });
    }

    /**
     * The table in a card; while it has no rows a hint (and an action) is
     * shown instead
     *
     * @param emptyTitle e.g. "Noch keine Beschäftigten"
     * @param emptyText what to do
     * @param emptyAction may be null
     */
    static JComponent card(JTable t, String emptyTitle, String emptyText, JButton emptyAction) {
        JScrollPane sp = new JScrollPane(t);
        sp.setBorder(BorderFactory.createEmptyBorder());
        sp.getViewport().setBackground(t.getBackground());

        JPanel empty = new JPanel(new GridBagLayout());
        empty.setOpaque(false);
        JPanel box = new JPanel();
        box.setOpaque(false);
        box.setLayout(new BoxLayout(box, BoxLayout.PAGE_AXIS));
        JLabel title = new JLabel(emptyTitle);
        title.setFont(ModernTheme.font(3, Font.BOLD));
        title.setAlignmentX(Component.CENTER_ALIGNMENT);
        JLabel text = new JLabel("<html><div style='text-align:center;width:" + ModernTheme.px(360) + "px'>" + emptyText + "</div></html>");
        text.setForeground(ModernTheme.muted());
        text.setAlignmentX(Component.CENTER_ALIGNMENT);
        text.setBorder(BorderFactory.createEmptyBorder(ModernTheme.px(6), 0, ModernTheme.px(12), 0));
        box.add(title);
        box.add(text);
        if (emptyAction != null) {
            emptyAction.setAlignmentX(Component.CENTER_ALIGNMENT);
            box.add(emptyAction);
        }
        empty.add(box, new GridBagConstraints());

        CardLayout cl = new CardLayout();
        JPanel host = new JPanel(cl);
        host.setBackground(ModernTheme.cardBackground());
        host.setBorder(BorderFactory.createLineBorder(ModernTheme.border()));
        host.add(sp, "table");
        host.add(empty, "empty");
        Runnable toggle = () -> cl.show(host, t.getModel().getRowCount() == 0 ? "empty" : "table");
        t.getModel().addTableModelListener(e -> toggle.run());
        toggle.run();

        return host;
    }

    /**
     * A page of the workbench: a toolbar (filters left, actions right) above
     * the content
     */
    static JPanel page(JComponent[] left, JComponent[] right, JComponent content, JComponent south) {
        JPanel bar = new JPanel(new BorderLayout(ModernTheme.px(12), 0));
        bar.setOpaque(false);
        bar.setBorder(BorderFactory.createEmptyBorder(0, 0, ModernTheme.px(8), 0));
        bar.add(row(left), BorderLayout.WEST);
        bar.add(row(right), BorderLayout.EAST);
        JPanel p = new JPanel(new BorderLayout());
        p.setOpaque(false);
        p.setBorder(BorderFactory.createEmptyBorder(ModernTheme.px(10), 0, 0, 0));
        p.add(bar, BorderLayout.NORTH);
        p.add(content, BorderLayout.CENTER);
        if (south != null) {
            p.add(south, BorderLayout.SOUTH);
        }
        return p;
    }

    private static JPanel row(JComponent[] items) {
        JPanel p = new JPanel();
        p.setOpaque(false);
        p.setLayout(new BoxLayout(p, BoxLayout.LINE_AXIS));
        for (int i = 0; i < items.length; i++) {
            if (i > 0) {
                p.add(Box.createHorizontalStrut(ModernTheme.px(items[i] instanceof JLabel ? 14 : 6)));
            }
            JComponent c = items[i];
            if (c instanceof JLabel) {
                c.setForeground(ModernTheme.muted());
            } else {
                Ui.styled(c);
                c.setMaximumSize(c.getPreferredSize());
            }
            p.add(c);
            if (c instanceof JLabel) {
                p.add(Box.createHorizontalStrut(ModernTheme.px(6)));
            }
        }
        return p;
    }

    /**
     * Column header: bold, muted, with the padding of the cells
     */
    static class Header extends DefaultTableCellRenderer {

        private static final long serialVersionUID = 1L;

        Header() {
            setHorizontalAlignment(SwingConstants.LEFT);
        }

        @Override
        public Component getTableCellRendererComponent(JTable table, Object v, boolean sel, boolean focus, int row, int col) {
            super.getTableCellRendererComponent(table, v, false, false, row, col);
            setFont(ModernTheme.font(-1, Font.BOLD));
            setForeground(ModernTheme.muted());
            setBackground(ModernTheme.blend(ModernTheme.background(), ModernTheme.cardBackground(), 0.5f));
            setOpaque(true);
            setBorder(BorderFactory.createCompoundBorder(BorderFactory.createMatteBorder(0, 0, 1, 0, ModernTheme.border()),
                    BorderFactory.createEmptyBorder(ModernTheme.px(6), ModernTheme.px(8), ModernTheme.px(6), ModernTheme.px(8))));
            return this;
        }
    }

    /**
     * Cell renderer with some padding
     */
    static class Padded extends DefaultTableCellRenderer {

        private static final long serialVersionUID = 1L;

        Padded(int alignment) {
            setHorizontalAlignment(alignment);
        }

        @Override
        public Component getTableCellRendererComponent(JTable table, Object v, boolean sel, boolean focus, int row, int col) {
            super.getTableCellRendererComponent(table, v, sel, false, row, col);
            setBorder(BorderFactory.createEmptyBorder(0, ModernTheme.px(8), 0, ModernTheme.px(8)));
            setFont(table.getFont());
            if (!sel) {
                setForeground(table.getForeground());
            }
            return this;
        }
    }
}
