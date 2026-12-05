// SPDX-License-Identifier: GPL-3.0-only
package com.mboard.keyboard.latin

import android.content.Context
import androidx.core.content.edit
import com.mboard.keyboard.latin.settings.Settings
import com.mboard.keyboard.latin.utils.DictionaryInfoUtils
import com.mboard.keyboard.latin.utils.DictionaryInfoUtils.USER_DICTIONARY_SUFFIX
import com.mboard.keyboard.latin.utils.LayoutUtilsCustom
import com.mboard.keyboard.latin.utils.prefs
import com.mboard.keyboard.latin.utils.upgradeToolbarPrefs

/**
 * Runs when the version changed, also after restoring a backup.
 * Mboard: settings of all Mboard versions are compatible, so no settings need to be converted. Add conversions here
 * (`if (oldVersion < newVersionCode) { ... }`) when a future version changes how a setting is stored.
 */
fun checkVersionUpgrade(context: Context) {
    val prefs = context.prefs()
    val oldVersion = prefs.getInt(Settings.PREF_VERSION_CODE, 0)
    if (oldVersion == BuildConfig.VERSION_CODE) return
    if (oldVersion != 0) { // not a fresh install
        // clear extracted dictionaries, in case the new version contains newer ones
        DictionaryInfoUtils.getCacheDirectories(context).forEach { dir ->
            dir.listFiles()?.forEach { if (!it.name.endsWith(USER_DICTIONARY_SUFFIX)) it.delete() }
        }
        upgradeToolbarPrefs(prefs) // add new toolbar keys
        LayoutUtilsCustom.onLayoutFileChanged()
    }
    prefs.edit { putInt(Settings.PREF_VERSION_CODE, BuildConfig.VERSION_CODE) }
}
