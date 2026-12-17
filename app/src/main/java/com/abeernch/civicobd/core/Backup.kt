package com.abeernch.civicobd.core

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Everything the app knows, in one zip: the trip and recording database plus all settings.
 * Used before reinstalling, when changing phones, or as a routine copy to Drive.
 */
object Backup {

    private const val DB_ENTRY = "trips.db"
    private const val PREFS_ENTRY = "settings.json"
    private const val PHOTO_PREFIX = "diary/"
    private const val PREFS_NAME = "settings"

    fun create(context: Context, dir: File): File {
        val store = TripStore.get(context)
        // Fold the write-ahead log into the main file so one file holds everything.
        store.writableDatabase.rawQuery("PRAGMA wal_checkpoint(FULL)", null).use { it.moveToFirst() }
        val db = context.getDatabasePath("trips.db")

        val stamp = SimpleDateFormat("yyyy-MM-dd_HH-mm", Locale.US).format(Date())
        val out = File(dir, "civic-backup_$stamp.zip")
        ZipOutputStream(out.outputStream().buffered()).use { zip ->
            zip.putNextEntry(ZipEntry(DB_ENTRY))
            db.inputStream().use { it.copyTo(zip) }
            zip.closeEntry()
            zip.putNextEntry(ZipEntry(PREFS_ENTRY))
            zip.write(prefsToJson(context).toString(2).toByteArray())
            zip.closeEntry()
            // The diary's photos (receipts, parts, the work), by file name.
            Diary.dir(context).listFiles()?.filter { it.isFile }?.forEach { f ->
                zip.putNextEntry(ZipEntry(PHOTO_PREFIX + f.name))
                f.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
        return out
    }

    /** Replaces all data with the backup. The caller restarts the app afterwards. */
    fun restore(context: Context, input: InputStream) {
        // The database goes to a file aside as it is read: it can be far larger than the memory an app may use.
        val dbIn = File(context.cacheDir, "restore-db.tmp").apply { delete() }
        var hasDb = false
        var prefs: JSONObject? = null
        // Photos are unpacked aside first, and take the place of the current ones only with the rest.
        val incoming = File(context.cacheDir, "restore-photos").apply { deleteRecursively(); mkdirs() }
        ZipInputStream(input.buffered()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                when {
                    entry.name == DB_ENTRY -> { dbIn.outputStream().use { zip.copyTo(it) }; hasDb = true }
                    entry.name == PREFS_ENTRY -> prefs = JSONObject(String(zip.readBytes()))
                    entry.name.startsWith(PHOTO_PREFIX) -> {
                        // The name only, never a path out of the folder.
                        val name = File(entry.name).name
                        if (name.isNotBlank() && !name.startsWith(".")) File(incoming, name).outputStream().use { zip.copyTo(it) }
                    }
                }
            }
        }
        if (!hasDb) throw IllegalArgumentException("This file is not a Civic OBD backup")
        val head = ByteArray(15)
        val read = dbIn.inputStream().use { it.read(head) }
        require(dbIn.length() > 100 && read == 15 && String(head) == "SQLite format 3") { dbIn.delete(); "The backup's database is damaged" }

        TripStore.closeForRestore()
        val db = context.getDatabasePath("trips.db")
        File(db.path + "-wal").delete()
        File(db.path + "-shm").delete()
        File(db.path + "-journal").delete()
        dbIn.copyTo(db, overwrite = true)
        dbIn.delete()
        prefs?.let { jsonToPrefs(context, it) }
        val photos = Diary.dir(context)
        photos.deleteRecursively()
        photos.mkdirs()
        incoming.listFiles()?.forEach { it.copyTo(File(photos, it.name), overwrite = true) }
        incoming.deleteRecursively()
    }

    private fun prefsToJson(context: Context): JSONObject {
        val json = JSONObject()
        for ((key, value) in context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).all) {
            val typed = JSONObject()
            when (value) {
                is Boolean -> typed.put("type", "bool").put("value", value)
                is Float -> typed.put("type", "float").put("value", value.toDouble())
                is Int -> typed.put("type", "int").put("value", value)
                is Long -> typed.put("type", "long").put("value", value)
                is String -> typed.put("type", "string").put("value", value)
                else -> continue
            }
            json.put(key, typed)
        }
        return json
    }

    private fun jsonToPrefs(context: Context, json: JSONObject) {
        val edit = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().clear()
        for (key in json.keys()) {
            val typed = json.getJSONObject(key)
            when (typed.getString("type")) {
                "bool" -> edit.putBoolean(key, typed.getBoolean("value"))
                "float" -> edit.putFloat(key, typed.getDouble("value").toFloat())
                "int" -> edit.putInt(key, typed.getInt("value"))
                "long" -> edit.putLong(key, typed.getLong("value"))
                "string" -> edit.putString(key, typed.getString("value"))
            }
        }
        edit.commit()
    }
}
