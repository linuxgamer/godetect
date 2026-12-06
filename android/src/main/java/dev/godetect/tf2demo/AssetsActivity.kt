package dev.godetect.tf2demo

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.progressindicator.LinearProgressIndicator
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

/** Import/remove the TF2 files the 3D player renders with. */
class AssetsActivity : AppCompatActivity() {
    private lateinit var status: TextView
    private lateinit var path: TextView
    private lateinit var missing: TextView
    private lateinit var progress: LinearProgressIndicator
    private lateinit var progressLabel: TextView
    private lateinit var importButton: MaterialButton
    private lateinit var cancelButton: MaterialButton
    private lateinit var deleteButton: MaterialButton

    private val pickTree = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            runCatching {
                contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            Tf2ImportService.start(this, uri)
        }
    }

    private val notifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        pickTree.launch(null)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppearanceStore.applyAmoled(this)
        setContentView(R.layout.activity_assets)
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.assetsRoot)) { view, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            WindowInsetsCompat.CONSUMED
        }
        AppearanceStore.applySystemBarTheme(this)

        findViewById<com.google.android.material.appbar.MaterialToolbar>(R.id.assetsToolbar)
            .setNavigationOnClickListener { finish() }
        status = findViewById(R.id.assetsStatus)
        path = findViewById(R.id.assetsPath)
        missing = findViewById(R.id.assetsMissing)
        progress = findViewById(R.id.assetsProgress)
        progressLabel = findViewById(R.id.assetsProgressLabel)
        importButton = findViewById(R.id.assetsImport)
        cancelButton = findViewById(R.id.assetsCancel)
        deleteButton = findViewById(R.id.assetsDelete)

        importButton.setOnClickListener {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) {
                notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                pickTree.launch(null)
            }
        }
        cancelButton.setOnClickListener { Tf2ImportService.cancel(this) }
        deleteButton.setOnClickListener { confirmDelete() }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                AssetImportState.progress.collect { render(it) }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh() {
        val root = AssetStore.root(this)
        path.text = root.absolutePath
        val missingFiles = AssetStore.missing(this)
        status.text = if (missingFiles.isEmpty()) {
            getString(R.string.assets_ready)
        } else {
            getString(R.string.assets_incomplete)
        }
        missing.text = if (missingFiles.isEmpty()) {
            getString(R.string.assets_size, formatBytes(AssetStore.sizeBytes(this)))
        } else {
            getString(R.string.assets_missing, missingFiles.joinToString(", "))
        }
        deleteButton.isEnabled = root.exists()
    }

    private fun render(state: AssetImportState.Progress) {
        val running = state.running
        progress.visibility = if (running) View.VISIBLE else View.GONE
        progressLabel.visibility = if (running) View.VISIBLE else View.GONE
        cancelButton.visibility = if (running) View.VISIBLE else View.GONE
        importButton.isEnabled = !running
        deleteButton.isEnabled = !running
        if (running) {
            progress.isIndeterminate = state.bytesTotal <= 0
            if (state.bytesTotal > 0) {
                progress.progress = ((state.bytesDone * 100) / state.bytesTotal).toInt()
            }
            progressLabel.text = if (state.bytesTotal > 0) {
                getString(
                    R.string.assets_progress,
                    state.label,
                    state.filesDone,
                    state.filesTotal,
                    formatBytes(state.bytesDone),
                    formatBytes(state.bytesTotal),
                )
            } else {
                state.label
            }
        }
        state.error?.let {
            MaterialAlertDialogBuilder(this)
                .setTitle(R.string.assets_failed)
                .setMessage(it)
                .setPositiveButton(android.R.string.ok, null)
                .show()
            AssetImportState.progress.value = AssetImportState.Progress()
        }
        if (state.finished) {
            AssetImportState.progress.value = AssetImportState.Progress()
            refresh()
        }
    }

    private fun confirmDelete() {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.assets_delete)
            .setMessage(R.string.assets_delete_confirm)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                    AssetStore.root(this@AssetsActivity).deleteRecursively()
                    withContext(kotlinx.coroutines.Dispatchers.Main) { refresh() }
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun formatBytes(bytes: Long): String {
        if (bytes < 1024) return "$bytes B"
        val units = listOf("KB", "MB", "GB", "TB")
        var value = bytes.toDouble()
        var unit = -1
        while (value >= 1024 && unit < units.lastIndex) {
            value /= 1024
            unit++
        }
        return String.format(Locale.getDefault(), "%.1f %s", value, units[unit])
    }
}
