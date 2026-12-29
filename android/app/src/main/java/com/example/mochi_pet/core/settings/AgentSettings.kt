package com.example.mochi_pet.core.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

enum class AppAppearance {
    DARK, LIGHT, SYSTEM;

    fun isDark(systemDark: Boolean): Boolean = when (this) {
        DARK -> true
        LIGHT -> false
        SYSTEM -> systemDark
    }
}

data class AgentSettings(
    val recentConversationTurns: Int = DEFAULT_RECENT_CONVERSATION_TURNS,
    val focusStandbyEnabled: Boolean = DEFAULT_FOCUS_STANDBY_ENABLED,
    val focusStandbyDelaySeconds: Int =
        DEFAULT_FOCUS_STANDBY_DELAY_SECONDS,
    val chatMuted: Boolean = false,
    val companionMode: Boolean = true,
    val appearance: AppAppearance = AppAppearance.DARK,
    val taskOverlayEnabled: Boolean = true,
    val permissionSetupCompleted: Boolean = false,
)

interface AgentSettingsRepository {
    val settings: Flow<AgentSettings>
    suspend fun load(): AgentSettings

    suspend fun setTaskOverlayEnabled(enabled: Boolean): AgentSettings

    suspend fun completePermissionSetup(): AgentSettings

    suspend fun setChatMuted(muted: Boolean): AgentSettings

    suspend fun setCompanionMode(companion: Boolean): AgentSettings

    suspend fun setAppearance(appearance: AppAppearance): AgentSettings

    suspend fun setRecentConversationTurns(turns: Int): AgentSettings

    suspend fun setFocusStandby(
        enabled: Boolean,
        delaySeconds: Int,
    ): AgentSettings
}

class DataStoreAgentSettingsRepository(
    private val dataStore: DataStore<Preferences>,
) : AgentSettingsRepository {
    override val settings: Flow<AgentSettings> = dataStore.data.map { preferences ->
        AgentSettings(
            permissionSetupCompleted = preferences[PERMISSION_SETUP_COMPLETED] ?: false,
            taskOverlayEnabled = preferences[TASK_OVERLAY_ENABLED] ?: true,
            companionMode = preferences[COMPANION_MODE] ?: true,
            appearance = preferences[APPEARANCE]?.let { value ->
                AppAppearance.entries.firstOrNull { it.name == value }
                    ?: throw java.io.IOException("Unknown appearance preference")
            } ?: AppAppearance.DARK,
            chatMuted = preferences[CHAT_MUTED] ?: false,
            recentConversationTurns = preferences[RECENT_TURNS]
                ?.coerceIn(
                    MIN_RECENT_CONVERSATION_TURNS,
                    MAX_RECENT_CONVERSATION_TURNS,
                )
                ?: DEFAULT_RECENT_CONVERSATION_TURNS,
            focusStandbyEnabled =
                preferences[FOCUS_STANDBY_ENABLED]
                    ?: DEFAULT_FOCUS_STANDBY_ENABLED,
            focusStandbyDelaySeconds =
                preferences[FOCUS_STANDBY_DELAY_SECONDS]
                    ?.takeIf(ALLOWED_FOCUS_STANDBY_DELAYS_SECONDS::contains)
                    ?: DEFAULT_FOCUS_STANDBY_DELAY_SECONDS,
        )
    }

    override suspend fun load(): AgentSettings = settings.first()

    override suspend fun completePermissionSetup(): AgentSettings {
        dataStore.edit { it[PERMISSION_SETUP_COMPLETED] = true }
        return load()
    }

    override suspend fun setTaskOverlayEnabled(enabled: Boolean): AgentSettings {
        dataStore.edit { it[TASK_OVERLAY_ENABLED] = enabled }
        return load()
    }

    override suspend fun setRecentConversationTurns(
        turns: Int,
    ): AgentSettings {
        require(
            turns in MIN_RECENT_CONVERSATION_TURNS..
                MAX_RECENT_CONVERSATION_TURNS,
        ) {
            "Recent conversation turns must be between " +
                "$MIN_RECENT_CONVERSATION_TURNS and " +
                MAX_RECENT_CONVERSATION_TURNS
        }

        dataStore.edit { preferences ->
            preferences[RECENT_TURNS] = turns
        }
        return load()
    }

    override suspend fun setChatMuted(muted: Boolean): AgentSettings {
        dataStore.edit { it[CHAT_MUTED] = muted }
        return load()
    }

    override suspend fun setCompanionMode(companion: Boolean): AgentSettings {
        dataStore.edit { it[COMPANION_MODE] = companion }
        return load()
    }

    override suspend fun setAppearance(appearance: AppAppearance): AgentSettings {
        dataStore.edit { it[APPEARANCE] = appearance.name }
        return load()
    }

    override suspend fun setFocusStandby(
        enabled: Boolean,
        delaySeconds: Int,
    ): AgentSettings {
        require(delaySeconds in ALLOWED_FOCUS_STANDBY_DELAYS_SECONDS) {
            "Focus standby delay must be one of " +
                ALLOWED_FOCUS_STANDBY_DELAYS_SECONDS.joinToString()
        }
        dataStore.edit { preferences ->
            preferences[FOCUS_STANDBY_ENABLED] = enabled
            preferences[FOCUS_STANDBY_DELAY_SECONDS] = delaySeconds
        }
        return load()
    }

    private companion object {
        val PERMISSION_SETUP_COMPLETED = booleanPreferencesKey("setup.permissions_completed")
        val TASK_OVERLAY_ENABLED = booleanPreferencesKey("display.task_overlay_enabled")
        val COMPANION_MODE = booleanPreferencesKey("display.companion_mode")
        val APPEARANCE = stringPreferencesKey("display.appearance")
        val CHAT_MUTED = booleanPreferencesKey("speech.chat_muted")
        val RECENT_TURNS = intPreferencesKey("agent.recent_conversation_turns")
        val FOCUS_STANDBY_ENABLED =
            booleanPreferencesKey("display.focus_standby_enabled")
        val FOCUS_STANDBY_DELAY_SECONDS =
            intPreferencesKey("display.focus_standby_delay_seconds")
    }
}

const val DEFAULT_RECENT_CONVERSATION_TURNS = 20
const val MIN_RECENT_CONVERSATION_TURNS = 1
const val MAX_RECENT_CONVERSATION_TURNS = 50
const val DEFAULT_FOCUS_STANDBY_ENABLED = true
const val DEFAULT_FOCUS_STANDBY_DELAY_SECONDS = 30
val ALLOWED_FOCUS_STANDBY_DELAYS_SECONDS = setOf(30, 60, 120, 300, 600)
