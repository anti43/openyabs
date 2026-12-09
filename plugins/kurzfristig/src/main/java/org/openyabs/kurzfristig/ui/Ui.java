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

import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.Rectangle;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.List;
import javax.swing.BorderFactory;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JEditorPane;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSpinner;
import javax.swing.Scrollable;
import javax.swing.JTextField;
import mpv5.ui.modern.Applets;
import mpv5.ui.modern.Card;
import mpv5.ui.modern.ModernTheme;
import mpv5.ui.modern.SetupPage;
import org.openyabs.kurzfristig.calc.CheckResult;
import org.openyabs.kurzfristig.calc.Finding;
import org.openyabs.kurzfristig.calc.Money;

/**
 * Small Swing helpers: forms, German dates, findings as HTML.
 */
final class Ui {

    static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd.MM.yyyy");
    static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm");

    private Ui() {
    }

    /**
     * A form in the style of the YaBS setup pages: each section is a card,
     * labels stand above the fields, related fields share a row. Without a
     * section the form is a plain (flat) card, e.g. in a small dialog.
     */
    static final class Form extends JPanel implements Scrollable {

        private static final long serialVersionUID = 1L;
        private int cards;
        private Card card;

        Form() {
            super(new GridBagLayout());
            setOpaque(false);
        }

        private Card card() {
            if (card == null) {
                card = new Card(null);
                if (cards == 0) {
                    card.flat();
                }
                add(card);
            }
            return card;
        }

        private void add(Card c) {
            GridBagConstraints g = new GridBagConstraints();
            g.gridx = 0;
            g.gridy = cards++;
            g.weightx = 1;
            g.fill = GridBagConstraints.HORIZONTAL;
            g.anchor = GridBagConstraints.NORTH;
            g.insets = new Insets(0, 0, ModernTheme.px(12), 0);
            super.add(c, g);
        }

        /**
         * One field over the full width
         */
        Form row(String label, Component field) {
            card().row(Card.field(label, input(field)));
            return this;
        }

        /**
         * Two fields side by side; the weights give their share of the width
         */
        Form row(String l1, Component f1, double w1, String l2, Component f2, double w2) {
            card().row(Card.field(l1, input(f1), w1), Card.field(l2, input(f2), w2));
            return this;
        }

        Form row(String l1, Component f1, String l2, Component f2) {
            return row(l1, f1, 1, l2, f2, 1);
        }

        /**
         * Three fields side by side
         */
        Form row(String l1, Component f1, String l2, Component f2, String l3, Component f3) {
            card().row(Card.field(l1, input(f1)), Card.field(l2, input(f2)), Card.field(l3, input(f3)));
            return this;
        }

        Form full(Component c) {
            JComponent j = c instanceof JComponent ? (JComponent) c : wrap(c);
            card().addFull((JComponent) styled(j));
            return this;
        }

        /**
         * A hint in the YaBS style (muted text)
         */
        Form note(String html) {
            card().addFull(Applets.plainHint(html));
            return this;
        }

        /**
         * Starts a new card
         */
        Form section(String title) {
            card = new Card(title);
            add(card);
            return this;
        }

        /**
         * fills the rest of the height
         */
        Form end() {
            GridBagConstraints f = new GridBagConstraints();
            f.gridx = 0;
            f.gridy = cards++;
            f.weighty = 1;
            JPanel filler = new JPanel();
            filler.setOpaque(false);
            super.add(filler, f);
            return this;
        }

        /**
         * Styled, with one base width: the row weights decide the widths,
         * so the columns of the rows line up
         */
        static Component input(Component c) {
            styled(c);
            if (c instanceof JTextField || c instanceof JComboBox || c instanceof JSpinner) {
                c.setPreferredSize(new Dimension(ModernTheme.px(230), c.getPreferredSize().height));
                c.setMinimumSize(new Dimension(ModernTheme.px(40), c.getPreferredSize().height));
            }
            return c;
        }

        private static JPanel wrap(Component c) {
            JPanel p = new JPanel(new java.awt.BorderLayout());
            p.setOpaque(false);
            p.add(c);
            return p;
        }

        @Override
        public Dimension getPreferredScrollableViewportSize() {
            return getPreferredSize();
        }

        @Override
        public int getScrollableUnitIncrement(Rectangle r, int o, int d) {
            return ModernTheme.px(16);
        }

