package dev.godetect.tf2demo

import android.content.ClipData
import android.media.projection.MediaProjectionManager
import androidx.activity.result.contract.ActivityResultContracts
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.opengl.GLSurfaceView
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.updatePadding
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.atomic.AtomicLong
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

/**
 * Full-screen 3D player: a GLSurfaceView for the Rust renderer, with a compact
 * overlay that hides itself while playing. Tapping the scene toggles it, the
 * system bars stay hidden, and every menu is a dark Material bottom sheet.
 */
class PlayerActivity : AppCompatActivity() {

    private lateinit var root: View
    private lateinit var surface: GLSurfaceView
    private lateinit var joystick: PlayerJoystick
    private lateinit var flyButtons: View
    private lateinit var flyUp: ImageButton
    private lateinit var flyDown: ImageButton
    private lateinit var flySpeedButton: MaterialButton
    private lateinit var top: View
    private lateinit var controls: View
    private lateinit var play: ImageButton
    private lateinit var time: TextView
    private lateinit var ticks: TextView
    private lateinit var seek: SeekBar
    private lateinit var speedButton: MaterialButton
    private lateinit var hud: TextView
    private lateinit var visualsButton: ImageButton
    private lateinit var crosshair: CrosshairView
    private lateinit var espView: EspOverlayView
    private lateinit var killFeed: TextView
    private lateinit var reviewBanner: TextView
    private lateinit var recordButton: ImageButton
    private var recordIconState = false
    private val audio = PlayerAudio()
    private var audioStarted = false
    private lateinit var chatView: TextView
    private lateinit var title: TextView
    private lateinit var subtitle: TextView
    private lateinit var banner: TextView
    private lateinit var loading: View
    private lateinit var loadingProgress: com.google.android.material.progressindicator.CircularProgressIndicator
    private lateinit var loadingLabel: TextView
    private lateinit var error: TextView

    private var demo = ""
    private var markersJson = "[]"
    private var tf2Dir = ""
    private var startTick = -1
    private var startSteamId = 0L

    private var surfaceWidth = 1
    private var surfaceHeight = 1
    private var rendererAttached = false
    private var updatingSeek = false
    private var markersLoaded = false
    private var ready = false
    private var playing = false
    private var cameraMode = "first"
    private var selectedSteamId = 0L
    private var currentSpeed = 1.0

    private var firstTick = 0
    private var lastTick = 0
    private var tickInterval = 0.015f
    private var currentPlayers: List<PlayerRow> = emptyList()
    private var markers: List<DetectionMarker> = emptyList()

    private var chromeVisible = true
    private var downX = 0f
    private var downY = 0f
    private var downAt = 0L
    private var lastX = 0f
    private var lastY = 0f

    private val frameCounter = AtomicLong()
    private var lastFpsAt = 0L
    private var lastFpsFrames = 0L
    private var fps = 0
    private var fpsLockEnabled = true
    private var adaptiveResolution = true
    private var renderScale = 0.75f
    private var lastFrameNanos = 0L
    private var currentTick = 0
    private var eyeSlot = -1
    private var hudInsetBottom = 0
    private var espLabels: List<EspOverlayView.Label> = emptyList()
    private var killFeedText = ""
    private var chatText = ""
    private var sheetOpen = false
    private var reviewActive = false
    private var reviewIndex = -1
    private var reviewEndTick = 0
    private var reviewMarkers: List<DetectionMarker> = emptyList()
    private var speedBeforeReview = 1.0

    private var flyForward = 0f
    private var flySide = 0f
    private var flyUpAxis = 0f
    private var flySpeedIndex = 0

