/*
 *  This file is part of YaBS.
 *
 *      YaBS is free software: you can redistribute it and/or modify
 *      it under the terms of the GNU General Public License as published by
 *      the Free Software Foundation, either version 3 of the License, or
 *      (at your option) any later version.
 *
 *      YaBS is distributed in the hope that it will be useful,
 *      but WITHOUT ANY WARRANTY; without even the implied warranty of
 *      MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 *      GNU General Public License for more details.
 *
 *      You should have received a copy of the GNU General Public License
 *      along with YaBS.  If not, see <http://www.gnu.org/licenses/>.
 */
package mpv5.ui.modern;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JMenu;
import javax.swing.JMenuItem;
import javax.swing.JPopupMenu;
import mpv5.db.common.Context;
import mpv5.db.common.DatabaseObject;
import mpv5.db.objects.Item;
import mpv5.globals.Messages;
import mpv5.logging.Log;
import mpv5.ui.dialogs.Popup;
import mpv5.ui.panels.DataPanel;
import mpv5.usermanagement.MPSecurityManager;

/**
 * "Create ▾" for products (as the contact view has it for a contact): a new
 * offer, order or invoice with the product(s) as positions, at the price,
 * VAT rate and unit of the product. Used by the product view, the products
 * list and plugins (warehouse).
 */
public final class NewDocumentMenu {

    /**
     * The documents offered, in this order
     */
    private static final int[] TYPES = {Item.TYPE_OFFER, Item.TYPE_ORDER, Item.TYPE_INVOICE};

    private NewDocumentMenu() {
    }

    /**
     * @param products the products at the time of the click (saved ones;
     * empty: a hint is shown)
     * @return the "Create ▾" button with its menu (Alt+E)
     */
    public static JButton button(Supplier<List<? extends DatabaseObject>> products) {
        JButton b = ModernTheme.actionButton(new JButton(Messages.ITEM_CREATE + " ▾"), "/images/16/add.png");
        b.setToolTipText(Messages.PRODUCT_CREATE_TIP.toString());
        DropDown.install(b, menu(products), mpv5.ui.toolbars.ModernCommandBar.CREATE_MENU.getKeyCode());
        b.setEnabled(allowed());
        return b;
    }

    /**
     * @return the menu of the button
     */
    public static JPopupMenu menu(Supplier<List<? extends DatabaseObject>> products) {
        JPopupMenu m = new JPopupMenu();
        for (JMenuItem i : items(products)) {
            m.add(i);
        }
        //the open documents: read when the menu opens
        m.addPopupMenuListener(new javax.swing.event.PopupMenuListener() {
            @Override
            public void popupMenuWillBecomeVisible(javax.swing.event.PopupMenuEvent e) {
                while (m.getComponentCount() > TYPES.length) {
                    m.remove(TYPES.length);
                }
                List<JMenuItem> open = openDocuments(products);
                if (!open.isEmpty()) {
                    m.addSeparator();
                    m.add(header());
                    for (JMenuItem i : open) {
                        m.add(i);
                    }
                }
            }

            @Override
            public void popupMenuWillBecomeInvisible(javax.swing.event.PopupMenuEvent e) {
            }

            @Override
            public void popupMenuCanceled(javax.swing.event.PopupMenuEvent e) {
            }
        });
        return m;
    }

    private static JMenuItem header() {
        JMenuItem h = new JMenuItem(Messages.NEWDOC_INTO_OPEN.toString());
        h.setEnabled(false);
        h.setFont(h.getFont().deriveFont(java.awt.Font.BOLD));
        return h;
    }

    /**
     * @return an entry per open document that takes positions (offer, order,
     * invoice ...): the products are added to it
     */
    private static List<JMenuItem> openDocuments(Supplier<List<? extends DatabaseObject>> products) {
        List<JMenuItem> list = new ArrayList<JMenuItem>();
        try {
            mpv5.ui.frames.MPView view = mpv5.ui.frames.MPView.identifierView;
            if (view == null) {
                return list;
            }
            javax.swing.JTabbedPane tabs = mpv5.ui.frames.MPView.getTabPane();
            for (int i = 0; i < tabs.getTabCount(); i++) {
                DataPanel p = view.getTabAt(i);
                if (p instanceof mpv5.ui.panels.ModernItemPanel && ((mpv5.ui.panels.ModernItemPanel) p).acceptsPositions()) {
                    final int tab = i;
                    final DataPanel panel = p;
                    final String title = tabs.getTitleAt(i);
                    JMenuItem it = new JMenuItem(title);
                    it.addActionListener(e -> addToOpen(panel, tab, title, products.get()));
                    list.add(it);
                }
            }
        } catch (Exception e) {
            Log.Debug(NewDocumentMenu.class, e);
        }
        return list;
    }

