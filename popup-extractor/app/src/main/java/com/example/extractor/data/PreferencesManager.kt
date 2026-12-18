package com.example.extractor.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import com.example.extractor.model.AutoClickMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "extractor_preferences")

class PreferencesManager(private val context: Context) {

    companion object {
        val MASTER_SWITCH_KEY = booleanPreferencesKey("master_switch_enabled")
        val AUTO_REJECT_BELOW_TWO_KEY = booleanPreferencesKey("auto_reject_below_two")
        val AUTO_CLICK_MODE_KEY = stringPreferencesKey("auto_click_mode")
        val TARGET_PACKAGE_KEY = stringPreferencesKey("target_package_name")
        val IS_BOX_LOCKED_KEY = booleanPreferencesKey("is_box_locked")
        val BOX_LEFT_KEY = intPreferencesKey("box_left")
        val BOX_TOP_KEY = intPreferencesKey("box_top")
        val BOX_RIGHT_KEY = intPreferencesKey("box_right")
        val BOX_BOTTOM_KEY = intPreferencesKey("box_bottom")
    }

    val masterSwitchFlow: Flow<Boolean> = context.dataStore.data
        .map { prefs -> prefs[MASTER_SWITCH_KEY] ?: false }

    val autoRejectBelowTwoFlow: Flow<Boolean> = context.dataStore.data
        .map { prefs -> prefs[AUTO_REJECT_BELOW_TWO_KEY] ?: true }

    val autoClickModeFlow: Flow<AutoClickMode> = context.dataStore.data
        .map { prefs ->
            val raw = prefs[AUTO_CLICK_MODE_KEY] ?: AutoClickMode.NONE.name
            runCatching { AutoClickMode.valueOf(raw) }.getOrDefault(AutoClickMode.NONE)
        }

    val targetPackageFlow: Flow<String> = context.dataStore.data
        .map { prefs -> prefs[TARGET_PACKAGE_KEY] ?: "" }

    val isBoxLockedFlow: Flow<Boolean> = context.dataStore.data
        .map { prefs -> prefs[IS_BOX_LOCKED_KEY] ?: false }

    val boxRectFlow: Flow<android.graphics.Rect?> = context.dataStore.data
        .map { prefs ->
            val left = prefs[BOX_LEFT_KEY]
            val top = prefs[BOX_TOP_KEY]
            val right = prefs[BOX_RIGHT_KEY]
            val bottom = prefs[BOX_BOTTOM_KEY]
            if (left != null && top != null && right != null && bottom != null) {
                android.graphics.Rect(left, top, right, bottom)
            } else {
                null
            }
        }

    suspend fun setMasterSwitch(enabled: Boolean) {
        context.dataStore.edit { prefs ->
            prefs[MASTER_SWITCH_KEY] = enabled
        }
    }

    suspend fun setAutoRejectBelowTwo(enabled: Boolean) {
        context.dataStore.edit { prefs ->
            prefs[AUTO_REJECT_BELOW_TWO_KEY] = enabled
        }
    }

    suspend fun setAutoClickMode(mode: AutoClickMode) {
        context.dataStore.edit { prefs ->
            prefs[AUTO_CLICK_MODE_KEY] = mode.name
        }
    }

    suspend fun setTargetPackage(packageName: String) {
        context.dataStore.edit { prefs ->
            prefs[TARGET_PACKAGE_KEY] = packageName
        }
    }

    suspend fun setBoxLocked(locked: Boolean) {
        context.dataStore.edit { prefs ->
            prefs[IS_BOX_LOCKED_KEY] = locked
        }
    }

    suspend fun setBoxRect(rect: android.graphics.Rect) {
        context.dataStore.edit { prefs ->
            prefs[BOX_LEFT_KEY] = rect.left
            prefs[BOX_TOP_KEY] = rect.top
            prefs[BOX_RIGHT_KEY] = rect.right
            prefs[BOX_BOTTOM_KEY] = rect.bottom
        }
    }

    suspend fun clearBoxRect() {
        context.dataStore.edit { prefs ->
            prefs.remove(BOX_LEFT_KEY)
            prefs.remove(BOX_TOP_KEY)
            prefs.remove(BOX_RIGHT_KEY)
            prefs.remove(BOX_BOTTOM_KEY)
        }
    }
}
