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
package org.openyabs.handwerk;

import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Cursor;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.GridLayout;
import java.awt.Insets;
import java.awt.event.HierarchyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.lang.ref.WeakReference;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import javax.swing.BorderFactory;
import javax.swing.ButtonGroup;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.RowFilter;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.DefaultTableModel;
import javax.swing.table.TableRowSorter;
import mpv5.db.common.Context;
import mpv5.db.common.DatabaseObject;
import mpv5.db.objects.Item;
import mpv5.globals.Constants;
import mpv5.logging.Log;
import mpv5.plugin.api.ExtensionContext;
import mpv5.ui.modern.Applets;
import mpv5.ui.modern.Card;
import mpv5.ui.modern.ChipToggle;
import mpv5.ui.modern.DropDown;
import mpv5.ui.modern.ModernTheme;
import mpv5.ui.modern.PrimaryButton;
import mpv5.ui.modern.Tile;
import mpv5.ui.modern.WrapLayout;
import mpv5.utils.numberformat.FormatNumber;
import org.openyabs.handwerk.HandwerkStore.ContactHit;
import org.openyabs.handwerk.HandwerkStore.ContactMeta;
import org.openyabs.handwerk.HandwerkStore.ItemMeta;
import org.openyabs.handwerk.HandwerkStore.Settings;
import org.openyabs.handwerk.HandwerkStore.Site;
import org.openyabs.handwerk.HandwerkStore.SiteDoc;

/**
 * The start page of the Handwerk plugin: projects (sites) with their
 * customer, documents and open hours, the deadlines (certificates, warranty,
 * maintenance), "Neues Projekt" and a short how-to.
 */
final class HandwerkHub extends JPanel {

    private static final long serialVersionUID = 1L;
    private static final Color AMBER = new Color(196, 126, 0);
    private static final Color GREEN = new Color(46, 140, 80);
    private static WeakReference<HandwerkHub> last = new WeakReference<HandwerkHub>(null);

    private final ExtensionContext yabs;

    // header
    private final JLabel subtitle = new JLabel();
    private final JComponent help;
    private final Tile tileSites;
    private final Tile tileHours;
    private final Tile tileMaintenance;
    private final Tile tileCerts;
    private JComponent tilesPanel;
    private JComponent howtoButton;

    // views
    private final ChipToggle viewSites;
    private final ChipToggle viewCerts;
    private final ChipToggle viewWarranty;
    private final ChipToggle viewMaintenance;
    private final ChipToggle sitesRunning;
    private final ChipToggle sitesArchived;
    private final JPanel filters = new JPanel(new CardLayout());
    private final JTextField search = ModernTheme.roomy(new JTextField(18));
    private final CardLayout centerCards = new CardLayout();
    private final JPanel center = new JPanel(centerCards);
    private final CardLayout listCards = new CardLayout();
    private final JPanel lists = new JPanel(listCards);
    private final JLabel count = new JLabel();

    // sites
    private final DefaultTableModel siteModel;
    private final JTable siteTable;
    private final TableRowSorter<DefaultTableModel> siteSorter;
    private final List<Site> siteRows = new ArrayList<Site>();
    private final JPanel details = new JPanel(new BorderLayout());
    private final JPanel detailsBody = new JPanel(new GridBagLayout());
    private int detailRow;

    // deadlines: a row opens what it belongs to
    private final DefaultTableModel certModel;
    private final JTable certTable;
    private final List<Runnable> certOpen = new ArrayList<Runnable>();
    private final DefaultTableModel warrantyModel;
    private final JTable warrantyTable;
    private final List<Runnable> warrantyOpen = new ArrayList<Runnable>();
    private final DefaultTableModel maintenanceModel;
    private final JTable maintenanceTable;
    private final List<Runnable> maintenanceOpen = new ArrayList<Runnable>();

    // data
    private Map<Integer, List<SiteDoc>> docs = new HashMap<Integer, List<SiteDoc>>();
    private Map<Integer, BigDecimal> hours = new HashMap<Integer, BigDecimal>();
    private Map<Integer, ContactHit> contacts = new HashMap<Integer, ContactHit>();

    /**
     * Opens the hub (again)
     */
    static final String OPEN_ON_START = "hub.openOnStart";

    /**
     * @return true if the projects page opens when YaBS starts (default)
     */
    static boolean openOnStart(ExtensionContext yabs) {
        try {
            return yabs.settings().getBoolean(OPEN_ON_START, true);
        } catch (Throwable t) {
            return true;
        }
    }

    static void open(ExtensionContext yabs) {
        if (!HandwerkStore.hasDatabase()) {
            yabs.error(yabs.tr("overview.noDb"));
            return;
        }
        HandwerkHub h = last.get();
        if (h == null) {
            h = new HandwerkHub(yabs);
            last = new WeakReference<HandwerkHub>(h);
        } else {
            h.reload();
        }
        yabs.openTab(yabs.tr("hub.title"), h);
    }

    /**
     * Reads the open hub again (e.g. after a project was created elsewhere)
     */
    static void refreshOpen() {
        HandwerkHub h = last.get();
        if (h != null && h.isShowing()) {
            h.reload();
        }
    }

