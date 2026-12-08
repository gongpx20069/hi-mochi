package com.example.mochi_pet.core.settings

import android.app.Application
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class AppLanguageRuntimeTest {
    @Test fun `only a changed language updates locales and notifies the foreground service`() {
        val application = RuntimeEnvironment.getApplication()
        val original = AppCompatDelegate.getApplicationLocales()
        try {
            AppCompatDelegate.setApplicationLocales(LocaleListCompat.getEmptyLocaleList())
            val broadcasts = shadowOf(application).broadcastIntents
                .count { it.action == AppLanguage.ACTION_APP_LANGUAGE_CHANGED }
            AppLanguage.SYSTEM.apply(application)
            assertEquals(broadcasts, shadowOf(application).broadcastIntents
                .count { it.action == AppLanguage.ACTION_APP_LANGUAGE_CHANGED })
            AppLanguage.CHINESE.apply(application)
            assertEquals(AppLanguage.CHINESE, AppLanguage.current())
            AppLanguage.CHINESE.apply(application)
            assertEquals(broadcasts + 1, shadowOf(application).broadcastIntents
                .count { it.action == AppLanguage.ACTION_APP_LANGUAGE_CHANGED })
        } finally {
            AppCompatDelegate.setApplicationLocales(original)
        }
    }
}
