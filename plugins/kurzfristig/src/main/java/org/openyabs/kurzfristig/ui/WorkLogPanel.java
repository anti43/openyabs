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
import java.awt.FlowLayout;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.ListSelectionModel;
import javax.swing.table.DefaultTableModel;
import org.openyabs.kurzfristig.calc.CheckResult;
import org.openyabs.kurzfristig.calc.Money;
import org.openyabs.kurzfristig.model.Contract;
import org.openyabs.kurzfristig.model.WorkLog;
import org.openyabs.kurzfristig.model.WorkLogStatus;
import org.openyabs.kurzfristig.service.ShortTermService;

/**
 * Time records of a contract in a month: add, change, delete
 * drafts, approve. Locked records are shown read-only.
 */
final class WorkLogPanel extends JPanel {

    private static final long serialVersionUID = 1L;

    private final ShortTermService svc;
    private final DefaultTableModel model = new DefaultTableModel(
            new Object[]{"Datum", "Beginn", "Ende", "Pause", "Netto (Std.)", "Satz", "Entgelt", "Status", "Notiz"}, 0) {
        private static final long serialVersionUID = 1L;

        @Override
        public boolean isCellEditable(int r, int c) {
            return false;
        }
    };
    private final JTable table = Tables.table(model);
    private final JPanel filters = new JPanel();
    private final JLabel totals = new JLabel(" ");
    private final List<WorkLog> logs = new ArrayList<>();
    private Contract contract;
    private int year;
    private int month;

