// SPDX-License-Identifier: GPL-3.0-only
package com.mboard.keyboard.settings.preferences

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.os.Looper
import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.mboard.keyboard.dictionarypack.DictionaryPackConstants
import com.mboard.keyboard.keyboard.KeyboardSwitcher
import com.mboard.keyboard.keyboard.emoji.SupportedEmojis
import com.mboard.keyboard.latin.R
import com.mboard.keyboard.latin.common.FileUtils
import com.mboard.keyboard.latin.database.Database
import com.mboard.keyboard.latin.settings.Settings
import com.mboard.keyboard.latin.utils.BackupCrypto
import com.mboard.keyboard.latin.utils.DeviceProtectedUtils
import com.mboard.keyboard.latin.utils.ExecutorUtils
import com.mboard.keyboard.latin.utils.LayoutUtilsCustom
import com.mboard.keyboard.latin.utils.Log
import com.mboard.keyboard.latin.utils.SubtypeSettings
import com.mboard.keyboard.latin.utils.getActivity
import com.mboard.keyboard.latin.utils.prefs
import com.mboard.keyboard.latin.utils.protectedPrefs
import com.mboard.keyboard.settings.Setting
import com.mboard.keyboard.settings.SettingsActivity
import com.mboard.keyboard.settings.dialogs.ConfirmationDialog
import com.mboard.keyboard.settings.dialogs.InfoDialog
import com.mboard.keyboard.settings.dialogs.ThreeButtonAlertDialog
import com.mboard.keyboard.settings.filePicker
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import androidx.core.content.edit
import com.mboard.keyboard.latin.checkVersionUpgrade
import com.mboard.keyboard.latin.utils.IntentUtils

@Composable
fun BackupRestorePreference(setting: Setting) {
    var showDialog by rememberSaveable { mutableStateOf(false) }
    var showBackupPasswordDialog by rememberSaveable { mutableStateOf(false) }
    // Mboard: encrypted backups. The key is only kept in memory; if it is lost (e.g. the activity was recreated
    // while choosing the file), the backup fails instead of silently being written unencrypted.
    var backupEncrypted by rememberSaveable { mutableStateOf(false) }
    var backupKey: Deferred<BackupCrypto.EncryptionKey>? by remember { mutableStateOf(null) }
    var encryptedRestoreUri: Uri? by rememberSaveable { mutableStateOf(null) }
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var error: String? by rememberSaveable { mutableStateOf(null) }
    val backupLauncher = filePicker { uri ->
        val key = backupKey
        val encrypted = backupEncrypted
        backupKey = null
        backupEncrypted = false
        scope.launch {
            try {
                if (encrypted && key == null) throw IOException("password lost, please try again")
                val encryptionKey = key?.await()
                // same thread as the keyboard, so dictionaries are not written while they are being saved
                withContext(ExecutorUtils.getBackgroundExecutor(ExecutorUtils.KEYBOARD).asCoroutineDispatcher()) {
                    writeBackup(ctx, uri, encryptionKey)
                }
                Toast.makeText(ctx, R.string.backup_saved, Toast.LENGTH_SHORT).show()
            } catch (t: Throwable) {
                error = "b" + t.message
                Log.w("AdvancedScreen", "error during backup", t)
            }
        }
    }
    val restoreLauncher = filePicker { uri ->
        if (isEncryptedBackup(ctx, uri)) encryptedRestoreUri = uri
        else restoreBackup(ctx, { ctx.contentResolver.openInputStream(uri) }) { error = it }
    }
    Preference(name = setting.title, onClick = { showDialog = true })
    if (showDialog) {
        ConfirmationDialog(
            onDismissRequest = { showDialog = false },
            title = { Text(stringResource(R.string.backup_restore_title)) },
            content = { Text(stringResource(R.string.backup_restore_message)) },
            confirmButtonText = stringResource(R.string.button_backup),
            neutralButtonText = stringResource(R.string.button_restore),
            onNeutral = {
                showDialog = false
                // any type: encrypted backups are not zip files
                val intent = IntentUtils.getResolvableTypeIntent(ctx, "*/*")
                    .setAction(Intent.ACTION_OPEN_DOCUMENT)
                restoreLauncher.launch(intent)
            },
            onConfirmed = { showBackupPasswordDialog = true }
        )
    }
    if (showBackupPasswordDialog) {
        BackupPasswordDialog(
            onDismissRequest = { showBackupPasswordDialog = false },
            onConfirmed = { password ->
                backupEncrypted = password.isNotEmpty()
                // deriving the key takes a moment, do it while the user chooses where to save
                backupKey = if (password.isEmpty()) null
                    else scope.async(Dispatchers.Default) { BackupCrypto.newKey(password).also { password.fill(' ') } }
                val currentDate = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Calendar.getInstance().time)
                val name = ctx.getString(R.string.english_ime_name).replace(" ", "_") + "_backup_$currentDate"
                val intent = IntentUtils.getResolvableTypeIntent(ctx, if (backupEncrypted) "application/octet-stream" else "application/zip")
                    .setAction(Intent.ACTION_CREATE_DOCUMENT)
                    .putExtra(Intent.EXTRA_TITLE, if (backupEncrypted) "$name.mbackup" else "$name.zip")
                backupLauncher.launch(intent)
            }
        )
    }
    encryptedRestoreUri?.let { uri ->
        RestorePasswordDialog(
            onDismissRequest = { encryptedRestoreUri = null },
            onConfirmed = { password ->
                scope.launch {
                    val decrypted = File(ctx.cacheDir, "backup_restore.zip")
                    try {
                        // decrypt and verify everything before anything is changed
                        withContext(Dispatchers.IO) {
                            val input = ctx.contentResolver.openInputStream(uri) ?: throw IOException("can't read the selected file")
                            input.use { decrypted.outputStream().use { out -> BackupCrypto.decrypt(input, password, out) } }
                        }
                    } catch (t: Throwable) {
                        decrypted.delete()
                        error = "r" + if (t is BackupCrypto.WrongPasswordException) ctx.getString(R.string.restore_wrong_password) else t.message
                        Log.w("AdvancedScreen", "error decrypting backup", t)
                        return@launch
                    } finally {
                        password.fill(' ')
                    }
                    restoreBackup(ctx, { FileInputStream(decrypted) }) { error = it }
                    decrypted.delete()
                }
            }
        )
    }
    if (error != null) {
        InfoDialog(
            if (error!!.startsWith("b"))
                stringResource(R.string.backup_error, error!!.drop(1))
            else stringResource(R.string.restore_error, error!!.drop(1))
        ) { error = null }
    }
}

