// SPDX-License-Identifier: GPL-3.0-only
package com.mboard.keyboard.latin.gesture

import java.text.Normalizer
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Mboard: free gesture typing decoder, used when the closed gesture library is not loaded.
 *
 * It compares the gesture with the ideal path of each candidate word (the line through the centers of its keys),
 * in the spirit of SHARK2 (Kristensson & Zhai): both are resampled to the same number of points and compared by
 * location (distance between the paths on the keyboard) and by shape (after normalizing position and size).
 * The word probability from the dictionary is added as prior. To keep it fast, only words whose first and last
 * letters are on keys near the start and end of the gesture are considered.
 */
object GestureDecoder {
    private const val RESAMPLED_POINTS = 48
    // keys this far from the gesture start or end (in key sizes) can be the first or last letter
    private const val START_END_KEY_DISTANCE = 1.15f
    // standard deviations of the location distance (in key sizes) and of the shape distance (relative to gesture size)
    private const val LOCATION_SIGMA = 0.45f
    private const val SHAPE_SIGMA = 0.12f
    // standard deviation of the distance (in key sizes) between gesture start / end and the first / last key:
    // people touch down and lift off quite precisely, so this separates words like "hello" and "help"
    private const val END_SIGMA = 0.5f
    // weight of the word probability (0-255 in the dictionary) relative to the gesture match
    private const val PROBABILITY_WEIGHT = 3.5f

    class Candidate(val word: String, val probability: Int, val logLikelihood: Float) {
        /** score in the range used for suggestions: 1 000 000 for a perfect, very frequent word */
        val score get() = max(1.0, 1_000_000.0 * exp(logLikelihood.toDouble())).toInt()
    }

    /**
     * Decodes the gesture given by the [xs] and [ys] coordinates (only the first [size] are used).
     * Returns the best candidates, best first.
     */
    fun decode(xs: IntArray, ys: IntArray, size: Int, layout: GestureLayout, words: GestureWordList, maxResults: Int): List<Candidate> {
        if (size < 2 || layout.keyCount == 0) return emptyList()
        val gestureX = FloatArray(size) { xs[it].toFloat() }
        val gestureY = FloatArray(size) { ys[it].toFloat() }
        val gestureLength = pathLength(gestureX, gestureY, size)
        if (gestureLength < layout.keyWidth * 0.5f) return emptyList() // rather a tap than a gesture

        val gesture = resample(gestureX, gestureY, size)
        val gestureShape = normalizedShape(gesture)
        val startKeys = layout.keysNear(gestureX[0], gestureY[0], START_END_KEY_DISTANCE)
        val endKeys = layout.keysNear(gestureX[size - 1], gestureY[size - 1], START_END_KEY_DISTANCE)

        val best = BestCandidates(maxResults)
        val pathX = FloatArray(MAX_WORD_KEYS)
        val pathY = FloatArray(MAX_WORD_KEYS)
        for ((firstAndLast, indices) in words.byFirstAndLastLetter) {
            val firstKey = layout.keyIndexOf(GestureWordList.firstLetter(firstAndLast))
            if (firstKey !in startKeys) continue
            val lastKey = layout.keyIndexOf(GestureWordList.lastLetter(firstAndLast))
            if (lastKey !in endKeys) continue
            for (index in indices) {
                val word = words.words[index]
                val keys = layout.keyPath(word, pathX, pathY)
                if (keys < 2) continue // single key words are typed, not swiped
                val wordLength = pathLength(pathX, pathY, keys)
                // the gesture may be a bit shorter or longer than the ideal path, but not completely different
                if (gestureLength < wordLength * 0.5f - layout.keyWidth || gestureLength > wordLength * 1.6f + 2 * layout.keyWidth)
                    continue
                val wordPath = resample(pathX, pathY, keys)
                val location = locationDistance(gesture, wordPath, layout)
                if (location > 3 * LOCATION_SIGMA) continue
                val shape = shapeDistance(gestureShape, normalizedShape(wordPath))
                val start = keyDistance(gestureX[0], gestureY[0], pathX[0], pathY[0], layout)
                val end = keyDistance(gestureX[size - 1], gestureY[size - 1], pathX[keys - 1], pathY[keys - 1], layout)
                val probability = words.probabilities[index]
                val logLikelihood = -(location * location) / (2 * LOCATION_SIGMA * LOCATION_SIGMA) -
                        (shape * shape) / (2 * SHAPE_SIGMA * SHAPE_SIGMA) -
                        (start * start + end * end) / (2 * END_SIGMA * END_SIGMA) +
                        PROBABILITY_WEIGHT * (probability - 255) / 255f
                best.offer(index, logLikelihood)
            }
        }
        return best.sorted().map { (index, logLikelihood) ->
            Candidate(words.words[index], words.probabilities[index], logLikelihood)
        }
    }

