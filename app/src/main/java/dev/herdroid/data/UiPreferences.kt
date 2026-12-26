package dev.herdroid.data

import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.security.MessageDigest
import java.util.Locale

enum class TerminalInputMode { COMMAND, PROSE }

/** The Settings choice: [AUTOMATIC] gives agents Prose and every other pane Command. */
enum class TerminalInputSetting { AUTOMATIC, COMMAND, PROSE }

/** Small per-device UI preferences. */
class UiPreferences(private val prefs: SharedPreferences) {
    private val _fontSize = MutableStateFlow(prefs.getFloat(KEY_FONT, 12.5f))
    val fontSize: StateFlow<Float> = _fontSize.asStateFlow()

    private val _keepScreenOn = MutableStateFlow(prefs.getBoolean(KEY_SCREEN_ON, true))
    val keepScreenOn: StateFlow<Boolean> = _keepScreenOn.asStateFlow()

    private val _haptics = MutableStateFlow(prefs.getBoolean(KEY_HAPTICS, true))
    val haptics: StateFlow<Boolean> = _haptics.asStateFlow()

    // Earlier versions saved COMMAND or PROSE only once chosen, under the same key and names, so a
    // saved mode stays "always" that mode and nothing saved means Automatic.
    private val _terminalInputSetting = MutableStateFlow(
        prefs.getString(KEY_TERMINAL_INPUT_MODE, null).let { saved ->
            TerminalInputSetting.entries.firstOrNull { it.name == saved } ?: TerminalInputSetting.AUTOMATIC
        },
    )
    val terminalInputSetting: StateFlow<TerminalInputSetting> = _terminalInputSetting.asStateFlow()

    /**
     * Modes chosen with the extra keys' key, by [paneKey]. Kept only in memory: they last until the
     * app's process ends and win over [terminalInputSetting] for their pane.
     */
    private val _paneInputModes = MutableStateFlow<Map<String, TerminalInputMode>>(emptyMap())
    val paneInputModes: StateFlow<Map<String, TerminalInputMode>> = _paneInputModes.asStateFlow()

    /** The row under the terminal. */
    private val _terminalKeys = MutableStateFlow(TerminalKeys.read(runCatching { prefs.getString(KEY_TERMINAL_KEYS, null) }.getOrNull()))
    val terminalKeys: StateFlow<TerminalKeys> = _terminalKeys.asStateFlow()

    /** Mirrors herdr's `ui.status_indicators = "symbols"`: tell states apart by shape too. */
    private val _statusSymbols = MutableStateFlow(prefs.getBoolean(KEY_STATUS_SYMBOLS, false))
    val statusSymbols: StateFlow<Boolean> = _statusSymbols.asStateFlow()

    /**
     * Claude Code and Codex quotas on the spaces screen. Off until the user turns it on, since it
     * reads the agents' sign-ins on the host and sends their tokens to Anthropic and OpenAI.
     */
    // The former global flag is deliberately not migrated: consent belongs to one remote identity.
    private val _agentQuotaContexts = MutableStateFlow(prefs.getStringSet(KEY_AGENT_QUOTA_CONTEXTS, emptySet()).orEmpty().toSet())
    val agentQuotaContexts: StateFlow<Set<String>> = _agentQuotaContexts.asStateFlow()

    /** The user answered the one-time offer to turn on agent alerts. */
    private val _alertsOfferAnswered = MutableStateFlow(prefs.getBoolean(KEY_ALERTS_OFFER_ANSWERED, false))
    val alertsOfferAnswered: StateFlow<Boolean> = _alertsOfferAnswered.asStateFlow()

    fun setAlertsOfferAnswered() {
        _alertsOfferAnswered.value = true
        prefs.edit().putBoolean(KEY_ALERTS_OFFER_ANSWERED, true).apply()
    }

    fun setFontSize(sp: Float) {
        _fontSize.value = sp
        prefs.edit().putFloat(KEY_FONT, sp).apply()
    }

    fun setKeepScreenOn(on: Boolean) {
        _keepScreenOn.value = on
        prefs.edit().putBoolean(KEY_SCREEN_ON, on).apply()
    }

    fun setHaptics(on: Boolean) {
        _haptics.value = on
        prefs.edit().putBoolean(KEY_HAPTICS, on).apply()
    }

    fun setTerminalInputSetting(setting: TerminalInputSetting) {
        prefs.edit().putString(KEY_TERMINAL_INPUT_MODE, setting.name).apply()
        _terminalInputSetting.value = setting
    }

    fun setTerminalKeys(keys: TerminalKeys) {
        _terminalKeys.value = keys
        // The original row isn't saved, so it stays whatever the app comes with.
        prefs.edit().apply { if (keys == TerminalKeys()) remove(KEY_TERMINAL_KEYS) else putString(KEY_TERMINAL_KEYS, keys.save()) }.apply()
    }

    fun setPaneInputMode(hostId: String, paneId: String, mode: TerminalInputMode) {
        _paneInputModes.update { it + (paneKey(hostId, paneId) to mode) }
    }

    fun paneInputMode(hostId: String, paneId: String): TerminalInputMode? = _paneInputModes.value[paneKey(hostId, paneId)]

    fun setStatusSymbols(on: Boolean) {
        _statusSymbols.value = on
        prefs.edit().putBoolean(KEY_STATUS_SYMBOLS, on).apply()
    }

    @Synchronized
    fun setAgentQuotas(profile: HostProfile, on: Boolean) {
        val key = quotaConsentKey(profile)
        val contexts = if (on) _agentQuotaContexts.value + key else _agentQuotaContexts.value - key
        prefs.edit().putStringSet(KEY_AGENT_QUOTA_CONTEXTS, contexts).apply()
        _agentQuotaContexts.value = contexts
    }

    companion object {
        /** Panes are only unique within their machine. */
        fun paneKey(hostId: String, paneId: String) = "${hostId.length}:$hostId$paneId"

        private const val KEY_FONT = "font_size"
        private const val KEY_SCREEN_ON = "keep_screen_on"
        private const val KEY_HAPTICS = "haptics"
        private const val KEY_TERMINAL_INPUT_MODE = "terminal_input_mode"
        private const val KEY_TERMINAL_KEYS = "terminal_keys"
        private const val KEY_STATUS_SYMBOLS = "status_symbols"
        private const val KEY_ALERTS_OFFER_ANSWERED = "alerts_offer_answered"
        private const val KEY_AGENT_QUOTA_CONTEXTS = "agent_quota_contexts"
    }
}

/** No tokens or passwords are stored in the consent key. Length prefixes avoid identity collisions. */
internal fun quotaConsentKey(profile: HostProfile): String {
    val identity = listOf(profile.id, profile.transport.name, profile.hostname.lowercase(Locale.ROOT),
        (if (profile.transport == Transport.CLOUDFLARE) 443 else profile.port).toString(),
        profile.username, profile.session, profile.herdrPath.orEmpty(), profile.auth.name,
        profile.keyId.orEmpty(), profile.accessClientId.orEmpty()) + profile.hostKeyFingerprints.sorted()
    val encoded = identity.joinToString("") { "${it.length}:$it" }.toByteArray(Charsets.UTF_8)
    return MessageDigest.getInstance("SHA-256").digest(encoded).joinToString("") { "%02x".format(it) }
}
