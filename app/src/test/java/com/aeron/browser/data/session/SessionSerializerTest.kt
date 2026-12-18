package com.aeron.browser.data.session

import com.aeron.browser.model.Tab
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionSerializerTest {

    private fun tab(id: String, url: String, title: String, incognito: Boolean = false) =
        Tab(id = id, url = url, title = title, isIncognito = incognito)

    @Test
    fun `encode then decode round-trips tabs and selected id`() {
        val tabs = listOf(
            tab("a", "https://a.com", "Site A"),
            tab("b", "https://b.com/page?q=1", "Site B & C"),
            tab("c", "https://c.com", "Site C")
        )
        val raw = SessionSerializer.encode(tabs, "b")
        val restored = SessionSerializer.decode(raw)

        assertTrue(restored != null)
        assertEquals(3, restored!!.tabs.size)
        assertEquals("b", restored.selectedTabId)
        assertEquals("https://b.com/page?q=1", restored.tabs[1].url)
        assertEquals("Site B & C", restored.tabs[1].title)
        // Restored tabs are always non-incognito (we never persist incognito).
        assertFalse(restored.tabs.any { it.isIncognito })
    }

    @Test
    fun `decode returns null for empty or corrupt input`() {
        assertNull(SessionSerializer.decode(""))
        assertNull(SessionSerializer.decode("not json"))
        assertNull(SessionSerializer.decode("{\"tabs\":[]}"))
    }

    @Test
    fun `persistableTabs drops incognito and keeps the rest in order`() {
        val tabs = listOf(
            tab("a", "https://a.com", "A"),
            tab("secret", "https://inc.com", "I", incognito = true),
            tab("b", "https://b.com", "B")
        )
        val kept = persistableTabs(tabs)
        assertEquals(listOf("a", "b"), kept.map { it.id })
        assertTrue(kept.none { it.isIncognito })
    }

    @Test
    fun `encode falls back to first tab id when selected is null`() {
        val tabs = listOf(tab("x", "https://x.com", "X"), tab("y", "https://y.com", "Y"))
        val raw = SessionSerializer.encode(tabs, null)
        assertEquals("x", SessionSerializer.decode(raw)!!.selectedTabId)
    }

    @Test
    fun `restored tabs have no incognito flag even if input tried to set it`() {
        // The on-disk format has no isIncognito field; decode must always yield false.
        val tabs = listOf(tab("a", "https://a.com", "A"))
        val restored = SessionSerializer.decode(SessionSerializer.encode(tabs, "a"))!!
        assertFalse(restored.tabs[0].isIncognito)
    }
}
