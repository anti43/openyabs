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
package org.openyabs.agentapi;

import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.util.ArrayList;
import java.util.List;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.ListSelectionModel;
import javax.swing.table.DefaultTableModel;
import mpv5.logging.Log;
import mpv5.plugin.api.ExtensionContext;
import mpv5.ui.dialogs.Popup;
import mpv5.usermanagement.MPSecurityManager;

/**
 * Displays the 3-day AI agent transaction journal with field-level diffs and
 * safe rollback for editable/open changes.
 */
final class AgentJournalDialog {

    private AgentJournalDialog() {
    }

    static void show(ExtensionContext yabs, AgentApiPlugin plugin) {
        if (!MPSecurityManager.checkAdminAccess()) {
            return;
        }
        JDialog d = new JDialog(Popup.owner(), yabs.tr("journal.title"), java.awt.Dialog.ModalityType.APPLICATION_MODAL);
        d.setDefaultCloseOperation(JDialog.DISPOSE_ON_CLOSE);

        DefaultTableModel model = new DefaultTableModel(
                new String[]{
                    yabs.tr("journal.col.time"),
                    yabs.tr("journal.col.user"),
                    yabs.tr("journal.col.action"),
                    yabs.tr("journal.col.target"),
                    yabs.tr("journal.col.status")
                }, 0) {
            @Override
            public boolean isCellEditable(int row, int column) {
                return false;
            }
        };
        JTable table = new JTable(model);
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.setAutoCreateRowSorter(false);

        JTextArea details = new JTextArea();
        details.setEditable(false);
        details.setLineWrap(true);
        details.setWrapStyleWord(true);

        JButton rollbackBtn = new JButton(yabs.tr("journal.rollback"));
        rollbackBtn.setEnabled(false);
        JButton refreshBtn = new JButton(yabs.tr("journal.refresh"));
        JButton closeBtn = new JButton(yabs.tr("journal.close"));

        List<AgentJournal.Entry> entries = new ArrayList<AgentJournal.Entry>();

        Runnable reload = () -> {
            entries.clear();
            model.setRowCount(0);
            entries.addAll(plugin.journal().listRecent());
            for (AgentJournal.Entry e : entries) {
                String target = e.targetType
                        + (e.documentType.isEmpty() ? "" : " (" + e.documentType + ")")
                        + (e.targetNumber.isEmpty() ? " #" + e.targetId : " " + e.targetNumber);
                String status;
                if (e.rolledBack) {
                    status = yabs.tr("journal.status.rolledBack");
                } else if (!e.rollbackable) {
                    status = yabs.tr("journal.status.manual");
                } else {
                    status = yabs.tr("journal.status.applied");
                }
                model.addRow(new Object[]{e.time, e.user, e.tool, target, status});
            }
            if (entries.isEmpty()) {
                details.setText(yabs.tr("journal.empty"));
                rollbackBtn.setEnabled(false);
            } else {
                table.setRowSelectionInterval(0, 0);
            }
        };

        table.getSelectionModel().addListSelectionListener(ev -> {
            if (ev.getValueIsAdjusting()) {
                return;
            }
            int row = table.getSelectedRow();
            if (row < 0 || row >= entries.size()) {
                details.setText("");
                rollbackBtn.setEnabled(false);
                return;
            }
            AgentJournal.Entry e = entries.get(row);
            details.setText(AgentJournal.formatDetails(e));
            details.setCaretPosition(0);
            rollbackBtn.setEnabled(!e.rolledBack && e.rollbackable);
        });

        rollbackBtn.addActionListener(ev -> {
            int row = table.getSelectedRow();
            if (row < 0 || row >= entries.size()) {
                return;
            }
            AgentJournal.Entry e = entries.get(row);
            if (!Popup.Y_N_dialog(yabs.tr("journal.rollback.ask", e.txId, e.tool, e.targetNumber), yabs.tr("journal.title"))) {
                return;
            }
            try {
                String msg = plugin.tools().rollback(e);
                yabs.notify(msg);
                reload.run();
            } catch (Exception ex) {
                Log.Debug(AgentJournalDialog.class, ex);
                yabs.error(ex.getMessage() != null ? ex.getMessage() : yabs.tr("journal.rollback.failed"));
            }
        });

        refreshBtn.addActionListener(ev -> reload.run());
        closeBtn.addActionListener(ev -> d.dispose());

        JScrollPane tableScroll = new JScrollPane(table);
        tableScroll.setPreferredSize(new Dimension(760, 220));
        JScrollPane detailScroll = new JScrollPane(details);
        detailScroll.setPreferredSize(new Dimension(760, 240));
        JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT, tableScroll, detailScroll);
        split.setResizeWeight(0.45);

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT));
        buttons.add(refreshBtn);
        buttons.add(rollbackBtn);
        buttons.add(closeBtn);

        JPanel root = new JPanel(new BorderLayout(8, 8));
        root.setBorder(BorderFactory.createEmptyBorder(12, 12, 8, 12));
        root.add(new JLabel(yabs.tr("journal.intro", AgentJournal.RETENTION_DAYS)), BorderLayout.NORTH);
        root.add(split, BorderLayout.CENTER);
        root.add(buttons, BorderLayout.SOUTH);

        d.setContentPane(root);
        d.pack();
        d.setLocationRelativeTo(d.getOwner());
        reload.run();
        d.setVisible(true);
    }
}