    WorkLogPanel(ShortTermService svc) {
        super(new BorderLayout());
        this.svc = svc;
        setOpaque(false);
        table.setSelectionMode(ListSelectionModel.MULTIPLE_INTERVAL_SELECTION);
        Tables.right(table, 3, 4, 5, 6);
        Tables.state(table, 7);
        Tables.widths(table, 130, 70, 70, 70, 90, 80, 90, 120, 200);
        JButton add = new JButton("+ Tag erfassen");
        JButton edit = new JButton("Ändern …");
        JButton del = mpv5.ui.modern.Applets.danger(new JButton("Löschen"));
        JButton approve = new JButton("Alle Entwürfe freigeben");
        add.addActionListener(e -> edit(null));
        edit.addActionListener(e -> {
            int r = table.getSelectedRow();
            if (r >= 0) {
                edit(logs.get(r));
            }
        });
        Tables.onDoubleClick(table, () -> {
            if (table.getSelectedRow() >= 0) {
                edit(logs.get(table.getSelectedRow()));
            }
        });
        Tables.needsSelection(table, edit, del);
        del.addActionListener(e -> delete());
        approve.addActionListener(e -> approveAll());
        filters.setOpaque(false);
        filters.setLayout(new javax.swing.BoxLayout(filters, javax.swing.BoxLayout.LINE_AXIS));
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, mpv5.ui.modern.ModernTheme.px(6), 0));
        buttons.setOpaque(false);
        buttons.add(approve);
        buttons.add(edit);
        buttons.add(del);
        buttons.add(add);
        JPanel bar = new JPanel(new BorderLayout(mpv5.ui.modern.ModernTheme.px(12), 0));
        bar.setOpaque(false);
        bar.setBorder(javax.swing.BorderFactory.createEmptyBorder(0, 0, mpv5.ui.modern.ModernTheme.px(8), 0));
        bar.add(filters, BorderLayout.WEST);
        bar.add(buttons, BorderLayout.EAST);
        totals.setBorder(javax.swing.BorderFactory.createEmptyBorder(mpv5.ui.modern.ModernTheme.px(8), mpv5.ui.modern.ModernTheme.px(2), 0, 0));
        add(bar, BorderLayout.NORTH);
        add(Tables.card(table, "Keine Arbeitszeiten in diesem Monat",
                "Mit „+ Tag erfassen“ Datum, Beginn, Ende und Pause je Arbeitstag eintragen. Freigegebene Zeiten werden beim Festschreiben der Abrechnung übernommen.", null),
                BorderLayout.CENTER);
        add(totals, BorderLayout.SOUTH);
    }

    /**
     * Puts filters (month, contract …) left of the buttons
     */
    void filters(JComponent... items) {
        for (int i = 0; i < items.length; i++) {
            JComponent c = items[i];
            if (i > 0) {
                filters.add(javax.swing.Box.createHorizontalStrut(mpv5.ui.modern.ModernTheme.px(c instanceof JLabel ? 14 : 6)));
            }
            if (c instanceof JLabel) {
                c.setForeground(mpv5.ui.modern.ModernTheme.muted());
            } else {
                Ui.styled(c);
                c.setMaximumSize(c.getPreferredSize());
            }
            filters.add(c);
        }
    }

    void show(Contract c, int year, int month) {
        this.contract = c;
        this.year = year;
        this.month = month;
        reload();
    }

    List<WorkLog> logs() {
        return logs;
    }

    void reload() {
        model.setRowCount(0);
        logs.clear();
        if (contract == null) {
            totals.setText(" ");
            return;
        }
        try {
            logs.addAll(svc.repo().listWorkLogsOfPeriod(contract.id, year, month));
        } catch (Exception e) {
            Ui.error(this, e);
        }
        BigDecimal h = BigDecimal.ZERO;
        BigDecimal g = BigDecimal.ZERO;
        long drafts = 0;
        for (WorkLog w : logs) {
            model.addRow(new Object[]{Ui.date(w.workDate) + " " + w.workDate.getDayOfWeek().getDisplayName(java.time.format.TextStyle.SHORT, java.util.Locale.GERMANY),
                Ui.TIME.format(w.startTime), Ui.TIME.format(w.endTime), w.breakMinutes + " min", Money.de(w.netHours),
                Money.de(w.hourlyRateApplied), Money.de(w.grossDayWage), w.status.label(), w.note});
            h = h.add(w.netHours);
            g = g.add(w.grossDayWage);
            if (w.status == WorkLogStatus.DRAFT) {
                drafts++;
            }
        }
        totals.setText(logs.isEmpty() ? " " : "<html><b>" + logs.stream().map(x -> x.workDate).distinct().count() + " Arbeitstage · " + Money.de(h) + " Std. · "
                + Money.de(g) + " EUR</b>" + (drafts > 0 ? " &nbsp; <span style='color:#b45309'>" + drafts + " Entwürfe noch nicht freigegeben</span>" : "") + "</html>");
    }

    private void edit(WorkLog existing) {
        if (contract == null) {
            return;
        }
        if (existing != null && existing.status == WorkLogStatus.LOCKED) {
            Ui.info(this, "Diese Arbeitszeit ist festgeschrieben (GoBD) und kann nicht mehr geändert werden.");
            return;
        }
        WorkLog w = existing == null ? new WorkLog() : existing;
        LocalDate first = LocalDate.of(year, month, 1);
        JTextField date = Ui.field(Ui.date(existing == null ? (contract.covers(LocalDate.now()) && LocalDate.now().getMonthValue() == month ? LocalDate.now() : first) : w.workDate), 10);
        JTextField start = Ui.field(existing == null ? "08:00" : Ui.TIME.format(w.startTime), 5);
        JTextField end = Ui.field(existing == null ? "16:30" : Ui.TIME.format(w.endTime), 5);
        JTextField pause = Ui.field(existing == null ? "30" : String.valueOf(w.breakMinutes), 4);
        JTextField rate = Ui.field(Ui.num(existing == null ? contract.agreedHourlyWage : w.hourlyRateApplied), 6);
        JTextField note = Ui.field(existing == null ? "" : w.note, 20);
        Ui.Form f = new Ui.Form().row("Datum", Ui.placeholder(date, "TT.MM.JJJJ"), "Beginn", Ui.placeholder(start, "HH:MM"), "Ende", Ui.placeholder(end, "HH:MM"))
                .row("Pause (Minuten)", pause, "Stundensatz (EUR)", rate).row("Notiz", note);
        while (JOptionPane.showConfirmDialog(this, f, existing == null ? "Arbeitszeit erfassen" : "Arbeitszeit ändern",
                JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE) == JOptionPane.OK_OPTION) {
            try {
                w.contractId = contract.id;
                w.employeeId = contract.employeeId;
                w.workDate = Ui.parseDate(date.getText(), "Datum");
                if (w.workDate == null || w.workDate.getYear() != year || w.workDate.getMonthValue() != month) {
                    throw new IllegalArgumentException("Das Datum muss im Monat " + String.format("%02d/%d", month, year) + " liegen.");
                }
                w.startTime = Ui.parseTime(start.getText(), "Beginn");
                w.endTime = Ui.parseTime(end.getText(), "Ende");
                w.breakMinutes = Ui.parseInt(pause.getText(), "Pause");
                w.hourlyRateApplied = Ui.parseMoney(rate.getText(), "Stundensatz");
                w.note = note.getText().trim();
                if (w.status == WorkLogStatus.APPROVED) {
                    w.status = WorkLogStatus.DRAFT; //changed: approve again
                }
                CheckResult r = svc.saveWorkLog(w);
                if (r.hasErrors()) {
                    Ui.info(this, "Nicht gespeichert:\n" + r.errors().get(0).message());
                    continue;
                }
                if (r.hasWarnings()) {
                    Ui.info(this, "Gespeichert mit Hinweisen:\n" + r.asText());
                }
                break;
            } catch (Exception ex) {
                Ui.error(this, ex);
            }
        }
        reload();
    }

    private void delete() {
        int[] rows = table.getSelectedRows();
        if (rows.length == 0 || !Ui.confirm(this, rows.length + " Arbeitszeit(en) löschen? Nur Entwürfe können gelöscht werden.")) {
            return;
        }
        for (int r : rows) {
            try {
                svc.repo().deleteWorkLog(logs.get(r).id);
            } catch (Exception ex) {
                Ui.error(this, ex);
                break;
            }
        }
        reload();
    }

    void approveAll() {
        List<Long> ids = logs.stream().filter(w -> w.status == WorkLogStatus.DRAFT).map(w -> w.id).toList();
        if (ids.isEmpty()) {
            return;
        }
        try {
            svc.repo().approveWorkLogs(ids);
        } catch (Exception ex) {
            Ui.error(this, ex);
        }
        reload();
    }
}
