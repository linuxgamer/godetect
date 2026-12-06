package dev.godetect.tf2demo

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.Toolbar
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity() {
    private var pickedUri: Uri? = null
    private var pickedName: String? = null
    private var pickedLastModified: Long = 0
    private val viewModel: AnalysisViewModel by viewModels()

    private lateinit var analyzeButton: Button
    private lateinit var exportButton: Button
    private lateinit var cancelButton: Button
    private lateinit var status: TextView
    private lateinit var pickPlaceholder: TextView
    private lateinit var demoInfoCard: View
    private lateinit var infoName: TextView
    private lateinit var infoMap: TextView
    private lateinit var infoAuthor: TextView
    private lateinit var infoAuthorSteamid: TextView
    private lateinit var infoCreated: TextView
    private lateinit var infoTotal: TextView
    private lateinit var detectionsPanel: View
    private lateinit var detectionsHeader: TextView
    private lateinit var detectionsList: RecyclerView
    private lateinit var progressArea: View
    private lateinit var progressBar: android.widget.ProgressBar
    private lateinit var progressLabel: TextView
    private val detectionAdapter = DetectionAdapter(playerNames = emptyMap())

    private val pickDemo =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) {
                pickedUri = uri
                queryDemoInfo(uri)
                analyzeButton.isEnabled = true
                status.text = ""
                hideResults()
            }
        }

    private val exportDetections =
        registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
            if (uri != null) writeExport(uri)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppearanceStore.applyAmoled(this)
        setContentView(R.layout.activity_main)

        // targetSdk 35 enforces edge-to-edge: pad by the system bars' insets so
        // nothing hides under the status bar or the taskbar.
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.root)) { view, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            WindowInsetsCompat.CONSUMED
        }
        AppearanceStore.applySystemBarTheme(this)

        val toolbar = findViewById<Toolbar>(R.id.toolbar)
        setSupportActionBar(toolbar)
        // The title lives in the toolbar's layout (with the app icon next to
        // it); disable the ActionBar-provided one to avoid a duplicate.
        supportActionBar?.setDisplayShowTitleEnabled(false)

        analyzeButton = findViewById(R.id.analyzeButton)
        exportButton = findViewById(R.id.exportButton)
        cancelButton = findViewById(R.id.cancelButton)
        status = findViewById(R.id.status)
        pickPlaceholder = findViewById(R.id.pickPlaceholder)
        demoInfoCard = findViewById(R.id.demoInfoCard)
        infoName = findViewById(R.id.infoName)
        infoMap = findViewById(R.id.infoMap)
        infoAuthor = findViewById(R.id.infoAuthor)
        infoAuthorSteamid = findViewById(R.id.infoAuthorSteamid)
        infoCreated = findViewById(R.id.infoCreated)
        infoTotal = findViewById(R.id.infoTotal)
        detectionsPanel = findViewById(R.id.detectionsPanel)
        detectionsHeader = findViewById(R.id.detectionsHeader)
        detectionsList = findViewById(R.id.detectionsList)
        progressArea = findViewById(R.id.progressArea)
        progressBar = findViewById(R.id.progressBar)
        progressLabel = findViewById(R.id.progressLabel)

        detectionsList.layoutManager = LinearLayoutManager(this)
        detectionsList.adapter = detectionAdapter
        detectionAdapter.onOpenProfile = { steamId ->
            profileUrl(AppearanceStore.profileSite(this), steamId)?.let { openUrl(it) }
        }
        detectionAdapter.onTickDetails = { dataJson ->
            if (!dataJson.isNullOrEmpty()) showTickDetails(dataJson)
        }
        detectionAdapter.onWatch3D = { steamId, tick -> launchPlayer(tick, steamId) }

        analyzeButton.setOnClickListener {
            pickedUri?.let(::startAnalysisIfSizeOk)
        }
        cancelButton.setOnClickListener { viewModel.cancel() }
        exportButton.setOnClickListener {
            exportDetections.launch(exportFileName())
        }

        // Author name and server IP copy on hold, value only.
        infoAuthor.setOnLongClickListener { view ->
            (view.tag as? String)?.let { DetectionAdapter.copyToClipboard(view.context, it) }
            true
        }
        infoAuthorSteamid.setOnLongClickListener { view ->
            (view.tag as? String)?.let { DetectionAdapter.copyToClipboard(view.context, it) }
            true
        }
        infoCreated.setOnLongClickListener { view ->
            (view.tag as? String)?.let { DetectionAdapter.copyToClipboard(view.context, it) }
            true
        }

        // Re-render whatever phase the VM is in (also right after a rotation).
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.phase.collect { phase -> render(phase) }
            }
        }

        // "Analyse demo" in the 3D player hands the copied demo back here.
        handleExternalAnalysis(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleExternalAnalysis(intent)
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean = when (item.itemId) {
        R.id.action_pick -> {
            pickDemo.launch(arrayOf("*/*"))
            true
        }

        R.id.action_watch -> {
            launchPlayer(-1, 0L)
            true
        }

        R.id.action_settings -> {
            startActivity(Intent(this, SettingsActivity::class.java))
            true
        }

        else -> super.onOptionsItemSelected(item)
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.menu_main, menu)
        return true
    }

    /** Starts an analysis for a demo the player already copied into app storage. */
    private fun handleExternalAnalysis(intent: Intent?) {
        val path = intent?.getStringExtra(EXTRA_ANALYSE_PATH) ?: return
        intent.removeExtra(EXTRA_ANALYSE_PATH)
        val file = File(path)
        if (!file.isFile) {
            Toast.makeText(this, getString(R.string.player_load_failed, path), Toast.LENGTH_LONG).show()
            return
        }
        val uri = Uri.fromFile(file)
        pickedUri = uri
        queryDemoInfo(uri)
        analyzeButton.isEnabled = true
        hideResults()
        status.text = ""
        startAnalysisIfSizeOk(uri)
    }

    /** Prepares the demo and opens the Material 3D player. */
    private fun launchPlayer(tick: Int, steamId: Long) {
        val uri = pickedUri
        if (uri == null) {
            Toast.makeText(this, R.string.pick_demo, Toast.LENGTH_SHORT).show()
            return
        }
        if (!AssetStore.isReady(this)) {
            com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
                .setTitle(R.string.assets_title)
                .setMessage(R.string.player_assets_missing)
                .setPositiveButton(R.string.assets_import) { _, _ ->
                    startActivity(android.content.Intent(this, AssetsActivity::class.java))
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
            return
        }
        val analysis = (viewModel.phase.value as? AnalysisViewModel.Phase.Done)?.json
        val dialog = com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
            .setMessage(R.string.player_preparing)
            .setCancelable(false)
            .show()
        lifecycleScope.launch {
            try {
                PlayerLauncher.launch(this@MainActivity, uri, tick, steamId, analysis)
            } catch (error: Exception) {
                Toast.makeText(
                    this@MainActivity,
                    getString(R.string.player_load_failed, error.message ?: "?"),
                    Toast.LENGTH_LONG,
                ).show()
            } finally {
                dialog.dismiss()
            }
        }
    }

    /** Profile site URLs; order must match AppearanceStore SITE_* constants. */
    private fun profileUrl(site: Int, steamId: String): String? = when (site) {
        AppearanceStore.SITE_STEAM -> "https://steamcommunity.com/profiles/$steamId"
        AppearanceStore.SITE_STEAMHISTORY -> "https://steamhistory.net/id/$steamId"
        AppearanceStore.SITE_SHADEFALL -> "https://shadefall.net/archive/$steamId"
        else -> null
    }

    /** Pretty-printed `data` payload of a single detection. */
    private fun showTickDetails(dataJson: String) {
        val pretty = runCatching {
            org.json.JSONObject(dataJson).toString(2)
        }.getOrElse { dataJson }
        com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
            .setTitle(R.string.detection_details)
            .setMessage(pretty)
            .setPositiveButton(R.string.copy) { _, _ ->
                DetectionAdapter.copyToClipboard(this, pretty)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /** Custom Tab when a browser supports it, plain intent otherwise. */
    private fun openUrl(url: String) {
        val intent = android.content.Intent(android.content.Intent.ACTION_VIEW, Uri.parse(url))
        runCatching { startActivity(intent) }.onFailure {
            Toast.makeText(this, R.string.no_browser, Toast.LENGTH_SHORT).show()
        }
    }

    /** Size guard: tf-demo-parser keeps the whole demo in RAM. */
    private fun startAnalysisIfSizeOk(uri: Uri) {
        val limit = SettingsStore.maxDemoBytes(this)
        val size = querySize(uri)
        if (limit > 0 && size > limit) {
            val limitMb = limit / (1024 * 1024)
            Toast.makeText(
                this,
                getString(R.string.demo_too_large, size / (1024 * 1024), limitMb),
                Toast.LENGTH_LONG,
            ).show()
            return
        }
        viewModel.start(uri)
    }

    private fun querySize(uri: Uri): Long {
        if (uri.scheme == "file") return File(uri.path.orEmpty()).length()
        return runCatching {
            contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (sizeIndex >= 0 && cursor.moveToFirst()) cursor.getLong(sizeIndex) else 0L
            } ?: 0L
        }.getOrDefault(0L)
    }

    private fun render(phase: AnalysisViewModel.Phase) {
        when (phase) {
            is AnalysisViewModel.Phase.Running -> {
                progressArea.visibility = View.VISIBLE
                // The initial phase carries (0, 0) before the first poll;
                // total is the divisor, so only render once it is known.
                if (phase.total > 0) {
                    progressBar.progress = (phase.ticks * 1000L / phase.total).toInt()
                    progressLabel.text = getString(
                        R.string.progress_line,
                        phase.ticks * 100 / phase.total,
                        phase.ticks,
                        phase.total,
                    )
                }
                analyzeButton.isEnabled = false
                cancelButton.visibility = View.VISIBLE
                status.text = ""
            }

            is AnalysisViewModel.Phase.Done -> {
                progressArea.visibility = View.GONE
                cancelButton.visibility = View.GONE
                analyzeButton.isEnabled = pickedUri != null
                showResult(phase.json)
                exportButton.isEnabled = true
            }

            is AnalysisViewModel.Phase.Failed -> {
                progressArea.visibility = View.GONE
                cancelButton.visibility = View.GONE
                analyzeButton.isEnabled = pickedUri != null
                status.text = if (phase.cancelled) {
                    getString(R.string.cancelled)
                } else {
                    getString(R.string.failed, phase.message)
                }
            }

            AnalysisViewModel.Phase.Idle -> {}
        }
    }

    /** Name and creation time from the SAF metadata, before any analysis. */
    private fun queryDemoInfo(uri: Uri) {
        pickedName = null
        pickedLastModified = 0
        if (uri.scheme == "file") {
            val file = File(uri.path.orEmpty())
            pickedName = file.name
            pickedLastModified = file.lastModified()
        } else {
            runCatching {
                contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                    val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (nameIndex >= 0 && cursor.moveToFirst()) pickedName = cursor.getString(nameIndex)
                }
            }
            runCatching {
                contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                    val stats = android.system.Os.fstat(pfd.fileDescriptor)
                    pickedLastModified = stats.st_mtime * 1000L
                }
            }
        }
        infoName.text = pickedName ?: uri.lastPathSegment
        // Copyable card values share one long-press handler; plain taps do
        // nothing, matching the detections list behavior.
        infoCreated.text = pickedLastModified.takeIf { it > 0 }?.let {
            getString(
                R.string.created_line,
                SimpleDateFormat("HH:mm, dd.MM.yyyy", Locale.getDefault()).format(Date(it)),
            )
        }
        infoCreated.tag = pickedLastModified.takeIf { it > 0 }
            ?.let { SimpleDateFormat("HH:mm, dd.MM.yyyy", Locale.getDefault()).format(Date(it)) }
        // Before the analysis runs, only the creation time is known.
        infoMap.visibility = View.GONE
        infoAuthor.visibility = View.GONE
        infoAuthorSteamid.visibility = View.GONE
        infoTotal.visibility = View.GONE
        demoInfoCard.visibility = View.VISIBLE
        pickPlaceholder.visibility = View.GONE
    }

    private fun showResult(json: String) {
        val root = JSONObject(json)
        val detections = root.optJSONArray("detections")

        val playerNames = mutableMapOf<Long, String>()
        root.optJSONObject("players")?.let { players ->
            players.keys().asSequence().forEach { key ->
                playerNames[key.toLongOrNull() ?: return@forEach] = players.getString(key)
            }
        }

        val mapName = root.optString("map")
        if (mapName.isNotBlank() && mapName != "unknown") {
            infoMap.text = getString(R.string.map_line, mapName)
            infoMap.tag = mapName
            infoMap.visibility = View.VISIBLE
            infoMap.setOnClickListener {
                DetectionAdapter.copyToClipboard(this, mapName)
            }
            infoMap.setOnLongClickListener {
                DetectionAdapter.copyToClipboard(this, mapName)
                true
            }
        } else {
            infoMap.visibility = View.GONE
        }

        infoAuthor.text = getString(R.string.author_line, root.optString("author", "?"))
        infoAuthor.visibility = View.VISIBLE
        infoAuthor.tag = root.optString("author", "").takeIf { it.isNotEmpty() }
        // Rust fills this only when the author nick maps to exactly one player.
        infoAuthorSteamid.visibility = View.GONE
        root.optLong("author_steamid", 0L).takeIf { it != 0L }?.let { steamId ->
            infoAuthorSteamid.text = getString(R.string.steamid_line, steamId)
            infoAuthorSteamid.visibility = View.VISIBLE
            infoAuthorSteamid.tag = steamId.toString()
        }

        val rows = buildList {
            if (detections != null) {
                for (i in 0 until detections.length()) {
                    val item = detections.getJSONObject(i)
                    add(
                        DetectionRow(
                            tick = item.optInt("tick", 0),
                            algorithm = item.getString("algorithm"),
                            steamId = item.optLong("player", 0).toString(),
                            dataJson = item.optJSONObject("data")?.toString(),
                        )
                    )
                }
            }
        }

        infoTotal.text = getString(R.string.total_line, rows.size)
        infoTotal.visibility = View.VISIBLE
        infoName.visibility = View.VISIBLE
        detectionsHeader.text = getString(R.string.detections)
        detectionsPanel.visibility = View.VISIBLE
        detectionAdapter.playerNames = playerNames
        detectionAdapter.submit(rows)
        val parseError = root.optString("parse_error").takeIf { it.isNotEmpty() && it != "null" }
        status.text = when {
            parseError != null -> getString(R.string.demo_truncated, parseError)
            rows.isEmpty() -> getString(R.string.no_detections)
            else -> ""
        }
    }

    private fun hideResults() {
        detectionsPanel.visibility = View.GONE
    }

    private fun writeExport(uri: Uri) {
        val json = when (val phase = viewModel.phase.value) {
            is AnalysisViewModel.Phase.Done -> phase.json
            else -> return
        }
        runCatching {
            contentResolver.openOutputStream(uri)?.use { it.write(json.toByteArray()) }
            Toast.makeText(this, R.string.exported, Toast.LENGTH_SHORT).show()
        }.onFailure {
            Toast.makeText(
                this,
                getString(R.string.failed, it.message),
                Toast.LENGTH_LONG,
            ).show()
        }
    }

    private fun exportFileName(): String =
        (pickedName?.removeSuffix(".dem") ?: "detections") + "-detections.json"

    companion object {
        /** Passed by the 3D player when the user asks to analyse its copied demo. */
        const val EXTRA_ANALYSE_PATH = "analyse_path"
    }
}
