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

    @Test
    fun `vietnamese telex query is treated as search not url`() {
        // Typing a Vietnamese sentence (with spaces) must be sent to search.
        assertFalse(UrlUtils.looksLikeUrl("xin chào thế giới"))
        assertFalse(UrlUtils.looksLikeUrl("tôi đang ăn cơm"))
        // Telex-style input with tones is still just text.
        assertFalse(UrlUtils.looksLikeUrl("toi dang an com"))
    }

    @Test
    fun `normalizes vietnamese query to search engine`() {
        val out = UrlUtils.normalize("cách nấu phở", google)
        assertTrue(out.startsWith("https://www.google.com/search?q="))
    }

    @Test
    fun `hostOf handles port and uppercase scheme`() {
        assertEquals("example.com", UrlUtils.hostOf("https://EXAMPLE.COM:8080/path"))
        assertEquals("example.com", UrlUtils.hostOf("http://example.com:443"))
    }

    @Test
    fun `bare host with new tld-like suffix is a url`() {
        // Accented-domain-like input with a dot and letter suffix counts as a URL.
        assertTrue(UrlUtils.looksLikeUrl("trangchủ.vn"))
        assertTrue(UrlUtils.looksLikeUrl("sub.domain.info"))
    }
}