@Composable
private fun BackupPasswordDialog(onDismissRequest: () -> Unit, onConfirmed: (CharArray) -> Unit) {
    val password = rememberTextFieldState()
    val repeated = rememberTextFieldState()
    val matching = password.text.toString() == repeated.text.toString()
    ThreeButtonAlertDialog(
        onDismissRequest = onDismissRequest,
        onConfirmed = { onConfirmed(password.text.toString().toCharArray()) },
        title = { Text(stringResource(R.string.backup_password_title)) },
        checkOk = { matching },
        confirmButtonText = stringResource(R.string.button_backup),
        scrollContent = true,
        content = {
            Column {
                Text(stringResource(R.string.backup_password_message))
                Spacer(Modifier.height(8.dp))
                val focusRequester = remember { FocusRequester() }
                OutlinedSecureTextField(
                    state = password,
                    label = { Text(stringResource(R.string.backup_password_hint)) },
                    modifier = Modifier.fillMaxWidth().focusRequester(focusRequester),
                )
                OutlinedSecureTextField(
                    state = repeated,
                    label = { Text(stringResource(R.string.backup_password_repeat_hint)) },
                    modifier = Modifier.fillMaxWidth(),
                )
                if (!matching && repeated.text.isNotEmpty())
                    Text(stringResource(R.string.backup_password_mismatch), color = MaterialTheme.colorScheme.error)
                LaunchedEffect(Unit) { focusRequester.requestFocus() }
            }
        },
    )
}

@Composable
private fun RestorePasswordDialog(onDismissRequest: () -> Unit, onConfirmed: (CharArray) -> Unit) {
    val password = rememberTextFieldState()
    ThreeButtonAlertDialog(
        onDismissRequest = onDismissRequest,
        onConfirmed = { onConfirmed(password.text.toString().toCharArray()) },
        title = { Text(stringResource(R.string.restore_password_title)) },
        checkOk = { password.text.isNotEmpty() },
        confirmButtonText = stringResource(R.string.button_restore),
        content = {
            Column {
                Text(stringResource(R.string.restore_password_message))
                Spacer(Modifier.height(8.dp))
                val focusRequester = remember { FocusRequester() }
                OutlinedSecureTextField(
                    state = password,
                    label = { Text(stringResource(R.string.backup_password_hint)) },
                    modifier = Modifier.fillMaxWidth().focusRequester(focusRequester),
                )
                LaunchedEffect(Unit) { focusRequester.requestFocus() }
            }
        },
    )
}