    private val ui = Handler(Looper.getMainLooper())
    private val refresh = object : Runnable {
        override fun run() {
            refreshUi()
            ui.postDelayed(this, 50)
        }
    }
    private val hideChrome = Runnable { setChromeVisible(false, autoHide = false) }
    private val clipPermission = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val data = result.data
        if (result.resultCode == RESULT_OK && data != null) {
            val directory = File(getExternalFilesDir(null) ?: filesDir, "clips")
            val target = File(directory, "clip-${System.currentTimeMillis()}.mp4")
            ClipRecorder.start(this, result.resultCode, data, target)
        }
    }

    private val hideBanner = Runnable { banner.visibility = View.GONE }
    private val hideReviewBanner = Runnable { reviewBanner.visibility = View.GONE }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppearanceStore.applyAmoled(this)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        setContentView(R.layout.activity_player)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        hideSystemBars()

        root = findViewById(R.id.playerRoot)
        surface = findViewById(R.id.playerSurface)
        joystick = findViewById(R.id.playerJoystick)
        flyButtons = findViewById(R.id.playerFly)
        flyUp = findViewById(R.id.playerFlyUp)
        flyDown = findViewById(R.id.playerFlyDown)
        flySpeedButton = findViewById(R.id.playerFlySpeed)
        top = findViewById(R.id.playerTop)
        controls = findViewById(R.id.playerControls)
        play = findViewById(R.id.playerPlay)
        time = findViewById(R.id.playerTime)
        ticks = findViewById(R.id.playerTicks)
        seek = findViewById(R.id.playerSeek)
        speedButton = findViewById(R.id.playerSpeed)
        hud = findViewById(R.id.playerHud)
        visualsButton = findViewById(R.id.playerVisuals)
        crosshair = findViewById(R.id.playerCrosshair)
        espView = findViewById(R.id.playerEsp)
        killFeed = findViewById(R.id.playerKillFeed)
        reviewBanner = findViewById(R.id.playerReview)
        recordButton = findViewById(R.id.playerRecord)
        chatView = findViewById(R.id.playerChat)
        title = findViewById(R.id.playerTitle)
        // Keep the two corner panels from growing into the middle of the
        // screen and overlapping each other.
        val overlayCap = (resources.displayMetrics.widthPixels * 0.38f).toInt()
        killFeed.maxWidth = overlayCap
        chatView.maxWidth = overlayCap
        subtitle = findViewById(R.id.playerSubtitle)
        banner = findViewById(R.id.playerBanner)
        loading = findViewById(R.id.playerLoading)
        loadingProgress = findViewById(R.id.playerLoadingProgress)
        loadingLabel = findViewById(R.id.playerLoadingLabel)
        error = findViewById(R.id.playerError)

        demo = intent.getStringExtra(PlayerLauncher.EXTRA_DEMO).orEmpty()
        tf2Dir = intent.getStringExtra(PlayerLauncher.EXTRA_TF2).orEmpty()
        startTick = intent.getIntExtra(PlayerLauncher.EXTRA_TICK, -1)
        startSteamId = intent.getLongExtra(PlayerLauncher.EXTRA_STEAM_ID, 0L)
        selectedSteamId = startSteamId
        val markersPath = intent.getStringExtra(PlayerLauncher.EXTRA_MARKERS)
        markersJson = markersPath?.let { path ->
            runCatching { File(path).readText() }.getOrNull()
        } ?: "[]"

        if (demo.isEmpty()) {
            showFailure(getString(R.string.player_load_failed, "no demo"))
            return
        }
        title.text = File(demo).name

        findViewById<ImageButton>(R.id.playerBack).setOnClickListener { finish() }
        play.setOnClickListener { togglePlay() }
        speedButton.setOnClickListener { showSpeedSheet() }
        findViewById<ImageButton>(R.id.playerCamera).setOnClickListener { showCameraSheet() }
        findViewById<ImageButton>(R.id.playerPlayers).setOnClickListener { showPlayersSheet() }
        findViewById<ImageButton>(R.id.playerDetections).setOnClickListener { showDetectionsSheet() }

        visualsButton.setOnClickListener { showVisualsSheet() }
        recordButton.setOnClickListener { toggleClip() }
        fpsLockEnabled = SettingsStore.fpsLock(this)
        adaptiveResolution = SettingsStore.adaptiveResolution(this)
        renderScale = 0.75f
        applyVisualSettings()

        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            // The back-swipe areas are not part of systemBars; on a phone held
            // sideways they sit along one screen edge, which is why one side
            // used to look inset and the other did not.
            val gestures = insets.getInsets(WindowInsetsCompat.Type.systemGestures())
            val left = maxOf(bars.left, gestures.left) + dp(8)
            val right = maxOf(bars.right, gestures.right) + dp(8)
            val bottom = maxOf(bars.bottom, gestures.bottom)
            top.updatePadding(
                top = bars.top,
                left = left,
                right = right,
            )
            controls.updatePadding(
                bottom = bottom + dp(6),
                left = left,
                right = right,
            )
            (flyButtons.layoutParams as android.widget.FrameLayout.LayoutParams).apply {
                bottomMargin = dp(150) + bottom
                leftMargin = dp(160) + left
            }
            (joystick.layoutParams as android.widget.FrameLayout.LayoutParams).apply {
                bottomMargin = dp(150) + bottom
                leftMargin = dp(18) + left
            }
            hudInsetBottom = bottom
            updateHudPosition()
            // Chat and kill feed hug the top edge, inside the cutout/gesture
            // insets, and never wider than ~38 % of the screen so they cannot
            // run into each other.
            (killFeed.layoutParams as android.widget.FrameLayout.LayoutParams).apply {
                topMargin = bars.top + dp(8)
                rightMargin = right + dp(4)
            }
            (chatView.layoutParams as android.widget.FrameLayout.LayoutParams).apply {
                topMargin = bars.top + dp(8)
                leftMargin = left + dp(4)
            }
            view.requestLayout()
            insets
        }

        joystick.onMove = { forward, side ->
            flyForward = forward
            flySide = side
            pushFly()
        }
        bindFlyButton(flyUp, 1f)
        bindFlyButton(flyDown, -1f)
        updateFlySpeedLabel()
        flySpeedButton.setOnClickListener {
            flySpeedIndex = (flySpeedIndex + 1) % FLY_SPEEDS.size
            updateFlySpeedLabel()
            pushFly()
        }

        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                if (!fromUser || updatingSeek) return
                surface.queueEvent { PlayerBridge.nativeSetTick((firstTick + progress).toDouble()) }
                setChromeVisible(true)
            }

            override fun onStartTrackingTouch(bar: SeekBar) {
                cancelReview()
                setChromeVisible(true)
            }

            override fun onStopTrackingTouch(bar: SeekBar) = scheduleHide()
        })

        val scale = ScaleGestureDetector(
            this,
            object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
                override fun onScale(detector: ScaleGestureDetector): Boolean {
                    val factor = (1.0f / detector.scaleFactor).coerceIn(0.8f, 1.25f)
                    surface.queueEvent { PlayerBridge.nativeZoom(factor) }
                    return true
                }
            },
        )
        val touchSlop = ViewConfiguration.get(this).scaledTouchSlop
        surface.setOnTouchListener { _, event ->
            scale.onTouchEvent(event)
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    lastX = event.x
                    lastY = event.y
                    downX = event.x
                    downY = event.y
                    downAt = System.currentTimeMillis()
                }

                MotionEvent.ACTION_MOVE -> {
                    if (!scale.isInProgress) {
                        val dx = event.x - lastX
                        val dy = event.y - lastY
                        if (dx != 0f || dy != 0f) {
                            surface.queueEvent { PlayerBridge.nativeLook(dx, dy) }
                        }
                    }
                    lastX = event.x
                    lastY = event.y
                }

                MotionEvent.ACTION_UP -> {
                    val moved = Math.hypot(
                        (event.x - downX).toDouble(),
                        (event.y - downY).toDouble(),
                    )
                    val quick = System.currentTimeMillis() - downAt < 300
                    if (moved < touchSlop && quick && !scale.isInProgress) {
                        setChromeVisible(!chromeVisible)
                    }
                }
            }
            true
        }

        surface.setEGLContextClientVersion(3)
        surface.setEGLConfigChooser(8, 8, 8, 0, 24, 0)
        surface.setPreserveEGLContextOnPause(true)
        surface.setRenderer(object : GLSurfaceView.Renderer {
            override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
                if (!PlayerBridge.nativeInitGl()) {
                    runOnUiThread { showFailure(getString(R.string.player_gl_missing)) }
                    return
                }
                PlayerBridge.nativeOpen(demo, tf2Dir, markersJson, startTick, startSteamId)
                PlayerBridge.nativeSetGlow(glowModeName(SettingsStore.glow(this@PlayerActivity)))
            }

            override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
                surfaceWidth = width.coerceAtLeast(1)
                surfaceHeight = height.coerceAtLeast(1)
            }

            override fun onDrawFrame(gl: GL10?) {
                if (fpsLockEnabled) {
                    val now = System.nanoTime()
                    if (lastFrameNanos != 0L) {
                        val target = 1_000_000_000L / 60
                        val wait = target - (now - lastFrameNanos)
                        if (wait > 1_000_000L) {
                            try {
                                Thread.sleep(wait / 1_000_000L, (wait % 1_000_000L).toInt())
                            } catch (_: InterruptedException) {
                            }
                        }
                    }
                    lastFrameNanos = System.nanoTime()
                }
                PlayerBridge.nativePoll()
                PlayerBridge.nativeRender(surfaceWidth, surfaceHeight)
                frameCounter.incrementAndGet()
            }
        })
        surface.renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
        rendererAttached = true
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun hideSystemBars() {
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    override fun onResume() {
        super.onResume()
        // Without a renderer GLSurfaceView has no GL thread, and onResume would
        // throw (this happens if the activity was opened without a demo).
        if (rendererAttached) surface.onResume()
        ui.post(refresh)
    }

    override fun onPause() {
        ui.removeCallbacks(refresh)
        if (rendererAttached) surface.onPause()
        super.onPause()
    }

    override fun onDestroy() {
        ui.removeCallbacksAndMessages(null)
        audio.stop()
        runCatching { surface.queueEvent { PlayerBridge.nativeDestroy() } }
        super.onDestroy()
    }

    private fun bindFlyButton(button: ImageButton, direction: Float) {
        button.setOnTouchListener { view, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    view.isPressed = true
                    flyUpAxis = direction
                    pushFly()
                    true
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    view.isPressed = false
                    flyUpAxis = 0f
                    pushFly()
                    true
                }

                else -> false
            }
        }
    }

    private fun updateFlySpeedLabel() {
        val speed = FLY_SPEEDS[flySpeedIndex]
        flySpeedButton.text = if (speed % 1f == 0f) "${speed.toInt()}x" else "${speed}x"
    }

    private fun updateFrameRate() {
        val now = SystemClock.elapsedRealtime()
        val frames = frameCounter.get()
        if (lastFpsAt == 0L) {
            lastFpsAt = now
            lastFpsFrames = frames
            return
        }
        val delta = now - lastFpsAt
        if (delta >= 500) {
            fps = ((frames - lastFpsFrames) * 1000 / delta).toInt()
            lastFpsAt = now
            lastFpsFrames = frames
            adaptResolution()
        }
    }

    /**
     * The HUD hugs the bottom edge while the chrome is hidden and moves above
     * the control bar while it is visible.
     */
    private fun updateHudPosition() {
        val params = hud.layoutParams as? android.widget.FrameLayout.LayoutParams ?: return
        val margin = hudInsetBottom + dp(8)
        if (params.bottomMargin != margin) {
            params.bottomMargin = margin
            hud.layoutParams = params
        }
    }

    private fun updateOverlays() {
        // While the visuals sheet is open the overlays stay visible so the
        // switches preview their effect immediately.
        val show = ready && (!chromeVisible || sheetOpen)
        espView.setLabels(if (show && SettingsStore.esp(this)) espLabels else emptyList())
        killFeed.visibility =
            if (show && SettingsStore.killFeed(this) && killFeedText.isNotEmpty()) View.VISIBLE
            else View.GONE
        chatView.visibility =
            if (show && SettingsStore.chatOverlay(this) && chatText.isNotEmpty()) View.VISIBLE
            else View.GONE
    }

    /** Builds the in-world nameplates from the projected player positions. */
    private fun updateEspLabels() {
        // Nameplates follow the glow team filter: off, everyone, enemies or
        // teammates relative to the player being watched.
        val glow = SettingsStore.glow(this)
        val viewerTeam = currentPlayers.firstOrNull { it.slot == eyeSlot }?.team ?: 0
        val visible = currentPlayers
            .filter { player ->
                if (!player.alive || !player.onScreen || player.slot == eyeSlot ||
                    player.distance >= 3000f
                ) {
                    return@filter false
                }
                // Glow Off/Everyone show everyone; Enemies/Teammates filter
                // the nameplates to the watched player's team.
                when (glow) {
                    2 -> viewerTeam == 0 || player.team != viewerTeam
                    3 -> viewerTeam != 0 && player.team == viewerTeam
                    else -> true
                }
            }
            .sortedBy { it.distance }
            .take(12)
        val names = SettingsStore.espNames(this)
        val showClass = SettingsStore.espClass(this)
        val showHealth = SettingsStore.espHealth(this)
        val showUber = SettingsStore.espUber(this)
        val showWeapon = SettingsStore.espWeapon(this)
        val showBar = SettingsStore.espHealthBar(this)
        espLabels = visible.map { player ->
            val info = buildList {
                if (showClass) add(className(player.classId))
                if (showHealth) add(getString(R.string.player_hp, player.health))
                if (showUber && player.charge > 0) add("uber ${player.charge}%")
            }.joinToString(" · ")
            EspOverlayView.Label(
                x = player.screenX,
                y = player.screenY,
                name = if (names) player.name.ifBlank { "#${player.slot}" } else "",
                info = info,
                weapon = player.weapon.takeIf { showWeapon && it.isNotBlank() },
                team = player.team,
                healthFraction =
                    if (player.maxHealth > 0) player.health.toFloat() / player.maxHealth else 0f,
                showBar = showBar,
            )
        }
        updateOverlays()
    }

    /** Recent kill feed lines and chat messages sent by the player state. */
    private fun updateFeeds(state: JSONObject) {
        val kills = state.optJSONArray("kills")
        killFeedText = buildString {
            for (i in 0 until (kills?.length() ?: 0)) {
                val kill = kills?.optJSONObject(i) ?: continue
                if (isNotEmpty()) append('\n')
                append(kill.optString("attacker").ifBlank { "?" })
                val weapon = kill.optString("weapon")
                if (weapon.isNotBlank()) append("  [").append(weapon).append(']')
                if (kill.optBoolean("headshot")) append("  HS")
                if (kill.optBoolean("backstab")) append("  BS")
                append("  ").append(kill.optString("victim").ifBlank { "?" })
            }
        }
        val chat = state.optJSONArray("chat")
        chatText = buildString {
            for (i in 0 until (chat?.length() ?: 0)) {
                val line = chat?.optJSONObject(i) ?: continue
                if (isNotEmpty()) append('\n')
                if (line.optBoolean("team_only")) append("(team) ")
                append(line.optString("from").ifBlank { "?" })
                append(": ")
                append(line.optString("text"))
            }
        }
        killFeed.text = killFeedText
        chatView.text = chatText
        updateOverlays()
    }

    /**
     * One bottom bar combining the spectated player (name, class, health), the
     * frame rate, the tick and the playback time. Each part has its own switch
     * in the visuals sheet; with all of them off the bar hides.
     */
    private fun updateHud() {
        // The bar only shows while the video GUI is hidden, so it never covers
        // the seek bar or the buttons.
        if (chromeVisible || !ready) {
            hud.visibility = View.GONE
            return
        }
        val parts = mutableListOf<String>()
        if (SettingsStore.tf2Hud(this) && ready && cameraMode != "free" && eyeSlot >= 0) {
            currentPlayers.firstOrNull { it.slot == eyeSlot }?.let { player ->
                val health = if (player.alive) getString(R.string.player_hp, player.health)
                else getString(R.string.player_dead)
                parts += "${player.name.ifBlank { "#${player.slot}" }} · ${className(player.classId)} · $health"
            }
        }
        if (SettingsStore.hudFps(this)) parts += "$fps FPS"
        if (SettingsStore.hudTick(this)) parts += "$currentTick/$lastTick"
        if (SettingsStore.hudTime(this)) {
            val elapsed = (currentTick - firstTick).coerceAtLeast(0)
            val total = (lastTick - firstTick).coerceAtLeast(1)
            parts += "${format(elapsed.toDouble())} / ${format(total.toDouble())}"
        }
        if (parts.isEmpty()) {
            hud.visibility = View.GONE
            return
        }
        hud.visibility = View.VISIBLE
        hud.text = parts.joinToString("   ·   ")
    }

    private fun updateCrosshair() {
        // Size is a real on-screen size: the view itself grows, the strokes
        // stay the same thickness.
        val side = dp(
            when (SettingsStore.crosshairSize(this)) {
                0 -> 34
                2 -> 64
                else -> 48
            }
        )
        val params = crosshair.layoutParams
        if (params != null && (params.width != side || params.height != side)) {
            params.width = side
            params.height = side
            crosshair.layoutParams = params
        }
        crosshair.configure(SettingsStore.crosshairStyle(this))
        crosshair.visibility =
            if (ready && cameraMode != "free" && SettingsStore.crosshair(this)) View.VISIBLE else View.GONE
    }

    private fun applyVisualSettings() {
        updateCrosshair()
        updateHud()
    }

    private fun glowModeName(mode: Int): String = when (mode) {
        0 -> "off"
        2 -> "enemies"
        3 -> "teammates"
        else -> "everyone"
    }

    private fun glowLabel(mode: Int): String = getString(
        when (mode) {
            0 -> R.string.glow_off
            2 -> R.string.glow_enemies
            3 -> R.string.glow_teammates
            else -> R.string.glow_everyone
        }
    )

    private fun crosshairStyleLabel(style: Int): String = getString(
        when (style) {
            1 -> R.string.crosshair_dot
            2 -> R.string.crosshair_circle
            else -> R.string.crosshair_cross
        }
    )

    private fun crosshairSizeLabel(size: Int): String = getString(
        when (size) {
            0 -> R.string.size_small
            2 -> R.string.size_large
            else -> R.string.size_medium
        }
    )

    private fun addSwitchRow(
        content: LinearLayout,
        title: String,
        detail: String?,
        checked: Boolean,
        onChange: (Boolean) -> Unit,
    ) {
        val row = layoutInflater.inflate(R.layout.sheet_row, content, false)
        row.findViewById<TextView>(R.id.rowTitle).text = title
        val detailView = row.findViewById<TextView>(R.id.rowDetail)
        if (detail.isNullOrEmpty()) {
            detailView.visibility = View.GONE
        } else {
            detailView.text = detail
            detailView.visibility = View.VISIBLE
        }
        val toggle = row.findViewById<com.google.android.material.materialswitch.MaterialSwitch>(R.id.rowSwitch)
        toggle.visibility = View.VISIBLE
        toggle.isChecked = checked
        toggle.setOnCheckedChangeListener { _, value -> onChange(value) }
        row.isClickable = true
        row.setOnClickListener { toggle.isChecked = !toggle.isChecked }
        content.addView(row)
    }

    private fun addCycleRow(
        content: LinearLayout,
        title: String,
        detail: () -> String,
        onCycle: () -> Unit,
    ) {
        val row = layoutInflater.inflate(R.layout.sheet_row, content, false)
        row.findViewById<TextView>(R.id.rowTitle).text = title
        val detailView = row.findViewById<TextView>(R.id.rowDetail)
        detailView.visibility = View.VISIBLE
        val render = { detailView.text = detail() }
        render()
        row.isClickable = true
        row.setOnClickListener {
            onCycle()
            render()
        }
        content.addView(row)
    }

    private fun showVisualsSheet() {
        showSheet(R.string.visuals) { content, _ ->
            addSwitchRow(
                content,
                getString(R.string.visual_crosshair),
                null,
                SettingsStore.crosshair(this),
            ) { enabled ->
                SettingsStore.setCrosshair(this, enabled)
                updateCrosshair()
            }
            addCycleRow(
                content,
                getString(R.string.visual_crosshair_style),
                { crosshairStyleLabel(SettingsStore.crosshairStyle(this)) },
            ) {
                SettingsStore.setCrosshairStyle(this, (SettingsStore.crosshairStyle(this) + 1) % 3)
                updateCrosshair()
            }
            addCycleRow(
                content,
                getString(R.string.visual_crosshair_size),
                { crosshairSizeLabel(SettingsStore.crosshairSize(this)) },
            ) {
                SettingsStore.setCrosshairSize(this, (SettingsStore.crosshairSize(this) + 1) % 3)
                updateCrosshair()
            }
            addSwitchRow(
                content,
                getString(R.string.visual_fps),
                null,
                SettingsStore.hudFps(this),
            ) { enabled ->
                SettingsStore.setHudFps(this, enabled)
                updateHud()
            }
            addSwitchRow(
                content,
                getString(R.string.visual_tick),
                null,
                SettingsStore.hudTick(this),
            ) { enabled ->
                SettingsStore.setHudTick(this, enabled)
                updateHud()
            }
            addSwitchRow(
                content,
                getString(R.string.visual_time),
                null,
                SettingsStore.hudTime(this),
            ) { enabled ->
                SettingsStore.setHudTime(this, enabled)
                updateHud()
            }
            addSwitchRow(
                content,
                getString(R.string.visual_tf2hud),
                null,
                SettingsStore.tf2Hud(this),
            ) { enabled ->
                SettingsStore.setTf2Hud(this, enabled)
                updateHud()
            }
            addSwitchRow(
                content,
                getString(R.string.visual_esp),
                null,
                SettingsStore.esp(this),
            ) { enabled ->
                SettingsStore.setEsp(this, enabled)
                updateEspLabels()
            }
            addSwitchRow(
                content,
                getString(R.string.visual_esp_names),
                null,
                SettingsStore.espNames(this),
            ) { enabled -> SettingsStore.setEspNames(this, enabled); updateEspLabels() }
            addSwitchRow(
                content,
                getString(R.string.visual_esp_class),
                null,
                SettingsStore.espClass(this),
            ) { enabled -> SettingsStore.setEspClass(this, enabled); updateEspLabels() }
            addSwitchRow(
                content,
                getString(R.string.visual_esp_health),
                null,
                SettingsStore.espHealth(this),
            ) { enabled -> SettingsStore.setEspHealth(this, enabled); updateEspLabels() }
            addSwitchRow(
                content,
                getString(R.string.visual_esp_bar),
                null,
                SettingsStore.espHealthBar(this),
            ) { enabled -> SettingsStore.setEspHealthBar(this, enabled); updateEspLabels() }
            addSwitchRow(
                content,
                getString(R.string.visual_esp_uber),
                null,
                SettingsStore.espUber(this),
            ) { enabled -> SettingsStore.setEspUber(this, enabled); updateEspLabels() }
            addSwitchRow(
                content,
                getString(R.string.visual_esp_weapon),
                null,
                SettingsStore.espWeapon(this),
            ) { enabled -> SettingsStore.setEspWeapon(this, enabled); updateEspLabels() }
            addSwitchRow(
                content,
                getString(R.string.visual_killfeed),
                null,
                SettingsStore.killFeed(this),
            ) { enabled ->
                SettingsStore.setKillFeed(this, enabled)
                updateOverlays()
            }
            addSwitchRow(
                content,
                getString(R.string.visual_chat),
                null,
                SettingsStore.chatOverlay(this),
            ) { enabled ->
                SettingsStore.setChatOverlay(this, enabled)
                updateOverlays()
            }
            addSwitchRow(
                content,
                getString(R.string.visual_voice),
                null,
                SettingsStore.voiceChat(this),
            ) { enabled ->
                SettingsStore.setVoiceChat(this, enabled)
                surface.queueEvent { PlayerBridge.nativeSetVoiceChat(enabled) }
            }
            addSwitchRow(
                content,
                getString(R.string.visual_fps_lock),
                null,
                SettingsStore.fpsLock(this),
            ) { enabled ->
                SettingsStore.setFpsLock(this, enabled)
                fpsLockEnabled = enabled
                lastFrameNanos = 0L
            }
            addSwitchRow(
                content,
                getString(R.string.visual_adaptive),
                null,
                SettingsStore.adaptiveResolution(this),
            ) { enabled ->
                SettingsStore.setAdaptiveResolution(this, enabled)
                adaptiveResolution = enabled
                if (!enabled) {
                    renderScale = 0.75f
                    surface.queueEvent { PlayerBridge.nativeSetRenderScale(renderScale) }
                }
            }
            addCycleRow(
                content,
                getString(R.string.visual_glow),
                { glowLabel(SettingsStore.glow(this)) },
            ) {
                val next = (SettingsStore.glow(this) + 1) % 4
                SettingsStore.setGlow(this, next)
                surface.queueEvent { PlayerBridge.nativeSetGlow(glowModeName(next)) }
            }
        }
    }

    private fun copyToClipboard(label: String, text: String) {
        val manager = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        manager.setPrimaryClip(ClipData.newPlainText(label, text))
        Toast.makeText(this, R.string.copied, Toast.LENGTH_SHORT).show()
    }

    private fun copySteamId(steamId: Long) {
        copyToClipboard("SteamID", steamId.toString())
    }

    private fun profileUrl(steamId: Long): String? = when (AppearanceStore.profileSite(this)) {
        AppearanceStore.SITE_STEAM -> "https://steamcommunity.com/profiles/$steamId"
        AppearanceStore.SITE_STEAMHISTORY -> "https://steamhistory.net/id/$steamId"
        AppearanceStore.SITE_SHADEFALL -> "https://shadefall.net/archive/$steamId"
        else -> null
    }

    private fun openProfile(steamId: Long) {
        val url = profileUrl(steamId) ?: return
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
            .onFailure { Toast.makeText(this, R.string.no_browser, Toast.LENGTH_SHORT).show() }
    }

    private fun pushFly() {
        // The stick is only meaningful in the free camera; the joystick also
        // reports zero when it is hidden, which must not reach the player.
        if (cameraMode != "free") return
        val forward = flyForward
        val side = flySide
        val up = flyUpAxis
        val speed = FLY_SPEEDS[flySpeedIndex]
        surface.queueEvent { PlayerBridge.nativeSetFly(forward, side, up, speed) }
    }

    private fun togglePlay() {
        if (reviewActive) cancelReview()
        playing = !playing
        surface.queueEvent { PlayerBridge.nativeSetPlaying(playing) }
        updatePlayButton()
        setChromeVisible(true)
    }

    private fun toggleClip() {
        if (ClipRecorder.isRecording()) {
            ClipRecorder.stop(this)
            ui.postDelayed({
                ClipRecorder.lastClip()?.let { clip ->
                    runCatching { ClipRecorder.share(this, clip) }
                }
            }, 900)
        } else {
            val manager = getSystemService(MediaProjectionManager::class.java) ?: return
            runCatching { clipPermission.launch(manager.createScreenCaptureIntent()) }
        }
    }

    private fun updateRecordIcon() {
        val recording = ClipRecorder.isRecording()
        if (recording == recordIconState) return
        recordIconState = recording
        recordButton.setImageResource(if (recording) R.drawable.ic_stop else R.drawable.ic_record)
        recordButton.contentDescription =
            getString(if (recording) R.string.clip_stop else R.string.clip_record)
    }

    /**
     * Lowers the internal resolution when the frame rate drops and raises it
     * again when there is headroom, so the phone stays near the 60 fps cap
     * without burning battery on a fixed 0.75 scale.
     */
    private fun adaptResolution() {
        if (!adaptiveResolution) return
        val low = if (fpsLockEnabled) 52 else 50
        val high = if (fpsLockEnabled) 59 else 57
        val next = when {
            fps in 1 until low && renderScale > 0.5f -> renderScale - 0.05f
            fps > high && renderScale < 0.75f -> renderScale + 0.05f
            else -> return
        }
        renderScale = next.coerceIn(0.5f, 0.75f)
        surface.queueEvent { PlayerBridge.nativeSetRenderScale(renderScale) }
    }

    private fun updatePlayButton() {
        play.setImageResource(if (playing) R.drawable.ic_pause else R.drawable.ic_play)
        play.contentDescription =
            getString(if (playing) R.string.player_pause else R.string.player_play)
        if (playing) scheduleHide() else ui.removeCallbacks(hideChrome)
    }

    private fun setChromeVisible(visible: Boolean, autoHide: Boolean = true) {
        if (chromeVisible == visible) {
            if (visible && autoHide) scheduleHide()
            return
        }
        chromeVisible = visible
        updateHudPosition()
        updateHud()
        updateOverlays()
        ui.removeCallbacks(hideChrome)
        listOf(top, controls).forEach { bar ->
            bar.animate().cancel()
            if (visible) {
                bar.visibility = View.VISIBLE
                bar.animate().alpha(1f).translationY(0f).setDuration(160).start()
            } else {
                val offset = if (bar === top) -bar.height.toFloat() else bar.height.toFloat()
                bar.animate()
                    .alpha(0f)
                    .translationY(offset)
                    .setDuration(160)
                    .withEndAction { if (!chromeVisible) bar.visibility = View.INVISIBLE }
                    .start()
            }
        }
        if (visible && autoHide) scheduleHide()
    }

    private fun scheduleHide() {
        ui.removeCallbacks(hideChrome)
        if (playing && chromeVisible) ui.postDelayed(hideChrome, CHROME_HIDE_MS)
    }

    private fun showFailure(message: String) {
        loading.visibility = View.GONE
        error.visibility = View.VISIBLE
        error.tag = "fatal"
        error.text = message
        crosshair.visibility = View.GONE
        setChromeVisible(false, autoHide = false)
    }

    private fun refreshUi() {
        updateFrameRate()
        updateHud()
        val raw = runCatching { PlayerBridge.nativeSnapshot() }.getOrNull().orEmpty()
        if (raw.isEmpty()) return
        val snapshot = runCatching { JSONObject(raw) }.getOrNull() ?: return
        when (snapshot.optString("status")) {
            "loading" -> {
                loading.visibility = View.VISIBLE
                error.visibility = View.GONE
                crosshair.visibility = View.GONE
                val percent = (snapshot.optDouble("progress", 0.0) * 100).toInt()
                val label = snapshot.optString("label")
                loadingProgress.isIndeterminate = percent <= 0
                if (percent > 0) loadingProgress.progress = percent
                loadingLabel.text = if (percent > 0) "$label $percent%" else label
            }

            "failed" -> {
                loading.visibility = View.GONE
                showFailure(snapshot.optString("error"))
            }

            "ready" -> {
                val state = snapshot.optJSONObject("state") ?: return
                // The demo is parsed before the map's GPU resources are
                // uploaded; until the first frame is painted the screen is
                // black, so keep the loading panel up instead of flashing it.
                val rendererReady = state.optBoolean("renderer_ready", true)
                if (!rendererReady) {
                    loading.visibility = View.VISIBLE
                    loadingProgress.isIndeterminate = true
                    loadingLabel.text = getString(R.string.player_preparing_map)
                    applyState(state)
                    return
                }
                loading.visibility = View.GONE
                error.visibility = View.GONE
                if (!ready) {
                    ready = true
                    setChromeVisible(true)
                    if (!audioStarted) {
                        audioStarted = true
                        audio.start()
                        audio.setPlaying(playing)
                    }
                    val voice = SettingsStore.voiceChat(this)
                    surface.queueEvent { PlayerBridge.nativeSetVoiceChat(voice) }
                }
                crosshair.visibility = if (cameraMode == "free") View.GONE else View.VISIBLE
                updateCrosshair()
                updateHud()
                applyState(state)
                if (!markersLoaded) {
                    markersLoaded = true
                    surface.queueEvent {
                        val json = PlayerBridge.nativeMarkers()
                        runOnUiThread { markers = parseMarkers(json) }
                    }
                }
            }
        }
    }

    private fun applyState(state: JSONObject) {
        firstTick = state.optInt("first_tick")
        lastTick = state.optInt("last_tick")
        val tick = state.optDouble("tick", firstTick.toDouble())
        tickInterval = state.optDouble("tick_interval", 0.015).toFloat()

        val span = (lastTick - firstTick).coerceAtLeast(1)
        updatingSeek = true
        seek.max = span
        seek.progress = (tick.toInt() - firstTick).coerceIn(0, span)
        updatingSeek = false
        currentTick = tick.toInt()
        if (reviewActive && (playing || currentTick >= lastTick) && currentTick >= reviewEndTick) {
            nextReview()
        }
        time.text = getString(
            R.string.player_time,
            format(tick - firstTick),
            format((lastTick - firstTick).toDouble()),
        )
        ticks.text = getString(R.string.player_ticks, currentTick, lastTick)

        val nowPlaying = state.optBoolean("playing")
        if (nowPlaying != playing) {
            playing = nowPlaying
            updatePlayButton()
            if (playing) scheduleHide() else setChromeVisible(true)
        }
        if (audioStarted) audio.setPlaying(playing)
        updateRecordIcon()

        currentSpeed = state.optDouble("speed", 1.0)
        speedButton.text = formatSpeed(currentSpeed)

        val map = state.optString("map")
        subtitle.text = map
        subtitle.visibility = if (map.isBlank()) View.GONE else View.VISIBLE

        val players = state.optJSONArray("players") ?: JSONArray()
        currentPlayers = buildList {
            for (i in 0 until players.length()) {
                val player = players.optJSONObject(i) ?: continue
                add(
                    PlayerRow(
                        slot = player.optInt("slot"),
                        name = player.optString("name"),
                        steamId = player.optString("steam_id").toLongOrNull() ?: 0L,
                        team = player.optInt("team"),
                        classId = player.optInt("class"),
                        health = player.optInt("health"),
                        maxHealth = player.optInt("max_health"),
                        alive = player.optBoolean("alive"),
                        charge = player.optInt("charge"),
                        weapon = player.optString("weapon"),
                        screenX = player.optDouble("screen_x", 0.0).toFloat(),
                        screenY = player.optDouble("screen_y", 0.0).toFloat(),
                        onScreen = player.optBoolean("on_screen"),
                        distance = player.optDouble("distance", 0.0).toFloat(),
                    )
                )
            }
        }
        val eye = state.optInt("eye_slot", -1)
        eyeSlot = eye
        if (eye >= 0) {
            currentPlayers.firstOrNull { it.slot == eye }?.let { selectedSteamId = it.steamId }
        }
        updateEspLabels()
        updateFeeds(state)
        updateHud()

        val renderError = state.optString("render_error")
        if (renderError.isNotBlank() && renderError != "null") {
            error.visibility = View.VISIBLE
            error.text = renderError
        } else if (error.visibility == View.VISIBLE && error.tag != "fatal") {
            error.visibility = View.GONE
        }
    }

    // ---------------------------------------------------------------- sheets

    private fun showSheet(
        titleRes: Int,
        subtitle: String? = null,
        build: (LinearLayout, BottomSheetDialog) -> Unit,
    ): BottomSheetDialog {
        ui.removeCallbacks(hideChrome)
        val dialog = BottomSheetDialog(this)
        val content = layoutInflater.inflate(R.layout.sheet_container, null)
        content.findViewById<TextView>(R.id.sheetTitle).setText(titleRes)
        val subtitleView = content.findViewById<TextView>(R.id.sheetSubtitle)
        if (subtitle.isNullOrBlank()) {
            subtitleView.visibility = View.GONE
        } else {
            subtitleView.text = subtitle
            subtitleView.visibility = View.VISIBLE
        }
        build(content.findViewById(R.id.sheetContent), dialog)
        dialog.setContentView(content)
        dialog.setOnShowListener {
            sheetOpen = true
            updateOverlays()
            dialog.window?.apply {
                setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
                WindowCompat.setDecorFitsSystemWindows(this, false)
                WindowInsetsControllerCompat(this, decorView).apply {
                    systemBarsBehavior =
                        WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                    hide(WindowInsetsCompat.Type.systemBars())
                }
            }
            val sheet = dialog.findViewById<View>(
                com.google.android.material.R.id.design_bottom_sheet,
            )
            sheet?.setBackgroundColor(Color.TRANSPARENT)
            // Open fully instead of at the peek height: the lists are short and
            // having to drag every sheet up was the main complaint about them.
            // The state change is posted because the first layout pass has not
            // happened yet inside onShow, and without it the sheet stays at peek.
            sheet?.let { view ->
                val behavior = com.google.android.material.bottomsheet.BottomSheetBehavior.from(view)
                behavior.isFitToContents = true
                behavior.skipCollapsed = true
                behavior.state = com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED
                view.post {
                    behavior.state = com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED
                }
            }
        }
        dialog.setOnDismissListener {
            sheetOpen = false
            updateOverlays()
            scheduleHide()
        }
        dialog.show()
        return dialog
    }

    private fun addRow(
        content: LinearLayout,
        title: String,
        detail: String?,
        checked: Boolean,
        onLongClick: (() -> Unit)? = null,
        action: (() -> Unit)? = null,
        onClick: (() -> Unit)? = null,
    ) {
        val row = layoutInflater.inflate(R.layout.sheet_row, content, false)
        row.findViewById<TextView>(R.id.rowTitle).text = title
        val detailView = row.findViewById<TextView>(R.id.rowDetail)
        if (detail.isNullOrEmpty()) {
            detailView.visibility = View.GONE
        } else {
            detailView.text = detail
            detailView.visibility = View.VISIBLE
        }
        row.findViewById<ImageView>(R.id.rowCheck).visibility =
            if (checked) View.VISIBLE else View.GONE
        val actionView = row.findViewById<ImageButton>(R.id.rowAction)
        if (action != null) {
            actionView.visibility = View.VISIBLE
            actionView.setOnClickListener { action() }
        } else {
            actionView.visibility = View.GONE
        }
        if (onLongClick != null) {
            row.isLongClickable = true
            row.setOnLongClickListener {
                onLongClick()
                true
            }
        }
        if (onClick != null) {
            row.isClickable = true
            row.isFocusable = true
            row.setOnClickListener { onClick() }
        }
        content.addView(row)
    }

    private fun sheetButton(text: String, onClick: () -> Unit): MaterialButton =
        MaterialButton(
            this,
            null,
            com.google.android.material.R.attr.materialButtonOutlinedStyle,
        ).apply {
            this.text = text
            minWidth = 0
            setOnClickListener { onClick() }
        }

    private fun showSpeedSheet() {
        val current = SPEEDS.indexOfFirst { Math.abs(it - currentSpeed) < 0.01 }
        showSheet(R.string.player_speed_title) { content, dialog ->
            SPEEDS.forEachIndexed { index, value ->
                addRow(
                    content,
                    formatSpeed(value),
                    null,
                    index == current,
                ) {
                    surface.queueEvent { PlayerBridge.nativeSetSpeed(index) }
                    currentSpeed = value
                    speedButton.text = formatSpeed(value)
                    setChromeVisible(true)
                    dialog.dismiss()
                }
            }
        }
    }

    private fun showCameraSheet() {
        val options = listOf(
            "first" to R.string.player_first_person,
            "third" to R.string.player_third_person,
            "free" to R.string.player_free_camera,
        )
        showSheet(R.string.player_camera_title) { content, dialog ->
            options.forEach { (mode, labelRes) ->
                addRow(
                    content,
                    getString(labelRes),
                    if (mode == "free") getString(R.string.player_freecam_hint) else null,
                    mode == cameraMode,
                ) {
                    applyCamera(mode)
                    dialog.dismiss()
                }
            }
        }
    }

    private fun applyCamera(mode: String) {
        if (reviewActive) cancelReview()
        cameraMode = mode
        surface.queueEvent {
            PlayerBridge.nativeSetCamera(mode, if (mode == "free") 0L else selectedSteamId)
        }
        val free = mode == "free"
        joystick.visibility = if (free) View.VISIBLE else View.GONE
        flyButtons.visibility = if (free) View.VISIBLE else View.GONE
        updateCrosshair()
        updateHud()
        if (!free) {
            flyForward = 0f
            flySide = 0f
            flyUpAxis = 0f
            joystick.reset()
        } else {
            flyForward = 0f
            flySide = 0f
        }
        setChromeVisible(true)
    }

    private fun showPlayersSheet() {
        showSheet(R.string.player_players_title) { content, dialog ->
            if (currentPlayers.isEmpty()) {
                addRow(content, getString(R.string.player_no_players), null, false)
                return@showSheet
            }
            currentPlayers
                .sortedWith(compareByDescending<PlayerRow> { it.alive }.thenBy { it.slot })
                .forEach { player ->
                    val team = when (player.team) {
                        2 -> getString(R.string.team_red)
                        3 -> getString(R.string.team_blue)
                        else -> getString(R.string.team_spectator)
                    }
                    val health = if (player.alive) {
                        getString(R.string.player_hp, player.health)
                    } else {
                        getString(R.string.player_dead)
                    }
                    val detail = "$team · ${className(player.classId)} · $health · ${player.steamId}"
                    addRow(
                        content,
                        player.name.ifBlank { "#${player.slot}" },
                        detail,
                        player.steamId == selectedSteamId && cameraMode != "free",
                        onLongClick = { copySteamId(player.steamId) },
                        action = { openProfile(player.steamId) },
                    ) {
                        selectedSteamId = player.steamId
                        applyCamera(if (cameraMode == "third") "third" else "first")
                        dialog.dismiss()
                    }
                }
        }
    }

    private fun showDetectionsSheet() {
        showSheet(R.string.player_detections_title) { content, dialog ->
            if (markers.isEmpty()) {
                val hint = TextView(this).apply {
                    text = getString(R.string.player_analyse_hint)
                    setTextColor(
                        androidx.core.content.ContextCompat.getColor(
                            this@PlayerActivity,
                            R.color.player_on_panel_secondary,
                        )
                    )
                    textSize = 13f
                    setPadding(dp(20), dp(6), dp(20), dp(14))
                }
                content.addView(hint)
                val analyse = sheetButton(getString(R.string.player_analyse)) {
                    dialog.dismiss()
                    analyseDemo()
                }
                content.addView(analyse, rowParams(bottom = 10))
                val close = sheetButton(getString(R.string.player_close)) { dialog.dismiss() }
                content.addView(close, rowParams(bottom = 4))
                return@showSheet
            }
            addRow(
                content,
                getString(R.string.review_detections, markers.size),
                getString(R.string.review_detections_hint),
                false,
            ) {
                dialog.dismiss()
                startReview()
            }
            markers.sortedBy { it.tick }.forEachIndexed { index, marker ->
                val tickLabel = format(marker.tick.toDouble())
                val nick = markerNick(marker)
                val check = marker.check
                    .let { if (nick.isNotEmpty() && it.startsWith(nick, ignoreCase = true)) it.substring(nick.length) else it }
                    .trimStart(':', ' ', '·')
                    .ifBlank { "?" }
                val title = "#${index + 1}  ·  $tickLabel  ·  $check"
                val detail = "$nick  ·  tick ${marker.tick}"
                addRow(content, title, detail, false) {
                    jumpToMarker(marker)
                    dialog.dismiss()
                }
            }
        }
    }

    private fun rowParams(bottom: Int): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            dp(46),
        ).apply {
            setMargins(dp(20), 0, dp(20), dp(bottom))
        }

    /** The player name for a detection: live roster first, then the marker label. */
    /** SteamID of a marker, falling back to the player's nick when it is 0. */
    private fun markerSteamId(marker: DetectionMarker): Long {
        if (marker.steamId != 0L) return marker.steamId
        val nick = markerNick(marker)
        return currentPlayers.firstOrNull { it.name.equals(nick, ignoreCase = true) }?.steamId
            ?: 0L
    }

    private fun markerNick(marker: DetectionMarker): String {
        currentPlayers.firstOrNull { it.steamId == marker.steamId && it.name.isNotBlank() }
            ?.let { return it.name }
        val raw = marker.label.trim()
        // The analyzer stores markers as "<nick>: <check>".
        val prefix = raw.substringBefore(": ")
        return if (prefix.isNotEmpty() && prefix != raw) prefix else raw.ifBlank { "SteamID ${marker.steamId}" }
    }

    /** Plays every detection in turn: a few seconds of slow motion each. */
    private fun startReview() {
        if (markers.isEmpty()) return
        reviewMarkers = markers.sortedBy { it.tick }
        reviewActive = true
        reviewIndex = -1
        speedBeforeReview = currentSpeed
        setChromeVisible(false, autoHide = false)
        nextReview()
    }

    private fun nextReview() {
        if (!reviewActive) return
        reviewIndex++
        if (reviewIndex >= reviewMarkers.size) {
            cancelReview()
            reviewBanner.text = getString(R.string.review_done)
            reviewBanner.visibility = View.VISIBLE
            ui.removeCallbacks(hideReviewBanner)
            ui.postDelayed(hideReviewBanner, 3000)
            return
        }
        val marker = reviewMarkers[reviewIndex]
        val steamId = markerSteamId(marker)
        selectedSteamId = steamId
        cameraMode = "first"
        joystick.visibility = View.GONE
        flyButtons.visibility = View.GONE
        flyForward = 0f
        flySide = 0f
        flyUpAxis = 0f
        val interval = tickInterval.coerceAtLeast(0.001f)
        val lead = (4.0f / interval).toInt()
        val tail = (2.0f / interval).toInt()
        val start = (marker.tick - lead).coerceAtLeast(firstTick)
        reviewEndTick = (marker.tick + tail).coerceAtMost(lastTick)
        surface.queueEvent {
            PlayerBridge.nativeSetTick(start.toDouble())
            PlayerBridge.nativeSetPlaying(true)
            PlayerBridge.nativeSetCamera("first", steamId)
            PlayerBridge.nativeSetSpeed(REVIEW_SPEED_INDEX)
        }
        playing = true
        currentSpeed = SPEEDS[REVIEW_SPEED_INDEX]
        speedButton.text = formatSpeed(currentSpeed)
        updatePlayButton()
        reviewBanner.text = getString(
            R.string.review_banner,
            reviewIndex + 1,
            reviewMarkers.size,
            marker.check.ifBlank { "?" },
            markerNick(marker),
        )
        reviewBanner.visibility = View.VISIBLE
    }

    private fun cancelReview() {
        if (!reviewActive) return
        reviewActive = false
        val index = SPEEDS.indexOfFirst { Math.abs(it - speedBeforeReview) < 0.01 }.takeIf { it >= 0 } ?: 2
        surface.queueEvent { PlayerBridge.nativeSetSpeed(index) }
        currentSpeed = SPEEDS[index]
        speedButton.text = formatSpeed(currentSpeed)
        reviewBanner.visibility = View.GONE
        setChromeVisible(true, autoHide = false)
    }

    private fun jumpToMarker(marker: DetectionMarker) {
        if (reviewActive) cancelReview()
        val steamId = markerSteamId(marker)
        selectedSteamId = steamId
        cameraMode = "first"
        joystick.visibility = View.GONE
        flyButtons.visibility = View.GONE
        flyForward = 0f
        flySide = 0f
        flyUpAxis = 0f
        val lead = (3.0f / tickInterval.coerceAtLeast(0.001f)).toInt()
        val tick = (marker.tick - lead).coerceAtLeast(firstTick)
        surface.queueEvent {
            PlayerBridge.nativeSetTick(tick.toDouble())
            PlayerBridge.nativeSetPlaying(false)
            PlayerBridge.nativeSetCamera("first", steamId)
        }
        playing = false
        updatePlayButton()
        banner.text = getString(R.string.player_banner, marker.check, markerNick(marker))
        banner.visibility = View.VISIBLE
        ui.removeCallbacks(hideBanner)
        ui.postDelayed(hideBanner, 4000)
    }

    /** Hands the already-copied demo back to the analysis screen. */
    private fun analyseDemo() {
        startActivity(
            Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                putExtra(MainActivity.EXTRA_ANALYSE_PATH, demo)
            }
        )
        finish()
    }

    // ------------------------------------------------------------------ data

    private fun format(ticks: Double): String {
        val seconds = (ticks * tickInterval).toInt().coerceAtLeast(0)
        return "%d:%02d".format(seconds / 60, seconds % 60)
    }

    private fun formatSpeed(value: Double): String {
        val text = if (value % 1.0 == 0.0) value.toInt().toString() else value.toString()
        return "${text}x"
    }

    private fun className(id: Int): String = when (id) {
        1 -> getString(R.string.class_scout)
        2 -> getString(R.string.class_sniper)
        3 -> getString(R.string.class_soldier)
        4 -> getString(R.string.class_demoman)
        5 -> getString(R.string.class_medic)
        6 -> getString(R.string.class_heavy)
        7 -> getString(R.string.class_pyro)
        8 -> getString(R.string.class_spy)
        9 -> getString(R.string.class_engineer)
        else -> "?"
    }

    private fun parseMarkers(raw: String): List<DetectionMarker> {
        val array = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
        return buildList {
            for (i in 0 until array.length()) {
                val marker = array.optJSONObject(i) ?: continue
                add(
                    DetectionMarker(
                        tick = marker.optInt("tick"),
                        label = marker.optString("label"),
                        steamId = marker.optString("steam_id").toLongOrNull()
                            ?: marker.optLong("steam_id"),
                        check = marker.optString("check"),
                    )
                )
            }
        }
    }

    private data class PlayerRow(
        val slot: Int,
        val name: String,
        val steamId: Long,
        val team: Int,
        val classId: Int,
        val health: Int,
        val maxHealth: Int,
        val alive: Boolean,
        val charge: Int,
        val weapon: String,
        val screenX: Float,
        val screenY: Float,
        val onScreen: Boolean,
        val distance: Float,
    )

    private data class DetectionMarker(
        val tick: Int,
        val label: String,
        val steamId: Long,
        val check: String,
    )

    companion object {
        private const val CHROME_HIDE_MS = 4000L
        private const val REVIEW_SPEED_INDEX = 1
        private val SPEEDS = listOf(0.25, 0.5, 1.0, 2.0, 4.0, 8.0)
        private val FLY_SPEEDS = listOf(0.25f, 0.5f, 1f, 2f, 4f)
    }
}
