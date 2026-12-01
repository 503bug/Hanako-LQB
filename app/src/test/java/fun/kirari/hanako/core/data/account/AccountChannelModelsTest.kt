package `fun`.kirari.hanako.core.data.account

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AccountChannelModelsTest {

    @Test
    fun vendorForUrl_matchesDoubaoChat() {
        assertEquals(AccountVendor.DOUBAO, AccountVendor.vendorForUrl("https://www.doubao.com/chat/"))
        assertEquals(AccountVendor.KIMI, AccountVendor.vendorForUrl("https://kimi.moonshot.cn/"))
        assertEquals(AccountVendor.DEEPSEEK, AccountVendor.vendorForUrl("https://chat.deepseek.com/"))
    }

    @Test
    fun vendorForUrl_returnsNullForUnknownHost() {
        assertNull(AccountVendor.vendorForUrl("https://example.com/"))
        assertNull(AccountVendor.vendorForUrl("not a url"))
    }

    @Test
    fun defaultSettings_areDisabled() {
        val settings = AccountChannelSettings()
        assertTrue(!settings.enabled)
        assertTrue(!settings.preferAccountChannel)
        assertNull(settings.selectedAccountChannel())
    }

    @Test
    fun selectedAccountChannel_prefersLoggedInSelected() {
        val loggedIn = AccountChannel(vendor = AccountVendor.DOUBAO, loggedIn = true)
        val notLoggedIn = AccountChannel(vendor = AccountVendor.KIMI, loggedIn = false)
        val settings = AccountChannelSettings(
            enabled = true,
            selectedChannelId = notLoggedIn.id,
            channels = listOf(loggedIn, notLoggedIn)
        )
        assertEquals(loggedIn, settings.selectedAccountChannel())
    }
}
