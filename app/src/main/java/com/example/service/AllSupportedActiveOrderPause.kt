package com.example.service

import android.content.Context
import android.content.SharedPreferences

/**
 * ALL_SUPPORTED active-order manual pause.
 *
 * When the user's selected taxi app is ALL_SUPPORTED and the service positively confirms an Accept
 * result (a ride was actually accepted), the scanner stops accepting further orders and the
 * floating bubble is hidden behind a small popup. The popup explains that the app is waiting and
 * offers a single إكمال (Complete) button that resumes scanning and restores the bubble.
 *
 * This is a MANUAL pause:
 *  - It is entered ONLY after a positively confirmed Accept while ALL_SUPPORTED is selected.
 *  - It is exited ONLY by an explicit user action — pressing إكمال on the popup, or the user
 *    explicitly stopping the app. There is NO timer, NO ride-end heuristic, and NO auto-resume.
 *  - While paused, `desiredRunning` (AutomationRunStatePrefs) stays true and the foreground
 *    service keeps running; pause is a runtime state separate from the user's run intent.
 *
 * It is deliberately a NEW feature, NOT a re-activation of the old hold system:
 *  - It never reuses the legacy hold manager, its store, or any of its preference keys.
 *  - It owns only its own SharedPreferences keys (all_supported_pause_*).
 *  - Its guard only blocks when ALL_SUPPORTED is selected: JEENY-only and PETRA_RIDE-only
 *    selections never consult this state, so single-app modes are completely unaffected.
 */
data class AllSupportedPauseState(
    val isActive: Boolean = false,
    val sourceTaxi: TaxiApp? = null
) {
    // A pause blocks scanning ONLY under the ALL_SUPPORTED selection. For JEENY/PETRA_RIDE-only
    // selections a persisted pause is retained but never enforced.
    fun isPaused(selectedTaxi: TaxiApp): Boolean = isActive && selectedTaxi == TaxiApp.ALL_SUPPORTED
}

interface AllSupportedPauseStore {
    fun load(): AllSupportedPauseState
    fun save(state: AllSupportedPauseState)
    fun clear()
}

class SharedPreferencesAllSupportedPauseStore(context: Context) : AllSupportedPauseStore {

    private val prefs: SharedPreferences =
        context.getSharedPreferences(AutomationRunStatePrefs.PREFS_NAME, Context.MODE_PRIVATE)

    override fun load(): AllSupportedPauseState {
        if (!prefs.getBoolean(KEY_ACTIVE, false)) return AllSupportedPauseState()
        val sourceName = prefs.getString(KEY_SOURCE, null)
        val source = sourceName?.let { name -> TaxiApp.entries.firstOrNull { it.name == name } }
        if (source == null || source == TaxiApp.ALL_SUPPORTED) return AllSupportedPauseState()
        return AllSupportedPauseState(isActive = true, sourceTaxi = source)
    }

    override fun save(state: AllSupportedPauseState) {
        prefs.edit()
            .putBoolean(KEY_ACTIVE, state.isActive)
            .putString(KEY_SOURCE, state.sourceTaxi?.name)
            .apply()
    }

    override fun clear() {
        prefs.edit().remove(KEY_ACTIVE).remove(KEY_SOURCE).apply()
    }

    // Test support: exposes whether any pause key is present after a clear / save roundtrip.
    internal fun hasStoredState(): Boolean = prefs.contains(KEY_ACTIVE) || prefs.contains(KEY_SOURCE)

    companion object {
        const val KEY_ACTIVE = "all_supported_pause_active"
        const val KEY_SOURCE = "all_supported_pause_provider"
    }
}

/**
 * Runtime facade over the persisted pause state.
 *
 * `enter` is idempotent and never overwrites an already-active pause (first provider wins — the
 * provider shown by the popup is the one of the order that actually got accepted first). `clear` is
 * the only way back to inactive, which the UI layer invokes either from the popup's إكمال button
 * (resume) or from the explicit user stop path.
 */
class AllSupportedActiveOrderPause(private val store: AllSupportedPauseStore) {

    private var state: AllSupportedPauseState = store.load()

    val isActive: Boolean get() = state.isActive

    val sourceTaxi: TaxiApp? get() = state.sourceTaxi

    @Synchronized
    fun enter(source: TaxiApp) {
        if (source == TaxiApp.ALL_SUPPORTED) return
        if (state.isActive) return
        state = AllSupportedPauseState(isActive = true, sourceTaxi = source)
        store.save(state)
    }

    @Synchronized
    fun clear() {
        state = AllSupportedPauseState()
        store.clear()
    }

    fun isPaused(selectedTaxi: TaxiApp): Boolean = state.isPaused(selectedTaxi)
}