    internal const val MAX_WORD_KEYS = 48

    private fun pathLength(x: FloatArray, y: FloatArray, size: Int): Float {
        var length = 0f
        for (i in 1 until size) {
            val dx = x[i] - x[i - 1]
            val dy = y[i] - y[i - 1]
            length += sqrt(dx * dx + dy * dy)
        }
        return length
    }

    /** Returns [RESAMPLED_POINTS] points evenly spaced along the path, as x0, y0, x1, y1, ... */
    internal fun resample(x: FloatArray, y: FloatArray, size: Int): FloatArray {
        val result = FloatArray(RESAMPLED_POINTS * 2)
        val total = pathLength(x, y, size)
        if (total == 0f) {
            for (i in 0 until RESAMPLED_POINTS) { result[2 * i] = x[0]; result[2 * i + 1] = y[0] }
            return result
        }
        val step = total / (RESAMPLED_POINTS - 1)
        result[0] = x[0]
        result[1] = y[0]
        var count = 1
        var travelled = 0f // along the path, up to the start of the current segment
        var segment = 1
        while (count < RESAMPLED_POINTS - 1 && segment < size) {
            val dx = x[segment] - x[segment - 1]
            val dy = y[segment] - y[segment - 1]
            val segmentLength = sqrt(dx * dx + dy * dy)
            val target = count * step
            if (segmentLength > 0f && travelled + segmentLength >= target) {
                val t = (target - travelled) / segmentLength
                result[2 * count] = x[segment - 1] + t * dx
                result[2 * count + 1] = y[segment - 1] + t * dy
                count++
            } else {
                travelled += segmentLength
                segment++
            }
        }
        while (count < RESAMPLED_POINTS) { // the last point, and any missing because of rounding
            result[2 * count] = x[size - 1]
            result[2 * count + 1] = y[size - 1]
            count++
        }
        return result
    }

    private fun keyDistance(x1: Float, y1: Float, x2: Float, y2: Float, layout: GestureLayout): Float {
        val dx = (x1 - x2) / layout.keyWidth
        val dy = (y1 - y2) / layout.keyHeight
        return sqrt(dx * dx + dy * dy)
    }

    /** mean distance between corresponding points, in key sizes */
    private fun locationDistance(a: FloatArray, b: FloatArray, layout: GestureLayout): Float {
        var sum = 0f
        for (i in 0 until RESAMPLED_POINTS) {
            val dx = (a[2 * i] - b[2 * i]) / layout.keyWidth
            val dy = (a[2 * i + 1] - b[2 * i + 1]) / layout.keyHeight
            sum += sqrt(dx * dx + dy * dy)
        }
        return sum / RESAMPLED_POINTS
    }

    /** the path moved to its centroid and scaled so its larger side is 1 */
    private fun normalizedShape(path: FloatArray): FloatArray {
        var minX = Float.MAX_VALUE; var maxX = -Float.MAX_VALUE; var minY = Float.MAX_VALUE; var maxY = -Float.MAX_VALUE
        var sumX = 0f; var sumY = 0f
        for (i in 0 until RESAMPLED_POINTS) {
            val x = path[2 * i]; val y = path[2 * i + 1]
            if (x < minX) minX = x; if (x > maxX) maxX = x
            if (y < minY) minY = y; if (y > maxY) maxY = y
            sumX += x; sumY += y
        }
        val scale = max(max(maxX - minX, maxY - minY), 1f)
        val centerX = sumX / RESAMPLED_POINTS
        val centerY = sumY / RESAMPLED_POINTS
        return FloatArray(RESAMPLED_POINTS * 2) { if (it % 2 == 0) (path[it] - centerX) / scale else (path[it] - centerY) / scale }
    }

    private fun shapeDistance(a: FloatArray, b: FloatArray): Float {
        var sum = 0f
        for (i in 0 until RESAMPLED_POINTS) {
            val dx = a[2 * i] - b[2 * i]
            val dy = a[2 * i + 1] - b[2 * i + 1]
            sum += sqrt(dx * dx + dy * dy)
        }
        return sum / RESAMPLED_POINTS
    }

    /** keeps the [capacity] word indices with the highest likelihood */
    private class BestCandidates(private val capacity: Int) {
        private val indices = IntArray(capacity)
        private val values = FloatArray(capacity)
        private var size = 0

        fun offer(index: Int, value: Float) {
            if (capacity == 0) return
            if (size < capacity) {
                indices[size] = index; values[size] = value; size++
                return
            }
            var worst = 0
            for (i in 1 until size) if (values[i] < values[worst]) worst = i
            if (value > values[worst]) { indices[worst] = index; values[worst] = value }
        }

