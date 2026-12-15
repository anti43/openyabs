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
import javax.swing.Box;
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
 * The Euro-Compliance &amp; GoBD overview dashboard: title and actions, KPI tiles
 * (finalized, sealed inventory, unprotected, retention policy, last seal),
 * read-only Z1 auditor view, verification/SAF-T export card, and standards card.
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
    private final Tile locked;
    private final Tile sealed;
    private final Tile open;
    private final Tile policy;
    private final Tile lastSeal;
    private final JButton finalizeSettledBtn;
    private final Card auditorCard;
    private final JPanel auditorHost = new JPanel(new BorderLayout());
    private final JLabel standardsLabel = new JLabel();

    Overview(Gobd g, Pages pages, Actions actions) {
        this.g = g;
        this.pages = pages;
        this.actions = actions;
        this.locked = new Tile(g.tr("overview.kpi.finalized"), GREEN);
        this.sealed = new Tile(g.tr("overview.kpi.sealed"), null);
        this.open = new Tile(g.tr("overview.kpi.open"), AMBER);
        this.policy = new Tile(g.tr("overview.kpi.retentionPolicy"), null);
        this.lastSeal = new Tile(g.tr("overview.kpi.lastSeal"), null);
        this.finalizeSettledBtn = new JButton(g.tr("overview.finalizePaid"));
        this.auditorCard = new Card(g.tr("overview.auditorCardTitle"));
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
        JLabel title = new JLabel(g.tr("overview.title"));
        title.setFont(ModernTheme.font(9, Font.BOLD));
        dateLabel.setForeground(ModernTheme.muted());
        JPanel left = new JPanel();
        left.setOpaque(false);
        left.setLayout(new BoxLayout(left, BoxLayout.PAGE_AXIS));
        left.add(title);
        left.add(dateLabel);

        PrimaryButton seal = new PrimaryButton(g.tr("overview.sealBtn"), null);
        seal.setToolTipText(g.tr("overview.sealTip"));
        seal.addActionListener(e -> {
            seal.setEnabled(false);
            g.yabs.background(() -> {
                try {
                    return g.inventory.seal("MANUAL");
                } catch (Exception ex) {
                    g.yabs.ui(() -> seal.setEnabled(true));
                    throw new IllegalStateException(g.tr("error.sealFailed", ex.getMessage()), ex);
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
        finalizeSettledBtn.setToolTipText(g.tr("overview.finalizePaidTip"));
        finalizeSettledBtn.addActionListener(e -> {
            long pending = g.countUnfinalizedSettledInvoices();
            if (pending <= 0) {
                refresh();
                return;
            }
            int ok = JOptionPane.showConfirmDialog(root,
                    g.tr("overview.finalizePaidPrompt", pending),
                    g.tr("overview.finalizePaidTitle"), JOptionPane.YES_NO_OPTION);
            if (ok != JOptionPane.YES_OPTION) {
                return;
            }
            finalizeSettledBtn.setEnabled(false);
            g.yabs.background(() -> {
                try {
                    return g.finalizeUnfinalizedSettledInvoices();
                } catch (Exception ex) {
                    g.yabs.ui(() -> finalizeSettledBtn.setEnabled(true));
                    throw new IllegalStateException(g.tr("error.finalizeFailed", ex.getMessage()), ex);
                }
            }, res -> {
                refresh();
                g.popup(res.summary());
            });
        });
        JButton reload = new JButton(g.tr("overview.refresh"));
        reload.addActionListener(e -> refresh());
        JButton settings = new JButton(g.tr("overview.settingsBtn"));
        settings.setToolTipText(g.tr("overview.settingsTip"));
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
        tiles.add(policy);
        tiles.add(lastSeal);

        JPanel p = new JPanel(new BorderLayout(0, ModernTheme.px(12)));
        p.setOpaque(false);
        p.add(top, BorderLayout.NORTH);
        p.add(tiles, BorderLayout.CENTER);
        return p;
    }

    /**
     * Checks, exports, and implemented compliance standards card in the sidebar.
     */
    private JComponent checks() {
        JPanel east = new JPanel();
        east.setOpaque(false);
        east.setLayout(new BoxLayout(east, BoxLayout.Y_AXIS));

        Card c = new Card(g.tr("overview.checksCardTitle"));
        c.addFull(action(g.tr("overview.checkNow"), g.tr("overview.checkNow.desc"), actions.checkArchive));
        c.addFull(action(g.tr("overview.checkReceipts"), g.tr("overview.checkReceipts.desc"), actions.checkReceipts));
        c.addFull(action(g.tr("overview.exportAuditor"), g.tr("overview.exportAuditor.desc"), actions.exportZ3));
        c.setAlignmentX(JComponent.LEFT_ALIGNMENT);

        standardsLabel.setFont(ModernTheme.font(-1, Font.PLAIN));
        standardsLabel.setForeground(ModernTheme.muted());
        Card stdCard = new Card(g.tr("overview.standards.title"));
        stdCard.addFull(standardsLabel);
        stdCard.setAlignmentX(JComponent.LEFT_ALIGNMENT);

        east.add(c);
        east.add(Box.createVerticalStrut(ModernTheme.px(10)));
        east.add(stdCard);
        east.setPreferredSize(new Dimension(ModernTheme.px(290), east.getPreferredSize().height));
        return east;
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
        dateLabel.setText(g.tr("overview.subtitle", new SimpleDateFormat("dd.MM.yyyy HH:mm").format(new Date())));
        String types = Gobd.ITEM_TYPES.stream().map(String::valueOf).collect(Collectors.joining(", "));
        long all = count("SELECT COUNT(*) FROM items WHERE COALESCE(invisible, 0) = 0 AND inttype IN (" + types + ")");
        long l = count("SELECT COUNT(*) FROM gobd_document_lock");
        long s = count("SELECT COUNT(*) FROM gobd_seal_state s WHERE s.entity_type = 'INVOICE' AND s.sealed_in IS NOT NULL"
                + " AND NOT EXISTS (SELECT 1 FROM gobd_document_lock l WHERE l.document_id = s.entity_id)");
        long o = Math.max(0, all - l - s);
        locked.setToolTipText(g.tr("views.banner.lockedDetails", g.euroFormat().settingValue(), "SHA-256"));
        sealed.setToolTipText(g.tr("overview.sealTip"));
        open.setToolTipText(g.tr("overview.kpi.openSome"));
        locked.set(String.valueOf(l), g.tr("overview.kpi.finalizedOf", all));
        sealed.set(String.valueOf(s), g.tr("overview.kpi.sealedDetail"));
        open.set(String.valueOf(o), o == 0 ? g.tr("overview.kpi.openZero") : g.tr("overview.kpi.openSome"));
        open.color(o == 0 ? GREEN : AMBER);
        int yrs = g.retentionYears();
        policy.set(g.tr("overview.kpi.retentionValue", g.countryCode(), yrs),
                g.tr("overview.kpi.euroFormat", g.euroFormat().settingValue()));
        standardsLabel.setText(g.tr("overview.standards.body", yrs));

        long pendingFinalize = g.countUnfinalizedSettledInvoices();
        finalizeSettledBtn.setText(pendingFinalize > 0
                ? g.tr("overview.finalizePaidCount", pendingFinalize)
                : g.tr("overview.finalizePaid"));
        finalizeSettledBtn.setEnabled(pendingFinalize > 0);
        Object[][] last = g.rows("SELECT chain_seq, sealed_at, reason, records, new_records, changed_records, deleted_records"
                + " FROM gobd_seal ORDER BY chain_seq DESC");
        if (last == null || last.length == 0) {
            lastSeal.set("–", g.tr("overview.kpi.noSeal"));
            lastSeal.color(AMBER);
        } else {
            Object[] r = last[0];
            long changes = num(r[5]) + num(r[6]);
            String at = GobdUtil.fmtTimestamp(r[1]);
            String changedStr = changes > 0 ? g.tr("overview.kpi.sealChanged", changes) : "";
            lastSeal.set(day(at), g.tr("overview.kpi.sealDetail", str(r[0]), reason(str(r[2])), num(r[3]), changedStr));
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

    private String reason(String r) {
        switch (r.trim()) {
            case "MANUAL":
                return g.tr("overview.sealReason.manual");
            case "FIRST_ACTIVATION":
                return g.tr("overview.sealReason.first");
            case "START":
                return g.tr("overview.sealReason.start");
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
