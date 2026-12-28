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
package mpv5.handler;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import javax.swing.event.TableModelEvent;
import javax.swing.event.TableModelListener;
import javax.swing.table.TableModel;
import mpv5.db.objects.Product;
import mpv5.db.objects.ProductPrice;
import mpv5.db.objects.SubItem;
import mpv5.plugin.ExtensionManager;
import mpv5.utils.models.MPTableModel;
import mpv5.utils.numberformat.FormatNumber;

/**
 * The prices of the positions of a document: the price of the customer
 * ({@link mpv5.plugin.api.PriceProvider}), else the staggered price of the
 * product, else its normal price. A price the user typed is never replaced.
 */
public final class CustomerPrices {

    private static final int QUANTITY = 2;
    private static final int PRICE = 5;
    private static final int PRODUCT = 10;

    private CustomerPrices() {
    }

    /**
     * The customer and the date of the document a positions table belongs to
     */
    public static final class Buyer {

        private int contactId;
        private final Supplier<Date> date;

        /**
         * @param date the date of the document, null or a null value: today
         */
        public Buyer(Supplier<Date> date) {
            this.date = date;
        }

        /**
         * @return the id of the customer, 0 if none is chosen yet
         */
        public int getContactId() {
            return contactId;
        }

        /**
         * @param contactId the customer; the positions keep their prices, see
         * {@link CustomerPrices#changeBuyer}
         */
        public void setContactId(int contactId) {
            this.contactId = Math.max(0, contactId);
        }

        Date date() {
            Date d = date == null ? null : date.get();
            return d == null ? new Date() : d;
        }
    }

    /**
     * @param product
     * @param contactId
     * @param date null: today
     * @return {minimum quantity, price} of the customer, empty if there is no
     * special price
     */
    public static List<BigDecimal[]> tiers(Product product, int contactId, Date date) {
        if (product == null || contactId <= 0) {
            return Collections.emptyList();
        }
        Map<BigDecimal, BigDecimal> m = ExtensionManager.instance().customerPrices(product, contactId, date == null ? new Date() : date);
        if (m.isEmpty()) {
            return Collections.emptyList();
        }
        List<BigDecimal[]> l = new ArrayList<BigDecimal[]>();
        for (Map.Entry<BigDecimal, BigDecimal> e : m.entrySet()) {
            if (e.getValue() != null) {
                l.add(new BigDecimal[]{e.getKey() == null ? BigDecimal.ZERO : e.getKey(), e.getValue()});
            }
        }
        return l;
    }

    /**
     * @param product
     * @param contactId the customer, 0 if unknown
     * @param quantity
     * @param date the date of the document, null: today
     * @return the net price of one unit
     */
    public static BigDecimal priceFor(Product product, int contactId, BigDecimal quantity, Date date) {
        BigDecimal own = Product.priceFor(tiers(product, contactId, date), quantity, null);
        return own != null ? own : product.findPriceFor(quantity == null ? BigDecimal.ONE : quantity);
    }

    /**
     * @param model the positions the product is added to
     * @param product
     * @param quantity
     * @return the net price of one unit for the customer of the document
     */
    public static BigDecimal priceFor(TableModel model, Product product, BigDecimal quantity) {
        Buyer b = buyerOf(model);
        return priceFor(product, b == null ? 0 : b.contactId, quantity, b == null ? null : b.date());
    }

    /**
     * Gives a position made from a product the price of the customer
     *
     * @param position
     * @param product
     * @param model the positions it is added to
     * @return the position
     */
    public static SubItem price(SubItem position, Product product, TableModel model) {
        if (ExtensionManager.instance().hasPriceProviders()) {
            position.setExternalvalue(priceFor(model, product, position.__getQuantityvalue()));
            SubItem.calculate(position);
        }
        return position;
    }

    /**
     * Another customer was chosen: the positions get the prices of that
     * customer, except prices typed by the user
     *
     * @param model the positions
     * @param buyer the buyer of the document, gets the new customer
     * @param contactId the new customer
     * @return the number of changed prices
     */
    public static int changeBuyer(MPTableModel model, Buyer buyer, int contactId) {
        int former = buyer.contactId;
        buyer.setContactId(contactId);
        if (former == buyer.contactId || !ExtensionManager.instance().hasPriceProviders()) {
            return 0;
        }
        Date date = buyer.date();
        int changed = 0;
        for (int r = 0; r < model.getRowCount(); r++) {
            Object p = model.getValueAt(r, PRODUCT);
            if (p instanceof Product) {
                List<BigDecimal[]> now = tiers((Product) p, buyer.contactId, date);
                List<BigDecimal[]> before = tiers((Product) p, former, date);
                changed += (!now.isEmpty() || !before.isEmpty()) && follow(model, r, now, before) ? 1 : 0;
            }
        }
        return changed;
    }

