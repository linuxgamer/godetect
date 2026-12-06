package dev.godetect.tf2demo

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException

/** Copies the picked demo/markers into app storage and starts the 3D player. */
object PlayerLauncher {
    const val EXTRA_DEMO = "demo"
    const val EXTRA_MARKERS = "markers"
    const val EXTRA_TF2 = "tf2"
    const val EXTRA_TICK = "tick"
    const val EXTRA_STEAM_ID = "steam_id"

    suspend fun launch(
        activity: Activity,
        uri: Uri,
        tick: Int,
        steamId: Long,
        analysisJson: String?,
    ) = withContext(Dispatchers.IO) {
        if (!AssetStore.isReady(activity)) {
            throw IOException(activity.getString(R.string.player_assets_missing))
        }
        val dir = File(activity.getExternalFilesDir(null) ?: activity.filesDir, "player").apply { mkdirs() }
        val demo = File(dir, demoName(activity, uri))
        copy(activity, uri, demo)
        val markers = File(dir, "markers.json")
        markers.writeText(markersJson(analysisJson))
        activity.runOnUiThread {
            activity.startActivity(
                Intent(activity, PlayerActivity::class.java).apply {
                    putExtra(EXTRA_DEMO, demo.absolutePath)
                    putExtra(EXTRA_MARKERS, markers.absolutePath)
                    putExtra(EXTRA_TF2, AssetStore.tf2Dir(activity))
                    putExtra(EXTRA_TICK, tick)
                    putExtra(EXTRA_STEAM_ID, steamId)
                }
            )
        }
    }

    private fun demoName(activity: Activity, uri: Uri): String {
        // A file:// URI (the player's own copy, used after "Analyse demo") has
        // no content provider, so query() must not crash the launch.
        val display = runCatching {
            activity.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (index >= 0 && cursor.moveToFirst()) cursor.getString(index) else null
            }
        }.getOrNull() ?: uri.lastPathSegment ?: "demo.dem"
        val safe = display.replace(Regex("[^A-Za-z0-9._-]"), "_")
        return if (safe.endsWith(".dem", ignoreCase = true)) safe else "$safe.dem"
    }

    private fun copy(activity: Activity, uri: Uri, destination: File) {
        // After analysing from the player the analysis screen holds a file://
        // URI to the player's own copy. Copying that onto itself opens the
        // destination for writing first, which truncates the demo and makes
        // every later analysis fail.
        if (uri.scheme == "file") {
            val source = File(uri.path.orEmpty())
            if (runCatching { source.canonicalPath == destination.canonicalPath }.getOrDefault(false)) {
                return
            }
        }
        val input = activity.contentResolver.openInputStream(uri)
            ?: throw IOException("cannot open $uri")
        // Copy through a .part file so an interrupted copy never leaves a
        // half-written demo in place.
        val temporary = File(destination.parentFile, "${destination.name}.part")
        input.use { source ->
            temporary.outputStream().use { sink -> source.copyTo(sink) }
        }
        if (!temporary.renameTo(destination)) {
            temporary.copyTo(destination, overwrite = true)
            temporary.delete()
        }
    }

    private fun markersJson(analysisJson: String?): String {
        if (analysisJson.isNullOrEmpty()) return "[]"
        val root = runCatching { JSONObject(analysisJson) }.getOrNull() ?: return "[]"
        val detections = root.optJSONArray("detections") ?: return "[]"
        val markers = JSONArray()
        for (index in 0 until detections.length()) {
            val detection = detections.optJSONObject(index) ?: continue
            // The analysis JSON may carry the SteamID as a number or a string.
            val rawPlayer = detection.opt("player")
            val steamId = when (rawPlayer) {
                is Number -> rawPlayer.toLong()
                is String -> rawPlayer.toLongOrNull() ?: 0L
                else -> 0L
            }
            val algorithm = detection.optString("algorithm")
            markers.put(
                JSONObject().apply {
                    put("tick", detection.optInt("tick"))
                    // The analyzer's player prefixes the marker label with the
                    // player's name ("name: label"), exactly like the desktop
                    // UI does, so the label must be the check, not the nick.
                    put("label", algorithm)
                    put("steam_id", steamId.toString())
                    put("player", steamId)
                    put("check", algorithm)
                    put("data", detection.opt("data") ?: JSONObject.NULL)
                }
            )
        }
        return markers.toString()
    }
}