    HandwerkHub(ExtensionContext yabs) {
        super(new BorderLayout(0, ModernTheme.px(12)));
        this.yabs = yabs;
        setBackground(ModernTheme.background());
        setBorder(ModernTheme.padding(16, 18));

        tileSites = new Tile(yabs.tr("hub.tile.sites"), null);
        tileHours = new Tile(yabs.tr("hub.tile.hours"), AMBER);
        tileMaintenance = new Tile(yabs.tr("hub.tile.maintenance"), AMBER);
        tileCerts = new Tile(yabs.tr("hub.tile.certs"), Applets.DANGER);
        viewSites = new ChipToggle(yabs.tr("hub.view.sites"));
        viewCerts = new ChipToggle(yabs.tr("hub.view.certs"));
        viewWarranty = new ChipToggle(yabs.tr("hub.view.warranty"));
        viewMaintenance = new ChipToggle(yabs.tr("hub.view.maintenance"));
        sitesRunning = new ChipToggle(yabs.tr("hub.filter.running"));
        sitesArchived = new ChipToggle(yabs.tr("hub.filter.archived"));

        siteModel = HandwerkUi.readOnlyModel(yabs.tr("site.col.projectNo"), yabs.tr("site.col.name"),
                yabs.tr("hub.col.customer"), yabs.tr("site.city"), yabs.tr("hub.col.stage"),
                yabs.tr("hub.col.docs"), yabs.tr("hub.col.hours"));
        siteTable = HandwerkUi.styledTable(siteModel, 5, 6);
        siteTable.setAutoCreateRowSorter(false);
        siteSorter = new TableRowSorter<DefaultTableModel>(siteModel);
        siteTable.setRowSorter(siteSorter);
        siteSorter.setComparator(5, (a, b) -> Integer.compare(((Number) a).intValue(), ((Number) b).intValue()));
        siteSorter.setComparator(6, (a, b) -> ((BigDecimal) a).compareTo((BigDecimal) b));
        siteTable.getColumnModel().getColumn(4).setCellRenderer(new StageRenderer());
        siteTable.getColumnModel().getColumn(6).setCellRenderer(new DefaultTableCellRenderer() {
            private static final long serialVersionUID = 1L;

            @Override
            protected void setValue(Object v) {
                setHorizontalAlignment(SwingConstants.RIGHT);
                setText(v instanceof BigDecimal && ((BigDecimal) v).signum() != 0 ? FormatNumber.formatDezimal((BigDecimal) v) : "");
            }
        });
        int[] w = {90, 220, 180, 120, 120, 60, 80};
        for (int i = 0; i < w.length; i++) {
            siteTable.getColumnModel().getColumn(i).setPreferredWidth(ModernTheme.px(w[i]));
        }
        certModel = HandwerkUi.readOnlyModel(yabs.tr("overview.cert.holder"), yabs.tr("overview.cert.type"),
                yabs.tr("overview.cert.number"), yabs.tr("overview.cert.validUntil"), yabs.tr("overview.cert.status"));
        certTable = HandwerkUi.styledTable(certModel);
        certTable.getColumnModel().getColumn(4).setCellRenderer(new StatusRenderer());
        warrantyModel = HandwerkUi.readOnlyModel(yabs.tr("overview.war.ref"), yabs.tr("overview.war.kind"),
                yabs.tr("overview.war.dueDate"), yabs.tr("overview.war.amount"), yabs.tr("overview.war.bond"));
        warrantyTable = HandwerkUi.styledTable(warrantyModel);
        maintenanceModel = HandwerkUi.readOnlyModel(yabs.tr("site.col.projectNo"), yabs.tr("site.col.name"),
                yabs.tr("site.col.address"), yabs.tr("site.col.maintenanceDue"), yabs.tr("overview.cert.status"));
        maintenanceTable = HandwerkUi.styledTable(maintenanceModel);
        maintenanceTable.getColumnModel().getColumn(4).setCellRenderer(new StatusRenderer());

        help = howTo();
        JPanel north = new JPanel(new BorderLayout(0, ModernTheme.px(12)));
        north.setOpaque(false);
        north.add(header(), BorderLayout.NORTH);
        north.add(help, BorderLayout.CENTER);
        tilesPanel = tiles();
        north.add(tilesPanel, BorderLayout.SOUTH);
        add(north, BorderLayout.NORTH);

        center.setOpaque(false);
        center.add(listCard(), "list");
        center.add(emptyState(), "empty");
        add(center, BorderLayout.CENTER);

        addHierarchyListener(e -> {
            if ((e.getChangeFlags() & HierarchyEvent.SHOWING_CHANGED) != 0 && isShowing()) {
                reload();
            }
        });
        reload();
    }

