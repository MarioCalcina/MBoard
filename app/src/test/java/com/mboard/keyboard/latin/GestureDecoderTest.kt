// SPDX-License-Identifier: GPL-3.0-only
package com.mboard.keyboard.latin

import com.mboard.keyboard.latin.gesture.GestureDecoder
import com.mboard.keyboard.latin.gesture.GestureLayout
import com.mboard.keyboard.latin.gesture.GestureWordList
import kotlin.math.hypot
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class GestureDecoderTest {
    private val keyWidth = 100f
    private val keyHeight = 150f

    /** a qwerty layout, optionally with ñ after l */
    private fun layout(withEnye: Boolean = false): GestureLayout {
        val rows = listOf("qwertyuiop", if (withEnye) "asdfghjklñ" else "asdfghjkl", "zxcvbnm")
        val offsets = listOf(0f, 50f, 150f)
        val codes = ArrayList<Int>(); val xs = ArrayList<Float>(); val ys = ArrayList<Float>()
        rows.forEachIndexed { row, letters ->
            letters.forEachIndexed { i, c ->
                codes.add(c.code)
                xs.add(offsets[row] + i * keyWidth + keyWidth / 2)
                ys.add(row * keyHeight + keyHeight / 2)
            }
        }
        return GestureLayout(codes.toIntArray(), xs.toFloatArray(), ys.toFloatArray(), keyWidth, keyHeight)
    }

    /** a gesture through the keys of the word, with some imprecision, sampled every few pixels like a real one */
    private fun gesture(word: String, layout: GestureLayout, random: Random, imprecision: Float = 0.25f): Pair<IntArray, IntArray> {
        val pathX = FloatArray(GestureDecoder.MAX_WORD_KEYS)
        val pathY = FloatArray(GestureDecoder.MAX_WORD_KEYS)
        val keys = layout.keyPath(word, pathX, pathY)
        val xs = ArrayList<Int>(); val ys = ArrayList<Int>()
        val pointsX = FloatArray(keys) { pathX[it] + (random.nextFloat() - 0.5f) * 2 * imprecision * keyWidth }
        val pointsY = FloatArray(keys) { pathY[it] + (random.nextFloat() - 0.5f) * 2 * imprecision * keyHeight }
        for (i in 1 until keys) {
            val steps = (hypot(pointsX[i] - pointsX[i - 1], pointsY[i] - pointsY[i - 1]) / 12).toInt().coerceAtLeast(1)
            for (s in 0 until steps) {
                val t = s.toFloat() / steps
                xs.add((pointsX[i - 1] + t * (pointsX[i] - pointsX[i - 1])).toInt())
                ys.add((pointsY[i - 1] + t * (pointsY[i] - pointsY[i - 1])).toInt())
            }
        }
        xs.add(pointsX[keys - 1].toInt()); ys.add(pointsY[keys - 1].toInt())
        return xs.toIntArray() to ys.toIntArray()
    }

    private val englishWords = GestureWordList(listOf(
        "hello" to 200, "hell" to 170, "help" to 210, "jello" to 120, "world" to 200, "word" to 210, "would" to 230,
        "the" to 255, "tie" to 180, "toe" to 160, "three" to 200, "there" to 220, "these" to 215, "keyboard" to 160,
        "quick" to 190, "brown" to 180, "fox" to 170, "jumps" to 150, "over" to 220, "lazy" to 160, "dog" to 190,
        "don't" to 220, "a" to 250, "typing" to 170, "trying" to 190, "gesture" to 140,
    ))

    private fun decode(word: String, layout: GestureLayout, words: GestureWordList, seed: Int, imprecision: Float = 0.25f): List<String> {
        val (xs, ys) = gesture(word, layout, Random(seed), imprecision)
        return GestureDecoder.decode(xs, ys, xs.size, layout, words, 5).map { it.word }
    }

    @Test fun recognizesWords() {
        val layout = layout()
        val failures = ArrayList<String>()
        for (word in listOf("hello", "help", "world", "word", "the", "keyboard", "quick", "brown", "jumps", "lazy", "typing", "trying", "gesture")) {
            repeat(5) { seed ->
                val result = decode(word, layout, englishWords, seed)
                if (result.firstOrNull() != word) failures.add("$word (seed $seed): $result")
            }
        }
        assertTrue(failures.isEmpty(), "not recognized: $failures")
    }

    @Test fun ambiguousWordsAreSuggested() {
        // r is almost on the line from h to e, so with an imprecise gesture "three" and "there" look much like "the":
        // they must at least be among the first suggestions
        val layout = layout()
        val failures = ArrayList<String>()
        for (word in listOf("three", "there")) {
            repeat(5) { seed ->
                val result = decode(word, layout, englishWords, seed)
                if (word !in result.take(3)) failures.add("$word (seed $seed): $result")
            }
        }
        assertTrue(failures.isEmpty(), "not suggested: $failures")
        // "there" goes back from r to e, so drawn precisely it is recognized
        // ("three" is not: its path is still too close to the one of the more frequent "the")
        assertEquals("there", decode("there", layout, englishWords, 0, imprecision = 0f).first())
    }

    @Test fun apostropheIsNotSwiped() {
        assertEquals("don't", decode("dont", layout(), englishWords, 1).first())
    }

    @Test fun accentsUseTheBaseKey() {
        val words = GestureWordList(listOf("canción" to 200, "cancion" to 50, "año" to 230, "ano" to 100, "camión" to 190))
        assertEquals("canción", decode("cancion", layout(), words, 1).first())
        // with an ñ key, "año" needs it
        val withEnye = layout(withEnye = true)
        assertEquals("año", decode("año", withEnye, words, 2).first())
        assertEquals("ano", decode("ano", withEnye, words, 3).first())
    }

    @Test fun moreFrequentWordWinsForTheSamePath() {
        // "hello" and "jello" differ only in the first key; a gesture starting between h and j should prefer the frequent one
        val layout = layout()
        val (xs, ys) = gesture("hello", layout, Random(0), 0f)
        xs[0] += (keyWidth / 2).toInt()
        assertEquals("hello", GestureDecoder.decode(xs, ys, xs.size, layout, englishWords, 5).first().word)
    }

    @Test fun tapIsNoGesture() {
        val layout = layout()
        assertTrue(GestureDecoder.decode(intArrayOf(450, 452), intArrayOf(75, 76), 2, layout, englishWords, 5).isEmpty())
    }

    @Test fun scoresAreOrdered() {
        val layout = layout()
        val (xs, ys) = gesture("there", layout, Random(4))
        val result = GestureDecoder.decode(xs, ys, xs.size, layout, englishWords, 5)
        assertTrue(result.zipWithNext().all { (a, b) -> a.score >= b.score })
        assertTrue(result.first().score in 1..1_000_000)
    }
}
