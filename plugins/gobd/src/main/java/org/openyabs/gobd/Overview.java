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
package org.openyabs.gobd;

import static org.openyabs.gobd.GobdUtil.str;

import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.util.stream.Collectors;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import mpv5.ui.modern.ModernTheme;

/**
 * The GoBD overview (Plugins › GoBD: 3. Übersicht): the state of the
 * protection (finalized documents, sealed inventory, the last seal), sealing
 * the inventory, the checks and exports, and below the Z1 auditor view
 * (with the audit log as text file).
 */
final class Overview {

    /**
     * The actions of the overview (they run as the former menu commands)
     */
    static final class Actions {

        Runnable checkArchive;
        Runnable checkReceipts;
        Runnable exportZ3;
        Runnable openSettings;
    }

    private final Gobd g;
    private final Pages pages;
    private final Actions actions;
    private final JPanel root = new JPanel(new BorderLayout(0, 8));
    private final JPanel facts = new JPanel(new GridBagLayout());
    private JComponent auditor;

    Overview(Gobd g, Pages pages, Actions actions) {
        this.g = g;
        this.pages = pages;
        this.actions = actions;
    }

    /**
     * @return the overview
     */
    JComponent build() {
        root.setBorder(BorderFactory.createEmptyBorder(12, 12, 8, 12));
        JPanel head = new JPanel(new BorderLayout(0, 8));
        JLabel title = new JLabel("GoBD-Übersicht");
        title.setFont(ModernTheme.font(5, Font.BOLD));
        head.add(title, BorderLayout.NORTH);
        head.add(facts, BorderLayout.CENTER);

        JButton seal = new mpv5.ui.modern.PrimaryButton("Bestandsrechnungen jetzt versiegeln", null);
        seal.setToolTipText("Versiegelt alle steuerrelevanten Datensätze, die noch nicht festgeschrieben sind – Rechnungen aus der Zeit"
                + " vor dem Plugin, Einnahmen, Ausgaben, Belege (Hash je Datensatz, Hash-Kette der Versiegelungen) – und meldet,"
                + " was ohne das Plugin geändert wurde.");
        seal.addActionListener(e -> {
            seal.setEnabled(false);
            g.yabs.background(() -> {
                try {
                    return g.inventory.seal("MANUAL");
                } catch (Exception ex) {
                    throw new IllegalStateException("GoBD-Bestandsversiegelung fehlgeschlagen: " + ex.getMessage(), ex);
                }
            }, r -> {
                seal.setEnabled(true);
                refresh();
                if (r.suspicious()) {
                    g.error(r.message());
                } else {
                    g.popup(r.message());
                }
            });
        });
        //first the seal, then the checks and exports (two rows: the tab may be narrow)
        JPanel sealRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        sealRow.add(seal);
        sealRow.add(button("Aktualisieren", "Zahlen und Prüferansicht neu laden", this::refresh));
        sealRow.add(button("Einstellungen …", "GoBD-Setup: automatisches Festschreiben, Archivordner", actions.openSettings));
        JPanel tools = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        tools.add(new JLabel("Prüfungen & Export:"));
        tools.add(button("Archiv-Integrität prüfen", "Prüft alle archivierten Belege, die Hash-Ketten und die Versiegelungen",
                actions.checkArchive));
        tools.add(button("Eingangsbelege prüfen", "Prüft die archivierten Eingangs- und Einnahmenbelege gegen die Datenbank und die"
                + " SHA256SUMS-Dateien", actions.checkReceipts));
        tools.add(button("Betriebsprüfer-Export (Z3)", "IDEA-kompatibles Z3-Prüferpaket eines Jahres (index.xml, DTD, CSVs und"
                + " Originalbelege)", actions.exportZ3));
        //the audit log as text: in the auditor view below
        JPanel buttons = new JPanel(new java.awt.GridLayout(2, 1, 0, 6));
        buttons.add(sealRow);
        buttons.add(tools);
        head.add(buttons, BorderLayout.SOUTH);
        root.add(head, BorderLayout.NORTH);
        refresh();
        return root;
    }

