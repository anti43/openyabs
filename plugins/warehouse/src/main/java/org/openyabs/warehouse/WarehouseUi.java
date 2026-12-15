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
package org.openyabs.warehouse;

import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.math.BigDecimal;
import java.sql.Connection;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTabbedPane;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.table.DefaultTableModel;
import mpv5.db.common.Context;
import mpv5.db.common.DatabaseObject;
import mpv5.db.objects.Product;
import mpv5.db.objects.User;
import mpv5.handler.StockService;
import mpv5.logging.Log;
import mpv5.plugin.api.ExtensionContext;
import mpv5.utils.numberformat.FormatNumber;
import org.openyabs.warehouse.WarehouseStore.Location;
import org.openyabs.warehouse.WarehouseStore.Move;
import org.openyabs.warehouse.WarehouseStore.Stock;

/**
 * The tab of the warehouse: a booking line on top, the movements and the
 * stock per location below.
 */
final class WarehouseUi extends JPanel {

    private static final long serialVersionUID = 1L;
    private final ExtensionContext yabs;
    private final JTextField product = new JTextField(14);
    private final JTextField quantity = new JTextField("1", 5);
    private final JComboBox<String> kind = new JComboBox<String>();
    private final JComboBox<Location> location = new JComboBox<Location>();
    private final JComboBox<Location> target = new JComboBox<Location>();
    private final JTextField order = new JTextField(8);
    private final JTextField note = new JTextField(14);
    private final DefaultTableModel moves;
    private final DefaultTableModel stock;

