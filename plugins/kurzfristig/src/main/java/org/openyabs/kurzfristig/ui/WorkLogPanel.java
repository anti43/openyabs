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
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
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
 * Time records of a contract in a month (§ 17 MiLoG): add, change, delete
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
    private final JTable table = new JTable(model);
    private final JLabel totals = new JLabel(" ");
    private final List<WorkLog> logs = new ArrayList<>();
    private Contract contract;
    private int year;
    private int month;

    WorkLogPanel(ShortTermService svc) {
        super(new BorderLayout(0, 6));
        this.svc = svc;
        table.setSelectionMode(ListSelectionModel.MULTIPLE_INTERVAL_SELECTION);
        table.setAutoCreateRowSorter(false);
        JButton add = new JButton("Tag erfassen …");
        JButton edit = new JButton("Ändern …");
        JButton del = new JButton("Löschen");
        JButton approve = new JButton("Alle Entwürfe freigeben");
        add.addActionListener(e -> edit(null));
        edit.addActionListener(e -> {
            int r = table.getSelectedRow();
            if (r >= 0) {
                edit(logs.get(r));
            }
        });
        table.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override
            public void mouseClicked(java.awt.event.MouseEvent e) {
                if (e.getClickCount() == 2 && table.getSelectedRow() >= 0) {
                    edit(logs.get(table.getSelectedRow()));
                }
            }
        });
        del.addActionListener(e -> delete());
        approve.addActionListener(e -> approveAll());
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.LEFT));
        buttons.add(add);
        buttons.add(edit);
        buttons.add(del);
        buttons.add(approve);
        add(buttons, BorderLayout.NORTH);
        add(new JScrollPane(table), BorderLayout.CENTER);
        add(totals, BorderLayout.SOUTH);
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
            totals.setText("Kein Vertrag gewählt.");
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
        totals.setText("<html><b>" + logs.stream().map(x -> x.workDate).distinct().count() + " Arbeitstage, " + Money.de(h) + " Std., "
                + Money.de(g) + " EUR</b>" + (drafts > 0 ? " – <span style='color:#b45309'>" + drafts + " Entwürfe noch nicht freigegeben</span>" : "") + "</html>");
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
        Ui.Form f = new Ui.Form().row("Datum", date).row("Beginn (HH:MM)", start).row("Ende (HH:MM)", end).row("Pause (Minuten)", pause)
                .row("Stundensatz (EUR)", rate).row("Notiz", note);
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
