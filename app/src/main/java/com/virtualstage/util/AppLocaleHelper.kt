package com.virtualstage.util

import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.os.Build
import android.os.LocaleList
import java.util.Locale

/**
 * Coordinates in-app language changes across Activity and Application contexts.
 */
object AppLocaleHelper {

    fun syncDefaultLocale(tag: String) {
        Locale.setDefault(resolveLocale(tag))
    }

    fun applyLanguage(context: Context, tag: String) {
        syncDefaultLocale(tag)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            runCatching {
                val manager = context.getSystemService(LocaleManager::class.java) ?: return
                val expected =
                    if (tag.isEmpty()) LocaleList.getEmptyLocaleList()
                    else LocaleList.forLanguageTags(tag)
                if (manager.applicationLocales != expected) {
                    manager.applicationLocales = expected
                }
            }
            return
        }

        val appContext = context.applicationContext ?: context
        val appResources = appContext.resources
        val config = Configuration(appResources.configuration).apply {
            setLocales(LocaleList(resolveLocale(tag)))
        }
        @Suppress("DEPRECATION")
        appResources.updateConfiguration(config, appResources.displayMetrics)
    }

    fun legacyOverrideConfiguration(newBase: Context, tag: String): Configuration? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU || tag.isEmpty()) return null
        val locale = resolveLocale(tag)
        Locale.setDefault(locale)
        return Configuration(newBase.resources.configuration).apply {
            setLocales(LocaleList(locale))
        }
    }

    private fun resolveLocale(tag: String): Locale = when {
        tag.isEmpty() -> Resources.getSystem().configuration.locales.get(0) ?: Locale.getDefault()
        else -> Locale.forLanguageTag(tag)
    }
}