    // ================================================================ layout
    private JComponent header() {
        JLabel title = new JLabel(yabs.tr("hub.title"));
        title.setFont(ModernTheme.font(9, Font.BOLD));
        subtitle.setForeground(ModernTheme.muted());
        JPanel left = new JPanel(new FlowLayout(FlowLayout.LEFT, ModernTheme.px(10), 0));
        left.setOpaque(false);
        left.add(title);
        left.add(subtitle);

        PrimaryButton create = new PrimaryButton(yabs.tr("hub.btn.new"), null);
        create.setToolTipText(yabs.tr("hub.btn.new.tip"));
        create.addActionListener(e -> newProject());
        JButton howto = ModernTheme.actionButton(new JButton(yabs.tr("hub.btn.howto")), null);
        howto.addActionListener(e -> {
            help.setVisible(!help.isVisible());
            revalidate();
        });
        JButton refresh = ModernTheme.actionButton(new JButton(yabs.tr("hub.btn.refresh")), null);
        refresh.addActionListener(e -> reload());
        javax.swing.JCheckBox onStart = new javax.swing.JCheckBox(yabs.tr("hub.openOnStart"), openOnStart(yabs));
        onStart.setOpaque(false);
        onStart.setToolTipText(yabs.tr("hub.openOnStart.tip"));
        onStart.addActionListener(e -> yabs.settings().setBoolean(OPEN_ON_START, onStart.isSelected()));
        JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT, ModernTheme.px(8), 0));
        right.setOpaque(false);
        howtoButton = howto;
        right.add(onStart);
        right.add(howto);
        right.add(refresh);
        right.add(create);

        JPanel p = new JPanel(new BorderLayout());
        p.setOpaque(false);
        p.add(left, BorderLayout.WEST);
        p.add(right, BorderLayout.EAST);
        return p;
    }

    /**
     * The three steps of the work with the plugin
     */
    private JComponent howTo() {
        JPanel steps = new JPanel(new GridLayout(1, 0, ModernTheme.px(10), 0));
        steps.setOpaque(false);
        steps.add(stepBox(1, yabs.tr("hub.how.1.title"), yabs.tr("hub.how.1.text")));
        steps.add(stepBox(2, yabs.tr("hub.how.2.title"), yabs.tr("hub.how.2.text")));
        steps.add(stepBox(3, yabs.tr("hub.how.3.title"), yabs.tr("hub.how.3.text")));
        steps.add(stepBox(4, yabs.tr("hub.how.4.title"), yabs.tr("hub.how.4.text")));
        steps.setVisible(false);
        return steps;
    }

    private static JComponent stepBox(int n, String title, String text) {
        JPanel p = new JPanel(new BorderLayout(ModernTheme.px(10), ModernTheme.px(4)));
        p.setBackground(ModernTheme.cardBackground());
        p.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(ModernTheme.border()),
                ModernTheme.padding(10, 12)));
        JLabel num = new JLabel(String.valueOf(n), SwingConstants.CENTER) {
            private static final long serialVersionUID = 1L;

            @Override
            protected void paintComponent(java.awt.Graphics g) {
                java.awt.Graphics2D g2 = (java.awt.Graphics2D) g.create();
                g2.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING, java.awt.RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setColor(ModernTheme.accent());
                int d = Math.min(getWidth(), getHeight());
                g2.fillOval((getWidth() - d) / 2, (getHeight() - d) / 2, d, d);
                g2.dispose();
                super.paintComponent(g);
            }
        };
        num.setForeground(Color.WHITE);
        num.setFont(ModernTheme.font(1, Font.BOLD));
        num.setPreferredSize(new java.awt.Dimension(ModernTheme.px(28), ModernTheme.px(28)));
        JPanel numHolder = new JPanel(new BorderLayout());
        numHolder.setOpaque(false);
        numHolder.add(num, BorderLayout.NORTH);
        JLabel t = new JLabel(title);
        t.setFont(ModernTheme.font(1, Font.BOLD));
        JLabel x = new JLabel("<html>" + ProjectWizard.esc(text) + "</html>");
        x.setForeground(ModernTheme.muted());
        x.setVerticalAlignment(SwingConstants.TOP);
        JPanel body = new JPanel(new BorderLayout(0, ModernTheme.px(4)));
        body.setOpaque(false);
        body.add(t, BorderLayout.NORTH);
        body.add(x, BorderLayout.CENTER);
        p.add(numHolder, BorderLayout.WEST);
        p.add(body, BorderLayout.CENTER);
        return p;
    }

    private JComponent tiles() {
        JPanel p = new JPanel(new GridLayout(1, 0, ModernTheme.px(10), 0));
        p.setOpaque(false);
        String tip = yabs.tr("hub.tile.tip");
        p.add(tileSites.onClick(tip, () -> select(viewSites)));
        p.add(tileHours.onClick(tip, () -> {
            select(viewSites);
            siteSorter.setSortKeys(Collections.singletonList(new javax.swing.RowSorter.SortKey(6, javax.swing.SortOrder.DESCENDING)));
        }));
        p.add(tileMaintenance.onClick(tip, () -> select(viewMaintenance)));
        p.add(tileCerts.onClick(tip, () -> select(viewCerts)));
        return p;
    }

    private JComponent listCard() {
        Card card = new Card(null);
        ButtonGroup views = new ButtonGroup();
        JPanel seg = new JPanel(new FlowLayout(FlowLayout.LEFT, ModernTheme.px(6), 0));
        seg.setOpaque(false);
        for (ChipToggle c : new ChipToggle[]{viewSites, viewWarranty, viewMaintenance, viewCerts}) {
            views.add(c);
            seg.add(c);
            c.addActionListener(e -> switchView());
        }
        viewSites.setSelected(true);

        search.putClientProperty("JTextField.placeholderText", yabs.tr("hub.search"));
        search.putClientProperty("JTextField.showClearButton", true);
        search.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
            @Override
            public void insertUpdate(javax.swing.event.DocumentEvent e) {
                applyFilter();
            }

            @Override
            public void removeUpdate(javax.swing.event.DocumentEvent e) {
                applyFilter();
            }

            @Override
            public void changedUpdate(javax.swing.event.DocumentEvent e) {
                applyFilter();
            }
        });
        JPanel tools = new JPanel(new FlowLayout(FlowLayout.RIGHT, ModernTheme.px(8), 0));
        tools.setOpaque(false);
        tools.add(search);

        ButtonGroup sf = new ButtonGroup();
        sf.add(sitesRunning);
        sf.add(sitesArchived);
        sitesRunning.setSelected(true);
        sitesRunning.addActionListener(e -> applyFilter());
        sitesArchived.addActionListener(e -> applyFilter());
        JPanel siteFilter = new JPanel(new FlowLayout(FlowLayout.LEFT, ModernTheme.px(6), 0));
        siteFilter.setOpaque(false);
        siteFilter.add(sitesRunning);
        siteFilter.add(sitesArchived);
        filters.setOpaque(false);
        filters.add(siteFilter, "sites");
        JPanel none = new JPanel();
        none.setOpaque(false);
        filters.add(none, "none");

        JPanel top = new JPanel(new BorderLayout(ModernTheme.px(10), ModernTheme.px(8)));
        top.setOpaque(false);
        top.add(seg, BorderLayout.WEST);
        top.add(tools, BorderLayout.EAST);
        top.add(filters, BorderLayout.SOUTH);
        card.addFull(top);

        siteTable.getSelectionModel().addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting()) {
                updateDetails();
            }
        });
        siteTable.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2 && SwingUtilities.isLeftMouseButton(e)) {
                    openLatest(selectedSite());
                }
            }

            @Override
            public void mousePressed(MouseEvent e) {
                popup(e);
            }

            @Override
            public void mouseReleased(MouseEvent e) {
                popup(e);
            }

            private void popup(MouseEvent e) {
                if (e.isPopupTrigger()) {
                    int r = siteTable.rowAtPoint(e.getPoint());
                    if (r >= 0) {
                        siteTable.setRowSelectionInterval(r, r);
                        siteMenu(selectedSite()).show(siteTable, e.getX(), e.getY());
                    }
                }
            }
        });
        opener(certTable, certOpen);
        opener(warrantyTable, warrantyOpen);
        opener(maintenanceTable, maintenanceOpen);

        JPanel sites = new JPanel(new BorderLayout(ModernTheme.px(10), 0));
        sites.setOpaque(false);
        sites.add(scroll(siteTable), BorderLayout.CENTER);
        sites.add(detailsPane(), BorderLayout.EAST);
        lists.setOpaque(false);
        lists.add(sites, "sites");
        lists.add(scroll(certTable), "certs");
        lists.add(scroll(warrantyTable), "warranty");
        lists.add(scroll(maintenanceTable), "maintenance");
        card.addFull(lists, 1);

        count.setForeground(ModernTheme.muted());
        JLabel hint = new JLabel(yabs.tr("hub.listHint"));
        hint.setForeground(ModernTheme.muted());
        hint.setFont(ModernTheme.font(-1, Font.PLAIN));
        JPanel bottom = new JPanel(new BorderLayout());
        bottom.setOpaque(false);
        bottom.add(count, BorderLayout.WEST);
        bottom.add(hint, BorderLayout.EAST);
        card.addFull(bottom);
        return card;
    }

    /**
     * No project yet: what the plugin is for and the big button
     */
    private JComponent emptyState() {
        JPanel box = new JPanel(new GridBagLayout());
        box.setOpaque(false);
        JPanel inner = new JPanel(new BorderLayout(0, ModernTheme.px(14)));
        inner.setBackground(ModernTheme.cardBackground());
        inner.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(ModernTheme.border()),
                ModernTheme.padding(22, 26)));
        JLabel t = new JLabel(yabs.tr("hub.empty.title"));
        t.setFont(ModernTheme.font(5, Font.BOLD));
        JLabel x = new JLabel("<html><div style='width:" + ModernTheme.px(560) + "px'>"
                + ProjectWizard.esc(yabs.tr("hub.empty.text")) + "</div></html>");
        x.setForeground(ModernTheme.muted());
        JPanel head = new JPanel(new BorderLayout(0, ModernTheme.px(6)));
        head.setOpaque(false);
        head.add(t, BorderLayout.NORTH);
        head.add(x, BorderLayout.CENTER);
        JPanel steps = new JPanel(new GridLayout(0, 2, ModernTheme.px(10), ModernTheme.px(10)));
        steps.setOpaque(false);
        steps.add(stepBox(1, yabs.tr("hub.how.1.title"), yabs.tr("hub.how.1.text")));
        steps.add(stepBox(2, yabs.tr("hub.how.2.title"), yabs.tr("hub.how.2.text")));
        steps.add(stepBox(3, yabs.tr("hub.how.3.title"), yabs.tr("hub.how.3.text")));
        steps.add(stepBox(4, yabs.tr("hub.how.4.title"), yabs.tr("hub.how.4.text")));
        PrimaryButton first = new PrimaryButton(yabs.tr("hub.empty.btn"), null);
        first.addActionListener(e -> newProject());
        JPanel btn = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        btn.setOpaque(false);
        btn.add(first);
        inner.add(head, BorderLayout.NORTH);
        inner.add(steps, BorderLayout.CENTER);
        inner.add(btn, BorderLayout.SOUTH);
        GridBagConstraints g = new GridBagConstraints();
        g.anchor = GridBagConstraints.NORTH;
        g.weighty = 1;
        box.add(inner, g);
        return box;
    }

    private JComponent detailsPane() {
        detailsBody.setOpaque(false);
        detailsBody.setBorder(ModernTheme.padding(10, 12));
        JPanel holder = new JPanel(new BorderLayout()) {
            private static final long serialVersionUID = 1L;

            @Override
            public java.awt.Dimension getPreferredSize() {
                java.awt.Dimension d = super.getPreferredSize();
                return new java.awt.Dimension(10, d.height);
            }
        };
        holder.setOpaque(false);
        holder.add(detailsBody, BorderLayout.NORTH);
        JScrollPane sp = new JScrollPane(holder, JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED, JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
        sp.setBorder(BorderFactory.createEmptyBorder());
        sp.getViewport().setOpaque(false);
        sp.setOpaque(false);
        sp.getVerticalScrollBar().setUnitIncrement(ModernTheme.px(16));
        details.setBackground(ModernTheme.blend(ModernTheme.cardBackground(), ModernTheme.background(), 0.5f));
        details.setBorder(BorderFactory.createLineBorder(ModernTheme.border()));
        details.add(sp, BorderLayout.CENTER);
        details.setPreferredSize(new java.awt.Dimension(ModernTheme.px(320), 10));
        details.setVisible(false);
        return details;
    }

    // ================================================================= data
    void reload() {
        int selected = selectedSite() == null ? 0 : selectedSite().id;
        siteTable.clearSelection();
        siteRows.clear();
        siteModel.setRowCount(0);
        List<Site> all = new ArrayList<Site>();
        Map<Integer, ContactMeta> metas = new HashMap<Integer, ContactMeta>();
        try {
            java.sql.Connection conn = HandwerkStore.connection();
            all = HandwerkStore.loadAllSites(conn, true);
            docs = HandwerkStore.loadDocumentsBySite(conn);
            hours = HandwerkStore.loadOpenHoursBySite(conn);
            contacts = HandwerkStore.loadKnownContacts(conn);
            for (ContactMeta cm : HandwerkStore.loadAllContactMetas(conn)) {
                metas.put(cm.contactId, cm);
            }
        } catch (Exception e) {
            Log.Debug(HandwerkHub.class, e);
        }
        int running = 0;
        int withHours = 0;
        BigDecimal openHours = BigDecimal.ZERO;
        for (Site s : all) {
            siteRows.add(s);
            BigDecimal h = hours.getOrDefault(s.id, BigDecimal.ZERO);
            List<SiteDoc> d = docs.getOrDefault(s.id, Collections.<SiteDoc>emptyList());
            siteModel.addRow(new Object[]{s.projectNo, s.siteName.isEmpty() ? s.formattedAddress() : s.siteName,
                customerName(s.contactId), s.city, stage(s), d.size(), h});
            if (!s.archived) {
                running++;
                if (h.signum() > 0) {
                    withHours++;
                    openHours = openHours.add(h);
                }
            }
        }
        subtitle.setText(yabs.tr("hub.subtitle", running, all.size() - running));
        tileSites.set(running, all.isEmpty() ? yabs.tr("hub.tile.sites.none") : yabs.tr("hub.tile.sites.detail", countStage(all, Constants.TYPE_OFFER), countStage(all, Constants.TYPE_ORDER)));
        tileHours.set(openHours.setScale(0, RoundingMode.HALF_UP).intValue(), withHours == 0 ? yabs.tr("hub.tile.hours.none") : yabs.tr("hub.tile.hours.detail", withHours));

        fillDeadlines(all, metas);
        centerCards.show(center, all.isEmpty() ? "empty" : "list");
        tilesPanel.setVisible(!all.isEmpty());
        howtoButton.setVisible(!all.isEmpty());
        help.setVisible(false);
        applyFilter();
        reselect(selected);
    }

    private void fillDeadlines(List<Site> all, Map<Integer, ContactMeta> metas) {
        LocalDate today = LocalDate.now();
        Settings cfg = Settings.load();
        // certificates
        certModel.setRowCount(0);
        certOpen.clear();
        int certAlerts = 0;
        if (!cfg.ownFreistellungValidUntil.isEmpty()) {
            certAlerts += cert(yabs.tr("overview.cert.own"), "Freistellungsbescheinigung (§ 48b)",
                    cfg.ownFreistellungTaxNo + " / " + cfg.ownFreistellungSecNo, cfg.ownFreistellungValidUntil, cfg, today, null);
        }
        if (!cfg.ownUst1TgValidUntil.isEmpty()) {
            certAlerts += cert(yabs.tr("overview.cert.own"), "USt 1 TG (Reverse Charge)", "", cfg.ownUst1TgValidUntil, cfg, today, null);
        }
        for (ContactMeta cm : metas.values()) {
            final int id = cm.contactId;
            Runnable open = () -> openContact(id);
            if (!cm.reverseChargeCertUntil.isEmpty()) {
                certAlerts += cert(customerName(id), "USt 1 TG (Reverse Charge)", cm.reverseChargeCertNo,
                        cm.reverseChargeCertUntil, cfg, today, open);
            }
            if (!cm.withholdingExemptionUntil.isEmpty()) {
                certAlerts += cert(customerName(id), "Freistellungsbescheinigung (§ 48b)",
                        cm.withholdingExemptionTaxNo + " / " + cm.withholdingExemptionSecNo,
                        cm.withholdingExemptionUntil, cfg, today, open);
            }
        }
        tileCerts.set(certAlerts, certModel.getRowCount() == 0 ? yabs.tr("hub.tile.certs.none")
                : yabs.tr("hub.tile.certs.detail", certModel.getRowCount()));

        // warranty and retention
        warrantyModel.setRowCount(0);
        warrantyOpen.clear();
        for (Site s : all) {
            if (!s.warrantyUntil.isEmpty() && !s.archived) {
                warrantyModel.addRow(new Object[]{s.displayLabel(), s.contractType.replace('_', '/') + " (" + s.warrantyYears + " J.)",
                    s.warrantyUntil, s.retentionPercent.signum() > 0 ? s.retentionPercent.stripTrailingZeros().toPlainString() + " %" : "", ""});
                warrantyOpen.add(() -> showSite(s.id));
            }
        }
        try {
            for (ItemMeta im : HandwerkStore.loadAllItemMetasWithRetention(HandwerkStore.connection())) {
                SiteDoc d = findDoc(im.itemId);
                warrantyModel.addRow(new Object[]{
                    (d == null ? "#" + im.itemId : d.number + " " + d.title) + (im.siteSnapshot.isEmpty() ? "" : " – " + im.siteSnapshot),
                    yabs.tr("overview.war.retention"), im.retentionReleaseDate,
                    FormatNumber.formatDezimal(im.retentionAmount) + " (" + im.retentionPercent.stripTrailingZeros().toPlainString() + " %)",
                    im.retentionBondRef});
                final int itemId = im.itemId;
                warrantyOpen.add(() -> openItem(itemId, d == null ? -1 : d.type));
            }
        } catch (Exception e) {
            Log.Debug(HandwerkHub.class, e);
        }

        // maintenance
        maintenanceModel.setRowCount(0);
        maintenanceOpen.clear();
        List<Site> due = new ArrayList<Site>();
        for (Site s : all) {
            if (!s.maintenanceDue.isEmpty() && !s.archived) {
                due.add(s);
            }
        }
        due.sort((a, b) -> a.maintenanceDue.compareTo(b.maintenanceDue));
        int dueSoon = 0;
        for (Site s : due) {
            String st = HandwerkUi.certStatus(s.maintenanceDue, cfg.certLeadDays, today, yabs);
            if (!st.equals(yabs.tr("status.valid"))) {
                dueSoon++;
            }
            maintenanceModel.addRow(new Object[]{s.projectNo, s.siteName, s.formattedAddress(), s.maintenanceDue,
                st.equals(yabs.tr("status.expired")) ? yabs.tr("hub.status.overdue")
                : st.equals(yabs.tr("status.expiringSoon")) ? yabs.tr("hub.status.dueSoon") : yabs.tr("hub.status.planned")});
            maintenanceOpen.add(() -> showSite(s.id));
        }
        tileMaintenance.set(dueSoon, due.isEmpty() ? yabs.tr("hub.tile.maintenance.none") : yabs.tr("hub.tile.maintenance.detail", due.size()));
    }

    /**
     * @return 1 if the certificate needs attention
     */
    private int cert(String holder, String type, String number, String until, Settings cfg, LocalDate today, Runnable open) {
        String st = HandwerkUi.certStatus(until, cfg.certLeadDays, today, yabs);
        certModel.addRow(new Object[]{holder, type, number, until, st});
        certOpen.add(open);
        return st.equals(yabs.tr("status.valid")) ? 0 : 1;
    }

    private SiteDoc findDoc(int itemId) {
        for (List<SiteDoc> l : docs.values()) {
            for (SiteDoc d : l) {
                if (d.itemId == itemId) {
                    return d;
                }
            }
        }
        return null;
    }

    private String customerName(int contactId) {
        ContactHit c = contacts.get(contactId);
        return c == null ? "#" + contactId : c.displayName();
    }

    /**
     * How far the project is: new, offer, order, invoiced, paid, archived
     */
    private String stage(Site s) {
        if (s.archived) {
            return yabs.tr("hub.stage.archived");
        }
        int t = stageType(s);
        switch (t) {
            case Constants.TYPE_OFFER:
                return yabs.tr("hub.stage.offer");
            case Constants.TYPE_ORDER:
                return yabs.tr("hub.stage.order");
            case Constants.TYPE_INVOICE:
                return yabs.tr("hub.stage.invoiced");
            case 100:
                return yabs.tr("hub.stage.paid");
            default:
                return yabs.tr("hub.stage.new");
        }
    }

    /**
     * @return 100 paid, invoice, order, offer, -1 nothing yet
     */
    private int stageType(Site s) {
        boolean offer = false;
        boolean order = false;
        boolean invoice = false;
        boolean openInvoice = false;
        for (SiteDoc d : docs.getOrDefault(s.id, Collections.<SiteDoc>emptyList())) {
            if (d.type == Constants.TYPE_INVOICE) {
                invoice = true;
                if (d.status != Item.STATUS_PAID && d.status != Item.STATUS_CANCELLED) {
                    openInvoice = true;
                }
            } else if (d.type == Constants.TYPE_ORDER) {
                order = true;
            } else if (d.type == Constants.TYPE_OFFER) {
                offer = true;
            }
        }
        if (invoice) {
            return openInvoice ? Constants.TYPE_INVOICE : 100;
        }
        return order ? Constants.TYPE_ORDER : offer ? Constants.TYPE_OFFER : -1;
    }

    private int countStage(List<Site> all, int type) {
        int n = 0;
        for (Site s : all) {
            if (!s.archived && stageType(s) == type) {
                n++;
            }
        }
        return n;
    }

    private Color stageColor(String stage) {
        if (stage.equals(yabs.tr("hub.stage.offer"))) {
            return ModernTheme.accent();
        }
        if (stage.equals(yabs.tr("hub.stage.order"))) {
            return AMBER;
        }
        if (stage.equals(yabs.tr("hub.stage.invoiced"))) {
            return new Color(130, 80, 190);
        }
        if (stage.equals(yabs.tr("hub.stage.paid"))) {
            return GREEN;
        }
        return ModernTheme.muted();
    }

    // ============================================================= filtering
    private void switchView() {
        String v = viewSites.isSelected() ? "sites" : viewCerts.isSelected() ? "certs"
                : viewWarranty.isSelected() ? "warranty" : "maintenance";
        listCards.show(lists, v);
        ((CardLayout) filters.getLayout()).show(filters, viewSites.isSelected() ? "sites" : "none");
        applyFilter();
    }

    private void select(ChipToggle view) {
        view.setSelected(true);
        switchView();
    }

    private void applyFilter() {
        final String q = search.getText().trim().toLowerCase(Locale.ROOT);
        final boolean archived = sitesArchived.isSelected();
        siteSorter.setRowFilter(new RowFilter<DefaultTableModel, Integer>() {
            @Override
            public boolean include(Entry<? extends DefaultTableModel, ? extends Integer> e) {
                Site s = siteRows.get(e.getIdentifier());
                if (s.archived != archived) {
                    return false;
                }
                return q.isEmpty() || matches(e, q) || s.street.toLowerCase(Locale.ROOT).contains(q);
            }
        });
        for (JTable t : new JTable[]{certTable, warrantyTable, maintenanceTable}) {
            @SuppressWarnings("unchecked")
            TableRowSorter<DefaultTableModel> sorter = t.getRowSorter() instanceof TableRowSorter
                    ? (TableRowSorter<DefaultTableModel>) t.getRowSorter() : null;
            if (sorter != null) {
                sorter.setRowFilter(q.isEmpty() ? null : new RowFilter<DefaultTableModel, Integer>() {
                    @Override
                    public boolean include(Entry<? extends DefaultTableModel, ? extends Integer> e) {
                        return matches(e, q);
                    }
                });
            }
        }
        JTable t = viewSites.isSelected() ? siteTable : viewCerts.isSelected() ? certTable
                : viewWarranty.isSelected() ? warrantyTable : maintenanceTable;
        count.setText(yabs.tr("hub.count", t.getRowCount()));
        if (viewSites.isSelected()) {
            updateDetails();
        }
    }

    private static boolean matches(RowFilter.Entry<? extends DefaultTableModel, ? extends Integer> e, String q) {
        for (int i = 0; i < e.getValueCount(); i++) {
            if (e.getStringValue(i).toLowerCase(Locale.ROOT).contains(q)) {
                return true;
            }
        }
        return false;
    }

    private Site selectedSite() {
        int r = siteTable == null ? -1 : siteTable.getSelectedRow();
        return r < 0 ? null : siteRows.get(siteTable.convertRowIndexToModel(r));
    }

    private void reselect(int siteId) {
        for (int i = 0; siteId > 0 && i < siteRows.size(); i++) {
            if (siteRows.get(i).id == siteId) {
                int v = siteTable.convertRowIndexToView(i);
                if (v >= 0) {
                    siteTable.setRowSelectionInterval(v, v);
                    siteTable.scrollRectToVisible(siteTable.getCellRect(v, 0, true));
                }
            }
        }
        updateDetails();
    }

    /**
     * Shows the site in the list (switches to running or archived)
     */
    private void showSite(int siteId) {
        for (Site s : siteRows) {
            if (s.id == siteId) {
                (s.archived ? sitesArchived : sitesRunning).setSelected(true);
            }
        }
        search.setText("");
        select(viewSites);
        reselect(siteId);
    }

    // =============================================================== details
    private void updateDetails() {
        Site s = selectedSite();
        detailsBody.removeAll();
        detailRow = 0;
        details.setVisible(s != null);
        if (s == null) {
            details.revalidate();
            return;
        }
        JLabel title = new JLabel("<html>" + ProjectWizard.esc(s.siteName.isEmpty() ? s.formattedAddress() : s.siteName) + "</html>");
        title.setFont(ModernTheme.font(3, Font.BOLD));
        detailAdd(title, 0);
        String stage = stage(s);
        JPanel line = new JPanel(new FlowLayout(FlowLayout.LEFT, ModernTheme.px(8), 0));
        line.setOpaque(false);
        line.add(badge(stage, stageColor(stage)));
        if (!s.projectNo.isEmpty()) {
            JLabel no = new JLabel(s.projectNo);
            no.setForeground(ModernTheme.muted());
            line.add(no);
        }
        detailAdd(line);

        section(yabs.tr("hub.d.customer"));
        detailAdd(link(customerName(s.contactId), () -> openContact(s.contactId)));
        if (!s.formattedAddress().isEmpty()) {
            detailAdd(muted(s.formattedAddress()));
        }

        section(yabs.tr("hub.d.documents"));
        List<SiteDoc> d = docs.getOrDefault(s.id, Collections.<SiteDoc>emptyList());
        if (d.isEmpty()) {
            detailAdd(muted(yabs.tr("hub.d.noDocuments")));
        }
        for (SiteDoc doc : d) {
            JPanel row = new JPanel(new BorderLayout(ModernTheme.px(8), 0));
            row.setOpaque(false);
            row.add(link(ProjectWizard.docLabel(doc.type, yabs) + " " + doc.number, () -> openItem(doc.itemId, doc.type)), BorderLayout.WEST);
            JLabel amount = new JLabel(FormatNumber.formatDezimal(doc.gross));
            amount.setForeground(ModernTheme.muted());
            row.add(amount, BorderLayout.EAST);
            row.setToolTipText(doc.title + " · " + doc.date);
            detailAdd(row);
        }

        section(yabs.tr("hub.d.site"));
        BigDecimal h = hours.getOrDefault(s.id, BigDecimal.ZERO);
        detailAdd(keyValue(yabs.tr("hub.d.openHours"), h.signum() == 0 ? "–" : FormatNumber.formatDezimal(h) + " h"));
        detailAdd(keyValue(yabs.tr("site.col.contract"), s.contractType.replace('_', '/')));
        if (s.retentionPercent.signum() > 0) {
            detailAdd(keyValue(yabs.tr("site.retentionPercent"), s.retentionPercent.stripTrailingZeros().toPlainString() + " %"));
        }
        if (!s.acceptanceDate.isEmpty()) {
            detailAdd(keyValue(yabs.tr("hub.d.acceptance"), s.acceptanceDate));
        }
        if (!s.warrantyUntil.isEmpty()) {
            detailAdd(keyValue(yabs.tr("site.col.warrantyUntil"), s.warrantyUntil));
        }
        if (!s.maintenanceDue.isEmpty()) {
            detailAdd(keyValue(yabs.tr("site.col.maintenanceDue"), s.maintenanceDue));
        }
        if (!s.notes.isEmpty()) {
            detailAdd(muted(s.notes));
        }

        section(yabs.tr("hub.d.actions"));
        JPanel actions = new JPanel(new WrapLayout(FlowLayout.LEFT, ModernTheme.px(6), ModernTheme.px(6)));
        actions.setOpaque(false);
        if (!s.archived) {
            JPopupMenu create = new JPopupMenu();
            for (int t : new int[]{Constants.TYPE_OFFER, Constants.TYPE_ORDER, Constants.TYPE_INVOICE}) {
                javax.swing.JMenuItem i = new javax.swing.JMenuItem(ProjectWizard.docLabel(t, yabs));
                i.addActionListener(e -> {
                    if (ProjectWizard.createDocumentFor(s, t, yabs) != null) {
                        reload();
                    }
                });
                create.add(i);
            }
            PrimaryButton newDoc = new PrimaryButton(yabs.tr("hub.d.newDoc") + " ▾", null);
            actions.add(DropDown.install(newDoc, create, 0));
        }
        actions.add(button(yabs.tr("hub.d.edit"), () -> editSite(s)));
        actions.add(button(s.archived ? yabs.tr("hub.d.reactivate") : yabs.tr("hub.d.archive"), () -> toggleArchived(s)));
        detailAdd(actions);
        detailAdd(muted(yabs.tr("hub.d.tip")), ModernTheme.px(10));

        detailsBody.revalidate();
        detailsBody.repaint();
        details.revalidate();
    }

    private JPopupMenu siteMenu(Site s) {
        JPopupMenu m = new JPopupMenu();
        if (s == null) {
            return m;
        }
        if (!s.archived) {
            for (int t : new int[]{Constants.TYPE_OFFER, Constants.TYPE_ORDER, Constants.TYPE_INVOICE}) {
                javax.swing.JMenuItem i = new javax.swing.JMenuItem(yabs.tr("hub.menu.create", ProjectWizard.docLabel(t, yabs)));
                i.addActionListener(e -> {
                    if (ProjectWizard.createDocumentFor(s, t, yabs) != null) {
                        reload();
                    }
                });
                m.add(i);
            }
            m.addSeparator();
        }
        javax.swing.JMenuItem c = new javax.swing.JMenuItem(yabs.tr("hub.menu.customer"));
        c.addActionListener(e -> openContact(s.contactId));
        m.add(c);
        javax.swing.JMenuItem ed = new javax.swing.JMenuItem(yabs.tr("hub.d.edit"));
        ed.addActionListener(e -> editSite(s));
        m.add(ed);
        javax.swing.JMenuItem ar = new javax.swing.JMenuItem(s.archived ? yabs.tr("hub.d.reactivate") : yabs.tr("hub.d.archive"));
        ar.addActionListener(e -> toggleArchived(s));
        m.add(ar);
        return m;
    }

    // =============================================================== actions
    private void newProject() {
        Site s = ProjectWizard.open(this, yabs, null);
        if (s != null) {
            reload();
            showSite(s.id);
        }
    }

    private void editSite(Site s) {
        if (HandwerkUi.editSiteDialog(SwingUtilities.getWindowAncestor(this), s, yabs)) {
            reload();
            showSite(s.id);
        }
    }

    private void toggleArchived(Site s) {
        if (!s.archived && JOptionPane.showConfirmDialog(this, yabs.tr("hub.archive.confirm", s.displayLabel()),
                yabs.tr("hub.d.archive"), JOptionPane.YES_NO_OPTION) != JOptionPane.YES_OPTION) {
            return;
        }
        s.archived = !s.archived;
        try {
            HandwerkStore.saveSite(HandwerkStore.connection(), s);
        } catch (Exception ex) {
            Log.Debug(HandwerkHub.class, ex);
            yabs.error(ex.getMessage());
        }
        reload();
        showSite(s.id);
    }

    /**
     * Double click: the newest document of the site, the site if it has none
     */
    private void openLatest(Site s) {
        if (s == null) {
            return;
        }
        List<SiteDoc> d = docs.getOrDefault(s.id, Collections.<SiteDoc>emptyList());
        if (d.isEmpty()) {
            editSite(s);
        } else {
            openItem(d.get(0).itemId, d.get(0).type);
        }
    }

    private void openItem(int id, int type) {
        try {
            Context c = type < 0 ? Context.getInvoice() : mpv5.handler.ItemService.contextOf(type);
            mpv5.YabsViewProxy.instance().addTab(DatabaseObject.getObject(c, id));
        } catch (Exception e) {
            Log.Debug(HandwerkHub.class, e);
            yabs.error(e.getMessage());
        }
    }

    private void openContact(int id) {
        try {
            mpv5.YabsViewProxy.instance().addTab(DatabaseObject.getObject(Context.getContact(), id));
        } catch (Exception e) {
            Log.Debug(HandwerkHub.class, e);
            yabs.error(e.getMessage());
        }
    }

    // ================================================================ helpers
    private void opener(JTable t, List<Runnable> open) {
        t.setCursor(Cursor.getDefaultCursor());
        t.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2 && SwingUtilities.isLeftMouseButton(e)) {
                    int r = t.getSelectedRow();
                    if (r >= 0) {
                        Runnable o = open.get(t.convertRowIndexToModel(r));
                        if (o != null) {
                            o.run();
                        }
                    }
                }
            }
        });
    }

    private static JScrollPane scroll(JTable t) {
        JScrollPane sp = new JScrollPane(t);
        sp.setBorder(BorderFactory.createLineBorder(ModernTheme.border()));
        return sp;
    }

    private void section(String title) {
        JLabel l = new JLabel(title.toUpperCase(Locale.ROOT));
        l.setFont(ModernTheme.font(-2, Font.BOLD));
        l.setForeground(ModernTheme.muted());
        l.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createMatteBorder(1, 0, 0, 0, ModernTheme.border()),
                BorderFactory.createEmptyBorder(ModernTheme.px(8), 0, 0, 0)));
        detailAdd(l, ModernTheme.px(12));
    }

    private void detailAdd(JComponent c) {
        detailAdd(c, ModernTheme.px(6));
    }

    private void detailAdd(JComponent c, int top) {
        GridBagConstraints g = new GridBagConstraints();
        g.gridx = 0;
        g.gridy = detailRow++;
        g.weightx = 1;
        g.fill = GridBagConstraints.HORIZONTAL;
        g.anchor = GridBagConstraints.NORTHWEST;
        g.insets = new Insets(detailRow == 1 ? 0 : top, 0, 0, 0);
        detailsBody.add(c, g);
    }

    private static JLabel muted(String text) {
        JLabel l = new JLabel("<html>" + ProjectWizard.esc(text) + "</html>");
        l.setForeground(ModernTheme.muted());
        return l;
    }

    private static JComponent keyValue(String key, String value) {
        JPanel p = new JPanel(new BorderLayout(ModernTheme.px(10), 0));
        p.setOpaque(false);
        JLabel k = new JLabel(key);
        k.setForeground(ModernTheme.muted());
        JLabel v = new JLabel(value);
        v.setHorizontalAlignment(SwingConstants.RIGHT);
        p.add(k, BorderLayout.WEST);
        p.add(v, BorderLayout.CENTER);
        return p;
    }

    private static JButton button(String text, Runnable r) {
        JButton b = new JButton(text);
        b.addActionListener(e -> r.run());
        return b;
    }

    private static JComponent link(String text, Runnable r) {
        JLabel l = new JLabel("<html><u>" + ProjectWizard.esc(text) + "</u></html>");
        l.setForeground(ModernTheme.accent());
        l.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        l.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                r.run();
            }
        });
        return l;
    }

    private static JComponent badge(String text, Color color) {
        JLabel l = new JLabel(text) {
            private static final long serialVersionUID = 1L;

            @Override
            protected void paintComponent(java.awt.Graphics g) {
                java.awt.Graphics2D g2 = (java.awt.Graphics2D) g.create();
                g2.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING, java.awt.RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setColor(ModernTheme.blend(color, ModernTheme.cardBackground(), 0.85f));
                g2.fillRoundRect(0, 0, getWidth() - 1, getHeight() - 1, getHeight(), getHeight());
                g2.dispose();
                super.paintComponent(g);
            }
        };
        l.setForeground(color);
        l.setFont(ModernTheme.font(-1, Font.BOLD));
        l.setBorder(BorderFactory.createEmptyBorder(ModernTheme.px(2), ModernTheme.px(8), ModernTheme.px(2), ModernTheme.px(8)));
        return l;
    }

    /**
     * The stage in its color
     */
    private final class StageRenderer extends DefaultTableCellRenderer {

        private static final long serialVersionUID = 1L;

        @Override
        public Component getTableCellRendererComponent(JTable t, Object v, boolean sel, boolean focus, int row, int col) {
            Component c = super.getTableCellRendererComponent(t, "● " + v, sel, focus, row, col);
            if (!sel) {
                c.setForeground(stageColor(String.valueOf(v)));
            }
            return c;
        }
    }

    /**
     * Expired and overdue red, soon amber
     */
    private final class StatusRenderer extends DefaultTableCellRenderer {

        private static final long serialVersionUID = 1L;

        @Override
        public Component getTableCellRendererComponent(JTable t, Object v, boolean sel, boolean focus, int row, int col) {
            Component c = super.getTableCellRendererComponent(t, v, sel, focus, row, col);
            if (!sel) {
                String s = String.valueOf(v);
                c.setForeground(s.equals(yabs.tr("status.expired")) || s.equals(yabs.tr("hub.status.overdue")) ? Applets.DANGER
                        : s.equals(yabs.tr("status.expiringSoon")) || s.equals(yabs.tr("hub.status.dueSoon")) ? AMBER
                        : s.equals(yabs.tr("status.valid")) ? GREEN : t.getForeground());
            }
            return c;
        }
    }
}
