package dev.godetect.tf2demo

import kotlinx.coroutines.flow.MutableStateFlow

/** Progress shared between [Tf2ImportService] and [AssetsActivity]. */
object AssetImportState {
    data class Progress(
        val running: Boolean = false,
        val label: String = "",
        val bytesDone: Long = 0,
        val bytesTotal: Long = 0,
        val filesDone: Int = 0,
        val filesTotal: Int = 0,
        val error: String? = null,
        val finished: Boolean = false,
    )

    val progress = MutableStateFlow(Progress())
}
