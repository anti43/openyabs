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
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GridLayout;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.stream.Collectors;
import javax.swing.BorderFactory;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import mpv5.ui.modern.Card;
import mpv5.ui.modern.ModernTheme;
import mpv5.ui.modern.PrimaryButton;

/**
 * The GoBD overview (Plugins › GoBD: Übersicht), laid out as the desk of
 * YaBS: title and actions, tiles with the state of the protection
 * (finalized, sealed inventory, unprotected, last seal), the read-only Z1
 * auditor view and a card with the checks and the Z3 export.
 */
final class Overview {

    /**
     * The actions of the overview
     */
    static final class Actions {

        Runnable checkArchive;
        Runnable checkReceipts;
        Runnable exportZ3;
        Runnable openSettings;
    }

    private static final Color GREEN = new Color(22, 140, 64);
    private static final Color AMBER = new Color(180, 120, 0);
    private static final Color RED = new Color(185, 28, 28);

    private final Gobd g;
    private final Pages pages;
    private final Actions actions;
    private final JPanel root = new JPanel(new BorderLayout(ModernTheme.px(12), ModernTheme.px(12)));
    private final JLabel dateLabel = new JLabel(" ");
    private final Tile locked = new Tile("Festgeschrieben", GREEN);
    private final Tile sealed = new Tile("Bestand versiegelt", null);
    private final Tile open = new Tile("Ungesichert", AMBER);
    private final Tile lastSeal = new Tile("Letzte Versiegelung", null);
    private final JButton finalizeSettledBtn = new JButton("Altbelege festschreiben");
    private final Card auditorCard = new Card("Prüferansicht (Z1, nur lesend)");
    private final JPanel auditorHost = new JPanel(new BorderLayout());

    Overview(Gobd g, Pages pages, Actions actions) {
        this.g = g;
        this.pages = pages;
        this.actions = actions;
    }

    /**
     * @return the overview
     */
    JComponent build() {
        root.setBackground(ModernTheme.background());
        root.setBorder(ModernTheme.padding(12, 14));
        auditorHost.setOpaque(false);
        auditorCard.addFull(auditorHost, 1);
        root.add(header(), BorderLayout.NORTH);
        root.add(auditorCard, BorderLayout.CENTER);
        root.add(checks(), BorderLayout.EAST);
        refresh();
        return root;
    }