private fun isEncryptedBackup(ctx: Context, uri: Uri): Boolean = runCatching {
    ctx.contentResolver.openInputStream(uri)?.use { input ->
        val start = ByteArray(BackupCrypto.MAGIC_LENGTH)
        var read = 0
        while (read < start.size) {
            val n = input.read(start, read, start.size - read)
            if (n < 0) break
            read += n
        }
        BackupCrypto.isEncrypted(start.copyOf(read))
    } ?: false
}.getOrDefault(false)

/** Zips all files matching the backup patterns, essentially the typed words information and user-added dictionaries */
private fun writeBackup(ctx: Context, uri: Uri, key: BackupCrypto.EncryptionKey?) {
    val filesDir = ctx.filesDir ?: throw IOException("no files dir")
    val filesPath = filesDir.path + File.separator
    val files = mutableListOf<File>()
    filesDir.walk().forEach { file ->
        val path = file.path.replace(filesPath, "")
        if (file.isFile && backupFilePatterns.any { path.matches(it) })
            files.add(file)
    }
    val protectedFilesDir = DeviceProtectedUtils.getFilesDir(ctx)
    val protectedFilesPath = protectedFilesDir.path + File.separator
    val protectedFiles = mutableListOf<File>()
    protectedFilesDir.walk().forEach { file ->
        val path = file.path.replace(protectedFilesPath, "")
        if (file.isFile && backupFilePatterns.any { path.matches(it) })
            protectedFiles.add(file)
    }
    val os = ctx.contentResolver.openOutputStream(uri) ?: throw IOException("can't write to the selected file")
    // closing the zip stream also closes the encrypting stream (which writes the authentication tag) and os
    ZipOutputStream(if (key == null) os else BackupCrypto.encryptingStream(os, key)).use { zipStream ->
        files.forEach {
            val fileStream = FileInputStream(it).buffered()
            zipStream.putNextEntry(ZipEntry(it.path.replace(filesPath, "")))
            fileStream.copyTo(zipStream, 1024)
            fileStream.close()
            zipStream.closeEntry()
        }
        protectedFiles.forEach {
            val fileStream = FileInputStream(it).buffered()
            zipStream.putNextEntry(ZipEntry(it.path.replace(protectedFilesDir.path, "unprotected")))
            fileStream.copyTo(zipStream, 1024)
            fileStream.close()
            zipStream.closeEntry()
        }
        val dbFile = ctx.getDatabasePath(Database.NAME)
        if (dbFile.exists()) {
            val fileStream = FileInputStream(dbFile).buffered()
            zipStream.putNextEntry(ZipEntry(Database.NAME))
            fileStream.copyTo(zipStream, 1024)
            fileStream.close()
            zipStream.closeEntry()
        }
        zipStream.putNextEntry(ZipEntry(PREFS_FILE_NAME))
        settingsToJsonStream(ctx.prefs().all, zipStream)
        zipStream.closeEntry()
        zipStream.putNextEntry(ZipEntry(PROTECTED_PREFS_FILE_NAME))
        settingsToJsonStream(ctx.protectedPrefs().all, zipStream)
        zipStream.closeEntry()
    }
}

