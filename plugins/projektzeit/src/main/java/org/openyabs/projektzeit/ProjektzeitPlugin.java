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
package org.openyabs.projektzeit;

import java.math.BigDecimal;
import java.sql.Connection;
import java.util.Date;
import java.util.List;
import mpv5.db.objects.Item;
import mpv5.db.objects.SubItem;
import mpv5.handler.ItemService;
import mpv5.logging.Log;
import mpv5.plugin.api.ExtensionContext;
import mpv5.plugin.api.YabsExtension;
import mpv5.ui.panels.DataPanel;
import org.openyabs.projektzeit.ProjektzeitStore.Entry;
import org.openyabs.projektzeit.ProjektzeitStore.Project;

/**
 * Project time plugin: projects (linked to an order and its customer), the
 * employees assigned to them, the hours booked per employee and day, and
 * taking the unbilled hours into the invoice. No working time recording
 * (start, end, breaks).
 */
public final class ProjektzeitPlugin implements YabsExtension {

    public static final String ID = "org.openyabs.projektzeit";
    private ExtensionContext ctx;

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String name() {
        return ctx != null ? ctx.tr("plugin.name") : "Project times";
    }

    @Override
    public String description() {
        return ctx != null ? ctx.tr("plugin.description")
                : "Projekte mit zugewiesenen Mitarbeitern, Stunden je Projekt und Übernahme in die Rechnung.";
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
        ClassLoader cl = ProjektzeitPlugin.class.getClassLoader();
        yabs.addTranslationBundle("en", "/org/openyabs/projektzeit/i18n/messages_en.properties", cl);
        yabs.addTranslationBundle("de", "/org/openyabs/projektzeit/i18n/messages_de.properties", cl);
        if (ProjektzeitStore.hasDatabase()) {
            ProjektzeitStore.initSchema(ProjektzeitStore.connection());
        }
        yabs.addCommand(yabs.tr("cmd.open"), yabs.tr("cmd.open.desc"),
                () -> yabs.openTab(yabs.tr("tab.title"), new ProjektzeitUi(yabs)));
        yabs.addCommand(yabs.tr("cmd.bill"), yabs.tr("cmd.bill.desc"), () -> billToCurrentItem(yabs));
    }

    /**
     * The document in the current tab, null (and a message) if there is none
     */
    static Item currentItem(ExtensionContext yabs) {
        DataPanel view = yabs.currentView();
        if (view == null || !(view.getDataOwner() instanceof Item) || view.getDataOwner().__getIDS() <= 0) {
            yabs.popup(yabs.tr("bill.noDoc"));
            return null;
        }
        return (Item) view.getDataOwner();
    }

    private void billToCurrentItem(ExtensionContext yabs) {
        Item item = currentItem(yabs);
        if (item == null) {
            return;
        }
        try {
            Connection conn = ProjektzeitStore.connection();
            Integer ref = item.__getRefOrderIDS();
            Project p = ProjektzeitStore.projectOf(conn, item.__getIDS(), ref == null ? 0 : ref);
            if (p == null) {
                yabs.popup(yabs.tr("bill.noProject"));
                return;
            }
            int added = billInto(conn, item, p, yabs.tr("unit.hours"));
            if (added > 0) {
                ItemService.updateTotals(item);
                item.save(true);
                yabs.refreshView(item);
            }
            yabs.notify(yabs.tr("bill.done", added, p.name));
        } catch (Exception e) {
            Log.Debug(this, e);
            yabs.error(e.getMessage());
        }
    }

    /**
     * Adds one position per unbilled entry (hours at the rate of the
     * project) and marks the entries billed
     *
     * @param unit the unit of the positions (in the language of the user)
     * @return the number of positions added
     */
    static int billInto(Connection conn, Item item, Project p, String unit) throws Exception {
        List<Entry> entries = ProjektzeitStore.entries(conn, p.id, true);
        Boolean smallBusiness = mpv5.utils.export.SmallBusiness.configured();
        BigDecimal tax = Boolean.TRUE.equals(smallBusiness) ? BigDecimal.ZERO : new BigDecimal("19.00");
        SubItem[] existing = item.getSubitems();
        int orderNr = existing == null ? 0 : existing.length;
        int added = 0;
        for (Entry e : entries) {
            SubItem si = new SubItem();
            si.setItemsids(item.__getIDS());
            si.setOrdernr(orderNr++);
            si.setInttype(SubItem.TYPE_NORMAL);
            si.setCountvalue(BigDecimal.ONE);
            si.setQuantityvalue(e.hours);
            si.setMeasure(unit);
            si.setExternalvalue(p.rate);
            si.setInternalvalue(BigDecimal.ZERO);
            si.setTaxpercentvalue(tax);
            si.setDateadded(new Date());
            si.setGroupsids(item.__getGroupsids());
            si.setDescription(e.date + " – " + e.userName + (e.activity.isEmpty() ? "" : ": " + e.activity));
            SubItem.calculate(si);
            if (si.save(true)) {
                ProjektzeitStore.markBilled(conn, e.id);
                added++;
            }
        }
        return added;
    }
}
