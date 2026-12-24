package com.aeron.browser

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * FFI wiring for the page-QR matrix (v0.7.0 PR3): the generated UniFFI
 * bindings reach the Rust `qrcode` encoder on a real device/emulator and
 * return a well-formed module matrix (finder-pattern corners dark). The
 * encoding rules themselves are covered by Rust tests in core/tests/qr_test.
 * Runs in CI via smoke-test.yml (am instrument over the whole test APK).
 */
@RunWith(AndroidJUnit4::class)
class QrMatrixTest {
    @Test
    fun qrMatrixFromRustHasFinderPatterns() {
        val m = uniffi.aeron_core.qrMatrix("https://example.com")
        assertTrue("expected a non-empty QR matrix", m.size > 0)
        assertEquals(m.size * m.size, m.modules.size)
        assertEquals(1, m.modules[0].toInt())
        assertEquals(1, m.modules[m.size - 1].toInt())
        assertEquals(1, m.modules[(m.size - 1) * m.size].toInt())
    }

    @Test
    fun qrMatrixRejectsEmptyInput() {
        assertEquals(0, uniffi.aeron_core.qrMatrix("").size)
        assertEquals(0, uniffi.aeron_core.qrMatrix("   ").size)
    }
}