private fun restoreBackup(ctx: Context, openInput: () -> InputStream?, onError: (String) -> Unit) {
    val filesDir = ctx.filesDir!!
    val deviceProtectedFilesDir = DeviceProtectedUtils.getFilesDir(ctx)
    val filesDir2 = File(filesDir.absolutePath + "2")
    val deviceProtectedFilesDir2 = File(deviceProtectedFilesDir.absolutePath + "2")
    // Mboard: the device protected files are copied instead of moved, so files that are not in the backup are kept,
    // and they can be put back if restoring fails. Before Android 7 both folders are the same.
    val separateProtectedDir = deviceProtectedFilesDir.absolutePath != filesDir.absolutePath
    if (separateProtectedDir) {
        try {
            deviceProtectedFilesDir2.deleteRecursively()
            if (deviceProtectedFilesDir.exists())
                deviceProtectedFilesDir.copyRecursively(deviceProtectedFilesDir2, overwrite = true)
        } catch (t: Throwable) {
            deviceProtectedFilesDir2.deleteRecursively()
            onError("r" + t.message)
            Log.w("AdvancedScreen", "error preparing restore", t)
            return
        }
    }
    val wait = CountDownLatch(1)
    ExecutorUtils.getBackgroundExecutor(ExecutorUtils.KEYBOARD).execute {
        val restoredDb = ctx.getDatabasePath(Database.NAME + "_restored")
        val oldPrefs = ctx.prefs().all.toMap()
        val oldProtectedPrefs = ctx.protectedPrefs().all.toMap()
        filesDir.renameTo(filesDir2)
        try {
            var anyMatch = false
            openInput()?.use { inputStream ->
                ZipInputStream(inputStream).use { zip ->
                    var entry: ZipEntry? = zip.nextEntry
                    LayoutUtilsCustom.onLayoutFileChanged()
                    Settings.getInstance().stopListener()
                    while (entry != null) {
                        if (entry.name.startsWith("unprotected/")) {
                            val adjustedName = entry.name.substringAfter("unprotected/")
                            if (backupFilePatterns.any { adjustedName.matches(it) }) {
                                if (!restoreEntryToDir(zip, deviceProtectedFilesDir, adjustedName)) {
                                    Log.w("AdvancedScreen", "skipping unsafe backup entry $adjustedName")
                                }
                            }
                            anyMatch = true
                        } else if (backupFilePatterns.any { entry.name.matches(it) }) {
                            if (!restoreEntryToDir(zip, filesDir, entry.name)) {
                                Log.w("AdvancedScreen", "skipping unsafe backup entry ${entry.name}")
                            }
                            anyMatch = true
                        } else if (entry.name == Database.NAME) {
                            anyMatch = true
                            FileUtils.copyStreamToNewFile(zip, restoredDb)
                        } else if (entry.name == PREFS_FILE_NAME) {
                            val prefLines = String(zip.readBytes()).split("\n")
                            val prefs = ctx.prefs()
                            prefs.edit { clear() }
                            anyMatch = true
                            readJsonLinesToSettings(prefLines, prefs)
                        } else if (entry.name == PROTECTED_PREFS_FILE_NAME) {
                            val prefLines = String(zip.readBytes()).split("\n")
                            val protectedPrefs = ctx.protectedPrefs()
                            protectedPrefs.edit { clear() }
                            readJsonLinesToSettings(prefLines, protectedPrefs)
                            anyMatch = true
                        }
                        zip.closeEntry()
                        entry = zip.nextEntry
                    }
                }
            }
            if (!anyMatch)
                throw Exception("nothing to restore in the given file")

            Database.copyFromDb(restoredDb, ctx)
            filesDir2.deleteRecursively()
            deviceProtectedFilesDir2.deleteRecursively()
            if (Looper.myLooper() == null)
                Looper.prepare()
            Toast.makeText(ctx, ctx.getString(R.string.backup_restored), Toast.LENGTH_LONG).show()
        } catch (t: Throwable) {
            filesDir.deleteRecursively()
            filesDir2.renameTo(filesDir)
            if (separateProtectedDir && deviceProtectedFilesDir2.exists()) {
                deviceProtectedFilesDir.deleteRecursively()
                deviceProtectedFilesDir2.renameTo(deviceProtectedFilesDir)
            }
            ctx.prefs().edit {
                clear()
                oldPrefs.forEach { (key, value) ->
                    when (value) {
                        is String -> putString(key, value)
                        is Int -> putInt(key, value)
                        is Long -> putLong(key, value)
                        is Float -> putFloat(key, value)
                        is Boolean -> putBoolean(key, value)
                        is Set<*> -> putStringSet(key, value.filterIsInstance<String>().toSet())
                    }
                }
            }
            ctx.protectedPrefs().edit {
                clear()
                oldProtectedPrefs.forEach { (key, value) ->
                    when (value) {
                        is String -> putString(key, value)
                        is Int -> putInt(key, value)
                        is Long -> putLong(key, value)
                        is Float -> putFloat(key, value)
                        is Boolean -> putBoolean(key, value)
                        is Set<*> -> putStringSet(key, value.filterIsInstance<String>().toSet())
                    }
                }
            }
            onError("r" + t.message)
            Log.w("AdvancedScreen", "error during restore", t)
        } finally {
            wait.countDown()
        }
    }
    wait.await()
    checkVersionUpgrade(ctx)
    Settings.getInstance().startListener()
    SubtypeSettings.reloadEnabledSubtypes(ctx)
    val newDictBroadcast = Intent(DictionaryPackConstants.NEW_DICTIONARY_INTENT_ACTION)
    ctx.getActivity()?.sendBroadcast(newDictBroadcast)
    LayoutUtilsCustom.onLayoutFileChanged()
    LayoutUtilsCustom.removeMissingLayouts(ctx)
    (ctx.getActivity() as? SettingsActivity)?.prefChanged()
    SupportedEmojis.load(ctx)
    KeyboardSwitcher.getInstance().setThemeNeedsReload()
}

