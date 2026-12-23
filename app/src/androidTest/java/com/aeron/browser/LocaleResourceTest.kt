package com.aeron.browser

import android.content.Context
import android.content.res.Configuration
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Locale

/**
 * v0.6.3 PR3: the UI follows the system language — English is the default
 * resource set, Vietnamese resolves from values-vi. Verified by resolving
 * key strings (screen titles, list names, common actions) under explicit
 * en/vi configurations on a real device/emulator.
 */
@RunWith(AndroidJUnit4::class)
class LocaleResourceTest {

    private fun localized(locale: Locale): Context {
        val base = ApplicationProvider.getApplicationContext<Context>()
        val config = Configuration(base.resources.configuration)
        config.setLocale(locale)
        return base.createConfigurationContext(config)
    }

    @Test
    fun englishDefaultAndVietnameseResolve() {
        val en = localized(Locale.ENGLISH)
        val vi = localized(Locale("vi"))

        assertEquals("Settings", en.getString(R.string.settings))
        assertEquals("Cài đặt", vi.getString(R.string.settings))
        assertEquals("Close", en.getString(R.string.close))
        assertEquals("Đóng", vi.getString(R.string.close))

        // New PR2/PR3 surface must differ per locale (not silently English).
        assertNotEquals(
            en.getString(R.string.adblock_diagnostics),
            vi.getString(R.string.adblock_diagnostics),
        )
        assertNotEquals(
            en.getString(R.string.popup_allow_once),
            vi.getString(R.string.popup_allow_once),
        )

        // Filter-list names: ids in resources, switched by locale.
        assertEquals("ABPVN (Vietnamese)", en.getString(R.string.list_name_abpvn))
        assertEquals("ABPVN (tiếng Việt)", vi.getString(R.string.list_name_abpvn))
        assertEquals("Custom list", en.getString(R.string.list_name_custom))
        assertEquals("Danh sách tùy chỉnh", vi.getString(R.string.list_name_custom))
    }
}
