package tv.own.owntv

import org.junit.Assert.assertEquals
import org.junit.Test
import tv.own.owntv.features.more.MoreItem
import tv.own.owntv.features.more.PhoneMoreAction
import tv.own.owntv.features.more.phoneMoreAction

class PhoneMoreHubTest {
    @Test fun settingsOpensCategoriesEvenWhenPinOn() {
        assertEquals(PhoneMoreAction.OPEN_SETTINGS, phoneMoreAction(MoreItem.SETTINGS, pinShut = true))
        assertEquals(PhoneMoreAction.OPEN_SETTINGS, phoneMoreAction(MoreItem.SETTINGS, pinShut = false))
    }

    @Test fun guardedPagesAskPinFirst() {
        assertEquals(PhoneMoreAction.ASK_PIN, phoneMoreAction(MoreItem.BACKUP, pinShut = true))
        assertEquals(PhoneMoreAction.ASK_PIN, phoneMoreAction(MoreItem.LOCAL_SYNC, pinShut = true))
    }

    @Test fun otherItemsOpenTheirPage() {
        for (item in listOf(MoreItem.FAVORITES, MoreItem.HISTORY, MoreItem.ERROR_LOG, MoreItem.ABOUT)) {
            assertEquals(PhoneMoreAction.OPEN_PAGE, phoneMoreAction(item, pinShut = false))
        }
        assertEquals(PhoneMoreAction.OPEN_PAGE, phoneMoreAction(MoreItem.BACKUP, pinShut = false))
    }
}
