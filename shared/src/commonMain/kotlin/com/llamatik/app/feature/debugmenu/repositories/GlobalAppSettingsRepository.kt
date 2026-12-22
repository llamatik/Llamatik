package com.llamatik.app.feature.debugmenu.repositories

import com.llamatik.app.localization.AvailableLanguages
import com.llamatik.app.localization.Localization
import com.llamatik.app.platform.Environment
import com.llamatik.app.platform.ServerEnvironment
import com.russhwolf.settings.Settings

const val ENVIRONMENT_KEY = "ENVIRONMENT_KEY"
const val LANGUAGE_KEY = "LANGUAGE_KEY"
const val MOCKED_CONTENT_KEY = "MOCKED_CONTENT_KEY"
const val MOCKED_USER_KEY = "MOCKED_USER_KEY"
const val KV_CACHE_ENABLED_KEY = "KV_CACHE_ENABLED_KEY"

class GlobalAppSettingsRepository(
    private val settings: Settings,
    private val localization: Localization
) {
    fun getCurrentEnvironment(): Environment {
        return when (settings.getString(ENVIRONMENT_KEY, ServerEnvironment.PRODUCTION.name)) {
            ServerEnvironment.PRODUCTION.name -> {
                ServerEnvironment.PRODUCTION
            }

            ServerEnvironment.PREPRODUCTION.name -> {
                ServerEnvironment.PREPRODUCTION
            }

            else -> {
                ServerEnvironment.LOCALHOST
            }
        }
    }

    fun getCurrentLanguage(): AvailableLanguages {
        val saved = settings.getString(LANGUAGE_KEY, AvailableLanguages.EN.name)
        return AvailableLanguages.entries.firstOrNull { it.name == saved } ?: AvailableLanguages.EN
    }

    fun isMockedContentEnabled(): Boolean {
        return settings.getBoolean(MOCKED_CONTENT_KEY, false)
    }

    fun setMockedContentCheckStatus(checked: Boolean) {
        settings.putBoolean(MOCKED_CONTENT_KEY, checked)
    }

    fun setSelectedEnvironment(environment: Environment) {
        settings.putString(ENVIRONMENT_KEY, environment.name)
    }

    fun setSelectedLanguage(language: AvailableLanguages) {
        settings.putString(LANGUAGE_KEY, language.name)
    }

    /** Whether each chat's KV cache is saved and restored. On by default. */
    fun isKvCacheEnabled(): Boolean = settings.getBoolean(KV_CACHE_ENABLED_KEY, true)

    fun setKvCacheEnabled(enabled: Boolean) = settings.putBoolean(KV_CACHE_ENABLED_KEY, enabled)

    fun isMockedUserEnabled(): Boolean {
        return settings.getBoolean(MOCKED_USER_KEY, false)
    }
}
