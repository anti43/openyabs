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
package org.openyabs.preislisten;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.TreeMap;

/**
 * The price logic of a price list, without database and user interface: the
 * price of the product itself wins over the discount of its product group,
 * which wins over the general discount of the list.
 */
final class PriceRules {

    static final String DRAFT = "DRAFT";
    static final String ACTIVE = "ACTIVE";
    static final String ARCHIVED = "ARCHIVED";

    private static final BigDecimal HUNDRED = new BigDecimal("100");

    private PriceRules() {
    }

    /**
     * A product of the catalog
     */
    static final class Article {

        int id;
        int groupId;
        String number = "";
        String name = "";
        String unit = "";
        String group = "";
        BigDecimal net = BigDecimal.ZERO;
        BigDecimal cost = BigDecimal.ZERO;
        BigDecimal tax = BigDecimal.ZERO;
        /**
         * {minimum quantity, price}: the staggered prices of the product
         */
        List<BigDecimal[]> tiers = new ArrayList<BigDecimal[]>();

        BigDecimal standard(BigDecimal quantity) {
            return mpv5.db.objects.Product.priceFor(tiers, quantity, net);
        }
    }

    /**
     * The price of one product from a minimum quantity on: either fixed or a
     * discount on the standard price
     */
    static final class Entry {

        int id;
        int productId;
        BigDecimal minimum = BigDecimal.ZERO;
        BigDecimal price;
        BigDecimal discount;

        Entry() {
        }

        Entry(int productId, BigDecimal minimum, BigDecimal price, BigDecimal discount) {
            this.productId = productId;
            this.minimum = minimum;
            this.price = price;
            this.discount = discount;
        }
    }

    static final class PriceList {

        int id;
        String name = "";
        String status = DRAFT;
        LocalDate validFrom = LocalDate.now();
        /**
         * null: no end
         */
        LocalDate validTo;
        /**
         * null: only products with a price or a group discount are listed
         */
        BigDecimal discount;
        int decimals = 2;
        boolean gross;
        boolean showStandard;
        String note = "";
        /**
         * the list this one is the new version of, 0: none
         */
        int replacesId;
        Map<Integer, BigDecimal> groups = new HashMap<Integer, BigDecimal>();

        boolean isValid(LocalDate date) {
            return (validFrom == null || !date.isBefore(validFrom)) && (validTo == null || !date.isAfter(validTo));
        }

        boolean isActive() {
            return ACTIVE.equals(status);
        }

        @Override
        public String toString() {
            return name;
        }
    }

    /**
     * Why a product has its price
     */
    enum Source {
        FIXED, DISCOUNT, GROUP, GENERAL, STANDARD
    }

    static BigDecimal discounted(BigDecimal price, BigDecimal percent, int decimals) {
        return price.multiply(HUNDRED.subtract(percent)).divide(HUNDRED, decimals, RoundingMode.HALF_UP);
    }

    /**
     * @return the discount in percent of the price on the standard price, null
     * if there is no standard price
     */
    static BigDecimal percent(BigDecimal standard, BigDecimal price) {
        if (standard == null || price == null || standard.signum() == 0) {
            return null;
        }
        return standard.subtract(price).multiply(HUNDRED).divide(standard, 2, RoundingMode.HALF_UP);
    }

    /**
     * @return the margin in percent of the price, null without price or cost
     */
    static BigDecimal margin(BigDecimal price, BigDecimal cost) {
        if (price == null || cost == null || price.signum() <= 0 || cost.signum() <= 0) {
            return null;
        }
        return price.subtract(cost).multiply(HUNDRED).divide(price, 1, RoundingMode.HALF_UP);
    }

    /**
     * @param parents product group to its parent group
     * @return the discount of the product group or of the nearest group above
     * it, null if there is none
     */
    static BigDecimal groupDiscount(PriceList list, int groupId, Map<Integer, Integer> parents) {
        int g = groupId;
        for (int depth = 0; g > 0 && depth < 50; depth++) {
            BigDecimal d = list.groups.get(g);
            if (d != null) {
                return d;
            }
            Integer up = parents.get(g);
            g = up == null || up == g ? 0 : up;
        }
        return null;
    }

    static Source source(PriceList list, List<Entry> entries, Article a, Map<Integer, Integer> parents) {
        if (!entries.isEmpty()) {
            return entries.get(0).price != null ? Source.FIXED : Source.DISCOUNT;
        }
        return groupDiscount(list, a.groupId, parents) != null ? Source.GROUP
                : list.discount != null ? Source.GENERAL : Source.STANDARD;
    }

    /**
     * @param list
     * @param entries the entries of the product in this list
     * @param a the product
     * @param parents product group to its parent group
     * @return minimum quantity to price of one unit; empty if the list has no
     * price for the product
     */
    static NavigableMap<BigDecimal, BigDecimal> prices(PriceList list, List<Entry> entries, Article a, Map<Integer, Integer> parents) {
        TreeMap<BigDecimal, BigDecimal> result = new TreeMap<BigDecimal, BigDecimal>();
        BigDecimal rule = groupDiscount(list, a.groupId, parents);
        if (rule == null) {
            rule = list.discount;
        }
        if (rule != null) {
            discountFrom(result, BigDecimal.ZERO, rule, a, list.decimals);
        }
        List<Entry> sorted = new ArrayList<Entry>(entries);
        sorted.sort(Comparator.comparing((Entry e) -> e.minimum));
        for (Entry e : sorted) {
            result.tailMap(e.minimum, true).clear();
            if (e.price != null) {
                result.put(e.minimum, e.price);
            } else if (e.discount != null) {
                discountFrom(result, e.minimum, e.discount, a, list.decimals);
            }
        }
        return result;
    }

    /**
     * A discount applies to the staggered prices of the product as well
     */
    private static void discountFrom(Map<BigDecimal, BigDecimal> to, BigDecimal minimum, BigDecimal percent, Article a, int decimals) {
        to.put(minimum, discounted(a.standard(minimum), percent, decimals));
        for (BigDecimal[] t : a.tiers) {
            if (t[0] != null && t[1] != null && t[0].compareTo(minimum) > 0) {
                to.put(t[0], discounted(t[1], percent, decimals));
            }
        }
    }

    /**
     * The price lists of one customer, the first one with a price for a
     * product wins
     */
    static final class Resolver {

        private final List<PriceList> lists;
        private final Map<Integer, Map<Integer, List<Entry>>> entries;
        private final Map<Integer, Integer> parents;

        /**
         * @param lists in the order of their priority
         * @param entries list id to product id to entries
         * @param parents product group to its parent group
         */
        Resolver(List<PriceList> lists, Map<Integer, Map<Integer, List<Entry>>> entries, Map<Integer, Integer> parents) {
            this.lists = lists;
            this.entries = entries;
            this.parents = parents;
        }

        List<Entry> entries(int listId, int productId) {
            return entries.getOrDefault(listId, Collections.<Integer, List<Entry>>emptyMap())
                    .getOrDefault(productId, Collections.<Entry>emptyList());
        }

        NavigableMap<BigDecimal, BigDecimal> prices(Article a) {
            for (PriceList l : lists) {
                NavigableMap<BigDecimal, BigDecimal> p = PriceRules.prices(l, entries(l.id, a.id), a, parents);
                if (!p.isEmpty()) {
                    return p;
                }
            }
            return new TreeMap<BigDecimal, BigDecimal>();
        }
    }
}