    private static void addToOpen(DataPanel panel, int tab, String title, List<? extends DatabaseObject> products) {
        List<DatabaseObject> saved = saved(products);
        if (saved.isEmpty()) {
            Popup.notice(Messages.PRODUCT_CREATE_NONE);
            return;
        }
        try {
            panel.paste(saved.toArray(new DatabaseObject[0]));
            javax.swing.JTabbedPane tabs = mpv5.ui.frames.MPView.getTabPane();
            if (tab < tabs.getTabCount()) {
                tabs.setSelectedIndex(tab);
            }
            mpv5.ui.dialogs.Notificator.raiseNotification(
                    java.text.MessageFormat.format(Messages.NEWDOC_ADDED.toString(), saved.size(), title), true);
        } catch (Exception e) {
            Log.Debug(NewDocumentMenu.class, e);
            Popup.error(e);
        }
    }

    private static List<DatabaseObject> saved(List<? extends DatabaseObject> products) {
        List<DatabaseObject> saved = new ArrayList<DatabaseObject>();
        if (products != null) {
            for (DatabaseObject p : products) {
                if (p != null && p.isExisting() && p.getContext().equals(Context.getProduct())) {
                    saved.add(p);
                }
            }
        }
        return saved;
    }

    /**
     * @return "Create ▸" as a sub menu, e.g. for a context menu
     */
    public static JMenu subMenu(Supplier<List<? extends DatabaseObject>> products) {
        JMenu m = new JMenu(Messages.ITEM_CREATE.toString());
        for (JMenuItem i : items(products)) {
            m.add(i);
        }
        List<JMenuItem> open = openDocuments(products);
        if (!open.isEmpty()) {
            m.addSeparator();
            m.add(header());
            for (JMenuItem i : open) {
                m.add(i);
            }
        }
        m.setEnabled(allowed());
        return m;
    }

    /**
     * Adds the documents to the menu of a split button (its main action stays)
     */
    public static void addTo(SplitButton b, Supplier<List<? extends DatabaseObject>> products) {
        for (int type : TYPES) {
            b.add(label(type).toString(), e -> open(type, products.get()));
        }
    }

    private static List<JMenuItem> items(Supplier<List<? extends DatabaseObject>> products) {
        List<JMenuItem> list = new ArrayList<JMenuItem>();
        for (int type : TYPES) {
            JMenuItem i = new JMenuItem(label(type).toString());
            i.addActionListener(e -> open(type, products.get()));
            list.add(i);
        }
        return list;
    }

    private static Messages label(int type) {
        switch (type) {
            case Item.TYPE_OFFER:
                return Messages.NEW_OFFER;
            case Item.TYPE_ORDER:
                return Messages.NEW_ORDER;
            default:
                return Messages.NEW_INVOICE;
        }
    }

    /**
     * @return true if the user may create documents
     */
    public static boolean allowed() {
        try {
            return MPSecurityManager.check(Context.getInvoice(), MPSecurityManager.CREATE_OR_DELETE);
        } catch (Exception e) {
            Log.Debug(NewDocumentMenu.class, e);
            return true;
        }
    }

    /**
     * Opens a new document of the type with the products as positions (not
     * saved yet: the user picks the customer and saves)
     *
     * @param type Item.TYPE_OFFER, TYPE_ORDER, TYPE_INVOICE ...
     * @param products saved products; others are left out
     */
    public static void open(int type, List<? extends DatabaseObject> products) {
        List<DatabaseObject> saved = saved(products);
        if (saved.isEmpty()) {
            Popup.notice(Messages.PRODUCT_CREATE_NONE);
            return;
        }
        try {
            JComponent view = mpv5.YabsViewProxy.instance().newItemView(type);
            mpv5.YabsViewProxy.instance().addTab(view, label(type).toString());
            if (view instanceof DataPanel) {
                ((DataPanel) view).paste(saved.toArray(new DatabaseObject[0]));
            }
            //the cursor in the customer box (with "+ New customer ...")
            if (view instanceof mpv5.ui.panels.ModernItemPanel) {
                ((mpv5.ui.panels.ModernItemPanel) view).focusCustomer();
            }
        } catch (Exception e) {
            Log.Debug(NewDocumentMenu.class, e);
            Popup.error(e);
        }
    }
}