    private JComponent header() {
        JLabel title = new JLabel("GoBD");
        title.setFont(ModernTheme.font(9, Font.BOLD));
        dateLabel.setForeground(ModernTheme.muted());
        JPanel left = new JPanel();
        left.setOpaque(false);
        left.setLayout(new BoxLayout(left, BoxLayout.PAGE_AXIS));
        left.add(title);
        left.add(dateLabel);

        PrimaryButton seal = new PrimaryButton("Bestand versiegeln", null);
        seal.setToolTipText("<html>Versiegelt alle steuerrelevanten Datensätze, die nicht festgeschrieben sind – Rechnungen aus der Zeit"
                + " vor dem Plugin,<br>Einnahmen, Ausgaben, Belege (Hash je Datensatz, Hash-Kette der Versiegelungen) – und meldet,"
                + " was ohne das Plugin geändert wurde.</html>");
        seal.addActionListener(e -> {
            seal.setEnabled(false);
            g.yabs.background(() -> {
                try {
                    return g.inventory.seal("MANUAL");
                } catch (Exception ex) {
                    g.yabs.ui(() -> seal.setEnabled(true));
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
        finalizeSettledBtn.setToolTipText("Schreibt alle bezahlten und abgeschlossenen Ausgangsbelege ohne GoBD-Festschreibung nachträglich fest (inkl. Archivierung & Hash-Kette).");
        finalizeSettledBtn.addActionListener(e -> {
            long pending = g.countUnfinalizedSettledInvoices();
            if (pending <= 0) {
                refresh();
                return;
            }
            int ok = JOptionPane.showConfirmDialog(root,
                    "Es wurden " + pending + " bezahlte/abgeschlossene Ausgangsbelege ohne GoBD-Festschreibung gefunden.\n"
                    + "Sollen diese jetzt nach GoBD festgeschrieben und archiviert werden?\n"
                    + "(Belege mit fehlenden Pflichtangaben werden übersprungen und am Ende aufgelistet.)",
                    "Altbelege festschreiben", JOptionPane.YES_NO_OPTION);
            if (ok != JOptionPane.YES_OPTION) {
                return;
            }
            finalizeSettledBtn.setEnabled(false);
            g.yabs.background(() -> {
                try {
                    return g.finalizeUnfinalizedSettledInvoices();
                } catch (Exception ex) {
                    g.yabs.ui(() -> finalizeSettledBtn.setEnabled(true));
                    throw new IllegalStateException("GoBD-Nachfestschreibung fehlgeschlagen: " + ex.getMessage(), ex);
                }
            }, res -> {
                refresh();
                g.popup(res.summary());
            });
        });
        JButton reload = new JButton("Aktualisieren");
        reload.addActionListener(e -> refresh());
        JButton settings = new JButton("Einstellungen");
        settings.setToolTipText("Automatisches Festschreiben beim Export, Archivordner");
        settings.setEnabled(actions.openSettings != null);
        settings.addActionListener(e -> actions.openSettings.run());
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, ModernTheme.px(6), 0));
        buttons.setOpaque(false);
        buttons.add(seal);
        buttons.add(finalizeSettledBtn);
        buttons.add(reload);
        buttons.add(settings);

        JPanel top = new JPanel(new BorderLayout());
        top.setOpaque(false);
        top.add(left, BorderLayout.WEST);
        top.add(buttons, BorderLayout.EAST);

        JPanel tiles = new JPanel(new GridLayout(1, 0, ModernTheme.px(10), 0));
        tiles.setOpaque(false);
        tiles.add(locked);
        tiles.add(sealed);
        tiles.add(open);
        tiles.add(lastSeal);

        JPanel p = new JPanel(new BorderLayout(0, ModernTheme.px(12)));
        p.setOpaque(false);
        p.add(top, BorderLayout.NORTH);
        p.add(tiles, BorderLayout.CENTER);
        return p;
    }

    /**
     * The checks and the export, each with what it does
     */
    private JComponent checks() {
        Card c = new Card("Prüfungen & Export");
        c.addFull(action("Archiv-Integrität prüfen", "Archivdateien, Hash-Ketten der Rechnungen, Einnahmen, Versiegelungen und"
                + " des Audit-Logs", actions.checkArchive));
        c.addFull(action("Eingangsbelege prüfen", "Belege zu Ausgaben und Einnahmen gegen Datenbank, Hash-Kette und SHA256SUMS",
                actions.checkReceipts));
        c.addFull(action("Betriebsprüfer-Export (Z3)", "IDEA-Paket eines Jahres: index.xml, DTD, CSVs und Originalbelege",
                actions.exportZ3));
        c.setPreferredSize(new Dimension(ModernTheme.px(270), c.getPreferredSize().height));
        return c;
    }

    private static JComponent action(String text, String what, Runnable run) {
        JButton b = new JButton(text);
        b.setEnabled(run != null);
        if (run != null) {
            b.addActionListener(e -> run.run());
        }
        b.setHorizontalAlignment(JButton.LEFT);
        JLabel l = new JLabel("<html>" + what + "</html>");
        l.setForeground(ModernTheme.muted());
        l.setFont(ModernTheme.font(-1, Font.PLAIN));
        JPanel p = new JPanel(new BorderLayout(0, ModernTheme.px(3)));
        p.setOpaque(false);
        p.setBorder(BorderFactory.createEmptyBorder(0, 0, ModernTheme.px(10), 0));
        p.add(b, BorderLayout.NORTH);
        p.add(l, BorderLayout.CENTER);
        return p;
    }

    /**
     * The numbers and the auditor view again
     */
    void refresh() {
        dateLabel.setText("Revisionssichere Buchführung · Stand " + new SimpleDateFormat("dd.MM.yyyy HH:mm").format(new Date()));
        String types = Gobd.ITEM_TYPES.stream().map(String::valueOf).collect(Collectors.joining(", "));
        long all = count("SELECT COUNT(*) FROM items WHERE COALESCE(invisible, 0) = 0 AND inttype IN (" + types + ")");
        long l = count("SELECT COUNT(*) FROM gobd_document_lock");
        long s = count("SELECT COUNT(*) FROM gobd_seal_state s WHERE s.entity_type = 'INVOICE' AND s.sealed_in IS NOT NULL"
                + " AND NOT EXISTS (SELECT 1 FROM gobd_document_lock l WHERE l.document_id = s.entity_id)");
        long o = Math.max(0, all - l - s);
        locked.setToolTipText("Festgeschrieben: unveränderbar, mit Originaldatei im Archiv und SHA-256-Hash-Kette");
        sealed.setToolTipText("Rechnungen ohne Festschreibung, z. B. aus der Zeit vor dem Plugin: mit Hash je Datensatz versiegelt");
        open.setToolTipText("Weder festgeschrieben noch versiegelt: Entwürfe, noch nicht exportierte oder ohne Plugin angelegte Rechnungen."
                + " Mit „Bestand versiegeln“ sichern oder festschreiben.");
        locked.set(String.valueOf(l), "von " + all + " Ausgangsbelegen");
        sealed.set(String.valueOf(s), "Altbestand ohne Festschreibung");
        open.set(String.valueOf(o), o == 0 ? "alle Ausgangsbelege gesichert" : "Entwürfe oder neu");
        open.color(o == 0 ? GREEN : AMBER);
        long pendingFinalize = g.countUnfinalizedSettledInvoices();
        finalizeSettledBtn.setText(pendingFinalize > 0
                ? "Altbelege festschreiben (" + pendingFinalize + ")"
                : "Altbelege festschreiben");
        finalizeSettledBtn.setEnabled(pendingFinalize > 0);
        Object[][] last = g.rows("SELECT chain_seq, sealed_at, reason, records, new_records, changed_records, deleted_records"
                + " FROM gobd_seal ORDER BY chain_seq DESC");
        if (last == null || last.length == 0) {
            lastSeal.set("–", "noch keine Versiegelung");
            lastSeal.color(AMBER);
        } else {
            Object[] r = last[0];
            long changes = num(r[5]) + num(r[6]);
            String at = GobdUtil.fmtTimestamp(r[1]);
            lastSeal.set(day(at), "#" + str(r[0]) + " " + reason(str(r[2])) + " · " + num(r[3]) + " Datensätze"
                    + (changes > 0 ? " · " + changes + " ohne Plugin geändert/gelöscht" : ""));
            lastSeal.color(changes > 0 ? RED : null);
        }
        auditorHost.removeAll();
        auditorHost.add(pages.auditorView(), BorderLayout.CENTER);
        root.revalidate();
        root.repaint();
    }

    /**
     * @param ts yyyy-MM-dd ...
     * @return dd.MM.yyyy
     */
    private static String day(String ts) {
        if (ts.length() >= 10 && ts.charAt(4) == '-' && ts.charAt(7) == '-') {
            return ts.substring(8, 10) + "." + ts.substring(5, 7) + "." + ts.substring(0, 4);
        }
        return ts;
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

    /**
     * A tile as on the desk: title, value, detail, a coloured bar at the
     * left
     */
    private static final class Tile extends JPanel {

        private static final long serialVersionUID = 1L;
        private final JLabel value = new JLabel("–");
        private final JLabel detail = new JLabel(" ");

        Tile(String title, Color color) {
            super(new BorderLayout(0, ModernTheme.px(2)));
            setBackground(ModernTheme.cardBackground());
            JLabel t = new JLabel(title);
            t.setForeground(ModernTheme.muted());
            t.setFont(ModernTheme.font(-1, Font.BOLD));
            value.setFont(ModernTheme.font(8, Font.BOLD));
            detail.setForeground(ModernTheme.muted());
            add(t, BorderLayout.NORTH);
            add(value, BorderLayout.CENTER);
            add(detail, BorderLayout.SOUTH);
            color(color);
        }

        void color(Color color) {
            setBorder(BorderFactory.createCompoundBorder(
                    BorderFactory.createMatteBorder(0, ModernTheme.px(4), 0, 0, color == null ? ModernTheme.accent() : color),
                    BorderFactory.createCompoundBorder(BorderFactory.createMatteBorder(1, 0, 1, 1, ModernTheme.border()),
                            ModernTheme.padding(8, 12))));
            value.setForeground(color == null ? ModernTheme.foreground() : color);
        }

        void set(String v, String d) {
            value.setText(v);
            detail.setText(d);
            detail.setToolTipText(d);
        }
    }
}