    /**
     * Keeps the prices of the positions with a product at the price of their
     * quantity: when the quantity changes, the price follows - not if the user
     * typed another price
     *
     * @param model the positions
     * @param buyer the customer of the document, may be null
     */
    public static void followQuantity(MPTableModel model, Buyer buyer) {
        for (TableModelListener l : model.getTableModelListeners()) {
            if (l instanceof Follower) {
                return;
            }
        }
        model.addTableModelListener(new Follower(model, buyer));
    }

    private static Buyer buyerOf(TableModel model) {
        if (model instanceof MPTableModel) {
            for (TableModelListener l : ((MPTableModel) model).getTableModelListeners()) {
                if (l instanceof Follower) {
                    return ((Follower) l).buyer;
                }
            }
        }
        return null;
    }

    private static boolean follow(MPTableModel model, int row, List<BigDecimal[]> customer, List<BigDecimal[]> former) {
        Object quantity = model.getValueAt(row, QUANTITY);
        if (!(quantity instanceof Number)) {
            return false;
        }
        Product p = (Product) model.getValueAt(row, PRODUCT);
        List<BigDecimal[]> tiers = new ArrayList<BigDecimal[]>();
        for (ProductPrice pp : p.findProductPrices()) {
            tiers.add(new BigDecimal[]{pp.getMincountvalue(), pp.getExternalnetvalue()});
        }
        Object price = model.getValueAt(row, PRICE);
        BigDecimal now = price instanceof Number ? FormatNumber.getBigDecimal(price) : null;
        BigDecimal next = next(customer, former, tiers, p.__getExternalnetvalue(), FormatNumber.getBigDecimal(quantity), now);
        if (next == null) {
            return false;
        }
        model.setValueAt(next, row, PRICE);
        return true;
    }

    /**
     * @param customer {minimum quantity, price} of the customer
     * @param former the same of the customer chosen before, empty if unchanged
     * @param tiers {minimum quantity, price} of the product
     * @param normalPrice the price of the product without tier
     * @param quantity the quantity of the position
     * @param currentPrice the price of the position now
     * @return the new price, or null to keep the current one (typed by the
     * user, or already right)
     */
    static BigDecimal next(List<BigDecimal[]> customer, List<BigDecimal[]> former, List<BigDecimal[]> tiers,
            BigDecimal normalPrice, BigDecimal quantity, BigDecimal currentPrice) {
        if (customer.isEmpty() && former.isEmpty()) {
            return ItemService.staggeredPrice(tiers, normalPrice, quantity, currentPrice);
        }
        boolean known = currentPrice == null || currentPrice.signum() == 0
                || (normalPrice != null && normalPrice.compareTo(currentPrice) == 0);
        for (List<BigDecimal[]> l : java.util.Arrays.asList(customer, former, tiers)) {
            for (BigDecimal[] t : l) {
                known |= currentPrice != null && t[1] != null && t[1].compareTo(currentPrice) == 0;
            }
        }
        if (!known) {
            return null;
        }
        BigDecimal p = Product.priceFor(customer, quantity, Product.priceFor(tiers, quantity, normalPrice));
        return p == null || (currentPrice != null && p.compareTo(currentPrice) == 0) ? null : p;
    }

    private static final class Follower implements TableModelListener {

        private final MPTableModel model;
        private final Buyer buyer;

        Follower(MPTableModel model, Buyer buyer) {
            this.model = model;
            this.buyer = buyer;
        }

        @Override
        public void tableChanged(TableModelEvent e) {
            if (e.getType() != TableModelEvent.UPDATE || e.getColumn() != QUANTITY
                    || e.getFirstRow() < 0 || e.getLastRow() >= model.getRowCount()) {
                return;
            }
            for (int r = e.getFirstRow(); r <= e.getLastRow(); r++) {
                Object p = model.getValueAt(r, PRODUCT);
                if (p instanceof Product) {
                    follow(model, r, buyer == null ? Collections.<BigDecimal[]>emptyList()
                            : tiers((Product) p, buyer.contactId, buyer.date()), Collections.<BigDecimal[]>emptyList());
                }
            }
        }
    }
}
