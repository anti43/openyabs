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
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Which price a position gets when quantity or customer change
 */
class CustomerPricesTest {

    private static final List<BigDecimal[]> NONE = Collections.emptyList();

    private static List<BigDecimal[]> tiers(String... v) {
        List<BigDecimal[]> l = new java.util.ArrayList<BigDecimal[]>();
        for (int i = 0; i < v.length; i += 2) {
            l.add(new BigDecimal[]{d(v[i]), d(v[i + 1])});
        }
        return l;
    }

    private static BigDecimal d(String s) {
        return new BigDecimal(s);
    }

    @Test
    void theCustomerPriceFollowsTheQuantity() {
        List<BigDecimal[]> own = tiers("0", "90", "10", "80");
        assertEquals(d("80"), CustomerPrices.next(own, NONE, NONE, d("100"), d("10"), d("90")));
        assertEquals(d("90"), CustomerPrices.next(own, NONE, NONE, d("100"), d("9"), d("80")));
        assertNull(CustomerPrices.next(own, NONE, NONE, d("100"), d("5"), d("90")), "already right");
    }

    @Test
    void aTypedPriceStays() {
        assertNull(CustomerPrices.next(tiers("0", "90"), NONE, NONE, d("100"), d("1"), d("77")));
    }

    @Test
    void anotherCustomerGetsTheOwnPrice() {
        //from a customer with a price list to one without, and back
        assertEquals(d("100"), CustomerPrices.next(NONE, tiers("0", "90"), NONE, d("100"), d("1"), d("90")));
        assertEquals(d("90"), CustomerPrices.next(tiers("0", "90"), NONE, NONE, d("100"), d("1"), d("100")));
        //without own price the staggered price of the product counts
        assertEquals(d("95"), CustomerPrices.next(NONE, tiers("0", "90"), tiers("5", "95"), d("100"), d("5"), d("90")));
    }
}
