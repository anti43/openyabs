package mpv5.db.common;

import static org.junit.jupiter.api.Assertions.*;

import java.util.HashMap;
import java.util.Map;
import mpv5.db.objects.Contact;
import org.junit.jupiter.api.Test;

/**
 * Two loads of the same record are equal, also for ids above 127 (Integer
 * cache): combining documents into invoices uses the customer as map key, one
 * invoice per customer.
 */
class DatabaseObjectEqualsTest {

    private static Contact contact(int id) {
        Contact c = new Contact();
        c.setIDS(id);
        return c;
    }

    @Test
    void sameRecordLoadedTwiceIsEqualAboveIntegerCache() {
        Contact a = contact(1000);
        Contact b = contact(1000);
        assertNotSame(a.__getIDS(), b.__getIDS());
        assertEquals(a, b);
        assertEquals(a.hashCode(), b.hashCode());
        assertNotEquals(a, contact(1001));
    }

    @Test
    void oneMapEntryPerCustomer() {
        Map<Contact, Integer> m = new HashMap<Contact, Integer>();
        m.merge(contact(4711), 1, Integer::sum);
        m.merge(contact(4711), 1, Integer::sum);
        assertEquals(1, m.size());
        assertEquals(2, m.values().iterator().next());
    }
}