@Suppress("UNCHECKED_CAST") // it is checked... but whatever (except string set, because can't check for that))
private fun settingsToJsonStream(settings: Map<String?, Any?>, out: OutputStream) {
    val booleans = settings.filter { it.key is String && it.value is Boolean } as Map<String, Boolean>
    val ints = settings.filter { it.key is String && it.value is Int } as Map<String, Int>
    val longs = settings.filter { it.key is String && it.value is Long } as Map<String, Long>
    val floats = settings.filter { it.key is String && it.value is Float } as Map<String, Float>
    val strings = settings.filter { it.key is String && it.value is String } as Map<String, String>
    val stringSets = settings.filter { it.key is String && it.value is Set<*> } as Map<String, Set<String>>
    // now write
    out.write("boolean settings\n".toByteArray())
    out.write(Json.encodeToString(booleans).toByteArray())
    out.write("\nint settings\n".toByteArray())
    out.write(Json.encodeToString(ints).toByteArray())
    out.write("\nlong settings\n".toByteArray())
    out.write(Json.encodeToString(longs).toByteArray())
    out.write("\nfloat settings\n".toByteArray())
    out.write(Json.encodeToString(floats).toByteArray())
    out.write("\nstring settings\n".toByteArray())
    out.write(Json.encodeToString(strings).toByteArray())
    out.write("\nstring set settings\n".toByteArray())
    out.write(Json.encodeToString(stringSets).toByteArray())
}

private fun readJsonLinesToSettings(list: List<String>, prefs: SharedPreferences): Boolean {
    val i = list.iterator()
    val e = prefs.edit()
    try {
        while (i.hasNext()) {
            when (i.next()) {
                "boolean settings" -> Json.decodeFromString<Map<String, Boolean>>(i.next()).forEach { e.putBoolean(it.key, it.value) }
                "int settings" -> Json.decodeFromString<Map<String, Int>>(i.next()).forEach { e.putInt(it.key, it.value) }
                "long settings" -> Json.decodeFromString<Map<String, Long>>(i.next()).forEach { e.putLong(it.key, it.value) }
                "float settings" -> Json.decodeFromString<Map<String, Float>>(i.next()).forEach { e.putFloat(it.key, it.value) }
                "string settings" -> Json.decodeFromString<Map<String, String>>(i.next()).forEach { e.putString(it.key, it.value) }
                "string set settings" -> Json.decodeFromString<Map<String, Set<String>>>(i.next()).forEach { e.putStringSet(it.key, it.value) }
            }
        }
        e.apply()
        return true
    } catch (e: Exception) {
        return false
    }
}

private fun restoreEntryToDir(zip: ZipInputStream, baseDir: File, entryName: String): Boolean {
    val file = File(baseDir, entryName)
    val canonicalBase = baseDir.canonicalFile
    val canonicalTarget = file.canonicalFile
    if (canonicalTarget.path != canonicalBase.path
        && !canonicalTarget.path.startsWith(canonicalBase.path + File.separator)
    ) return false
    FileUtils.copyStreamToNewFile(zip, file)
    return true
}

private const val PREFS_FILE_NAME = "preferences.json"
private const val PROTECTED_PREFS_FILE_NAME = "protected_preferences.json"

private val backupFilePatterns by lazy { listOf(
    "blacklists${File.separator}.*\\.txt".toRegex(),
    "layouts/.*${LayoutUtilsCustom.CUSTOM_LAYOUT_PREFIX}+\\..{0,4}".toRegex(), // can't expect a period at the end, as this would break restoring older backups
    "dicts${File.separator}.*${File.separator}.*user\\.dict".toRegex(),
    "UserHistoryDictionary.*${File.separator}UserHistoryDictionary.*\\.(body|header)".toRegex(),
    "custom_background_image.*".toRegex(),
    "custom_font".toRegex(),
    "custom_emoji_font".toRegex(),
    "clipboard/.*".toRegex(),
) }