        @Override
        public int getScrollableBlockIncrement(Rectangle r, int o, int d) {
            return Math.max(r.height - ModernTheme.px(32), ModernTheme.px(16));
        }

        @Override
        public boolean getScrollableTracksViewportWidth() {
            return true;
        }

        @Override
        public boolean getScrollableTracksViewportHeight() {
            return getParent() instanceof javax.swing.JViewport && getParent().getHeight() > getPreferredSize().height;
        }
    }

    /**
     * Gives inputs the size and padding of the YaBS forms
     */
    static Component styled(Component c) {
        if (c instanceof JTextField) {
            ModernTheme.roomy((JTextField) c);
        } else if (c instanceof JComboBox) {
            ModernTheme.roomyCombo((JComboBox<?>) c);
        } else if (c instanceof JCheckBox) {
            SetupPage.plain((JCheckBox) c);
        } else if (c instanceof JSpinner) {
            Dimension d = c.getPreferredSize();
            ((JSpinner) c).setPreferredSize(new Dimension(Math.max(d.width, ModernTheme.px(80)), ModernTheme.px(30)));
        }
        return c;
    }

    /**
     * A row of filters or inputs (e.g. month and year): labels muted, inputs
     * in the size of the YaBS forms
     */
    static JPanel bar() {
        JPanel p = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.LEFT, ModernTheme.px(8), 0));
        p.setOpaque(false);
        p.setBorder(BorderFactory.createEmptyBorder(0, 0, ModernTheme.px(6), 0));
        p.addContainerListener(new java.awt.event.ContainerAdapter() {
            @Override
            public void componentAdded(java.awt.event.ContainerEvent e) {
                Component c = e.getChild();
                if (c instanceof JLabel && !(c instanceof javax.swing.JToolTip)) {
                    c.setForeground(ModernTheme.muted());
                } else {
                    styled(c);
                }
            }
        });
        return p;
    }

    /**
     * A scroll pane without border and background, for forms and pages
     */
    static JScrollPane scroll(JComponent c) {
        JScrollPane s = new JScrollPane(c);
        s.setBorder(BorderFactory.createEmptyBorder());
        s.setOpaque(false);
        s.getViewport().setOpaque(false);
        s.getVerticalScrollBar().setUnitIncrement(ModernTheme.px(16));
        return s;
    }

    static JTextField field(String text, int cols) {
        JTextField f = new JTextField(text == null ? "" : text, cols);
        return f;
    }

    /**
     * Shows a gray hint in the empty field (e.g. the date format)
     */
    static <T extends JTextField> T placeholder(T f, String text) {
        f.putClientProperty("JTextField.placeholderText", text);
        return f;
    }

    static String date(LocalDate d) {
        return d == null ? "" : DATE.format(d);
    }

    static LocalDate parseDate(String s, String what) {
        if (s == null || s.isBlank()) {
            return null;
        }
        String t = s.trim();
        try {
            return LocalDate.parse(t, DATE);
        } catch (DateTimeParseException e) {
            try {
                return LocalDate.parse(t);
            } catch (DateTimeParseException e2) {
                throw new IllegalArgumentException(what + ": '" + s + "' ist kein Datum (TT.MM.JJJJ).");
            }
        }
    }

    static LocalTime parseTime(String s, String what) {
        try {
            String t = s.trim();
            if (t.matches("\\d{1,2}")) {
                t = t + ":00";
            }
            if (t.matches("\\d:\\d{2}")) {
                t = "0" + t;
            }
            return LocalTime.parse(t, TIME);
        } catch (RuntimeException e) {
            throw new IllegalArgumentException(what + ": '" + s + "' ist keine Uhrzeit (HH:MM).");
        }
    }

    static BigDecimal parseMoney(String s, String what) {
        try {
            return Money.parse(s);
        } catch (RuntimeException e) {
            throw new IllegalArgumentException(what + ": '" + s + "' ist kein Betrag.");
        }
    }

    static int parseInt(String s, String what) {
        try {
            return s == null || s.isBlank() ? 0 : Integer.parseInt(s.trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(what + ": '" + s + "' ist keine ganze Zahl.");
        }
    }

    static String num(BigDecimal v) {
        return v == null ? "" : v.stripTrailingZeros().toPlainString().replace('.', ',');
    }

    /**
     * @return findings as HTML list (errors red, warnings orange)
     */
    static String html(List<Finding> findings) {
        StringBuilder sb = new StringBuilder("<html><body>");
        if (findings.isEmpty()) {
            sb.append("<p style='color:#15803d'><b>\u2713 Keine Beanstandungen.</b></p>");
        }
        for (Finding f : findings) {
            String color = switch (f.severity()) {
                case ERROR -> "#b91c1c";
                case WARNING -> "#b45309";
                default -> "#1d4ed8";
            };
            sb.append("<p style='margin:4px 0'><b style='color:").append(color).append("'>").append(f.severity().label())
                    .append(":</b> ").append(escape(f.message())).append("</p>");
        }
        return sb.append("</body></html>").toString();
    }

    static String escape(String s) {
        return s == null ? "" : s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\n", "<br>");
    }

    static JEditorPane htmlPane() {
        JEditorPane p = new JEditorPane();
        p.setEditorKit(new Kit());
        p.setEditable(false);
        p.setOpaque(false);
        p.setBorder(ModernTheme.padding(4, 6));
        return p;
    }

    /**
     * HTML in the font and colors of YaBS: tables with a header line, small
     * headings
     */
    private static final class Kit extends javax.swing.text.html.HTMLEditorKit {

        private static final long serialVersionUID = 1L;

        @Override
        public javax.swing.text.Document createDefaultDocument() {
            javax.swing.text.html.StyleSheet ss = new javax.swing.text.html.StyleSheet();
            ss.addStyleSheet(getStyleSheet());
            java.awt.Font f = ModernTheme.font(0, java.awt.Font.PLAIN);
            String fg = hex(ModernTheme.foreground());
            String muted = hex(ModernTheme.muted());
            ss.addRule("body { font-family: '" + f.getFamily() + "'; font-size: " + f.getSize() + "pt; color: " + fg + "; margin: 0 }");
            ss.addRule("h3 { font-size: " + (f.getSize() + 2) + "pt; margin-top: 12px; margin-bottom: 4px }");
            ss.addRule("p { margin-top: 4px; margin-bottom: 4px }");
            ss.addRule("table { margin-top: 4px; margin-bottom: 6px }");
            ss.addRule("th { color: " + muted + "; font-weight: bold; padding: 4px 10px 4px 0; border-bottom: 1px solid " + hex(ModernTheme.border()) + " }");
            ss.addRule("td { padding: 3px 10px 3px 0 }");
            ss.addRule("li { margin-bottom: 2px }");
            javax.swing.text.html.HTMLDocument d = new javax.swing.text.html.HTMLDocument(ss);
            d.setParser(getParser());
            d.setAsynchronousLoadPriority(-1);
            return d;
        }
    }

    private static String hex(Color c) {
        return String.format("#%02x%02x%02x", c.getRed(), c.getGreen(), c.getBlue());
    }

    /**
     * An HTML page in a card that scrolls
     */
    static JComponent scroll(JComponent c, int w, int h) {
        JScrollPane s = scroll(c);
        Card card = new Card(null);
        card.addFull(s, 1);
        card.setPreferredSize(new Dimension(ModernTheme.px(w), ModernTheme.px(h)));
        return card;
    }

    static void error(Component parent, Throwable t) {
        String msg = t.getMessage() == null ? t.toString() : t.getMessage();
        JOptionPane.showMessageDialog(parent, msg, "Kurzfristige Beschäftigung", JOptionPane.ERROR_MESSAGE);
    }

    static void info(Component parent, String msg) {
        JOptionPane.showMessageDialog(parent, msg, "Kurzfristige Beschäftigung", JOptionPane.INFORMATION_MESSAGE);
    }

    static boolean confirm(Component parent, String msg) {
        return JOptionPane.showConfirmDialog(parent, msg, "Kurzfristige Beschäftigung", JOptionPane.YES_NO_OPTION,
                JOptionPane.WARNING_MESSAGE) == JOptionPane.YES_OPTION;
    }

    static String summary(CheckResult r) {
        long e = r.findings().stream().filter(Finding::isError).count();
        long w = r.findings().stream().filter(f -> f.severity() == Finding.Severity.WARNING).count();
        return e + " Fehler, " + w + " Warnungen";
    }
}
