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

import java.math.BigDecimal;
import java.sql.Connection;
import java.util.Date;
import java.util.List;
import mpv5.db.common.Context;
import mpv5.db.common.DatabaseObject;
import mpv5.db.objects.Item;
import mpv5.db.objects.Product;
import mpv5.db.objects.SubItem;
import mpv5.db.objects.Tax;
import mpv5.handler.ItemService;
import mpv5.logging.Log;
import mpv5.plugin.api.ExtensionContext;
import mpv5.plugin.api.YabsExtension;
import mpv5.ui.panels.DataPanel;
import org.openyabs.warehouse.WarehouseStore.Move;

/**
 * Warehouse plugin: storage locations (warehouse, vans ...), stock movements
 * with who, when and for which order, the stock per location, and taking the
 * material booked out for an order into its invoice.
 */
public final class WarehousePlugin implements YabsExtension {

    public static final String ID = "org.openyabs.warehouse";
    private ExtensionContext ctx;

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String name() {
        return ctx != null ? ctx.tr("plugin.name") : "Warehouse";
    }

    @Override
    public String description() {
        return ctx != null ? ctx.tr("plugin.description")
                : "Storage locations, stock movements (who, when, for which order) and stock per location.";
    }

    @Override
    public String version() {
        return YabsExtension.jarVersionOr(getClass(), "1.0.0");
    }

    @Override
    public String author() {
        return "OpenYaBS Community";
    }

    @Override
    public void start(final ExtensionContext yabs) throws Exception {
        this.ctx = yabs;
        ClassLoader cl = WarehousePlugin.class.getClassLoader();
        yabs.addTranslationBundle("en", "/org/openyabs/warehouse/i18n/messages_en.properties", cl);
        yabs.addTranslationBundle("de", "/org/openyabs/warehouse/i18n/messages_de.properties", cl);
        if (WarehouseStore.hasDatabase()) {
            WarehouseStore.initSchema(WarehouseStore.connection(), yabs.tr("location.default"));
        }
        yabs.addCommand(yabs.tr("cmd.open"), yabs.tr("cmd.open.desc"),
                () -> yabs.openTab(yabs.tr("tab.title"), new WarehouseUi(yabs)));
        yabs.addCommand(yabs.tr("cmd.bill"), yabs.tr("cmd.bill.desc"), () -> billToCurrentItem(yabs));
    }

    /**
     * Takes the material booked out for the document in the current tab (or
     * for the order it was made from) into it as positions
     */
    private void billToCurrentItem(ExtensionContext yabs) {
        DataPanel view = yabs.currentView();
        if (view == null || !(view.getDataOwner() instanceof Item) || view.getDataOwner().__getIDS() <= 0) {
            yabs.popup(yabs.tr("bill.noDoc"));
            return;
        }
        Item item = (Item) view.getDataOwner();
        try {
            int added = billInto(WarehouseStore.connection(), item);
            if (added > 0) {
                ItemService.updateTotals(item);
                item.save(true);
                yabs.refreshView(item);
            }
            yabs.notify(yabs.tr("bill.done", added));
        } catch (Exception e) {
            Log.Debug(this, e);
            yabs.error(e.getMessage());
        }
    }

    /**
     * The positions are not linked to the product: the stock was already
     * booked out, an invoice must not book it out a second time.
     *
     * @return the number of positions added
     */
    static int billInto(Connection conn, Item item) throws Exception {
        List<Move> moves = WarehouseStore.unbilledOut(conn, item.__getIDS(), item.__getRefOrderIDS() == null ? 0 : item.__getRefOrderIDS());
        SubItem[] existing = item.getSubitems();
        int orderNr = existing == null ? 0 : existing.length;
        int added = 0;
        for (Move m : moves) {
            Product p = (Product) DatabaseObject.getObject(Context.getProduct(), m.productId);
            SubItem si = new SubItem();
            si.setItemsids(item.__getIDS());
            si.setOrdernr(orderNr++);
            si.setInttype(SubItem.TYPE_NORMAL);
            si.setCountvalue(BigDecimal.ONE);
            si.setQuantityvalue(m.quantity.abs());
            si.setMeasure(p.__getMeasure());
            si.setExternalvalue(p.__getExternalnetvalue());
            si.setInternalvalue(p.__getInternalnetvalue());
            si.setTaxpercentvalue(Tax.getTaxValue(p.__getTaxids()));
            si.setDateadded(new Date());
            si.setGroupsids(item.__getGroupsids());
            si.setCname(p.__getCnumber());
            si.setDescription(p.__getCname() + (m.note.isEmpty() ? "" : " (" + m.note + ")"));
            SubItem.calculate(si);
            if (si.save(true)) {
                WarehouseStore.markBilled(conn, m.id);
                added++;
            }
        }
        return added;
    }
}
