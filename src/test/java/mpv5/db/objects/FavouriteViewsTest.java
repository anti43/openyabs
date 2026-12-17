package mpv5.db.objects;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Arrays;
import java.util.Collections;
import mpv5.db.objects.Favourite.View;
import org.junit.jupiter.api.Test;

/**
 * The favourite views (dashboard, journal, warehouse) as user setting
 */
class FavouriteViewsTest {

    @Test
    void storedInTheOrderOfTheViews() {
        assertEquals("homescreen,warehouse", Favourite.joinViews(Arrays.asList(View.WAREHOUSE, View.HOMESCREEN)));
        assertEquals(Arrays.asList(View.HOMESCREEN, View.JOURNAL), Favourite.parseViews("journal, HOMESCREEN"));
        assertEquals("journal,contacts,products", Favourite.joinViews(Arrays.asList(View.PRODUCTS, View.CONTACTS, View.JOURNAL)));
    }

    @Test
    void noneChosenIsStoredAsNone() {
        assertEquals("none", Favourite.joinViews(Collections.<View>emptyList()));
        assertEquals(Collections.emptyList(), Favourite.parseViews("none"));
    }

    @Test
    void unknownKeysAreIgnored() {
        assertEquals(Collections.singletonList(View.JOURNAL), Favourite.parseViews("journal,calendar,,"));
    }
}
