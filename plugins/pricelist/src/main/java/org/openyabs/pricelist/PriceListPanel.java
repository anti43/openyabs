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
package org.openyabs.pricelist;

import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GridLayout;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.io.File;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.ButtonGroup;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JMenuItem;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JScrollPane;
import javax.swing.JSpinner;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.KeyStroke;
import javax.swing.ListSelectionModel;
import javax.swing.SpinnerNumberModel;
import javax.swing.SwingConstants;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.DefaultTableModel;
import mpv5.db.common.Context;
import mpv5.db.common.DatabaseObject;
import mpv5.db.objects.Contact;
import mpv5.db.objects.Product;
import mpv5.logging.Log;
import mpv5.mail.SimpleMail;
import mpv5.plugin.api.ExtensionContext;
import mpv5.ui.beans.LabeledDateChooser;
import mpv5.ui.dialogs.DialogForFile;
import mpv5.ui.dialogs.MailPreviewDialog;
import mpv5.ui.modern.Applets;
import mpv5.ui.modern.Card;
import mpv5.ui.modern.ChipToggle;
import mpv5.ui.modern.DropDown;
import mpv5.ui.modern.ModernTheme;
import mpv5.ui.modern.PrimaryButton;
import mpv5.ui.modern.ResponsiveGrid;
import mpv5.ui.modern.Tile;
import mpv5.ui.modern.WrapLayout;
import mpv5.ui.panels.ChangeNotApprovedException;
import mpv5.ui.panels.DataPanel;
import mpv5.ui.panels.ExportablePanel;
import mpv5.usermanagement.MPSecurityManager;
import org.openyabs.pricelist.PriceListService.Catalog;
import org.openyabs.pricelist.PriceListService.Line;
import org.openyabs.pricelist.PriceListService.Shipping;
import org.openyabs.pricelist.PriceListStore.Sent;
import org.openyabs.pricelist.PriceRules.Entry;
import org.openyabs.pricelist.PriceRules.PriceList;

/**
 * The modern hub page "Price lists":
 * <ul>
 *   <li>Overview with KPI tiles, status filter chips, live search, and table of all price lists</li>
 *   <li>Detail view for the selected price list with clickable 4-step workflow bar and inline tabs for
 *       Prices, Customers & shipping, and Settings & discounts</li>
 * </ul>
 */
final class PriceListPanel extends JPanel implements DataPanel, ExportablePanel {

    private static final long serialVersionUID = 1L;
    private static final Color GREEN = new Color(46, 140, 80);
    private static final Color AMBER = new Color(196, 126, 0);

    private static final String PAGE_OVERVIEW = "overview";
    private static final String PAGE_DETAIL = "detail";
    private static final String TAB_PRICES = "prices";
    private static final String TAB_CUSTOMERS = "customers";
    private static final String TAB_SETTINGS = "settings";

    /**
     * What is to be done next with a list
     */
    enum Step {
        PRICES, CUSTOMERS, RELEASE, SEND, RENEW, DONE
    }

    /**
     * Filter mode for the overview table
     */
    private enum OverviewFilter {
        ALL, ACTIVE, DRAFT, EXPIRING, ARCHIVED
    }

    /**
     * A customer of the list
     */
    private static final class Receiver {

        Contact contact;
        PriceListMail mail;
        Shipping shipping = Shipping.OPEN;
        Sent last;
        int position;
        int lists;
    }

    private final ExtensionContext yabs;
    private final boolean editable = MPSecurityManager.check(Context.getProduct(), MPSecurityManager.EDIT);

    // Top-level page switcher
    private final CardLayout pageLayout = new CardLayout();
    private final JPanel pages = new JPanel(pageLayout);
    private String currentPage = PAGE_OVERVIEW;

    // Overview page
    private final Tile tileActive;
    private final Tile tileDraft;
    private final Tile tileNotSent;
    private final Tile tileExpiring;
    private final ChipToggle filterAll;
    private final ChipToggle filterActive;
    private final ChipToggle filterDraft;
    private final ChipToggle filterExpiring;
    private final ChipToggle filterArchived;
    private OverviewFilter overviewFilter = OverviewFilter.ALL;
    private final JTextField search = ModernTheme.roomy(new JTextField(18));
    private final JButton openSelectedButton;
    private final DefaultTableModel listModel;
    private final JTable listTable;
    private final CardLayout overviewBodyLayout = new CardLayout();
    private final JPanel overviewBody = new JPanel(overviewBodyLayout);

    // Detail page header
    private final JLabel title = new JLabel(" ");
    private final JLabel statusBadge = new JLabel(" ");
    private final JLabel state = new JLabel(" ");
    private final JPanel steps = new JPanel(new WrapLayout(FlowLayout.LEFT, ModernTheme.px(6), ModernTheme.px(2)));
    private final PrimaryButton next;
    private final JButton moreButton;
    private final JPopupMenu moreMenu = new JPopupMenu();

    // Detail page tabs (ChipToggle + CardLayout)
    private final ChipToggle tabPrices;
    private final ChipToggle tabCustomers;
    private final ChipToggle tabSettings;
    private final CardLayout tabLayout = new CardLayout();
    private final JPanel tabCards = new JPanel(tabLayout);
    private String currentTab = TAB_PRICES;

    // Detail: Prices tab
    private final PriceTable prices;

    // Detail: Customers tab
    private final DefaultTableModel customerModel;
    private final JTable customerTable;
    private final CardLayout customersBodyLayout = new CardLayout();
    private final JPanel customersBody = new JPanel(customersBodyLayout);
    private final List<JButton> single = new ArrayList<JButton>();

    // Detail: Inline Settings & Discounts tab
    private final JTextField editName = ModernTheme.roomy(new JTextField(28));
    private final LabeledDateChooser editFrom = ModernTheme.plain(new LabeledDateChooser());
    private final LabeledDateChooser editTo = ModernTheme.plain(new LabeledDateChooser());
    private final JCheckBox editLimited;
    private final JComboBox<String> editDisplay;
    private final JSpinner editDecimals = new JSpinner(new SpinnerNumberModel(2, 0, 4, 1));
    private final JCheckBox editShowStandard;
    private final JTextArea editNote = new JTextArea(4, 28);
    private final JTextField editGeneralDiscount = ModernTheme.roomy(new JTextField(8));
    private final DefaultTableModel editGroupModel;
    private final JTable editGroupTable;
    private final List<Integer> editGroupIds = new ArrayList<Integer>();
    private final PrimaryButton saveSettingsBtn;
    private final JButton resetSettingsBtn;

    // State
    private final List<PriceList> lists = new ArrayList<PriceList>();
    private final List<PriceList> shown = new ArrayList<PriceList>();
    private final List<Receiver> receivers = new ArrayList<Receiver>();
    private Map<Integer, int[]> lastCounts = new HashMap<Integer, int[]>();
    private Catalog catalog = new Catalog();
    private PriceList list;
    private boolean hasPrices;
    private boolean customersKnown;
    private int loading;
    private boolean filling;