    private static JButton button(String text, String tip, Runnable action) {
        JButton b = ModernTheme.actionButton(new JButton(text), null);
        b.setToolTipText(tip);
        b.setEnabled(action != null);
        if (action != null) {
            b.addActionListener(e -> action.run());
        }
        return b;
    }

    /**
     * The numbers and the auditor view again
     */
    void refresh() {
        facts.removeAll();
        String types = Gobd.ITEM_TYPES.stream().map(String::valueOf).collect(Collectors.joining(", "));
        long all = count("SELECT COUNT(*) FROM items WHERE COALESCE(invisible, 0) = 0 AND inttype IN (" + types + ")");
        long locked = count("SELECT COUNT(*) FROM gobd_document_lock");
        long sealed = count("SELECT COUNT(*) FROM gobd_seal_state s WHERE s.entity_type = 'INVOICE' AND s.sealed_in IS NOT NULL"
                + " AND NOT EXISTS (SELECT 1 FROM gobd_document_lock l WHERE l.document_id = s.entity_id)");
        long open = Math.max(0, all - locked - sealed);
        int row = 0;
        fact(row++, "Ausgangsbelege:", all + " Rechnungen, Gutschriften, Anzahlungs- und Abschlagsrechnungen");
        fact(row++, "Festgeschrieben:", locked + " (mit Originaldatei im Archiv und SHA-256-Hash-Kette)");
        fact(row++, "Bestand versiegelt:", sealed + " Rechnungen ohne Festschreibung, z. B. aus der Zeit vor dem Plugin (Hash je Datensatz)");
        fact(row++, "Weder noch:", open + (open == 0 ? "" : " – Entwürfe, noch nicht exportierte oder seit der letzten Versiegelung"
                + " ohne Plugin angelegte Rechnungen; mit „Bestandsrechnungen jetzt versiegeln“ sichern oder festschreiben"));
        Object[][] last = g.rows("SELECT chain_seq, sealed_at, reason, records, new_records, changed_records, deleted_records"
                + " FROM gobd_seal ORDER BY chain_seq DESC");
        if (last == null || last.length == 0) {
            fact(row++, "Letzte Versiegelung:", "noch keine");
        } else {
            Object[] s = last[0];
            String changes = num(s[5]) + num(s[6]) > 0
                    ? "; ohne Plugin geändert: " + num(s[5]) + ", gelöscht: " + num(s[6]) + " (siehe Audit-Log)" : "";
            fact(row++, "Letzte Versiegelung:", "#" + str(s[0]) + " am " + GobdUtil.fmtTimestamp(s[1]) + " (" + reason(str(s[2])) + "): "
                    + num(s[3]) + " Datensätze, " + num(s[4]) + " neu versiegelt" + changes);
        }
        facts.revalidate();
        facts.repaint();
        if (auditor != null) {
            root.remove(auditor);
        }
        auditor = pages.auditorView();
        root.add(auditor, BorderLayout.CENTER);
        root.revalidate();
        root.repaint();
    }

    private static String reason(String r) {
        switch (r.trim()) {
            case "MANUAL":
                return "von Hand";
            case "FIRST_ACTIVATION":
                return "erste Aktivierung";
            case "START":
                return "beim Start";
            default:
                return r.trim();
        }
    }

    private void fact(int row, String label, String value) {
        GridBagConstraints c = new GridBagConstraints();
        c.gridy = row;
        c.anchor = GridBagConstraints.NORTHWEST;
        c.insets = new Insets(1, 0, 1, 12);
        JLabel l = new JLabel(label);
        l.setFont(l.getFont().deriveFont(Font.BOLD));
        c.gridx = 0;
        facts.add(l, c);
        c.gridx = 1;
        c.weightx = 1;
        c.fill = GridBagConstraints.HORIZONTAL;
        facts.add(new JLabel(value), c);
    }

    private long count(String sql) {
        try {
            Object[][] r = g.rows(sql);
            return r == null || r.length == 0 ? 0 : num(r[0][0]);
        } catch (RuntimeException e) {
            mpv5.logging.Log.Debug(Overview.class, e.getMessage());
            return 0;
        }
    }

    private static long num(Object o) {
        try {
            return o == null ? 0 : Long.parseLong(str(o).trim());
        } catch (NumberFormatException e) {
            return 0;
        }
    }
}
