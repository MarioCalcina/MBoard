// SPDX-License-Identifier: GPL-3.0-only
package com.mboard.keyboard.latin.gesture

import com.mboard.keyboard.keyboard.Keyboard
import com.mboard.keyboard.latin.SuggestedWords.SuggestedWordInfo
import com.mboard.keyboard.latin.common.ComposedData
import com.mboard.keyboard.latin.dictionary.Dictionary
import com.mboard.keyboard.latin.utils.JniUtils
import com.mboard.keyboard.latin.utils.Log
import java.util.WeakHashMap
import java.util.concurrent.Executors
import kotlin.math.max

/**
 * Mboard: gesture typing without the closed gesture library, see [GestureDecoder].
 * The words of each main dictionary are loaded once in the background and kept while the dictionary is in use.
 */
object BuiltInGestureTyping {
    private const val TAG = "BuiltInGestureTyping"
    private const val MAX_RESULTS = 18

    // weak keys: lists of closed dictionaries are dropped together with the dictionary
    private val wordLists = WeakHashMap<Dictionary, GestureWordList>()
    private val loading = WeakHashMap<Dictionary, Boolean>()
    private val loader = Executors.newSingleThreadExecutor { Thread(it, TAG).apply { priority = Thread.NORM_PRIORITY - 1 } }
    @Volatile private var layoutCache: Pair<Keyboard, GestureLayout>? = null

    /** whether gestures are decoded here, i.e. the closed library is not loaded */
    @JvmStatic val isUsed get() = !JniUtils.sHaveGestureLib

    /** starts loading the words of [dictionary], so they are ready for the first gesture */
    @JvmStatic fun preload(dictionary: Dictionary?) {
        if (dictionary != null && isUsed) wordListOrStartLoading(dictionary)
    }

    fun getSuggestions(
        composedData: ComposedData, keyboard: Keyboard, dictionary: Dictionary, weightForLocale: Float, blockOffensive: Boolean
    ): ArrayList<SuggestedWordInfo> {
        val result = ArrayList<SuggestedWordInfo>()
        val words = wordListOrStartLoading(dictionary) ?: return result // still loading, only happens right after start
        val pointers = composedData.mInputPointers
        val candidates = GestureDecoder.decode(pointers.xCoordinates, pointers.yCoordinates, pointers.pointerSize,
            layoutFor(keyboard), words, MAX_RESULTS + 4)
        for (candidate in candidates) {
            if (blockOffensive && dictionary.isPossiblyOffensive(candidate.word)) continue
            result.add(SuggestedWordInfo(candidate.word, "", max(1, (candidate.score * weightForLocale).toInt()),
                SuggestedWordInfo.KIND_CORRECTION, dictionary, SuggestedWordInfo.NOT_AN_INDEX, SuggestedWordInfo.NOT_A_CONFIDENCE))
            if (result.size == MAX_RESULTS) break
        }
        return result
    }

    private fun wordListOrStartLoading(dictionary: Dictionary): GestureWordList? {
        synchronized(this) {
            wordLists[dictionary]?.let { return it }
            if (loading.put(dictionary, true) != null) return null
        }
        loader.execute {
            val start = System.currentTimeMillis()
            val words = ArrayList<Pair<String, Int>>()
            try {
                dictionary.forEachWord { word, probability -> words.add(word to probability) }
            } catch (e: Throwable) {
                Log.w(TAG, "could not read words of ${dictionary.mDictType} ${dictionary.mLocale}", e)
            }
            val list = GestureWordList(words)
            synchronized(this) {
                wordLists[dictionary] = list
                loading.remove(dictionary)
            }
            Log.i(TAG, "loaded ${list.size} words for ${dictionary.mLocale} in ${System.currentTimeMillis() - start} ms")
        }
        return null
    }

    private fun layoutFor(keyboard: Keyboard): GestureLayout {
        layoutCache?.let { (cachedKeyboard, layout) -> if (cachedKeyboard === keyboard) return layout }
        val keys = keyboard.sortedKeys.filter { Character.isLetter(it.code) }
        val layout = GestureLayout(
            IntArray(keys.size) { keys[it].code },
            FloatArray(keys.size) { keys[it].x + keys[it].width / 2f },
            FloatArray(keys.size) { keys[it].y + keys[it].height / 2f },
            max(1, keyboard.mMostCommonKeyWidth).toFloat(),
            max(1, keyboard.mMostCommonKeyHeight).toFloat()
        )
        layoutCache = keyboard to layout
        return layout
    }
}
