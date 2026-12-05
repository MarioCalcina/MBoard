/*
 * Copyright (C) 2011 The Android Open Source Project
 * modified
 * SPDX-License-Identifier: Apache-2.0 AND GPL-3.0-only
 */

package com.mboard.keyboard.compat

import android.os.Build
import android.text.InputType
import android.view.inputmethod.EditorInfo
import com.mboard.keyboard.latin.utils.Log
import java.util.*

object EditorInfoCompatUtils {

    fun debugLog(editorInfo: EditorInfo, tag: String) {
        val format = HexFormat {
            upperCase = true
            number {
                prefix = "0x"
                minLength = 8
            }
        }
        val allCaps = (editorInfo.inputType and InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS) != 0
        val sentenceCaps = (editorInfo.inputType and InputType.TYPE_TEXT_FLAG_CAP_SENTENCES) != 0
        val wordCaps = (editorInfo.inputType and InputType.TYPE_TEXT_FLAG_CAP_WORDS) != 0
        Log.d(tag, "editorInfo: inputType: ${editorInfo.inputType.toHexString(format)}, imeOptions: ${editorInfo.imeOptions.toHexString(format)}, "
            + "all caps: $allCaps, sentence caps: $sentenceCaps, word caps: $wordCaps")
    }

    @JvmStatic
    fun getHintLocales(editorInfo: EditorInfo?): List<Locale> {
        if (editorInfo == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.N) {
            return listOf()
        }
        val localeList = editorInfo.hintLocales ?: return listOf()
        val locales = ArrayList<Locale>(localeList.size())
        for (i in 0 until localeList.size()) {
            locales.add(localeList.get(i))
        }
        return locales
    }
}
