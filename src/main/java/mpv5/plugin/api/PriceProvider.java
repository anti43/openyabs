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
package mpv5.plugin.api;

import java.math.BigDecimal;
import java.util.Date;
import java.util.Map;
import mpv5.db.objects.Product;

/**
 * Supplies the prices a customer pays for a product (e.g. from a price list).
 * Used when a product is added to an offer, order, invoice ..., when the
 * quantity of a position changes and when the customer of a document changes.
 * Prices typed by the user are kept.
 */
@FunctionalInterface
public interface PriceProvider {

    /**
     * Called on the Swing thread while the user works on the positions: keep
     * it quick.
     *
     * @param product the product
     * @param contactId the id of the customer of the document (&gt; 0)
     * @param date the date of the document
     * @return minimum quantity to net price of one unit (in any order; the
     * highest minimum the quantity reaches wins); null or empty if there is no
     * special price. Below the lowest minimum the normal price of the product
     * is used.
     */
    Map<BigDecimal, BigDecimal> prices(Product product, int contactId, Date date);
}
