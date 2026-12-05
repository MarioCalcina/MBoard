// SPDX-License-Identifier: GPL-3.0-only
package com.mboard.keyboard.latin

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.database.ContentObserver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import com.mboard.keyboard.latin.permissions.PermissionsUtil
import com.mboard.keyboard.latin.utils.Log
import java.io.File

/**
 * Mboard: notices new screenshots, so they can be added to the clipboard history and pasted right away.
 * It only reads the newest images in a screenshots folder from the last seconds, and nothing leaves the phone.
 * Needs permission to read images ([permission]).
 */
class ScreenshotObserver(
    private val context: Context,
    private val onScreenshot: (uri: Uri, mimeType: String, name: String) -> Unit
) {
    private val handler = Handler(Looper.getMainLooper())
    private var registered = false
    private var lastScreenshotId = -1L
    private val check = Runnable { checkForNewScreenshot() }

    private val observer = object : ContentObserver(handler) {
        override fun onChange(selfChange: Boolean) {
            // several changes arrive for one screenshot, and the file may still be written: check once things settle
            handler.removeCallbacks(check)
            handler.postDelayed(check, CHECK_DELAY_MS)
        }
    }

    /** starts or stops watching, and must be called on the main thread */
    fun setEnabled(enabled: Boolean) {
        if (enabled == registered) return
        try {
            if (enabled) context.contentResolver.registerContentObserver(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, true, observer)
            else {
                context.contentResolver.unregisterContentObserver(observer)
                handler.removeCallbacks(check)
            }
            registered = enabled
        } catch (e: Exception) {
            Log.w(TAG, "could not ${if (enabled) "register" else "unregister"} screenshot observer", e)
        }
    }

    private fun checkForNewScreenshot() {
        if (!hasPermission(context)) return
        val pathColumn = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) MediaStore.Images.Media.RELATIVE_PATH
            else @Suppress("DEPRECATION") MediaStore.Images.Media.DATA
        val projection = arrayOf(MediaStore.Images.Media._ID, MediaStore.Images.Media.DISPLAY_NAME,
            MediaStore.Images.Media.MIME_TYPE, pathColumn)
        var selection = "${MediaStore.Images.Media.DATE_ADDED} >= ?"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
            selection += " AND ${MediaStore.Images.Media.IS_PENDING} = 0"
        val since = (System.currentTimeMillis() / 1000 - MAX_AGE_SECONDS).toString()
        try {
            context.contentResolver.query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, projection, selection,
                arrayOf(since), "${MediaStore.Images.Media.DATE_ADDED} DESC")?.use { cursor ->
                while (cursor.moveToNext()) {
                    val id = cursor.getLong(0)
                    if (id == lastScreenshotId) return // newest screenshot already added
                    val name = cursor.getString(1).orEmpty()
                    val path = cursor.getString(3).orEmpty()
                    if (!isScreenshot(path, name)) continue
                    lastScreenshotId = id
                    val mimeType = cursor.getString(2) ?: "image/png"
                    onScreenshot(ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id), mimeType, name)
                    return
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "could not look for screenshots", e)
        }
    }

    companion object {
        private const val TAG = "ScreenshotObserver"
        private const val CHECK_DELAY_MS = 700L
        private const val MAX_AGE_SECONDS = 20

        /** the permission needed to read screenshots */
        val permission: String get() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
            Manifest.permission.READ_MEDIA_IMAGES else Manifest.permission.READ_EXTERNAL_STORAGE

        fun hasPermission(context: Context) = PermissionsUtil.checkAllPermissionsGranted(context, permission)

        /** decodes the image in [file] reduced to about [height] pixels high, for showing in the suggestion strip */
        fun loadThumbnail(file: File, height: Int): Bitmap? = try {
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, options)
            var sampleSize = 1
            while (options.outHeight / (sampleSize * 2) >= height) sampleSize *= 2
            BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply { inSampleSize = sampleSize })
        } catch (e: Exception) {
            Log.w(TAG, "could not load thumbnail", e)
            null
        }

        // screenshots are in a Screenshots folder (DCIM/Screenshots or Pictures/Screenshots), and/or named Screenshot_...
        internal fun isScreenshot(path: String, name: String) =
            path.contains("screenshot", ignoreCase = true) || name.startsWith("screenshot", ignoreCase = true)
    }
}
