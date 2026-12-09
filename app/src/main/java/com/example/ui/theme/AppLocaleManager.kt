package com.example.ui.theme

import android.app.Activity
import android.content.Context
import android.content.res.Configuration
import java.util.Locale

enum class AppLanguage(val code: String, val nativeLabel: String) {
    ARABIC("ar", "العربية"),
    ENGLISH("en", "English"),
    FRENCH("fr", "Français"),
    GERMAN("de", "Deutsch");

    companion object {
        fun fromCode(code: String?): AppLanguage =
            entries.firstOrNull { it.code == code } ?: ARABIC
    }
}

object AppLocaleManager {
    private const val PREFS_NAME = "scanpdf_locale_prefs"
    private const val KEY_LANG = "app_language"
    private val SUPPORTED_CODES = setOf("ar", "en", "fr", "de")

    fun getActiveLanguageCode(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val saved = prefs.getString(KEY_LANG, null)
        if (saved != null && saved in SUPPORTED_CODES) {
            return saved
        }
        val sysLang = context.resources.configuration.locales[0].language
        return if (sysLang in SUPPORTED_CODES) sysLang else "ar"
    }

    fun getActiveLanguage(context: Context): AppLanguage =
        AppLanguage.fromCode(getActiveLanguageCode(context))

    fun setLanguage(context: Context, language: AppLanguage) {
        if (getActiveLanguageCode(context) == language.code) return
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_LANG, language.code)
            .apply()
        (context as? Activity)?.recreate()
    }

    fun wrapContext(base: Context): Context {
        val lang = getActiveLanguageCode(base)
        val locale = Locale.forLanguageTag(lang)
        Locale.setDefault(locale)
        val config = Configuration(base.resources.configuration)
        config.setLocale(locale)
        config.setLayoutDirection(locale)
        return base.createConfigurationContext(config)
    }
}
