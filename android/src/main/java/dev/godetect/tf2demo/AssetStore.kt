package dev.godetect.tf2demo

import android.content.Context
import java.io.File

/**
 * Where the 3D player's TF2 files live on the device.
 *
 * The desktop player reads a normal TF2 install (`tf/` and `hl2/`). On Android
 * we copy the parts the renderer needs into the app's external files directory
 * so no storage permission is required.
 */
object AssetStore {
    private const val DIR = "tf2"

    fun root(context: Context): File =
        File(context.getExternalFilesDir(null) ?: context.filesDir, DIR)

    fun tf2Dir(context: Context): String = root(context).absolutePath

    /** True when the files the renderer always needs are present. */
    fun isReady(context: Context): Boolean = missing(context).isEmpty()

    fun missing(context: Context): List<String> {
        val root = root(context)
        val missing = mutableListOf<String>()
        val tf = File(root, "tf")
        val hl2 = File(root, "hl2")
        if (!tf.isDirectory) missing += "tf/"
        if (!hl2.isDirectory) missing += "hl2/"
        if (tf.isDirectory && tf.listFiles { file -> file.isFile && file.name.endsWith("_dir.vpk") }.isNullOrEmpty()) {
            missing += "tf/*_dir.vpk"
        }
        if (hl2.isDirectory && hl2.listFiles { file -> file.isFile && file.name.endsWith("_dir.vpk") }.isNullOrEmpty()) {
            missing += "hl2/*_dir.vpk"
        }
        if (File(root, "tf/maps").listFiles { file -> file.isFile && file.name.endsWith(".bsp") }.isNullOrEmpty()) {
            missing += "tf/maps/*.bsp"
        }
        return missing
    }

    /** Approximate size of the imported assets, for the settings screen. */
    fun sizeBytes(context: Context): Long = root(context).walkTopDown()
        .filter { it.isFile }
        .sumOf { it.length() }
}