    WarehouseUi(ExtensionContext yabs) {
        super(new BorderLayout(4, 4));
        this.yabs = yabs;
        kind.addItem(yabs.tr("kind.OUT"));
        kind.addItem(yabs.tr("kind.IN"));
        kind.addItem(yabs.tr("kind.TRANSFER"));
        kind.addActionListener(e -> target.setEnabled(kind.getSelectedIndex() == 2));
        target.setEnabled(false);

        JPanel form = new JPanel(new GridBagLayout());
        GridBagConstraints c = new GridBagConstraints();
        c.insets = new Insets(2, 4, 2, 4);
        c.anchor = GridBagConstraints.WEST;
        String[] labels = {"f.product", "f.quantity", "f.kind", "f.location", "f.target", "f.order", "f.note"};
        JComponent[] fields = {product, quantity, kind, location, target, order, note};
        for (int i = 0; i < labels.length; i++) {
            c.gridx = i;
            c.gridy = 0;
            form.add(new JLabel(yabs.tr(labels[i])), c);
            c.gridy = 1;
            form.add(fields[i], c);
        }
        JButton book = new JButton(yabs.tr("btn.book"));
        book.addActionListener(e -> book());
        product.addActionListener(e -> book());
        c.gridx = labels.length;
        form.add(book, c);

        JPanel north = new JPanel(new BorderLayout());
        north.add(form, BorderLayout.CENTER);
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.LEFT));
        JButton addLoc = new JButton(yabs.tr("btn.addLocation"));
        addLoc.addActionListener(e -> addLocation());
        JButton renLoc = new JButton(yabs.tr("btn.renameLocation"));
        renLoc.addActionListener(e -> renameLocation());
        JButton refresh = new JButton(yabs.tr("btn.refresh"));
        refresh.addActionListener(e -> reload());
        buttons.add(addLoc);
        buttons.add(renLoc);
        buttons.add(refresh);
        north.add(buttons, BorderLayout.SOUTH);
        add(north, BorderLayout.NORTH);

        moves = model("c.date", "c.number", "c.product", "c.location", "c.quantity", "c.kind", "c.user", "c.order", "c.note", "c.billed");
        stock = model("c.number", "c.product", "c.location", "c.quantity");
        JTabbedPane tabs = new JTabbedPane();
        tabs.addTab(yabs.tr("t.moves"), new JScrollPane(new JTable(moves)));
        tabs.addTab(yabs.tr("t.stock"), new JScrollPane(new JTable(stock)));
        add(tabs, BorderLayout.CENTER);
        reload();
    }

    private DefaultTableModel model(String... keys) {
        String[] cols = new String[keys.length];
        for (int i = 0; i < keys.length; i++) {
            cols[i] = yabs.tr(keys[i]);
        }
        return new DefaultTableModel(cols, 0) {
            private static final long serialVersionUID = 1L;

            @Override
            public boolean isCellEditable(int row, int column) {
                return false;
            }
        };
    }

    private void reload() {
        try {
            Connection conn = WarehouseStore.connection();
            Object selLoc = location.getSelectedItem();
            location.removeAllItems();
            target.removeAllItems();
            for (Location l : WarehouseStore.locations(conn)) {
                location.addItem(l);
                target.addItem(l);
                if (selLoc instanceof Location && ((Location) selLoc).id == l.id) {
                    location.setSelectedItem(l);
                }
            }
            moves.setRowCount(0);
            for (Move m : WarehouseStore.moves(conn, 0, 500)) {
                moves.addRow(new Object[]{m.date, m.productNumber, m.productName, m.locationName,
                    FormatNumber.formatDezimal(m.quantity), yabs.tr("kind." + m.kind), m.userName,
                    m.itemNumber, m.note, m.billed ? yabs.tr("yes") : ""});
            }
            stock.setRowCount(0);
            for (Stock s : WarehouseStore.stock(conn)) {
                stock.addRow(new Object[]{s.productNumber, s.productName, s.locationName,
                    FormatNumber.formatDezimal(s.quantity)});
            }
        } catch (Exception e) {
            Log.Debug(this, e);
            yabs.error(e.getMessage());
        }
    }

    private void book() {
        Product p = StockService.find(product.getText().trim());
        if (p == null) {
            yabs.popup(yabs.tr("err.product", product.getText()));
            return;
        }
        BigDecimal q = StockService.quantity(quantity.getText());
        if (q == null || q.signum() <= 0) {
            yabs.popup(yabs.tr("err.quantity"));
            return;
        }
        Location loc = (Location) location.getSelectedItem();
        if (loc == null) {
            return;
        }
        try {
            Connection conn = WarehouseStore.connection();
            int user = User.getCurrentUser().__getIDS();
            if (kind.getSelectedIndex() == 2) {
                Location to = (Location) target.getSelectedItem();
                if (to == null || to.id == loc.id) {
                    yabs.popup(yabs.tr("err.target"));
                    return;
                }
                WarehouseStore.transfer(conn, p.__getIDS(), loc.id, to.id, q, user, note.getText());
            } else {
                int itemId = WarehouseStore.findItem(conn, order.getText());
                if (!order.getText().trim().isEmpty() && itemId == 0) {
                    yabs.popup(yabs.tr("err.order", order.getText()));
                    return;
                }
                WarehouseStore.book(conn, p.__getIDS(), loc.id, q,
                        kind.getSelectedIndex() == 0 ? WarehouseStore.OUT : WarehouseStore.IN, user, itemId, note.getText());
                //the stock of the product was changed in the database: read it again next time
                DatabaseObject.uncacheObject(Context.getProduct(), p.__getIDS());
            }
            yabs.notify(yabs.tr("booked", p.__getCname()));
            product.setText("");
            quantity.setText("1");
            product.requestFocusInWindow();
            reload();
        } catch (Exception e) {
            Log.Debug(this, e);
            yabs.error(e.getMessage());
        }
    }

    private void addLocation() {
        String name = JOptionPane.showInputDialog(this, yabs.tr("btn.addLocation"));
        if (name == null || name.trim().isEmpty()) {
            return;
        }
        try {
            WarehouseStore.addLocation(WarehouseStore.connection(), name);
            reload();
        } catch (Exception e) {
            yabs.error(e.getMessage());
        }
    }

    private void renameLocation() {
        Location loc = (Location) location.getSelectedItem();
        if (loc == null) {
            return;
        }
        String name = JOptionPane.showInputDialog(this, yabs.tr("btn.renameLocation"), loc.name);
        if (name == null || name.trim().isEmpty()) {
            return;
        }
        try {
            WarehouseStore.renameLocation(WarehouseStore.connection(), loc.id, name);
            reload();
        } catch (Exception e) {
            yabs.error(e.getMessage());
        }
    }

}
