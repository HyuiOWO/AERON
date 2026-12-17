package com.aeron.browser.util

import com.aeron.browser.model.SearchEngines
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UrlUtilsTest {

    private val google = SearchEngines.byId("google")

    @Test
    fun `detects plain domain as url`() {
        assertTrue(UrlUtils.looksLikeUrl("example.com"))
        assertTrue(UrlUtils.looksLikeUrl("sub.example.co.uk"))
    }

    @Test
    fun `detects search query with spaces`() {
        assertFalse(UrlUtils.looksLikeUrl("hello world"))
        assertFalse(UrlUtils.looksLikeUrl("how to cook rice"))
    }

    @Test
    fun `detects explicit schemes`() {
        assertTrue(UrlUtils.looksLikeUrl("https://example.com"))
        assertTrue(UrlUtils.looksLikeUrl("about:blank"))
    }

    @Test
    fun `normalizes url adds https`() {
        assertEquals("https://example.com", UrlUtils.normalize("example.com", google))
    }

    @Test
    fun `normalizes query to search engine`() {
        val out = UrlUtils.normalize("kotlin tutorial", google)
        assertTrue(out.startsWith("https://www.google.com/search?q="))
        assertTrue(out.contains("kotlin+tutorial") || out.contains("kotlin%20tutorial"))
    }

    @Test
    fun `extracts host from url`() {
        assertEquals("example.com", UrlUtils.hostOf("https://example.com/path?x=1#frag"))
        assertEquals("example.com", UrlUtils.hostOf("http://example.com"))
    }
}
