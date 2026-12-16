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

import java.util.Collections;
import java.util.List;
import mpv5.db.objects.Item;
import mpv5.handler.Warehouse;
import mpv5.logging.Log;
import mpv5.plugin.api.ExtensionContext;

/**
 * The warehouse of YaBS for the trades: material taken for an order (booked
 * out in the warehouse with the order number) shows in the document and in the
 * time &amp; material sheets and is billed with them. Every call is safe on a
 * YaBS without the warehouse (older versions, a database without its tables):
 * nothing is shown then.
 */
final class WarehouseLink {

    private WarehouseLink() {
    }

    /**
     * @return true if YaBS has the warehouse and its tables
     */
    static boolean available() {
        try {
            return Warehouse.available();
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * @param item an order, or a document made from one
     * @return the movements of material for it (and its order) not billed yet
     */
    static List<Warehouse.Move> unbilledMoves(Item item) {
        if (item == null || item.__getIDS() <= 0 || !available()) {
            return Collections.emptyList();
        }
        try {
            return Warehouse.unbilledOut(Warehouse.connection(), item.__getIDS(),
                    item.__getRefOrderIDS() == null ? 0 : item.__getRefOrderIDS());
        } catch (Throwable t) {
            Log.Debug(WarehouseLink.class, t.getMessage());
            return Collections.emptyList();
        }
    }

    /**
     * @return the number of material movements not billed yet
     */
    static int unbilled(Item item) {
        return unbilledMoves(item).size();
    }

    /**
     * @param item
     * @return all material booked for the document and its order (out and back
     * in), oldest first
     */
    static List<Warehouse.Move> material(Item item) {
        if (item == null || item.__getIDS() <= 0 || !available()) {
            return Collections.emptyList();
        }
        try {
            List<Warehouse.Move> list = new java.util.ArrayList<Warehouse.Move>(Warehouse.movesFor(Warehouse.connection(), item.__getIDS()));
            Integer order = item.__getRefOrderIDS();
            if (order != null && order > 0 && order != item.__getIDS()) {
                list.addAll(0, Warehouse.movesFor(Warehouse.connection(), order));
            }
            list.removeIf(m -> Warehouse.TRANSFER.equals(m.kind));
            return list;
        } catch (Throwable t) {
            Log.Debug(WarehouseLink.class, t.getMessage());
            return Collections.emptyList();
        }
    }

    /**
     * Takes the material not billed yet into the document as positions
     *
     * @return the number of positions added
     */
    static int takeInto(Item item, ExtensionContext yabs) {
        try {
            int added = Warehouse.billInto(Warehouse.connection(), item);
            yabs.notify(java.text.MessageFormat.format(mpv5.globals.Messages.WAREHOUSE_BILL_DONE.toString(), added), item);
            return added;
        } catch (Throwable t) {
            Log.Debug(WarehouseLink.class, t);
            yabs.error(t.getMessage());
            return 0;
        }
    }

    /**
     * Books material for the document: several products with location and
     * quantity in one dialog (older YaBS: the warehouse with the order
     * prepared)
     *
     * @return the positions added to the document (0: none or older YaBS)
     */
    static int bookFor(java.awt.Component parent, Item item) {
        try {
            return mpv5.ui.dialogs.WarehouseMaterialDialog.open(parent, item, null).billed;
        } catch (Throwable t) {
            Log.Debug(WarehouseLink.class, t);
            try {
                mpv5.ui.panels.WarehousePanel.bookFor(item.__getCnumber());
            } catch (Throwable t2) {
                Log.Debug(WarehouseLink.class, t2);
            }
            return 0;
        }
    }
}