        fun sorted() = (0 until size).map { indices[it] to values[it] }.sortedByDescending { it.second }
    }
}

/** Key positions of the current keyboard, as needed by [GestureDecoder] */
class GestureLayout(codePoints: IntArray, centerX: FloatArray, centerY: FloatArray, val keyWidth: Float, val keyHeight: Float) {
    private val keyX = centerX.copyOf()
    private val keyY = centerY.copyOf()
    val keyCount = keyX.size
    private val keyByCodePoint = HashMap<Int, Int>().apply {
        codePoints.forEachIndexed { index, codePoint -> getOrPut(Character.toLowerCase(codePoint)) { index } } // putIfAbsent needs API 24
    }
    // letters of words, mapped to keys; letters that are not on the keyboard (like é on a keyboard without é key)
    // use the key of the letter without accent
    private val keyIndexCache = ConcurrentHashMap<Int, Int>()

    fun keyIndexOf(codePoint: Int): Int = keyIndexCache.getOrPut(codePoint) {
        val lower = Character.toLowerCase(codePoint)
        keyByCodePoint[lower] ?: baseLetter(lower)?.let { keyByCodePoint[it] } ?: -1
    }

    /** indices of keys whose center is within [distance] key sizes of the point, at least the nearest key */
    fun keysNear(x: Float, y: Float, distance: Float): Set<Int> {
        val result = HashSet<Int>()
        var nearest = -1
        var nearestDistance = Float.MAX_VALUE
        for (i in 0 until keyCount) {
            val dx = (x - keyX[i]) / keyWidth
            val dy = (y - keyY[i]) / keyHeight
            val d = sqrt(dx * dx + dy * dy)
            if (d <= distance) result.add(i)
            if (d < nearestDistance) { nearestDistance = d; nearest = i }
        }
        if (nearest >= 0) result.add(nearest)
        return result
    }

    /**
     * Writes the key centers for the letters of the word to [outX] and [outY], skipping repeated keys and characters
     * that are no letters (like apostrophes). Returns the number of keys, or 0 if a letter is not on the keyboard.
     */
    fun keyPath(word: String, outX: FloatArray, outY: FloatArray): Int {
        var count = 0
        var previous = -1
        var i = 0
        while (i < word.length) {
            val codePoint = word.codePointAt(i)
            i += Character.charCount(codePoint)
            if (!Character.isLetter(codePoint)) continue
            val key = keyIndexOf(codePoint)
            if (key < 0) return 0
            if (key == previous) continue
            if (count == outX.size) return 0
            outX[count] = keyX[key]
            outY[count] = keyY[key]
            previous = key
            count++
        }
        return count
    }

    private fun baseLetter(codePoint: Int): Int? {
        val decomposed = Normalizer.normalize(String(Character.toChars(codePoint)), Normalizer.Form.NFD)
        val base = decomposed.codePointAt(0)
        return if (base != codePoint && Character.isLetter(base)) base else null
    }
}

/** The words of a dictionary, grouped by first and last letter */
class GestureWordList(wordsWithProbability: List<Pair<String, Int>>) {
    val words: Array<String>
    val probabilities: IntArray
    val byFirstAndLastLetter: Map<Long, IntArray>

    init {
        val usable = wordsWithProbability.filter { (word, _) -> firstLetterOf(word) != null }
        words = Array(usable.size) { usable[it].first }
        probabilities = IntArray(usable.size) { usable[it].second }
        val groups = HashMap<Long, MutableList<Int>>()
        words.forEachIndexed { index, word ->
            val key = (Character.toLowerCase(firstLetterOf(word)!!).toLong() shl 32) or Character.toLowerCase(lastLetterOf(word)!!).toLong()
            groups.getOrPut(key) { ArrayList() }.add(index)
        }
        byFirstAndLastLetter = groups.mapValues { it.value.toIntArray() }
    }

    val size get() = words.size

    companion object {
        fun firstLetter(key: Long) = (key ushr 32).toInt()
        fun lastLetter(key: Long) = (key and 0xffffffffL).toInt()

        private fun firstLetterOf(word: String): Int? {
            var i = 0
            while (i < word.length) {
                val codePoint = word.codePointAt(i)
                if (Character.isLetter(codePoint)) return codePoint
                i += Character.charCount(codePoint)
            }
            return null
        }

        private fun lastLetterOf(word: String): Int? {
            var i = word.length
            while (i > 0) {
                val codePoint = word.codePointBefore(i)
                if (Character.isLetter(codePoint)) return codePoint
                i -= Character.charCount(codePoint)
            }
            return null
        }
    }
}
