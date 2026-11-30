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
package org.openyabs.datev;

import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.FlowLayout;
import java.awt.Window;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Date;
import javax.swing.BorderFactory;
import javax.swing.BoxLayout;
import javax.swing.ButtonGroup;
import javax.swing.JButton;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import mpv5.ui.beans.TimeframeChooser;
import mpv5.ui.modern.ChipToggle;
import mpv5.ui.modern.ModernTheme;
import mpv5.utils.date.DateConverter;
import mpv5.utils.date.vTimeframe;

/**
 * The first step of the DATEV exports started from the plugin menu: the
 * period (this or last month, quarter or year, or any dates); the review
 * dialog of the export follows.
 */
final class DatevPeriodDialog {

    static final String[] PRESETS = {"Dieser Monat", "Vormonat", "Dieses Quartal", "Vorquartal", "Dieses Jahr", "Vorjahr"};
    /**
     * preselected: last month (the usual monthly handover to the tax adviser)
     */
    static final int DEFAULT_PRESET = 1;

    private DatevPeriodDialog() {
    }

    /**
     * @param preset an index of {@link #PRESETS}
     * @param today
     * @return the period, the end at the end of its last day
     */
    static vTimeframe period(int preset, LocalDate today) {
        LocalDate start;
        LocalDate end;
        switch (preset) {
            case 0:
                start = today.withDayOfMonth(1);
                end = start.plusMonths(1).minusDays(1);
                break;
            case 1:
                start = today.withDayOfMonth(1).minusMonths(1);
                end = start.plusMonths(1).minusDays(1);
                break;
            case 2:
            case 3: {
                start = LocalDate.of(today.getYear(), (today.getMonthValue() - 1) / 3 * 3 + 1, 1);
                if (preset == 3) {
                    start = start.minusMonths(3);
                }
                end = start.plusMonths(3).minusDays(1);
                break;
            }
            case 5:
                start = LocalDate.of(today.getYear() - 1, 1, 1);
                end = LocalDate.of(today.getYear() - 1, 12, 31);
                break;
            default:
                start = LocalDate.of(today.getYear(), 1, 1);
                end = LocalDate.of(today.getYear(), 12, 31);
        }
        return new vTimeframe(date(start), DateConverter.getEndOfDay(date(end)));
    }

    private static Date date(LocalDate d) {
        return Date.from(d.atStartOfDay(ZoneId.systemDefault()).toInstant());
    }

    /**
     * Asks for the period of an export
     *
     * @param parent
     * @param title the export
     * @param what what the period selects (shown below the dates)
     * @return the period, null if cancelled
     */
    static vTimeframe choose(Component parent, String title, String what) {
        Window owner = parent == null ? null : SwingUtilities.getWindowAncestor(parent);
        final JDialog dialog = new JDialog(owner, title + " – Zeitraum", JDialog.ModalityType.APPLICATION_MODAL);
        final TimeframeChooser dates = new TimeframeChooser();
        dates.setTime(period(DEFAULT_PRESET, LocalDate.now()));
        //the arrow of the journal (reload) has no use here
        for (Component c : dates.getComponents()) {
            if (c instanceof JLabel) {
                c.setVisible(false);
            }
        }

        JPanel chips = new JPanel(new FlowLayout(FlowLayout.LEFT, ModernTheme.px(6), 0));
        chips.setOpaque(false);
        ButtonGroup group = new ButtonGroup();
        for (int i = 0; i < PRESETS.length; i++) {
            final int preset = i;
            ChipToggle chip = new ChipToggle(PRESETS[i]);
            chip.setSelected(i == DEFAULT_PRESET);
            chip.addActionListener(e -> dates.setTime(period(preset, LocalDate.now())));
            group.add(chip);
            chips.add(chip);
        }

        JPanel body = new JPanel();
        body.setLayout(new BoxLayout(body, BoxLayout.Y_AXIS));
        body.setBorder(BorderFactory.createEmptyBorder(ModernTheme.px(14), ModernTheme.px(14), ModernTheme.px(8), ModernTheme.px(14)));
        JLabel head = new JLabel("Zeitraum des Exports wählen:");
        head.setFont(head.getFont().deriveFont(java.awt.Font.BOLD));
        JLabel hint = new JLabel("<html><div style='width:" + ModernTheme.px(460) + "px'>" + DatevExportDialog.esc(what) + "</div></html>");
        for (javax.swing.JComponent c : new javax.swing.JComponent[]{head, chips, dates, hint}) {
            c.setAlignmentX(Component.LEFT_ALIGNMENT);
            body.add(c);
            body.add(javax.swing.Box.createVerticalStrut(ModernTheme.px(10)));
        }

        final vTimeframe[] chosen = {null};
        JButton cancel = new JButton("Abbrechen");
        cancel.addActionListener(e -> dialog.dispose());
        JButton next = new JButton("Weiter …");
        next.addActionListener(e -> {
            vTimeframe t = dates.getTime();
            if (t == null || t.getStart() == null || t.getEnd() == null || t.getStart().after(t.getEnd())) {
                JOptionPane.showMessageDialog(dialog, "Bitte einen gültigen Zeitraum wählen (Beginn vor Ende).", title,
                        JOptionPane.WARNING_MESSAGE);
                return;
            }
            chosen[0] = t;
            dialog.dispose();
        });
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, ModernTheme.px(8), ModernTheme.px(8)));
        buttons.add(cancel);
        buttons.add(next);

        JPanel all = new JPanel(new BorderLayout());
        all.add(body, BorderLayout.CENTER);
        all.add(buttons, BorderLayout.SOUTH);
        dialog.setContentPane(all);
        dialog.getRootPane().setDefaultButton(next);
        dialog.pack();
        dialog.setLocationRelativeTo(owner);
        dialog.setVisible(true);
        return chosen[0];
    }
}