    PriceListPanel(ExtensionContext yabs) {
        super(new BorderLayout());
        this.yabs = yabs;
        setBackground(ModernTheme.background());

        // Initialize overview tiles
        tileActive = new Tile(yabs.tr("tile.active"), GREEN).onClick(yabs.tr("tile.active.tip"), () -> setFilter(OverviewFilter.ACTIVE));
        tileDraft = new Tile(yabs.tr("tile.draft"), ModernTheme.accent()).onClick(yabs.tr("tile.draft.tip"), () -> setFilter(OverviewFilter.DRAFT));
        tileNotSent = new Tile(yabs.tr("tile.notSent"), AMBER).onClick(yabs.tr("tile.notSent.tip"), () -> setFilter(OverviewFilter.ACTIVE));
        tileExpiring = new Tile(yabs.tr("tile.expiring"), Applets.DANGER).onClick(yabs.tr("tile.expiring.tip"), () -> setFilter(OverviewFilter.EXPIRING));

        // Overview filter chips
        filterAll = new ChipToggle(yabs.tr("filter.all"));
        filterActive = new ChipToggle(yabs.tr("filter.active"));
        filterDraft = new ChipToggle(yabs.tr("filter.draft"));
        filterExpiring = new ChipToggle(yabs.tr("filter.expiring"));
        filterArchived = new ChipToggle(yabs.tr("filter.archived"));
        ButtonGroup fg = new ButtonGroup();
        fg.add(filterAll);
        fg.add(filterActive);
        fg.add(filterDraft);
        fg.add(filterExpiring);
        fg.add(filterArchived);
        filterAll.setSelected(true);
        filterAll.addActionListener(e -> setFilter(OverviewFilter.ALL));
        filterActive.addActionListener(e -> setFilter(OverviewFilter.ACTIVE));
        filterDraft.addActionListener(e -> setFilter(OverviewFilter.DRAFT));
        filterExpiring.addActionListener(e -> setFilter(OverviewFilter.EXPIRING));
        filterArchived.addActionListener(e -> setFilter(OverviewFilter.ARCHIVED));

        openSelectedButton = ModernTheme.keyboardFocusable(new JButton(yabs.tr("overview.open")));
        openSelectedButton.setEnabled(false);
        openSelectedButton.addActionListener(e -> openSelectedFromTable());

        listModel = readOnly("field.name", "col.status", "col.validity", "col.prices", "col.customers", "col.sent");
        listTable = PriceListDialogs.table(listModel);
        listTable.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        widths(listTable, 240, 140, 190, 280, 70, 90);
        listTable.setDefaultRenderer(Object.class, new ListTableRenderer());
        listTable.getSelectionModel().addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting()) {
                openSelectedButton.setEnabled(listTable.getSelectedRow() >= 0 && listTable.getSelectedRow() < shown.size());
            }
        });
        listTable.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2 && listTable.getSelectedRow() >= 0) {
                    openSelectedFromTable();
                }
            }
        });
        listTable.registerKeyboardAction(e -> openSelectedFromTable(),
                KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0), JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT);

        // Detail header controls
        title.setFont(ModernTheme.font(6, Font.BOLD));
        title.setForeground(ModernTheme.foreground());
        statusBadge.setFont(ModernTheme.font(-1, Font.BOLD));
        statusBadge.setOpaque(true);
        statusBadge.setBorder(BorderFactory.createEmptyBorder(ModernTheme.px(2), ModernTheme.px(8), ModernTheme.px(2), ModernTheme.px(8)));
        state.setForeground(ModernTheme.muted());
        state.setFont(ModernTheme.font(0, Font.PLAIN));
        steps.setOpaque(false);

        next = new PrimaryButton(" ", null);
        next.addActionListener(e -> doNext());
        moreButton = ModernTheme.keyboardFocusable(new JButton(yabs.tr("more")));
        DropDown.install(moreButton, moreMenu, KeyEvent.VK_M);
        moreButton.addActionListener(e -> rebuildMoreMenu());

        // Detail tabs
        tabPrices = new ChipToggle(yabs.tr("tab.prices"));
        tabCustomers = new ChipToggle(yabs.tr("tab.customers"));
        tabSettings = new ChipToggle(yabs.tr("tab.settings"));
        ButtonGroup tg = new ButtonGroup();
        tg.add(tabPrices);
        tg.add(tabCustomers);
        tg.add(tabSettings);
        tabPrices.setSelected(true);
        tabPrices.addActionListener(e -> showTab(TAB_PRICES));
        tabCustomers.addActionListener(e -> showTab(TAB_CUSTOMERS));
        tabSettings.addActionListener(e -> showTab(TAB_SETTINGS));

        // Prices table
        prices = new PriceTable(yabs, editable, () -> refresh(list == null ? 0 : list.id), () -> showTab(TAB_SETTINGS));

        // Customers table
        customerModel = readOnly("col.customer", "col.customerNumber", "col.mail", "col.priority", "col.shipping");
        customerTable = PriceListDialogs.table(customerModel);
        widths(customerTable, 260, 90, 220, 110, 320);
        customerTable.setDefaultRenderer(Object.class, new CustomerTableRenderer());
        customerTable.getSelectionModel().addListSelectionListener(e -> buttons());
        customerTable.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2) {
                    preview();
                }
            }
        });

        // Inline settings fields
        editLimited = new JCheckBox(yabs.tr("field.limited"));
        editLimited.setOpaque(false);
        int fieldH = ModernTheme.roomy(new JTextField("0")).getPreferredSize().height;
        for (LabeledDateChooser d : new LabeledDateChooser[]{editFrom, editTo}) {
            Dimension size = new Dimension(Math.max(ModernTheme.px(140), d.getDateChooser().getPreferredSize().width), fieldH);
            d.getDateChooser().setPreferredSize(size);
            d.getDateChooser().setMinimumSize(size);
        }
        editLimited.addActionListener(e -> editTo.getDateChooser().setVisible(editLimited.isSelected()));
        editDisplay = ModernTheme.roomyCombo(new JComboBox<String>(new String[]{yabs.tr("field.net"), yabs.tr("field.gross")}));
        editShowStandard = new JCheckBox(yabs.tr("field.showStandard"));
        editShowStandard.setOpaque(false);
        editNote.setLineWrap(true);
        editNote.setWrapStyleWord(true);
        ModernTheme.tabLeaves(editNote);
        ModernTheme.roomy(editNote);
        editGroupModel = new DefaultTableModel(new Object[]{yabs.tr("col.group"), yabs.tr("col.discount")}, 0) {
            private static final long serialVersionUID = 1L;

            @Override
            public boolean isCellEditable(int row, int column) {
                return editable && column == 1;
            }
        };
        editGroupTable = PriceListDialogs.table(editGroupModel);
        editGroupTable.putClientProperty("terminateEditOnFocusLost", Boolean.TRUE);
        saveSettingsBtn = new PrimaryButton(yabs.tr("save"), null);
        saveSettingsBtn.addActionListener(e -> saveInlineSettings());
        resetSettingsBtn = ModernTheme.keyboardFocusable(new JButton(yabs.tr("settings.reset")));
        resetSettingsBtn.addActionListener(e -> fillInlineSettings());

        // Build pages
        pages.setOpaque(false);
        pages.add(buildOverviewPage(), PAGE_OVERVIEW);
        pages.add(buildDetailPage(), PAGE_DETAIL);
        add(pages, BorderLayout.CENTER);

        // Register ModernCommandBar shortcuts so pinned custom toolbar buttons work on this tab
        registerKeyboardAction(e -> preview(), mpv5.ui.toolbars.ModernCommandBar.PREVIEW, JComponent.WHEN_IN_FOCUSED_WINDOW);
        registerKeyboardAction(e -> pdf(), mpv5.ui.toolbars.ModernCommandBar.PDF, JComponent.WHEN_IN_FOCUSED_WINDOW);
        registerKeyboardAction(e -> print(), mpv5.ui.toolbars.ModernCommandBar.PRINT, JComponent.WHEN_IN_FOCUSED_WINDOW);
        registerKeyboardAction(e -> mail(), mpv5.ui.toolbars.ModernCommandBar.MAIL, JComponent.WHEN_IN_FOCUSED_WINDOW);
        registerKeyboardAction(e -> collectData(), mpv5.ui.toolbars.ModernCommandBar.SAVE, JComponent.WHEN_IN_FOCUSED_WINDOW);
        registerKeyboardAction(e -> refresh(), mpv5.ui.toolbars.ModernCommandBar.REVERT, JComponent.WHEN_IN_FOCUSED_WINDOW);
        registerKeyboardAction(e -> showSearchBar(true), mpv5.ui.toolbars.ModernCommandBar.FIND, JComponent.WHEN_IN_FOCUSED_WINDOW);

        reload(0);
    }

    // ------------------------------------------------------------- page builders
    private JComponent buildOverviewPage() {
        JPanel page = new JPanel(new BorderLayout(0, ModernTheme.px(12)));
        page.setBackground(ModernTheme.background());
        page.setBorder(ModernTheme.padding(14, 16));

        // Header
        JPanel header = new JPanel(new BorderLayout(ModernTheme.px(12), ModernTheme.px(4)));
        header.setOpaque(false);
        JPanel titleBox = new JPanel(new BorderLayout(0, ModernTheme.px(2)));
        titleBox.setOpaque(false);
        JLabel h = new JLabel(yabs.tr("title"));
        h.setFont(ModernTheme.font(6, Font.BOLD));
        titleBox.add(h, BorderLayout.NORTH);
        titleBox.add(Applets.plainHint(yabs.tr("overview.subtitle")), BorderLayout.CENTER);
        header.add(titleBox, BorderLayout.CENTER);

        PrimaryButton create = new PrimaryButton(yabs.tr("new.button"), null);
        create.addActionListener(e -> createFor(null));
        create.setEnabled(editable);
        JPanel createWrap = new JPanel(new FlowLayout(FlowLayout.RIGHT, 0, 0));
        createWrap.setOpaque(false);
        createWrap.add(create);
        header.add(createWrap, BorderLayout.EAST);

        // KPI tiles
        JPanel tiles = new JPanel(new GridLayout(1, 4, ModernTheme.px(10), 0));
        tiles.setOpaque(false);
        tiles.add(tileActive);
        tiles.add(tileDraft);
        tiles.add(tileNotSent);
        tiles.add(tileExpiring);

        JPanel north = new JPanel(new BorderLayout(0, ModernTheme.px(12)));
        north.setOpaque(false);
        north.add(header, BorderLayout.NORTH);
        north.add(tiles, BorderLayout.CENTER);
        page.add(north, BorderLayout.NORTH);

        // Main card with filter bar + table or empty state
        Card card = new Card(null);
        JPanel toolbar = new JPanel(new BorderLayout(ModernTheme.px(8), ModernTheme.px(4)));
        toolbar.setOpaque(false);
        JPanel chips = new JPanel(new WrapLayout(FlowLayout.LEFT, ModernTheme.px(6), ModernTheme.px(2)));
        chips.setOpaque(false);
        chips.add(filterAll);
        chips.add(filterActive);
        chips.add(filterDraft);
        chips.add(filterExpiring);
        chips.add(filterArchived);
        search.putClientProperty("JTextField.placeholderText", yabs.tr("search.lists"));
        search.setToolTipText(yabs.tr("search.lists"));
        PriceListDialogs.onType(search, this::showLists);

        JPanel rightTools = new JPanel(new FlowLayout(FlowLayout.RIGHT, ModernTheme.px(6), 0));
        rightTools.setOpaque(false);
        rightTools.add(search);
        rightTools.add(openSelectedButton);
        toolbar.add(chips, BorderLayout.CENTER);
        toolbar.add(rightTools, BorderLayout.EAST);
        card.addFull(toolbar);

        JScrollPane listScroll = new JScrollPane(listTable);
        listScroll.setBorder(BorderFactory.createLineBorder(ModernTheme.border()));

        JPanel emptyState = new JPanel(new BorderLayout(0, ModernTheme.px(10)));
        emptyState.setOpaque(false);
        emptyState.setBorder(ModernTheme.padding(36, 24));
        JLabel emptyTitle = new JLabel(yabs.tr("empty.title"), SwingConstants.CENTER);
        emptyTitle.setFont(ModernTheme.font(3, Font.BOLD));
        emptyTitle.setForeground(ModernTheme.foreground());
        JLabel emptyText = new JLabel("<html><div style='text-align:center'>" + yabs.tr("empty.text") + "</div></html>", SwingConstants.CENTER);
        emptyText.setForeground(ModernTheme.muted());
        JPanel emptyBtnWrap = new JPanel(new FlowLayout(FlowLayout.CENTER, 0, 0));
        emptyBtnWrap.setOpaque(false);
        PrimaryButton emptyCreate = new PrimaryButton(yabs.tr("new.button"), null);
        emptyCreate.setEnabled(editable);
        emptyCreate.addActionListener(e -> createFor(null));
        emptyBtnWrap.add(emptyCreate);
        JPanel emptyInner = new JPanel();
        emptyInner.setOpaque(false);
        emptyInner.setLayout(new BoxLayout(emptyInner, BoxLayout.Y_AXIS));
        emptyTitle.setAlignmentX(Component.CENTER_ALIGNMENT);
        emptyText.setAlignmentX(Component.CENTER_ALIGNMENT);
        emptyBtnWrap.setAlignmentX(Component.CENTER_ALIGNMENT);
        emptyInner.add(emptyTitle);
        emptyInner.add(Box.createVerticalStrut(ModernTheme.px(6)));
        emptyInner.add(emptyText);
        emptyInner.add(Box.createVerticalStrut(ModernTheme.px(14)));
        emptyInner.add(emptyBtnWrap);
        emptyState.add(emptyInner, BorderLayout.CENTER);

        overviewBody.setOpaque(false);
        overviewBody.add(listScroll, "table");
        overviewBody.add(emptyState, "empty");
        card.addFull(overviewBody, 1);

        page.add(card, BorderLayout.CENTER);
        return page;
    }

    private JComponent buildDetailPage() {
        JPanel page = new JPanel(new BorderLayout(0, ModernTheme.px(10)));
        page.setBackground(ModernTheme.background());
        page.setBorder(ModernTheme.padding(12, 16));

        // Top header bar
        JPanel header = new JPanel(new BorderLayout(ModernTheme.px(12), ModernTheme.px(6)));
        header.setOpaque(false);

        JButton back = ModernTheme.keyboardFocusable(new JButton("\u2190 " + yabs.tr("back.overview")));
        back.addActionListener(e -> showOverview());

        JPanel titleLine = new JPanel(new WrapLayout(FlowLayout.LEFT, ModernTheme.px(8), ModernTheme.px(0)));
        titleLine.setOpaque(false);
        titleLine.add(back);
        titleLine.add(title);
        titleLine.add(statusBadge);

        JPanel leftHead = new JPanel(new BorderLayout(0, ModernTheme.px(2)));
        leftHead.setOpaque(false);
        leftHead.add(titleLine, BorderLayout.NORTH);
        JPanel stateWrap = new JPanel(new FlowLayout(FlowLayout.LEFT, ModernTheme.px(4), 0));
        stateWrap.setOpaque(false);
        stateWrap.add(state);
        leftHead.add(stateWrap, BorderLayout.CENTER);

        JButton topPreview = ModernTheme.keyboardFocusable(new JButton(yabs.tr("menu.preview")));
        topPreview.addActionListener(e -> preview());
        JPanel rightHead = new JPanel(new FlowLayout(FlowLayout.RIGHT, ModernTheme.px(8), 0));
        PriceListDialogs.sameHeight(topPreview, moreButton, next);
        rightHead.setOpaque(false);
        rightHead.add(topPreview);
        rightHead.add(moreButton);
        rightHead.add(next);

        header.add(leftHead, BorderLayout.CENTER);
        header.add(rightHead, BorderLayout.EAST);

        // Stepper card strip + tab chips
        Card stepperCard = new Card(null);
        stepperCard.setBorder(BorderFactory.createEmptyBorder(ModernTheme.px(6), ModernTheme.px(12), ModernTheme.px(6), ModernTheme.px(12)));
        stepperCard.addFull(steps);

        JPanel navRow = new JPanel(new FlowLayout(FlowLayout.LEFT, ModernTheme.px(6), 0));
        navRow.setOpaque(false);
        navRow.add(tabPrices);
        navRow.add(tabCustomers);
        navRow.add(tabSettings);

        JPanel north = new JPanel(new BorderLayout(0, ModernTheme.px(8)));
        north.setOpaque(false);
        north.add(header, BorderLayout.NORTH);
        north.add(stepperCard, BorderLayout.CENTER);
        north.add(navRow, BorderLayout.SOUTH);
        page.add(north, BorderLayout.NORTH);

        // Tab cards
        tabCards.setOpaque(false);

        // 1. Prices tab
        Card pricesCard = new Card(null);
        pricesCard.addFull(prices, 1);
        tabCards.add(pricesCard, TAB_PRICES);

        // 2. Customers & shipping tab
        Card customersCard = new Card(null);
        JButton add = button("customers.add", this::addCustomers, false);
        JButton drop = button("customers.remove", this::removeCustomer, true);
        JButton order = button("customers.order", this::orderLists, true);
        JButton sendPreview = button("send.preview", this::preview, true);
        JButton sendMark = button("send.mark", this::markSent, true);
        JButton sendMail = button("send.mail", this::sendOne, true);
        add.setEnabled(editable);
        PriceListDialogs.sameHeight(add, drop, order, sendPreview, sendMark, sendMail);
        JPanel actions = new JPanel(new BorderLayout(ModernTheme.px(8), ModernTheme.px(4)));
        actions.setOpaque(false);
        actions.add(editable ? wrapRow(FlowLayout.LEFT, add, drop, order) : wrapRow(FlowLayout.LEFT), BorderLayout.WEST);
        actions.add(wrapRow(FlowLayout.RIGHT, sendPreview, sendMark, sendMail), BorderLayout.EAST);
        customersCard.addFull(actions);

        JScrollPane custScroll = new JScrollPane(customerTable);
        custScroll.setBorder(BorderFactory.createLineBorder(ModernTheme.border()));

        JPanel custEmpty = new JPanel(new BorderLayout());
        custEmpty.setOpaque(false);
        custEmpty.setBorder(ModernTheme.padding(32, 24));
        JPanel ceInner = new JPanel();
        ceInner.setOpaque(false);
        ceInner.setLayout(new BoxLayout(ceInner, BoxLayout.Y_AXIS));
        JLabel ceTitle = new JLabel(yabs.tr("customers.empty.title"));
        ceTitle.setFont(ModernTheme.font(2, Font.BOLD));
        ceTitle.setAlignmentX(Component.CENTER_ALIGNMENT);
        JLabel ceText = new JLabel(yabs.tr("customers.empty.text"));
        ceText.setForeground(ModernTheme.muted());
        ceText.setAlignmentX(Component.CENTER_ALIGNMENT);
        JButton ceBtn = new PrimaryButton(yabs.tr("customers.add"), null);
        ceBtn.setEnabled(editable);
        ceBtn.setAlignmentX(Component.CENTER_ALIGNMENT);
        ceBtn.addActionListener(e -> addCustomers());
        ceInner.add(ceTitle);
        ceInner.add(Box.createVerticalStrut(ModernTheme.px(6)));
        ceInner.add(ceText);
        ceInner.add(Box.createVerticalStrut(ModernTheme.px(12)));
        ceInner.add(ceBtn);
        custEmpty.add(ceInner, BorderLayout.CENTER);

        customersBody.setOpaque(false);
        customersBody.add(custScroll, "table");
        customersBody.add(custEmpty, "empty");
        customersCard.addFull(customersBody, 1);
        tabCards.add(customersCard, TAB_CUSTOMERS);

        // 3. Inline Settings & Discounts tab
        tabCards.add(buildSettingsTab(), TAB_SETTINGS);

        page.add(tabCards, BorderLayout.CENTER);
        return page;
    }

    private JComponent buildSettingsTab() {
        JPanel root = new JPanel(new BorderLayout(0, ModernTheme.px(8)));
        root.setOpaque(false);

        ResponsiveGrid grid = new ResponsiveGrid(ModernTheme.px(380), 2);
        grid.setOpaque(false);

        // Card 1: Name, validity & PDF display
        Card general = new Card(yabs.tr("edit.card"));
        editName.setEnabled(editable);
        editFrom.getDateChooser().setEnabled(editable);
        editTo.getDateChooser().setEnabled(editable);
        editLimited.setEnabled(editable);
        editDisplay.setEnabled(editable);
        editDecimals.setEnabled(editable);
        editShowStandard.setEnabled(editable);
        editNote.setEditable(editable);

        JPanel toPanel = new JPanel(new BorderLayout(ModernTheme.px(6), 0));
        toPanel.setOpaque(false);
        toPanel.add(editLimited, BorderLayout.WEST);
        toPanel.add(editTo.getDateChooser(), BorderLayout.CENTER);

        general.row(Card.field(yabs.tr("field.name"), editName));
        general.row(Card.field(yabs.tr("field.from"), editFrom.getDateChooser()), Card.field(yabs.tr("field.to"), toPanel));
        general.addFull(Applets.plainHint(yabs.tr("settings.validity.hint")));

        general.section(yabs.tr("settings.pdf.section"));
        general.row(Card.field(yabs.tr("field.display"), editDisplay, 2), Card.field(yabs.tr("field.decimals"), editDecimals));
        general.addFull(editShowStandard);
        general.addFull(Applets.plainHint(yabs.tr("settings.showStandard.hint")));
        general.row(Card.field(yabs.tr("field.note"), new JScrollPane(editNote)));

        // Card 2: Automatic discounts & product group rules
        Card discounts = new Card(yabs.tr("settings.discounts.card"));
        editGeneralDiscount.setEnabled(editable);
        discounts.addFull(Applets.plainHint(yabs.tr("settings.discounts.hint")));
        discounts.row(Card.field(yabs.tr("settings.general.label"), editGeneralDiscount));
        discounts.addFull(Applets.plainHint(yabs.tr("settings.general.hint")));

        discounts.section(yabs.tr("settings.groups.section"));
        discounts.addFull(Applets.plainHint(yabs.tr("settings.groups.hint")));
        JScrollPane groupScroll = new JScrollPane(editGroupTable);
        groupScroll.setBorder(BorderFactory.createLineBorder(ModernTheme.border()));
        groupScroll.setPreferredSize(new Dimension(ModernTheme.px(340), ModernTheme.px(190)));
        discounts.addFull(groupScroll, 1);

        grid.add(general);
        grid.add(discounts);

        JScrollPane sp = new JScrollPane(grid);
        sp.setBorder(BorderFactory.createEmptyBorder());
        sp.getViewport().setBackground(ModernTheme.background());
        sp.getVerticalScrollBar().setUnitIncrement(ModernTheme.px(16));
        root.add(sp, BorderLayout.CENTER);

        if (editable) {
            PriceListDialogs.sameHeight(resetSettingsBtn, saveSettingsBtn);
            JPanel bar = new JPanel(new FlowLayout(FlowLayout.RIGHT, ModernTheme.px(8), ModernTheme.px(6)));
            bar.setBackground(ModernTheme.cardBackground());
            bar.setBorder(BorderFactory.createMatteBorder(1, 0, 0, 0, ModernTheme.border()));
            bar.add(resetSettingsBtn);
            bar.add(saveSettingsBtn);
            root.add(bar, BorderLayout.SOUTH);
        }
        return root;
    }

    private void showOverview() {
        prices.stopEditing();
        currentPage = PAGE_OVERVIEW;
        pageLayout.show(pages, PAGE_OVERVIEW);
        refresh(0);
    }

    private void showDetail() {
        currentPage = PAGE_DETAIL;
        pageLayout.show(pages, PAGE_DETAIL);
    }

    private void showTab(String tab) {
        prices.stopEditing();
        if (editGroupTable.isEditing()) {
            editGroupTable.getCellEditor().stopCellEditing();
        }
        currentTab = tab;
        if (TAB_PRICES.equals(tab)) {
            tabPrices.setSelected(true);
        } else if (TAB_CUSTOMERS.equals(tab)) {
            tabCustomers.setSelected(true);
        } else {
            tabSettings.setSelected(true);
            fillInlineSettings();
        }
        tabLayout.show(tabCards, tab);
    }

    private void setFilter(OverviewFilter f) {
        overviewFilter = f;
        switch (f) {
            case ALL:
                filterAll.setSelected(true);
                break;
            case ACTIVE:
                filterActive.setSelected(true);
                break;
            case DRAFT:
                filterDraft.setSelected(true);
                break;
            case EXPIRING:
                filterExpiring.setSelected(true);
                break;
            case ARCHIVED:
                filterArchived.setSelected(true);
                break;
        }
        showLists();
    }

    private void openSelectedFromTable() {
        int r = listTable.getSelectedRow();
        if (r >= 0 && r < shown.size()) {
            open(shown.get(r));
            showDetail();
        }
    }

    // ------------------------------------------------------------- helpers
    private static JPanel wrapRow(int align, Component... c) {
        JPanel p = new JPanel(new WrapLayout(align, ModernTheme.px(6), ModernTheme.px(2)));
        p.setOpaque(false);
        for (Component x : c) {
            p.add(x);
        }
        return p;
    }

    private JButton button(String key, Runnable action, boolean needsCustomer) {
        JButton b = ModernTheme.keyboardFocusable(new JButton(yabs.tr(key)));
        b.addActionListener(e -> action.run());
        if (needsCustomer) {
            single.add(b);
        }
        return b;
    }

    private DefaultTableModel readOnly(String... keys) {
        Object[] names = new Object[keys.length];
        for (int i = 0; i < keys.length; i++) {
            names[i] = yabs.tr(keys[i]);
        }
        return new DefaultTableModel(names, 0) {
            private static final long serialVersionUID = 1L;

            @Override
            public boolean isCellEditable(int row, int column) {
                return false;
            }
        };
    }

    private static void widths(JTable t, int... w) {
        for (int i = 0; i < w.length; i++) {
            t.getColumnModel().getColumn(i).setPreferredWidth(ModernTheme.px(w[i]));
        }
    }

    private void failed(Exception e) {
        Log.Debug(PriceListPanel.class, e);
        yabs.error(yabs.tr("error", String.valueOf(e.getMessage())));
    }

    private interface Work {

        void run(Connection c) throws Exception;
    }

    private void with(Work w) {
        try {
            w.run(PriceListStore.connection());
        } catch (Exception e) {
            failed(e);
        }
    }

    private static String groupPath(int group, Catalog c) {
        String s = "";
        Integer g = group;
        for (int depth = 0; g != null && g > 0 && depth < 50; depth++) {
            s = c.groups.getOrDefault(g, "") + (s.isEmpty() ? "" : " / " + s);
            Integer up = c.parents.get(g);
            g = g.equals(up) ? null : up;
        }
        return s;
    }

    // ------------------------------------------------------------- the lists
    /**
     * Reads everything again, also products changed elsewhere.
     *
     * @param select the list to open directly in detail view, 0: keep current view
     */
    void reload(int select) {
        catalog = PriceListService.catalog();
        if (select > 0) {
            refresh(select);
            if (list != null) {
                showDetail();
            }
        } else {
            refresh(PAGE_DETAIL.equals(currentPage) && list != null ? list.id : 0);
        }
    }

    /**
     * Reads the lists again and optionally updates the opened list
     */
    private void refresh(int id) {
        if (catalog.articles.isEmpty()) {
            catalog = PriceListService.catalog();
        }
        with(c -> {
            lists.clear();
            lists.addAll(PriceListStore.all(c));
            lastCounts = PriceListStore.counts(c);
            PriceList found = null;
            for (PriceList l : lists) {
                if (l.id == id) {
                    found = l;
                    break;
                }
            }
            if (found != null && PriceRules.ARCHIVED.equals(found.status)) {
                setFilter(OverviewFilter.ARCHIVED);
            }
            updateTiles();
            showLists();
            if (found != null) {
                open(found);
            } else if (id == 0 && PAGE_DETAIL.equals(currentPage)) {
                list = null;
                showOverview();
            }
        });
    }

    private void updateTiles() {
        LocalDate today = LocalDate.now();
        int remindDays = PriceListStore.Settings.load().remindDays;
        int activeCount = 0;
        int draftCount = 0;
        int notSentCount = 0;
        int expiringCount = PriceListPlugin.ending(lists, today, remindDays).size();
        for (PriceList l : lists) {
            if (l.isActive() && l.isValid(today)) {
                activeCount++;
                int[] n = lastCounts.getOrDefault(l.id, new int[3]);
                notSentCount += Math.max(0, n[1] - n[2]);
            } else if (PriceRules.DRAFT.equals(l.status)) {
                draftCount++;
            }
        }
        tileActive.set(activeCount, yabs.tr("tile.active.detail"));
        tileDraft.set(draftCount, yabs.tr("tile.draft.detail"));
        tileNotSent.set(notSentCount, yabs.tr("tile.notSent.detail"));
        tileExpiring.set(expiringCount, yabs.tr("tile.expiring.detail", String.valueOf(remindDays)));
    }

    private void showLists() {
        LocalDate today = LocalDate.now();
        int remindDays = PriceListStore.Settings.load().remindDays;
        List<PriceList> ending = PriceListPlugin.ending(lists, today, remindDays);
        String[] words = search.getText().toLowerCase(Locale.ROOT).trim().split("\\s+");
        filling = true;
        shown.clear();
        listModel.setRowCount(0);
        for (PriceList l : lists) {
            boolean isArchived = PriceRules.ARCHIVED.equals(l.status);
            boolean matchesFilter;
            switch (overviewFilter) {
                case ACTIVE:
                    matchesFilter = l.isActive() && l.isValid(today);
                    break;
                case DRAFT:
                    matchesFilter = PriceRules.DRAFT.equals(l.status);
                    break;
                case EXPIRING:
                    matchesFilter = ending.contains(l);
                    break;
                case ARCHIVED:
                    matchesFilter = isArchived;
                    break;
                default:
                    matchesFilter = !isArchived;
            }
            if (!matchesFilter || !PriceListDialogs.matches(l.name, words)) {
                continue;
            }
            int[] n = lastCounts.getOrDefault(l.id, new int[3]);
            List<String> what = new ArrayList<String>();
            if (l.discount != null) {
                what.add(yabs.tr("prices.general", PriceListDocument.number(l.discount)));
            }
            if (!l.groups.isEmpty()) {
                what.add(yabs.tr("prices.groups", String.valueOf(l.groups.size())));
            }
            if (n[0] > 0) {
                what.add(yabs.tr("prices.articles", String.valueOf(n[0])));
            }
            shown.add(l);
            listModel.addRow(new Object[]{l.name, status(l, today, yabs::tr), PriceListDocument.validity(l, yabs::tr),
                String.join(", ", what), n[1], n[1] == 0 ? "" : n[2] + " / " + n[1]});
            if (list != null && l.id == list.id) {
                listTable.setRowSelectionInterval(shown.size() - 1, shown.size() - 1);
            }
        }
        filling = false;
        boolean hasAnyLists = !lists.isEmpty();
        overviewBodyLayout.show(overviewBody, hasAnyLists ? "table" : "empty");
        openSelectedButton.setEnabled(listTable.getSelectedRow() >= 0 && listTable.getSelectedRow() < shown.size());
    }

    static String status(PriceList l, LocalDate today, PriceListDocument.Texts t) {
        if (!l.isActive()) {
            return t.tr("status." + l.status);
        }
        return l.validFrom != null && l.validFrom.isAfter(today) ? t.tr("status.future", PriceListDocument.day(l.validFrom))
                : t.tr(l.isValid(today) ? "status.ACTIVE" : "status.expired");
    }

    private Color statusColor(PriceList l) {
        LocalDate today = LocalDate.now();
        if (PriceRules.ARCHIVED.equals(l.status)) {
            return ModernTheme.muted();
        }
        if (!l.isActive()) {
            return ModernTheme.accent();
        }
        if (l.validFrom != null && l.validFrom.isAfter(today)) {
            return ModernTheme.accent();
        }
        return l.isValid(today) ? GREEN : Applets.DANGER;
    }

    private void open(PriceList l) {
        boolean other = list == null || l == null || list.id != l.id;
        list = l;
        if (l == null) {
            return;
        }
        for (int i = 0; i < shown.size(); i++) {
            if (shown.get(i).id == l.id && listTable.getSelectedRow() != i) {
                filling = true;
                listTable.setRowSelectionInterval(i, i);
                filling = false;
            }
        }
        if (other) {
            receivers.clear();
            customersKnown = false;
        }
        with(c -> {
            hasPrices = l.discount != null || !l.groups.isEmpty() || !PriceListStore.entries(c, l.id, 0).isEmpty();
            prices.setList(l, catalog);
        });
        fillInlineSettings();
        head();
        loadCustomers();
    }

    // ------------------------------------------------------------- inline settings
    private void fillInlineSettings() {
        if (list == null) {
            return;
        }
        editName.setText(list.name);
        editFrom.setDate(PriceListService.date(list.validFrom == null ? LocalDate.now() : list.validFrom));
        editLimited.setSelected(list.validTo != null);
        editTo.setDate(PriceListService.date(list.validTo == null ? LocalDate.of(LocalDate.now().getYear(), 12, 31) : list.validTo));
        editTo.getDateChooser().setVisible(list.validTo != null);
        editDisplay.setSelectedIndex(list.gross ? 1 : 0);
        editDecimals.setValue(Math.max(0, Math.min(4, list.decimals)));
        editShowStandard.setSelected(list.showStandard);
        editNote.setText(list.note == null ? "" : list.note);
        editGeneralDiscount.setText(list.discount == null ? "" : PriceListDocument.number(list.discount));

        editGroupIds.clear();
        editGroupIds.addAll(catalog.groups.keySet());
        editGroupIds.sort((a, b) -> groupPath(a, catalog).compareToIgnoreCase(groupPath(b, catalog)));
        editGroupModel.setRowCount(0);
        for (Integer id : editGroupIds) {
            BigDecimal d = list.groups.get(id);
            editGroupModel.addRow(new Object[]{groupPath(id, catalog), d == null ? "" : PriceListDocument.number(d)});
        }
    }

    private void saveInlineSettings() {
        if (list == null || !editable) {
            return;
        }
        if (editGroupTable.isEditing()) {
            editGroupTable.getCellEditor().stopCellEditing();
        }
        String nameVal = editName.getText().trim();
        if (nameVal.isEmpty()) {
            yabs.notify(yabs.tr("problem.name"));
            return;
        }
        LocalDate fromVal = PriceListService.local(editFrom.getDate());
        LocalDate toVal = editLimited.isSelected() ? PriceListService.local(editTo.getDate()) : null;
        if (toVal != null && toVal.isBefore(fromVal)) {
            yabs.notify(yabs.tr("problem.dates"));
            return;
        }
        String genText = editGeneralDiscount.getText().trim();
        BigDecimal genVal = PriceListService.decimal(genText);
        if (!genText.isEmpty() && !PriceListDialogs.isPercent(genVal)) {
            yabs.notify(yabs.tr("problem.percent"));
            return;
        }
        Map<Integer, BigDecimal> groups = new HashMap<Integer, BigDecimal>();
        for (int i = 0; i < editGroupIds.size(); i++) {
            String s = String.valueOf(editGroupModel.getValueAt(i, 1)).trim();
            BigDecimal d = PriceListService.decimal(s);
            if (!s.isEmpty() && !PriceListDialogs.isPercent(d)) {
                yabs.notify(yabs.tr("problem.percent"));
                return;
            }
            if (d != null) {
                groups.put(editGroupIds.get(i), d);
            }
        }
        with(c -> {
            list.name = nameVal;
            list.validFrom = fromVal;
            list.validTo = toVal;
            list.decimals = ((Number) editDecimals.getValue()).intValue();
            list.gross = editDisplay.getSelectedIndex() == 1;
            list.showStandard = editShowStandard.isSelected();
            list.note = editNote.getText();
            list.discount = genVal;
            list.groups = groups;
            PriceListStore.save(c, list);
            yabs.notify(yabs.tr("settings.saved"));
            refresh(list.id);
        });
    }

    // ------------------------------------------------------------- customers
    /**
     * The state of the shipping needs the prices of each customer: in the
     * background
     */
    private void loadCustomers() {
        final int ticket = ++loading;
        final PriceList l = list;
        final Catalog cat = catalog;
        yabs.background(() -> {
            List<Receiver> r = new ArrayList<Receiver>();
            try {
                Connection c = PriceListStore.connection();
                List<Sent> sent = PriceListStore.sent(c, l.id, 0);
                Map<Integer, Map<Integer, List<Entry>>> cache = new HashMap<Integer, Map<Integer, List<Entry>>>();
                for (int id : PriceListStore.customers(c, l.id)) {
                    Contact contact = PriceListService.contact(id);
                    if (contact == null) {
                        continue;
                    }
                    Receiver x = new Receiver();
                    x.contact = contact;
                    x.mail = PriceListMail.of(yabs, c, l, contact, cat, cache);
                    x.shipping = PriceListService.shipping(sent, id, x.mail.digest);
                    for (Sent s : sent) {
                        if (x.last == null && s.contactId == id) {
                            x.last = s;
                        }
                    }
                    for (PriceList o : PriceListStore.ofCustomer(c, id)) {
                        if (!PriceRules.ARCHIVED.equals(o.status)) {
                            x.lists++;
                            x.position = o.id == l.id ? x.lists : x.position;
                        }
                    }
                    r.add(x);
                }
                r.sort((a, b) -> PriceListService.name(a.contact).compareToIgnoreCase(PriceListService.name(b.contact)));
            } catch (SQLException e) {
                throw new IllegalStateException(e);
            }
            return r;
        }, r -> {
            if (ticket == loading) {
                showCustomers(r);
            }
        });
    }

    private void showCustomers(List<Receiver> r) {
        List<Integer> selected = new ArrayList<Integer>();
        for (Receiver x : selectedReceivers()) {
            selected.add(x.contact.__getIDS());
        }
        receivers.clear();
        receivers.addAll(r);
        customersKnown = true;
        customerModel.setRowCount(0);
        for (Receiver x : r) {
            String when = x.last == null ? "" : x.last.at.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM));
            String to = x.last == null || x.last.recipient.isEmpty() ? yabs.tr("sent.otherWay") : x.last.recipient;
            String address = PriceListMail.address(x.contact);
            customerModel.addRow(new Object[]{PriceListService.name(x.contact), PriceListService.nn(x.contact.__getCNumber()),
                address.isEmpty() ? yabs.tr("mail.none") : address,
                x.lists < 2 ? "" : yabs.tr("priority.of", String.valueOf(x.position), String.valueOf(x.lists)),
                yabs.tr("shipping." + x.shipping.name(), when, to)});
            if (selected.contains(x.contact.__getIDS())) {
                customerTable.addRowSelectionInterval(customerModel.getRowCount() - 1, customerModel.getRowCount() - 1);
            }
        }
        customersBodyLayout.show(customersBody, r.isEmpty() ? "empty" : "table");
        head();
        buttons();
    }

    private List<Receiver> selectedReceivers() {
        List<Receiver> l = new ArrayList<Receiver>();
        for (int i : customerTable.getSelectedRows()) {
            if (i < receivers.size()) {
                l.add(receivers.get(i));
            }
        }
        return l;
    }

    private void buttons() {
        for (JButton b : single) {
            b.setEnabled(customerTable.getSelectedRowCount() > 0);
        }
    }

    // ------------------------------------------------------------- the steps
    static Step next(PriceList l, boolean hasPrices, int customers, int open, boolean successor, LocalDate today, int remindDays) {
        if (PriceRules.ARCHIVED.equals(l.status)) {
            return Step.DONE;
        }
        boolean ends = l.validTo != null && !l.validTo.isAfter(today.plusDays(remindDays));
        if (l.isActive() && l.validTo != null && l.validTo.isBefore(today)) {
            return successor ? Step.DONE : Step.RENEW;
        }
        return !hasPrices ? Step.PRICES : customers == 0 ? Step.CUSTOMERS : !l.isActive() ? Step.RELEASE
                : open > 0 ? Step.SEND : ends && !successor ? Step.RENEW : Step.DONE;
    }

    private int openCount() {
        int n = 0;
        for (Receiver r : receivers) {
            n += r.shipping == Shipping.SENT ? 0 : 1;
        }
        return n;
    }

    private boolean hasSuccessor() {
        for (PriceList l : lists) {
            if (l.replacesId == list.id) {
                return true;
            }
        }
        return false;
    }

    private Step step() {
        return next(list, hasPrices, receivers.size(), openCount(), hasSuccessor(), LocalDate.now(), PriceListStore.Settings.load().remindDays);
    }

    private void head() {
        if (list == null) {
            return;
        }
        Step now = step();
        title.setText(list.name);
        Color sc = statusColor(list);
        statusBadge.setText(status(list, LocalDate.now(), yabs::tr));
        statusBadge.setForeground(Color.WHITE);
        statusBadge.setBackground(sc);
        state.setText(PriceListDocument.validity(list, yabs::tr)
                + (list.gross ? "  \u00b7  " + yabs.tr("field.gross") : "  \u00b7  " + yabs.tr("field.net")));

        boolean[] done = {hasPrices, !receivers.isEmpty(), list.isActive(), list.isActive() && !receivers.isEmpty() && openCount() == 0};
        steps.removeAll();
        for (int i = 0; i < done.length; i++) {
            final Step s = Step.values()[i];
            JLabel l = new JLabel((done[i] ? "\u2713 " : (i + 1) + ". ") + yabs.tr("step." + s.name()));
            l.setFont(ModernTheme.font(0, s == now ? Font.BOLD : Font.PLAIN));
            l.setForeground(s == now ? ModernTheme.accent() : done[i] ? GREEN : ModernTheme.muted());
            l.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            l.setBorder(BorderFactory.createEmptyBorder(ModernTheme.px(2), ModernTheme.px(6), ModernTheme.px(2), ModernTheme.px(6)));
            l.addMouseListener(new MouseAdapter() {
                @Override
                public void mouseClicked(MouseEvent e) {
                    jumpToStep(s);
                }
            });
            steps.add(l);
            if (i < done.length - 1) {
                JLabel arrow = new JLabel("\u2192");
                arrow.setForeground(ModernTheme.muted());
                steps.add(arrow);
            }
        }
        steps.revalidate();
        steps.repaint();
        next.setText(yabs.tr("next." + now.name(), String.valueOf(openCount())));
        next.setVisible(now != Step.DONE && now != Step.CUSTOMERS && customersKnown && (editable || now == Step.SEND));
        tabCustomers.setText(yabs.tr("tab.customers") + (receivers.isEmpty() ? "" : " (" + receivers.size() + ")"));
    }

    private void jumpToStep(Step s) {
        switch (s) {
            case PRICES:
                showTab(TAB_PRICES);
                break;
            case CUSTOMERS:
                showTab(TAB_CUSTOMERS);
                break;
            case RELEASE:
                if (editable && !list.isActive()) {
                    release();
                }
                break;
            case SEND:
                showTab(TAB_CUSTOMERS);
                break;
            default:
        }
    }

    private void doNext() {
        prices.stopEditing();
        switch (step()) {
            case PRICES:
                showTab(TAB_PRICES);
                prices.focusPrices();
                break;
            case CUSTOMERS:
                addCustomers();
                break;
            case RELEASE:
                release();
                break;
            case SEND:
                showTab(TAB_CUSTOMERS);
                sendAll();
                break;
            case RENEW:
                renew();
                break;
            default:
        }
    }

    private void rebuildMoreMenu() {
        moreMenu.removeAll();
        if (list == null) {
            return;
        }
        if (editable) {
            item(moreMenu, "menu.documents", this::fromDocuments);
            moreMenu.addSeparator();
        }
        item(moreMenu, "menu.preview", () -> pdf(null));
        item(moreMenu, "menu.odt", () -> odt(null));
        item(moreMenu, "menu.html", this::html);
        item(moreMenu, "menu.csv", this::csv);
        if (editable) {
            moreMenu.addSeparator();
            item(moreMenu, "menu.renew", this::renew);
            if (list.isActive()) {
                item(moreMenu, "menu.draft", () -> changeStatus(PriceRules.DRAFT, "menu.draft", "draft.ask"));
            }
            if (PriceRules.ARCHIVED.equals(list.status)) {
                item(moreMenu, "menu.restore", () -> changeStatus(PriceRules.DRAFT, null, null));
            } else {
                item(moreMenu, "menu.archive", () -> changeStatus(PriceRules.ARCHIVED, "menu.archive", "archive.ask"));
            }
            item(moreMenu, "menu.delete", this::delete);
        }
    }

    private void item(JPopupMenu m, String key, Runnable r) {
        JMenuItem i = new JMenuItem(yabs.tr(key));
        i.addActionListener(e -> {
            prices.stopEditing();
            r.run();
        });
        m.add(i);
    }

    // ------------------------------------------------------------- actions
    /**
     * @param customer null: no customer yet
     */
    void createFor(Contact customer) {
        if (!editable) {
            yabs.notify(yabs.tr("problem.rights"));
            return;
        }
        catalog = PriceListService.catalog();
        PriceList l = PriceListDialogs.create(this, yabs, catalog, customer);
        if (l != null) {
            search.setText("");
            reload(l.id);
            showDetail();
            showTab(TAB_PRICES);
        }
    }

    private void addCustomers() {
        with(c -> {
            List<Integer> ids = PriceListDialogs.customers(this, yabs, PriceListStore.customers(c, list.id));
            for (int id : ids) {
                PriceListStore.assign(c, list.id, id);
            }
            if (!ids.isEmpty()) {
                showTab(TAB_CUSTOMERS);
                refresh(list.id);
            }
        });
    }

    private void removeCustomer() {
        List<Receiver> l = selectedReceivers();
        if (l.isEmpty() || !PriceListDialogs.ask(this, yabs, yabs.tr("customers.remove"), yabs.tr("customers.remove.ask", String.valueOf(l.size())))) {
            return;
        }
        with(c -> {
            for (Receiver r : l) {
                PriceListStore.unassign(c, list.id, r.contact.__getIDS());
            }
            refresh(list.id);
        });
    }

    private void orderLists() {
        List<Receiver> l = selectedReceivers();
        if (l.size() != 1) {
            yabs.notify(yabs.tr("problem.one"));
            return;
        }
        PriceListDialogs.order(this, yabs, l.get(0).contact, () -> {
            List<PriceList> r = new ArrayList<PriceList>();
            with(c -> r.addAll(PriceListStore.ofCustomer(c, l.get(0).contact.__getIDS())));
            return r;
        });
        refresh(list.id);
    }

    private void fromDocuments() {
        with(c -> {
            Contact contact = receivers.size() == 1 ? receivers.get(0).contact : mpv5.ui.dialogs.ChooseCustomerDialog.choose(this, null);
            if (contact != null) {
                int n = PriceListService.addLastPrices(c, list, contact.__getIDS(), catalog);
                yabs.notify(n == 0 ? yabs.tr("documents.none") : yabs.tr("documents.done", String.valueOf(n)));
                refresh(list.id);
            }
        });
    }

    private void renew() {
        PriceList l = PriceListDialogs.renew(this, yabs, list);
        if (l != null) {
            refresh(l.id);
            showDetail();
            showTab(TAB_PRICES);
        }
    }

    private void changeStatus(String status, String key, String question) {
        if (question != null && !PriceListDialogs.ask(this, yabs, yabs.tr(key), yabs.tr(question, list.name))) {
            return;
        }
        with(c -> {
            list.status = status;
            PriceListStore.save(c, list);
            if (PriceRules.ARCHIVED.equals(status) && overviewFilter != OverviewFilter.ARCHIVED) {
                refresh(0);
                showOverview();
            } else {
                refresh(list.id);
            }
        });
    }

    private void delete() {
        if (!PriceListDialogs.ask(this, yabs, yabs.tr("menu.delete"), yabs.tr("delete.ask", list.name))) {
            return;
        }
        with(c -> {
            for (Sent s : PriceListStore.sent(c, list.id, 0)) {
                PriceListService.deleteFile(yabs.dataFolder(), s);
            }
            PriceListStore.delete(c, list.id);
            list = null;
            refresh(0);
            showOverview();
        });
    }

    private void release() {
        with(c -> {
            List<Line> all = PriceListService.lines(c, list, 0, catalog);
            if (all.isEmpty()) {
                yabs.notify(yabs.tr("problem.noArticles"));
                return;
            }
            StringBuilder b = new StringBuilder(yabs.tr("release.text", list.name, PriceListDocument.validity(list, yabs::tr),
                    String.valueOf(receivers.size()), String.valueOf(all.size())));
            int loss = 0;
            for (Line l : all) {
                for (BigDecimal p : l.prices.values()) {
                    if (l.article.cost.signum() > 0 && p.compareTo(l.article.cost) < 0) {
                        loss++;
                        break;
                    }
                }
            }
            List<String> hints = new ArrayList<String>();
            if (loss > 0) {
                hints.add(yabs.tr("release.loss", String.valueOf(loss)));
            }
            int noMail = 0;
            for (Receiver r : receivers) {
                noMail += PriceListMail.address(r.contact).isEmpty() ? 1 : 0;
            }
            if (noMail > 0) {
                hints.add(yabs.tr("release.noMail", String.valueOf(noMail)));
            }
            LocalDate from = list.validFrom != null ? list.validFrom : LocalDate.now();
            PriceList old = list.replacesId > 0 ? PriceListStore.load(c, list.replacesId) : null;
            if (old != null && (old.validTo == null || !old.validTo.isBefore(from))) {
                hints.add(yabs.tr("release.replaces", old.name, PriceListDocument.day(from.minusDays(1))));
            }
            for (String h : hints) {
                b.append("\n\u2022 ").append(h);
            }
            if (PriceListDialogs.ask(this, yabs, yabs.tr("next.RELEASE"), b.toString())) {
                PriceListService.release(c, list);
                showTab(TAB_CUSTOMERS);
                refresh(list.id);
            }
        });
    }

    // ------------------------------------------------------------- sending

    /**
     * @param r null: the list without customer
     */
    private void pdf(Receiver r) {
        with(c -> {
            PriceListMail m = r != null ? r.mail : PriceListMail.of(yabs, c, list, null, catalog, new HashMap<Integer, Map<Integer, List<Entry>>>());
            yabs.openFile(m.pdf());
        });
    }

    private void odt(Receiver r) {
        with(c -> {
            PriceListMail m = r != null ? r.mail : PriceListMail.of(yabs, c, list, null, catalog, new HashMap<Integer, Map<Integer, List<Entry>>>());
            yabs.openFile(m.odt());
        });
    }

    private void html() {
        with(c -> {
            PriceListMail m = PriceListMail.of(yabs, c, list, null, catalog, new HashMap<Integer, Map<Integer, List<Entry>>>());
            DialogForFile d = new DialogForFile(DialogForFile.FILES_ONLY, m.fileName() + ".html");
            if (d.saveFile()) {
                File f = PriceListDocument.html(d.getFile(), prices.table());
                yabs.openFile(f);
                yabs.notify(yabs.tr("csv.done", f.getName()));
            }
        });
    }

    private void csv() {
        with(c -> {
            PriceListMail m = PriceListMail.of(yabs, c, list, null, catalog, new HashMap<Integer, Map<Integer, List<Entry>>>());
            DialogForFile d = new DialogForFile(DialogForFile.FILES_ONLY, m.fileName() + ".csv");
            if (d.saveFile()) {
                Files.write(d.getFile().toPath(), PriceListDocument.csv(list, m.lines, m.letter(), yabs::tr).getBytes(StandardCharsets.UTF_8));
                yabs.notify(yabs.tr("csv.done", d.getFile().getName()));
            }
        });
    }

    private boolean maySend() {
        if (!list.isActive()) {
            yabs.notify(yabs.tr("problem.notReleased"));
            return false;
        }
        return true;
    }

    private void markSent() {
        List<Receiver> l = selectedReceivers();
        if (l.isEmpty() || !maySend() || !PriceListDialogs.ask(this, yabs, yabs.tr("send.mark"), yabs.tr("send.mark.ask", String.valueOf(l.size())))) {
            return;
        }
        with(c -> {
            for (Receiver r : l) {
                r.mail.record(r.mail.pdf(), "");
            }
            refresh(list.id);
        });
    }

    private void sendOne() {
        List<Receiver> l = selectedReceivers();
        if (l.isEmpty() || !maySend() || !mailReady()) {
            return;
        }
        if (l.size() > 1) {
            send(l);
            return;
        }
        Receiver r = l.get(0);
        with(c -> {
            File pdf = r.mail.pdf();
            List<String> log = java.util.Collections.synchronizedList(new ArrayList<String>());
            SimpleMail m = r.mail.mail(log);
            if (!MailPreviewDialog.confirm(m, java.util.Collections.singletonList(pdf))) {
                return;
            }
            final int id = list.id;
            yabs.background(() -> {
                try {
                    m.set(pdf, null);
                    if (m.isSent()) {
                        r.mail.record(pdf, m.getRecipientsAddress());
                        return yabs.tr("send.done", "1");
                    }
                } catch (Exception e) {
                    Log.Debug(PriceListPanel.class, e);
                    log.add(String.valueOf(e.getMessage()));
                }
                return yabs.tr("send.failed") + "\n" + String.join("\n", log);
            }, message -> {
                yabs.popup(message);
                sent(id);
            });
        });
    }

    private void sent(int id) {
        if (list != null && list.id == id) {
            refresh(id);
        } else {
            refresh(0);
        }
    }

    private boolean mailReady() {
        if (!PriceListMail.isMailConfigured()) {
            JOptionPane.showMessageDialog(this, yabs.tr("mail.notConfigured"), yabs.tr("send.mail"), JOptionPane.INFORMATION_MESSAGE);
            return false;
        }
        return true;
    }

    private void sendAll() {
        List<Receiver> l = new ArrayList<Receiver>();
        for (Receiver r : receivers) {
            if (r.shipping != Shipping.SENT) {
                l.add(r);
            }
        }
        if (maySend() && mailReady()) {
            if (l.size() == 1) {
                int i = receivers.indexOf(l.get(0));
                customerTable.setRowSelectionInterval(i, i);
                sendOne();
            } else {
                send(l);
            }
        }
    }

    private void send(List<Receiver> all) {
        List<Receiver> to = new ArrayList<Receiver>();
        List<String> without = new ArrayList<String>();
        StringBuilder names = new StringBuilder();
        for (Receiver r : all) {
            if (PriceListMail.address(r.contact).isEmpty()) {
                without.add(PriceListService.name(r.contact));
            } else {
                to.add(r);
                if (to.size() <= 15) {
                    names.append("\n\u2022 ").append(PriceListService.name(r.contact)).append(" \u2013 ").append(PriceListMail.address(r.contact));
                }
            }
        }
        if (to.size() > 15) {
            names.append("\n\u2026 ").append(yabs.tr("send.more", String.valueOf(to.size() - 15)));
        }
        String missing = without.isEmpty() ? "" : "\n\n" + yabs.tr("send.withoutMail", String.join(", ", without.subList(0, Math.min(10, without.size())))
                + (without.size() > 10 ? " \u2026" : ""));
        if (to.isEmpty()) {
            JOptionPane.showMessageDialog(this, missing.trim(), yabs.tr("send.mail"), JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        if (!PriceListDialogs.ask(this, yabs, yabs.tr("send.now"), yabs.tr("send.ask", list.name, String.valueOf(to.size())) + names + missing)) {
            return;
        }
        final int id = list.id;
        next.setEnabled(false);
        yabs.notify(yabs.tr("send.running", String.valueOf(to.size())));
        yabs.background(() -> {
            int ok = 0;
            StringBuilder problems = new StringBuilder();
            for (Receiver r : to) {
                String problem = r.mail.send();
                if (problem == null) {
                    ok++;
                } else {
                    problems.append("\n\u2022 ").append(PriceListService.name(r.contact)).append(": ").append(problem);
                }
            }
            return yabs.tr("send.done", String.valueOf(ok)) + (problems.length() == 0 ? "" : "\n\n" + yabs.tr("send.problems") + problems);
        }, message -> {
            next.setEnabled(true);
            yabs.popup(message);
            sent(id);
        });
    }

    // ------------------------------------------------------------- renderers
    private final class ListTableRenderer extends DefaultTableCellRenderer {

        private static final long serialVersionUID = 1L;

        @Override
        public Component getTableCellRendererComponent(JTable t, Object v, boolean s, boolean f, int row, int col) {
            super.getTableCellRendererComponent(t, v, s, f, row, col);
            int c = t.convertColumnIndexToModel(col);
            setBorder(BorderFactory.createEmptyBorder(0, ModernTheme.px(8), 0, ModernTheme.px(8)));
            setHorizontalAlignment(c >= 4 ? RIGHT : LEFT);
            if (!s && row < shown.size()) {
                PriceList l = shown.get(row);
                if (c == 0) {
                    setFont(t.getFont().deriveFont(Font.BOLD));
                    setForeground(t.getForeground());
                } else if (c == 1) {
                    setFont(t.getFont().deriveFont(Font.BOLD));
                    setForeground(statusColor(l));
                } else if (c == 3) {
                    setFont(t.getFont());
                    setForeground(ModernTheme.muted());
                } else {
                    setFont(t.getFont());
                    setForeground(t.getForeground());
                }
            }
            return this;
        }
    }

    private final class CustomerTableRenderer extends DefaultTableCellRenderer {

        private static final long serialVersionUID = 1L;

        @Override
        public Component getTableCellRendererComponent(JTable t, Object v, boolean s, boolean f, int row, int col) {
            super.getTableCellRendererComponent(t, v, s, f, row, col);
            int c = t.convertColumnIndexToModel(col);
            setBorder(BorderFactory.createEmptyBorder(0, ModernTheme.px(8), 0, ModernTheme.px(8)));
            if (!s && row < receivers.size()) {
                Receiver r = receivers.get(row);
                if (c == 0) {
                    setFont(t.getFont().deriveFont(Font.BOLD));
                    setForeground(t.getForeground());
                } else if (c == 2 && PriceListMail.address(r.contact).isEmpty()) {
                    setFont(t.getFont());
                    setForeground(Applets.DANGER);
                } else if (c == 4) {
                    setFont(t.getFont().deriveFont(Font.BOLD));
                    setForeground(r.shipping == Shipping.SENT ? GREEN : r.shipping == Shipping.CHANGED ? AMBER : ModernTheme.muted());
                } else {
                    setFont(t.getFont());
                    setForeground(t.getForeground());
                }
            }
            return this;
        }
    }

    // ------------------------------------------------------------- DataPanel / ExportablePanel
    @Override
    public boolean collectData() {
        prices.stopEditing();
        if (list != null && editable && TAB_SETTINGS.equals(currentTab)) {
            saveInlineSettings();
        }
        return true;
    }

    @Override
    public DatabaseObject getDataOwner() {
        return null;
    }

    @Override
    public void setDataOwner(DatabaseObject object, boolean populateData) {
        if (object instanceof Contact && object.__getIDS() > 0 && populateData) {
            createFor((Contact) object);
        }
    }

    @Override
    public void refresh() {
        reload(PAGE_DETAIL.equals(currentPage) && list != null ? list.id : 0);
    }

    @Override
    public void exposeData() {
        head();
    }

    @Override
    public void paste(DatabaseObject... dbos) {
        if (list == null || dbos == null || dbos.length == 0) {
            return;
        }
        with(c -> {
            boolean assigned = false;
            for (DatabaseObject d : dbos) {
                if (d instanceof Contact && d.__getIDS() > 0 && editable) {
                    PriceListStore.assign(c, list.id, d.__getIDS());
                    assigned = true;
                } else if (d instanceof Product && d.__getIDS() > 0) {
                    showDetail();
                    showTab(TAB_PRICES);
                    prices.focusSearch();
                }
            }
            if (assigned) {
                showDetail();
                showTab(TAB_CUSTOMERS);
                refresh(list.id);
            }
        });
    }

    @Override
    public void showRequiredFields() {
    }

    @Override
    public void showSearchBar(boolean show) {
        if (show) {
            if (PAGE_OVERVIEW.equals(currentPage)) {
                search.requestFocusInWindow();
                search.selectAll();
            } else if (TAB_PRICES.equals(currentTab)) {
                prices.focusSearch();
            }
        }
    }

    @Override
    public void actionAfterSave() {
    }

    @Override
    public void actionAfterCreate() {
    }

    @Override
    public void actionBeforeCreate() {
    }

    @Override
    public void actionBeforeSave() throws ChangeNotApprovedException {
    }

    @Override
    public void mail() {
        if (list == null) {
            return;
        }
        if (TAB_CUSTOMERS.equals(currentTab) && !selectedReceivers().isEmpty()) {
            sendOne();
        } else {
            sendAll();
        }
    }

    @Override
    public void print() {
        preview();
    }

    @Override
    public void pdf() {
        if (list == null) {
            return;
        }
        List<Receiver> sel = TAB_CUSTOMERS.equals(currentTab) ? selectedReceivers() : java.util.Collections.<Receiver>emptyList();
        pdf(sel.isEmpty() ? null : sel.get(0));
    }

    @Override
    public void odt() {
        if (list == null) {
            return;
        }
        List<Receiver> sel = TAB_CUSTOMERS.equals(currentTab) ? selectedReceivers() : java.util.Collections.<Receiver>emptyList();
        odt(sel.isEmpty() ? null : sel.get(0));
    }

    @Override
    public void preview() {
        pdf();
    }
}
