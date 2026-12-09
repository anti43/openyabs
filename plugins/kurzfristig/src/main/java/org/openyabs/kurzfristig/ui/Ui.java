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
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.List;
import javax.swing.BorderFactory;
import javax.swing.JComponent;
import javax.swing.JEditorPane;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextField;
import org.openyabs.kurzfristig.calc.CheckResult;
import org.openyabs.kurzfristig.calc.Finding;
import org.openyabs.kurzfristig.calc.Money;

/**
 * Small Swing helpers: forms, German dates, findings as HTML.
 */
final class Ui {

    static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd.MM.yyyy");
    static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm");

    /**
     * shown in every view and assistant of the plugin
     */
    static final String DISCLAIMER = "Hinweis: YaBS ist kein Rechtsanwalt und kein Steuerberater. Prüfungen und Berechnungen sind Arbeitshilfen ohne Gewähr und ersetzen keine Rechts- oder Steuerberatung. Bitte Ergebnisse eigenverantwortlich prüfen und im Zweifel mit Steuerberatung oder Minijob-Zentrale klären.";

    private Ui() {
    }

    /**
     * @return a small grey label with {@link #DISCLAIMER}
     */
    static javax.swing.JLabel disclaimer() {
        javax.swing.JLabel l = new javax.swing.JLabel("<html><i>" + DISCLAIMER + "</i></html>");
        l.setForeground(new java.awt.Color(107, 114, 128));
        l.setFont(l.getFont().deriveFont(l.getFont().getSize2D() - 1f));
        l.setBorder(BorderFactory.createEmptyBorder(4, 8, 4, 8));
        return l;
    }

    /**
     * A two-column form (label, field) with optional full-width rows.
     */
    static final class Form extends JPanel {

        private static final long serialVersionUID = 1L;
        private int row;

        Form() {
            super(new GridBagLayout());
            setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));
        }

        Form row(String label, Component field) {
            GridBagConstraints l = new GridBagConstraints();
            l.gridx = 0;
            l.gridy = row;
            l.anchor = GridBagConstraints.WEST;
            l.insets = new Insets(3, 3, 3, 10);
            super.add(new JLabel(label), l);
            GridBagConstraints f = new GridBagConstraints();
            f.gridx = 1;
            f.gridy = row++;
            f.weightx = 1;
            f.fill = GridBagConstraints.HORIZONTAL;
            f.insets = new Insets(3, 3, 3, 3);
            super.add(field, f);
            return this;
        }

        Form full(Component c) {
            GridBagConstraints f = new GridBagConstraints();
            f.gridx = 0;
            f.gridy = row++;
            f.gridwidth = 2;
            f.weightx = 1;
            f.fill = GridBagConstraints.HORIZONTAL;
            f.insets = new Insets(6, 3, 3, 3);
            super.add(c, f);
            return this;
        }

        Form section(String title) {
            JLabel l = new JLabel(title);
            l.setFont(l.getFont().deriveFont(java.awt.Font.BOLD, l.getFont().getSize2D() + 1f));
            l.setBorder(BorderFactory.createEmptyBorder(8, 0, 2, 0));
            return full(l);
        }

        /**
         * fills the rest of the height
         */
        Form end() {
            GridBagConstraints f = new GridBagConstraints();
            f.gridx = 0;
            f.gridy = row++;
            f.weighty = 1;
            super.add(new JLabel(), f);
            return this;
        }
    }

    static JTextField field(String text, int cols) {
        JTextField f = new JTextField(text == null ? "" : text, cols);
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
        StringBuilder sb = new StringBuilder("<html><body style='font-family:sans-serif;font-size:11pt'>");
        if (findings.isEmpty()) {
            sb.append("<p style='color:#15803d'><b>Keine Beanstandungen.</b></p>");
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
        JEditorPane p = new JEditorPane("text/html", "");
        p.setEditable(false);
        p.setBackground(Color.WHITE);
        return p;
    }

    static JScrollPane scroll(JComponent c, int w, int h) {
        JScrollPane s = new JScrollPane(c);
        s.setPreferredSize(new Dimension(w, h));
        return s;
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
