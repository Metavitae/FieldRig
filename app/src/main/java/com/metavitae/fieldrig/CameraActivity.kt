package com.metavitae.fieldrig

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.location.GnssStatus
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Size
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.poselandmarker.PoseLandmarker
import com.google.mediapipe.tasks.vision.poselandmarker.PoseLandmarkerResult
import java.util.ArrayDeque
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2

/**
 * Camera experiments, in the Lurcher look. Three ways to look:
 *  LIVE   – the body finder runs on every picture (as in v0.1).
 *  SHOT   – nothing runs until SHOOT; then a burst of 3, 8 or 15 pictures is checked and thrown away at once.
 *  MARKER – the bright worn marker.
 * Pictures are only looked at, never saved or sent.
 */
class CameraActivity : ComponentActivity(), SensorEventListener {
    enum class Mode { LIVE, SHOT, MARKER }

    private lateinit var preview: PreviewView
    private lateinit var overlay: Overlay
    private lateinit var compass: CompassTape
    private lateinit var telem: TextView
    private lateinit var partsRow: LinearLayout
    private lateinit var readDist: TextView
    private lateinit var readFour: TextView
    private lateinit var readZone: TextView
    private lateinit var readPx: TextView
    private lateinit var zoomNum: TextView
    private lateinit var ring: Ring
    private lateinit var bigBtn: Button
    private lateinit var info: TextView
    private lateinit var modeChips: List<Button>
    private lateinit var burstChips: List<Button>
    private lateinit var settings: LinearLayout
    private lateinit var planPanel: LinearLayout
    private lateinit var testPanel: LinearLayout
    private lateinit var testCode: TextView
    private lateinit var testWords: TextView
    private lateinit var testBar: View
    private lateinit var testResult: TextView
    private lateinit var lightRow: LinearLayout
    private lateinit var goBtn: Button
    private lateinit var voice: Voice
    private lateinit var flash: View

    private val ui = Handler(Looper.getMainLooper())
    private val exec = Executors.newSingleThreadExecutor()
    private var camera: Camera? = null
    @Volatile private var landmarker: PoseLandmarker? = null
    @Volatile private var busy = false
    @Volatile private var delegateNote = "?"

    @Volatile private var mode = Mode.LIVE
    private val models = listOf("full" to "pose_landmarker_full.task", "lite" to "pose_landmarker_lite.task")
    private var model = 0
    @Volatile private var heightM = 1.70f
    @Volatile private var colour = Geometry.COLOURS[0]
    private var light = "Sun"
    private var burstSize = 8
    private var weapon = ShotJudge.WEAPONS[0]

    @Volatile private var zoom = 1f
    @Volatile private var focalBasePx = 0f
    @Volatile private var picW = 480
    @Volatile private var picH = 640
    @Volatile private var lastBody: BodyRead? = null
    @Volatile private var lastPose: List<P>? = null
    @Volatile private var lastZone: ZoneRead? = null
    @Volatile private var lastMarker: MarkerRead? = null
    @Volatile private var headingDeg = 0f
    @Volatile private var tiltDeg = 0f
    @Volatile private var yawRate = 0f
    @Volatile private var sats = 0
    @Volatile private var satsUsed = 0
    private val bodyHits = ArrayDeque<Pair<Long, Boolean>>()
    private val markerHits = ArrayDeque<Pair<Long, Boolean>>()
    private val frameTimes = ArrayDeque<Long>()
    private var lastTs = 0L

    // ---------- burst at SHOOT ----------
    private class Burst(val n: Int, val t0: Long, val askId: String?, val trigYaw: Float = 0f) {
        val frames = mutableListOf<Triple<Long, List<P>?, Float>>() // time, pose, yaw integrated so far (rad)
        var yaw = 0f; var lastGyro = 0L
        var reply: MotionReport? = null; var replyMs = -1L
    }
    @Volatile private var burst: Burst? = null
    @Volatile private var burstLeft = 0
    private var shotNo = 0
    private var onBurstDone: ((BurstResult) -> Unit)? = null

    data class BurstResult(val no: Int, val n: Int, val found: Int, val best: BodyRead?, val zone: String, val zoneBest: ZoneRead?,
                           val offX: Float, val offY: Float, val camSpeed: Float, val rawPx: Float, val yawPx: Float, val ms: Long,
                           var reply: MotionReport?, var replyMs: Long, val stab: Map<String, Float> = emptyMap(),
                           val trigPose: List<P>? = null, val trigYaw: Float = 0f, val camSigned: Float? = null, var verdict: ShotJudge.Verdict? = null)
    private var lastShot: BurstResult? = null

    // ---------- base phone (solo run): stays on a stand, does what the pocket phone asks ----------
    private var base = false
    private lateinit var topBar: View
    private lateinit var bottomBar: View
    private lateinit var baseBanner: TextView
    private val baseCmd: (String, List<String>) -> Unit = { kind, f -> if (base && kind == "X" && f.size >= 6) handleCmd(f[1], f[5], f.drop(6)) }

    // ---------- self-test ----------
    private enum class Plan { D, Z, M, B }
    private var plan: Plan? = null
    private var testIdx = 0
    private var testRun = 0
    @Volatile private var sample: TestPlan.CamSample? = null
    private val testDone = mutableListOf<String>()
    private val dDone = mutableListOf<Pair<TestPlan.CamStep, TestPlan.CamSample>>()
    private var batStart = -1; private var batT0 = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        voice = Voice(this)
        base = intent.getBooleanExtra("base", false)
        buildUi()
        if (base) enterBase()
        loadModel()
        startCamera()
        startGnss()
        ui.post(ticker)
    }

    private fun dp(v: Int) = Hud.dpi(this, v)

    // ================= UI =================

    private fun buildUi() {
        val root = FrameLayout(this).apply { setBackgroundColor(Hud.VOID) }
        preview = PreviewView(this).apply { implementationMode = PreviewView.ImplementationMode.COMPATIBLE; scaleType = PreviewView.ScaleType.FIT_CENTER }
        root.addView(preview, FrameLayout.LayoutParams(-1, -1))
        overlay = Overlay(this); root.addView(overlay, FrameLayout.LayoutParams(-1, -1))

        // top: compass + telemetry + mode chips
        val top = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(10), dp(6), dp(10), 0) }
        compass = CompassTape(this); top.addView(compass, LinearLayout.LayoutParams(-1, dp(44)))
        telem = Hud.num(this, "", 14f, Hud.INK).apply { setLineSpacing(0f, 1.3f) }
        modeChips = Mode.values().map { m -> Hud.chip(this, when (m) { Mode.LIVE -> "LIVE"; Mode.SHOT -> "AT SHOOT"; Mode.MARKER -> "MARKER" }, m == mode) { setMode(m) } }
        top.addView(Hud.row(this, *modeChips.toTypedArray(), gap = 6), Hud.lp(c = this, top = 6))
        partsRow = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(top, FrameLayout.LayoutParams(-1, -2, Gravity.TOP)); topBar = top

        // cinematic layer over the picture (under the controls)
        root.addView(FxLayer(this), FrameLayout.LayoutParams(-1, -1))
        flash = View(this).apply { setBackgroundColor(0xFFFFC870.toInt()); alpha = 0f }
        root.addView(flash, FrameLayout.LayoutParams(-1, -1))

        // left: hub stack (depth swap) · AIM / BODY / NET / CLEAR
        fun hub() = Hud.panel(this, pad = 10)
        val aim = hub()
        aim.addView(Hud.lab(this, "Distance")); readDist = Hud.num(this, "–", 30f, Hud.ACT); aim.addView(readDist)
        aim.addView(Hud.lab(this, "Under the sight").apply { setPadding(0, dp(6), 0, 0) }); readZone = Hud.num(this, "–", 18f, Hud.INK); aim.addView(readZone)
        aim.addView(Hud.lab(this, "Head · heart px").apply { setPadding(0, dp(6), 0, 0) }); readPx = Hud.num(this, "–", 16f); aim.addView(readPx)
        val body = hub()
        body.addView(Hud.lab(this, "All four seen")); readFour = Hud.num(this, "0%", 26f); body.addView(readFour)
        body.addView(partsRow, Hud.lp(c = this, top = 6))
        val net = hub()
        net.addView(Hud.lab(this, "Satellites · net · cell")); net.addView(telem, Hud.lp(c = this, top = 4))
        val stack = DepthStack(this, listOf(aim, body, net), listOf("AIM", "BODY", "NET"))
        root.addView(stack, FrameLayout.LayoutParams(dp(206), -2, Gravity.START or Gravity.TOP).apply { setMargins(dp(10), dp(124), 0, 0) })

        // right: zoom rail
        val zr = Hud.panel(this, pad = 6).apply { gravity = Gravity.CENTER_HORIZONTAL }
        zr.addView(Hud.ghost(this, "+") { zoomStep(+1) }.apply { textSize = 22f }, LinearLayout.LayoutParams(dp(52), dp(52)))
        zoomNum = Hud.num(this, "1.0×", 15f).apply { gravity = Gravity.CENTER }; zr.addView(zoomNum, Hud.lp(c = this, top = 4))
        zr.addView(Hud.ghost(this, "−") { zoomStep(-1) }.apply { textSize = 22f }, LinearLayout.LayoutParams(dp(52), dp(52)).apply { topMargin = dp(4) })
        zr.addView(Hud.ghost(this, "MAX") { camera?.cameraInfo?.zoomState?.value?.let { camera?.cameraControl?.setZoomRatio(it.maxZoomRatio) } }.apply { textSize = 11f; letterSpacing = 0f; setPadding(0, 0, 0, 0); minWidth = 0; minimumWidth = 0 }, LinearLayout.LayoutParams(dp(52), dp(44)).apply { topMargin = dp(6) })
        zr.addView(Hud.ghost(this, "1×") { camera?.cameraControl?.setZoomRatio(1f) }.apply { textSize = 12f; letterSpacing = 0f; setPadding(0, 0, 0, 0); minWidth = 0; minimumWidth = 0 }, LinearLayout.LayoutParams(dp(52), dp(44)).apply { topMargin = dp(4) })
        root.addView(zr, FrameLayout.LayoutParams(-2, -2, Gravity.END or Gravity.TOP).apply { setMargins(0, dp(140), dp(10), 0) })

        // bottom: info line, settings, plan picker, fire cluster
        val bottom = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(10), 0, dp(10), dp(14)) }
        info = Hud.text(this, "", 13f, Hud.DIM); bottom.addView(info)
        settings = buildSettings().apply { visibility = View.GONE }; bottom.addView(settings, Hud.lp(c = this, top = 6))
        planPanel = buildPlans().apply { visibility = View.GONE }; bottom.addView(planPanel, Hud.lp(c = this, top = 6))
        testPanel = buildTestPanel().apply { visibility = View.GONE }; bottom.addView(testPanel, Hud.lp(c = this, top = 6))

        val fire = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.BOTTOM }
        val leftCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        burstChips = listOf(3, 8, 15).map { n -> Hud.chip(this, "$n", n == burstSize) { burstSize = n; burstChips.forEachIndexed { i, b -> Hud.setOn(b, listOf(3, 8, 15)[i] == n) } } }
        val burstRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        burstRow.addView(Hud.lab(this, "Burst"), LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(8) })
        burstChips.forEach { burstRow.addView(it, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(4) }) }
        leftCol.addView(burstRow)
        leftCol.addView(Hud.row(this,
            Hud.ghost(this, "TEST") { togglePanel(planPanel) },
            Hud.ghost(this, "SET") { togglePanel(settings) }, gap = 6), Hud.lp(c = this, top = 6))
        fire.addView(leftCol, LinearLayout.LayoutParams(0, -2, 1f))
        val fw = FrameLayout(this)
        ring = Ring(this).apply { progress = 1f }
        fw.addView(ring, FrameLayout.LayoutParams(dp(132), dp(132)))
        bigBtn = Button(this).apply {
            isAllCaps = false; textSize = 20f; letterSpacing = 0.12f; typeface = Hud.labelBold(this@CameraActivity); setTextColor(Hud.ACT_DARK)
            background = android.graphics.drawable.GradientDrawable().apply { shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(Hud.ACT); setStroke(dp(2), 0xFFFFE3A6.toInt()) }
            stateListAnimator = null; setOnClickListener { bigPress() }
        }
        Motion2.pulse(bigBtn); Motion2.press(bigBtn)
        fw.addView(bigBtn, FrameLayout.LayoutParams(dp(108), dp(108), Gravity.CENTER))
        fire.addView(fw, LinearLayout.LayoutParams(dp(132), dp(132)).apply { leftMargin = dp(10) })
        bottom.addView(fire, Hud.lp(c = this, top = 8))
        root.addView(bottom, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM)); bottomBar = bottom
        baseBanner = Hud.text(this, "", 22f, Hud.INK, true).apply { gravity = Gravity.CENTER; background = Hud.Glass(this@CameraActivity); setPadding(dp(14), dp(14), dp(14), dp(14)); visibility = View.GONE }
        root.addView(baseBanner, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply { setMargins(dp(12), 0, dp(12), dp(24)) })
        val help = Hud.ghost(this, "?") { Help.show(this, Help.CAMERA) }.apply { textSize = 18f }
        root.addView(help, FrameLayout.LayoutParams(dp(48), dp(48), Gravity.TOP or Gravity.END).apply { setMargins(0, dp(4), dp(6), 0) })
        setContentView(root)
        setMode(Mode.LIVE)
    }

    private fun togglePanel(p: View) {
        val show = p.visibility != View.VISIBLE
        settings.visibility = View.GONE; planPanel.visibility = View.GONE
        if (show && testPanel.visibility != View.VISIBLE) p.visibility = View.VISIBLE
    }

    private fun buildSettings(): LinearLayout {
        val p = Hud.panel(this)
        p.addView(Hud.lab(this, "Marker colour"))
        val cols = Geometry.COLOURS.map { c -> Hud.chip(this, c.name, c == colour) { colour = c } }
        cols.forEachIndexed { i, b -> b.setOnClickListener { colour = Geometry.COLOURS[i]; cols.forEachIndexed { j, o -> Hud.setOn(o, j == i) } } }
        p.addView(Hud.row(this, *cols.toTypedArray(), gap = 4), Hud.lp(c = this, top = 4))
        val hText = Hud.num(this, "1.70 m", 18f).apply { gravity = Gravity.CENTER }
        p.addView(Hud.lab(this, "Helper height").apply { setPadding(0, dp(8), 0, 0) })
        p.addView(Hud.row(this, Hud.ghost(this, "−") { heightM = (heightM - 0.05f).coerceAtLeast(1.2f); hText.text = "%.2f m".format(Locale.US, heightM) }, hText,
            Hud.ghost(this, "+") { heightM = (heightM + 0.05f).coerceAtMost(2.1f); hText.text = "%.2f m".format(Locale.US, heightM) }), Hud.lp(c = this, top = 4))
        p.addView(Hud.lab(this, "Weapon (for the shot judge)").apply { setPadding(0, dp(8), 0, 0) })
        val wb = ShotJudge.WEAPONS.mapIndexed { i, w -> Hud.chip(this, w.name.replace("Flintlock ", "").replace("Scoped rifle", "Scoped").uppercase(), i == 0) {}.apply { textSize = 11f } }
        wb.forEachIndexed { i, b -> b.setOnClickListener { weapon = ShotJudge.WEAPONS[i]; wb.forEachIndexed { j, o -> Hud.setOn(o, j == i) }; if (mode == Mode.SHOT) bigBtn.text = verb() } }
        p.addView(Hud.row(this, wb[0], wb[1], wb[2], gap = 4), Hud.lp(c = this, top = 4)); p.addView(Hud.row(this, wb[3], wb[4], wb[5], gap = 4), Hud.lp(c = this, top = 4))
        p.addView(Hud.lab(this, "Pose model").apply { setPadding(0, dp(8), 0, 0) })
        val mb = models.mapIndexed { i, m -> Hud.chip(this, m.first.uppercase(), i == model) {} }
        mb.forEachIndexed { i, b -> b.setOnClickListener { if (model != i) { model = i; loadModel() }; mb.forEachIndexed { j, o -> Hud.setOn(o, j == i) } } }
        p.addView(Hud.row(this, *mb.toTypedArray(), gap = 4), Hud.lp(c = this, top = 4))
        return p
    }

    private fun buildPlans(): LinearLayout {
        val p = Hud.panel(this)
        p.addView(Hud.lab(this, TestPlan.t("Pick a test · the phone talks you through it", "Elige una prueba · el teléfono te guía")))
        fun item(code: String, title: String, sub: String, go: () -> Unit) = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; background = Hud.Glass(this@CameraActivity, Hud.LINE_DIM, 0x1A5CE1E6, 7f); setPadding(dp(10), dp(8), dp(10), dp(8))
            isClickable = true; setOnClickListener { go() }
            addView(Hud.text(this@CameraActivity, "$code · $title", 16f, Hud.INK, true)); addView(Hud.text(this@CameraActivity, sub, 12f, Hud.DIM))
        }
        p.addView(item("D", TestPlan.t("Distances", "Distancias"), TestPlan.t("5–50 m, 1× and full zoom · 30 tries · body + marker + distance", "5–50 m, 1× y zoom máximo · 30 intentos")) { startPlan(Plan.D) }, Hud.lp(c = this, top = 6))
        p.addView(item("Z", TestPlan.t("Hit zones", "Zonas de impacto"), TestPlan.t("aim at head, neck, heart, shoulder, lower chest at 10/20/30 m · 30 shots", "apunta a cabeza, cuello, corazón, hombro, pecho bajo · 30 disparos")) { startPlan(Plan.Z) }, Hud.lp(c = this, top = 6))
        p.addView(item("M", TestPlan.t("Movement", "Movimiento"), TestPlan.t("helper still / walks / jogs, phone in hand or pocket · 18 runs · link on", "ayudante quieto / camina / trota · 18 corridas · enlace activo")) { startPlan(Plan.M) }, Hud.lp(c = this, top = 6))
        p.addView(item("B", TestPlan.t("Battery", "Batería"), TestPlan.t("10 min live, then 10 min shooting every 20 s", "10 min en vivo, luego 10 min disparando cada 20 s")) { startPlan(Plan.B) }, Hud.lp(c = this, top = 6))
        return p
    }

    private fun buildTestPanel(): LinearLayout {
        val p = Hud.panel(this, pad = 12)
        testCode = Hud.lab(this, "", Hud.ACT); p.addView(testCode)
        val track = FrameLayout(this).apply { background = android.graphics.drawable.ColorDrawable(0xFF16343A.toInt()) }
        testBar = View(this).apply { setBackgroundColor(Hud.ACT) }
        track.addView(testBar, FrameLayout.LayoutParams(0, -1))
        p.addView(track, LinearLayout.LayoutParams(-1, dp(4)).apply { topMargin = dp(6) })
        testWords = Hud.text(this, "", 21f, Hud.INK, true); p.addView(testWords, Hud.lp(c = this, top = 8))
        lightRow = Hud.row(this,
            Hud.act(this, TestPlan.t("Sun", "Sol")) { lightPicked("Sun") },
            Hud.act(this, TestPlan.t("Shade", "Sombra")) { lightPicked("Shade") },
            Hud.act(this, TestPlan.t("Indoors", "Interior")) { lightPicked("Indoors") }, gap = 6)
        p.addView(lightRow, Hud.lp(c = this, top = 8))
        goBtn = Hud.act(this, TestPlan.t("Helper ready · go", "Ayudante listo · ya")) { goPressed() }
        p.addView(goBtn, Hud.lp(c = this, top = 8))
        testResult = Hud.num(this, "", 13f, Hud.ACT); p.addView(testResult, Hud.lp(c = this, top = 8))
        p.addView(Hud.row(this, Hud.ghost(this, TestPlan.t("Skip", "Saltar")) { skipStep() }, Hud.ghost(this, TestPlan.t("Stop test", "Parar prueba")) { stopTest() }, gap = 6), Hud.lp(c = this, top = 8))
        return p
    }

    private fun setMode(m: Mode) {
        mode = m
        modeChips.forEachIndexed { i, b -> Hud.setOn(b, Mode.values()[i] == m) }
        lastPose = null; lastBody = null; lastZone = null
        bigBtn.text = if (m == Mode.SHOT) verb() else "LOG"
        overlay.invalidate()
    }

    private fun verb() = if (weapon.id == "crossbow" || weapon.id == "longbow") "LOOSE" else "FIRE"

    private fun zoomStep(dir: Int) {
        val z = camera?.cameraInfo?.zoomState?.value ?: return
        val steps = listOf(1f, 1.5f, 2f, 3f, 4f, 6f, 8f, 10f, 15f, 20f, 30f).filter { it <= z.maxZoomRatio + 0.01f }
        val next = if (dir > 0) steps.firstOrNull { it > z.zoomRatio + 0.05f } ?: z.maxZoomRatio else steps.lastOrNull { it < z.zoomRatio - 0.05f } ?: z.minZoomRatio
        camera?.cameraControl?.setZoomRatio(next)
    }

    // ================= camera + pose =================

    private fun startCamera() {
        val fut = ProcessCameraProvider.getInstance(this)
        fut.addListener({
            val provider = fut.get(); provider.unbindAll()
            val sel = ResolutionSelector.Builder().setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                .setResolutionStrategy(ResolutionStrategy(Size(640, 480), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER)).build()
            val pv = Preview.Builder().setResolutionSelector(ResolutionSelector.Builder().setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY).build()).build()
                .also { it.setSurfaceProvider(preview.surfaceProvider) }
            val analysis = ImageAnalysis.Builder().setResolutionSelector(sel).setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888).build()
            analysis.setAnalyzer(exec) { proxy ->
                // At SHOOT mode nothing runs between shots: this is what saves battery.
                val want = when (mode) { Mode.SHOT -> burstLeft > 0; else -> true }
                if (!want || busy) { proxy.close(); return@setAnalyzer }
                val bmp = proxy.toBitmap(); val rot = proxy.imageInfo.rotationDegrees; proxy.close()
                val up = if (rot == 0) bmp else Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, Matrix().apply { postRotate(rot.toFloat()) }, false)
                analyse(up)
            }
            try {
                val cam = provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, pv, analysis)
                camera = cam; readFocal(cam)
                cam.cameraInfo.zoomState.observe(this) { z -> zoom = z.zoomRatio; zoomNum.text = "%.1f×".format(Locale.US, z.zoomRatio) }
            } catch (e: Exception) { info.text = "Camera problem: ${e.message}" }
        }, mainExecutor)
    }

    private fun readFocal(cam: Camera) {
        try {
            val id = Camera2CameraInfo.from(cam.cameraInfo).cameraId
            val ch = getSystemService(CameraManager::class.java).getCameraCharacteristics(id)
            val f = ch.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull() ?: return
            val sensor = ch.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE) ?: return
            focalBasePx = f / maxOf(sensor.width, sensor.height)
        } catch (_: Exception) {}
    }
    private fun focalPx() = focalBasePx * picH * zoom

    private fun loadModel() {
        val asset = models[model].second
        exec.execute {
            landmarker?.close(); landmarker = null
            fun build(d: Delegate) = PoseLandmarker.createFromOptions(this, PoseLandmarker.PoseLandmarkerOptions.builder()
                .setBaseOptions(BaseOptions.builder().setModelAssetPath(asset).setDelegate(d).build())
                .setNumPoses(1).setMinPoseDetectionConfidence(0.4f).setMinPosePresenceConfidence(0.4f).setMinTrackingConfidence(0.4f)
                .setRunningMode(RunningMode.LIVE_STREAM)
                .setResultListener { r, _ -> onPose(r) }
                .setErrorListener { e -> busy = false; runOnUiThread { info.text = "Pose model: ${e.message}" } }
                .build())
            landmarker = try { build(Delegate.GPU).also { delegateNote = "GPU" } } catch (e: Exception) {
                try { build(Delegate.CPU).also { delegateNote = "CPU" } } catch (e2: Exception) { runOnUiThread { info.text = "Pose model failed: ${e2.message}" }; null }
            }
        }
    }

    private fun analyse(up: Bitmap) {
        picW = up.width; picH = up.height
        val now = SystemClock.uptimeMillis()
        if (mode == Mode.MARKER || sample != null) {
            val w = 120; val h = (120f * up.height / up.width).toInt()
            val small = Bitmap.createScaledBitmap(up, w, h, true)
            val px = IntArray(w * h); small.getPixels(px, 0, w, 0, 0, w, h)
            val m = Geometry.findMarker(px, w, h, colour)
            lastMarker = m
            synchronized(markerHits) { markerHits.addLast(now to m.seen); trim(markerHits, now) }
            sample?.let { synchronized(it) { it.addMarker(m) } }
            if (mode == Mode.MARKER) { countFrame(now); overlay.postInvalidate(); return }
        }
        val lmk = landmarker ?: return
        busy = true
        val ts = maxOf(lastTs + 1, now); lastTs = ts
        try { lmk.detectAsync(BitmapImageBuilder(up).build(), ts) } catch (e: Exception) { busy = false }
    }

    private fun onPose(r: PoseLandmarkerResult) {
        busy = false
        val now = SystemClock.uptimeMillis(); countFrame(now)
        val pose = r.landmarks().firstOrNull()?.map { P(it.x(), it.y(), it.visibility().orElse(0f)) }?.let { Geometry.upright(it) }?.takeIf { it.size >= 33 }
        lastPose = pose
        lastBody = pose?.let { Geometry.read(it, picH, focalPx(), heightM) }
        lastZone = pose?.let { Zones.at(it, picW, picH) }
        synchronized(bodyHits) { bodyHits.addLast(now to (lastBody?.allFour == true)); trim(bodyHits, now) }
        sample?.let { synchronized(it) { it.addBody(lastBody) } }
        burst?.let { b ->
            if (burstLeft > 0) {
                synchronized(b) { b.frames += Triple(SystemClock.elapsedRealtime(), pose, b.yaw) }
                burstLeft--
                if (burstLeft == 0) ui.post { finishBurst(b) }
            }
        }
        overlay.postInvalidate()
    }

    private fun trim(q: ArrayDeque<Pair<Long, Boolean>>, now: Long) { while (q.isNotEmpty() && now - q.first.first > 1000) q.removeFirst() }
    private fun rate(q: ArrayDeque<Pair<Long, Boolean>>): Float = synchronized(q) { trim(q, SystemClock.uptimeMillis()); if (q.isEmpty()) 0f else q.count { it.second }.toFloat() / q.size }
    private fun countFrame(now: Long) = synchronized(frameTimes) { frameTimes.addLast(now); while (frameTimes.isNotEmpty() && now - frameTimes.first > 1000) frameTimes.removeFirst() }
    private fun fps() = synchronized(frameTimes) { frameTimes.size }

    // ================= SHOOT and the burst =================

    private fun bigPress() {
        if (mode == Mode.SHOT) shoot(fromTest = false) else logRow()
    }

    private fun shoot(fromTest: Boolean) {
        if (burst != null) return
        if (plan == Plan.Z && !fromTest && !zoneWaiting) return
        val ask = if (LinkHub.running) LinkHub.askMotion() else null
        val b = Burst(burstSize, SystemClock.elapsedRealtime(), ask, yawRate)
        b.lastGyro = SystemClock.elapsedRealtime()
        burst = b; burstLeft = burstSize
        SoundFx.shot(); voice.buzz(40)
        flash.alpha = 0.55f; flash.animate().alpha(0f).setDuration(260).start()
        val content = findViewById<View>(android.R.id.content)
        content.animate().translationY(-dp(9).toFloat()).setDuration(45).withEndAction { content.animate().translationY(0f).setDuration(220).setInterpolator(android.view.animation.OvershootInterpolator(2f)).start() }.start()
        ring.progress = 0f; ring.label = ""
        bigBtn.isEnabled = false
        // safety net: a burst that cannot fill (no frames) still ends
        ui.postDelayed({ if (burst === b) { burstLeft = 0; finishBurst(b) } }, 3000)
        if (plan == Plan.Z) zoneWaiting = false
    }

    private val motionListener: (String, List<String>) -> Unit = { kind, f ->
        val b = burst ?: pendingReply
        if (kind == "R" && b != null && f.getOrNull(1) == b.askId) {
            b.reply = MotionReport.decode(f.drop(5)); b.replyMs = SystemClock.elapsedRealtime() - b.t0
            lastShot?.let { if (it.no == shotNo) { it.reply = b.reply; it.replyMs = b.replyMs; showShot(it) } }
        }
    }
    private var pendingReply: Burst? = null

    private fun finishBurst(b: Burst) {
        if (burst !== b) return
        burst = null; bigBtn.isEnabled = true; ring.progress = 1f
        val frames = synchronized(b) { b.frames.toList() }
        val found = frames.filter { it.second != null }
        val reads = found.map { Geometry.read(it.second!!, picH, focalPx(), heightM) }
        val bestI = reads.indices.maxByOrNull { i -> listOf(reads[i].head, reads[i].torso, reads[i].arms, reads[i].legs).count { it } * 10 + (if (reads[i].distM > 0) 1 else 0) }
        val best = bestI?.let { reads[it] }
        val bestPose = bestI?.let { found[it].second }
        val zones = found.map { Zones.at(it.second!!, picW, picH).zone }
        val zBest = bestPose?.let { Zones.at(it, picW, picH) }
        fun centre(p: List<P>) = ((p[11].x + p[12].x + p[23].x + p[24].x) / 4f) to ((p[11].y + p[12].y + p[23].y + p[24].y) / 4f)
        var offX = 0f; var offY = 0f
        bestPose?.let { val (cx, cy) = centre(it); offX = (cx - 0.5f) * 100; offY = (0.5f - cy) * 100 }
        // movement across the screen, with the shooter's own turning taken out (sign to be checked in the field)
        var speed = -1f; var rawPx = 0f; var yawPx = 0f; var signed: Float? = null
        if (found.size >= 2 && best != null && best.distM > 0) {
            val a = found.first(); val z = found.last(); val dt = (z.first - a.first) / 1000f
            if (dt > 0.05f) {
                rawPx = (centre(z.second!!).first - centre(a.second!!).first) * picW
                yawPx = (z.third - a.third) * focalPx()
                val corrected = rawPx + yawPx
                speed = abs(corrected) / dt * best.distM / focalPx().coerceAtLeast(1f)
                signed = corrected / dt * best.distM / focalPx().coerceAtLeast(1f)
            }
        }
        shotNo++
        val res = BurstResult(shotNo, b.n, found.size, best, TestPlan.majority(zones), zBest, offX, offY, speed, rawPx, yawPx,
            SystemClock.elapsedRealtime() - b.t0, b.reply, b.replyMs, Zones.stability(found.map { it.second!! }, picW, picH),
            found.firstOrNull()?.second, b.trigYaw, signed)
        lastShot = res
        pendingReply = b
        showShot(res)
        // wait a moment for the target phone's answer, then write the row
        val ctx = currentStepContext()
        ui.postDelayed({
            // the judge: distance from the zoomed picture, steadiness, the target's movement, the weapon
            val d = res.best?.distM ?: -1f
            res.verdict = ShotJudge.judge(weapon, res.trigPose, d, res.trigYaw, res.camSigned, res.reply?.state, picW, picH, focalPx(), Math.random().toFloat())
            showShot(res)
            writeShot(res, ctx); pendingReply = null; onBurstDone?.invoke(res)
        }, if (b.askId != null) 1500 else 50)
    }

    private fun showShot(r: BurstResult) {
        val parts = r.best?.let { "head ${yn(it.head)} torso ${yn(it.torso)} arms ${yn(it.arms)} legs ${yn(it.legs)}" } ?: "no body found"
        val mv = r.reply?.let { "target phone: ${it.state} (${r.replyMs} ms)" } ?: if (LinkHub.running) "target phone: waiting…" else "link off: no movement report"
        val v = r.verdict
        val head = if (v == null) "" else (if (v.hit) "✓ ${weapon.name.uppercase()}: HIT · ${v.zone.uppercase()}" else "✗ ${weapon.name.uppercase()}: MISS") + " — ${v.reason}\n"
        info.text = head + "SHOT #${r.no} · body in ${r.found}/${r.n} · $parts\nsight on: ${r.zone} · off aim →%.0f%% ↑%.0f%% · %s · camera %s".format(Locale.US, r.offX, r.offY, mv,
            if (r.camSpeed >= 0) "%.1f m/s".format(Locale.US, r.camSpeed) else "–")
    }
    private fun yn(b: Boolean) = if (b) "✓" else "✗"

    private fun currentStepContext(): Triple<String, String, String> = when (plan) {
        Plan.Z -> TestPlan.ZONE_STEPS.getOrNull(testIdx)?.let { Triple("Z", it.code, it.aim) } ?: Triple("", "", "")
        Plan.M -> TestPlan.MOVE_STEPS.getOrNull(testIdx)?.let { Triple("M", it.code, "${it.truth}/${it.where}") } ?: Triple("", "", "")
        Plan.B -> Triple("B", "B-SHOT", "")
        else -> Triple("", "", "")
    }

    private fun writeShot(r: BurstResult, ctx: Triple<String, String, String>) {
        val m = r.reply
        Logbook.append(this, "shots",
            "time,phone,plan,code,intended,burst,found,zone_majority,zone_best,head_px,heart_px,neck_px,head,torso,arms,legs,dist_m,off_x_pc,off_y_pc," +
            "cam_speed_mps,raw_px,yaw_px,burst_ms,zoom,light,model,delegate,link_type,target_state,target_steps,target_shake,target_turn,target_gps_mps,target_still_ms,reply_ms," +
            "weapon,verdict,landed_on,reason,lead_m,flight_s,shake_m,cam_signed_mps",
            listOf(Logbook.now(), Build.MODEL, ctx.first, ctx.second, ctx.third, r.n, r.found, r.zone, r.zoneBest?.zone ?: "",
                r.zoneBest?.headPx ?: -1f, r.zoneBest?.heartPx ?: -1f, r.zoneBest?.neckPx ?: -1f,
                r.best?.head ?: false, r.best?.torso ?: false, r.best?.arms ?: false, r.best?.legs ?: false, r.best?.distM ?: -1f,
                r.offX, r.offY, r.camSpeed, r.rawPx, r.yawPx, r.ms, zoom, light, models[model].first, delegateNote,
                if (LinkHub.running) LinkHub.type.code else "", m?.state ?: "", m?.steps ?: "", m?.shake ?: -1f, m?.turn ?: -1f, m?.gpsSpeed ?: -1f, m?.stillMs ?: "", if (r.replyMs >= 0) r.replyMs else "",
                weapon.id, r.verdict?.hit ?: "", r.verdict?.zone ?: "", r.verdict?.reason ?: "", r.verdict?.leadM ?: -1f, r.verdict?.flightS ?: -1f, r.verdict?.shakeM ?: -1f, r.camSigned ?: ""))
    }

    private fun logRow() {
        val b = lastBody; val m = lastMarker; val z = lastZone
        Logbook.append(this, "camera",
            "time,phone,mode,model,delegate,light,helper_height_m,zoom,heading_deg,tilt_deg,head,torso,arms,legs,all_four,all_four_rate_1s,body_frac,torso_frac," +
            "dist_body_m,dist_torso_m,dist_best_m,zone_under_sight,head_px,heart_px,focal_px,picture_h,fps,marker_colour,marker_seen,marker_pixels,marker_height_frac,marker_seen_rate_1s,sats,sats_used",
            listOf(Logbook.now(), Build.MODEL, mode.name, models[model].first, delegateNote, light, heightM, zoom, headingDeg, tiltDeg,
                b?.head ?: false, b?.torso ?: false, b?.arms ?: false, b?.legs ?: false, b?.allFour ?: false, rate(bodyHits),
                b?.bodyFrac ?: -1f, b?.torsoFrac ?: -1f, b?.distBodyM ?: -1f, b?.distTorsoM ?: -1f, b?.distM ?: -1f, z?.zone ?: "", z?.headPx ?: -1f, z?.heartPx ?: -1f,
                focalPx(), picH, fps(), colour.name, m?.seen ?: false, m?.pixels ?: 0, m?.heightFrac ?: -1f, rate(markerHits), sats, satsUsed))
        voice.buzz(60); info.text = "Logged · ${mode.name} · zoom %.1f×".format(Locale.US, zoom)
    }

    // ================= live readouts =================

    private val ticker = object : Runnable { override fun run() {
        if (isFinishing) return
        compass.heading = headingDeg
        val link = if (LinkHub.running) "${LinkHub.type.code} ${LinkHub.linkKind()} · ${LinkHub.peers.size} linked" else "link off"
        telem.text = "SAT $satsUsed used / $sats seen\nNET $link\n▮ ${LinkHub.battery(this@CameraActivity).takeIf { it >= 0 } ?: "–"}% · " + "tilt %+.0f°\n%d fps %s".format(Locale.US, tiltDeg, fps(), delegateNote)
        val b = lastBody
        partsRow.removeAllViews()
        if (mode != Mode.MARKER) listOf("Head" to b?.head, "Torso" to b?.torso, "Arms" to b?.arms, "Legs" to b?.legs).forEach { (n, ok) ->
            val t = Hud.lab(this@CameraActivity, (if (ok == true) "✓ " else "✗ ") + n, if (ok == true) Hud.OK else Hud.RISK)
            t.setPadding(dp(8), dp(6), dp(8), dp(6)); t.background = Hud.Glass(this@CameraActivity, if (ok == true) 0x665BF0A0 else 0x55FF4D5E, 0x7A08161E, 5f)
            partsRow.addView(t, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
        }
        if (mode == Mode.MARKER) {
            val m = lastMarker
            readDist.text = if (m?.seen == true) "SEEN" else "–"; readFour.text = "${(rate(markerHits) * 100).toInt()}%"
            readZone.text = colour.name; readPx.text = "%.1f%% tall".format(Locale.US, (m?.heightFrac ?: 0f) * 100)
        } else {
            readDist.text = b?.distM?.takeIf { it > 0 }?.let { "%.1f m".format(Locale.US, it) } ?: "–"
            readFour.text = "${(rate(bodyHits) * 100).toInt()}%"
            readZone.text = lastZone?.zone ?: "–"
            readPx.text = lastZone?.let { "%.0f · %.0f".format(Locale.US, it.headPx, it.heartPx) } ?: "–"
        }
        overlay.invalidate()
        ui.postDelayed(this, 200)
    } }

    // ================= sensors: compass, tilt, own turning; satellites =================

    override fun onResume() {
        super.onResume()
        val sm = getSystemService(SensorManager::class.java)
        sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_UI) }
        sm.getDefaultSensor(Sensor.TYPE_GYROSCOPE)?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
        LinkHub.messageListeners += motionListener; LinkHub.messageListeners += baseCmd
    }
    override fun onPause() { super.onPause(); getSystemService(SensorManager::class.java).unregisterListener(this); LinkHub.messageListeners -= motionListener; LinkHub.messageListeners -= baseCmd }
    override fun onAccuracyChanged(s: Sensor?, a: Int) {}
    override fun onSensorChanged(e: SensorEvent) {
        if (e.sensor.type == Sensor.TYPE_GYROSCOPE) {
            yawRate = e.values[1]
            burst?.let { b -> synchronized(b) { val now = SystemClock.elapsedRealtime(); b.yaw += yawRate * (now - b.lastGyro) / 1000f; b.lastGyro = now } }
            return
        }
        val r = FloatArray(9); SensorManager.getRotationMatrixFromVector(r, e.values)
        val east = -r[2]; val north = -r[5]; val up = -r[8]
        tiltDeg = Math.toDegrees(asin(up.coerceIn(-1f, 1f).toDouble())).toFloat()
        var h = Math.toDegrees(atan2(east.toDouble(), north.toDouble())).toFloat(); if (h < 0) h += 360f; headingDeg = h
    }

    private val gnss = object : GnssStatus.Callback() {
        override fun onSatelliteStatusChanged(status: GnssStatus) {
            sats = status.satelliteCount; satsUsed = (0 until status.satelliteCount).count { status.usedInFix(it) }
        }
    }
    @SuppressLint("MissingPermission")
    private fun startGnss() {
        try {
            if (checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) == android.content.pm.PackageManager.PERMISSION_GRANTED)
                getSystemService(LocationManager::class.java).registerGnssStatusCallback(gnss, ui)
        } catch (_: Exception) {}
    }

    override fun onDestroy() {
        testRun++; voice.close()
        try { getSystemService(LocationManager::class.java).unregisterGnssStatusCallback(gnss) } catch (_: Exception) {}
        exec.execute { landmarker?.close(); landmarker = null }
        super.onDestroy()
    }

    // ================= base phone =================

    private fun enterBase() {
        topBar.visibility = View.GONE; bottomBar.visibility = View.GONE; baseBanner.visibility = View.VISIBLE
        setMode(Mode.LIVE)
        baseShow(TestPlan.t("BASE PHONE · leave me on the stand, pointing at open ground. The phone with you runs everything.", "TELÉFONO BASE · déjame en el soporte apuntando al terreno. El teléfono que llevas manda todo."))
    }
    private fun baseShow(s: String, speak: Boolean = true) { baseBanner.text = s; if (speak) voice.say(s) }
    private fun zoomTo(z: Float) { val zs = camera?.cameraInfo?.zoomState?.value; camera?.cameraControl?.setZoomRatio(z.coerceIn(zs?.minZoomRatio ?: 1f, zs?.maxZoomRatio ?: 1f)) }
    private fun maxZoom() = camera?.cameraInfo?.zoomState?.value?.maxZoomRatio ?: 1f
    /** About how much zoom makes a standing person fill half the picture at [m] metres (half height at ~4 m on 1×). */
    private fun zoomFor(m: Int) = (m / 4f).coerceIn(1f, maxZoom())

    private fun handleCmd(id: String, cmd: String, a: List<String>) {
        val m = a.getOrNull(0)?.toIntOrNull() ?: 10
        when (cmd) {
            "D" -> {
                baseShow(TestPlan.t("Measuring at $m metres. Stay still.", "Midiendo a $m metros. Quieto."))
                zoomTo(1f)
                ui.postDelayed({
                    sample = TestPlan.CamSample()
                    ui.postDelayed({
                        val s1 = sample ?: TestPlan.CamSample(); sample = null; zoomTo(maxZoom())
                        ui.postDelayed({
                            sample = TestPlan.CamSample()
                            ui.postDelayed({
                                val s2 = sample ?: TestPlan.CamSample(); sample = null; zoomTo(1f)
                                Logbook.append(this, "base-distance", "time,phone,metres,one_all_pc,one_marker_pc,one_dist_m,max_all_pc,max_marker_pc,max_dist_m,max_zoom,frames1,frames2",
                                    listOf(Logbook.now(), Build.MODEL, m, s1.pc(s1.allFour, s1.frames), s1.pc(s1.markerSeen, s1.markerFrames), s1.median(), s2.pc(s2.allFour, s2.frames), s2.pc(s2.markerSeen, s2.markerFrames), s2.median(), maxZoom(), s1.frames, s2.frames))
                                LinkHub.result(id, s1.pc(s1.allFour, s1.frames), s1.pc(s1.markerSeen, s1.markerFrames), s1.median(), s2.pc(s2.allFour, s2.frames), s2.pc(s2.markerSeen, s2.markerFrames), s2.median(), maxZoom())
                                baseShow(TestPlan.t("Done at $m metres.", "Listo a $m metros."), speak = false)
                            }, TestPlan.SAMPLE_MS)
                        }, 1800)
                    }, TestPlan.SAMPLE_MS)
                }, 1500)
            }
            "Z", "M" -> {
                if (cmd == "M") ShotJudge.WEAPONS.firstOrNull { it.id == a.getOrNull(1) }?.let { weapon = it }
                baseShow(if (cmd == "Z") TestPlan.t("Checking head and neck at $m metres. Very still.", "Revisando cabeza y cuello a $m metros. Muy quieto.") else TestPlan.t("Watching you move.", "Mirando cómo te mueves."), speak = cmd == "Z")
                zoomTo(zoomFor(m))
                ui.postDelayed({
                    burstSize = if (cmd == "Z") 15 else 8
                    onBurstDone = { r ->
                        onBurstDone = null; zoomTo(1f)
                        if (cmd == "Z") {
                            val st = r.stab
                            Logbook.append(this, "base-zones", "time,phone,metres,zoom,found,head,neck,heart,shoulder,lower_chest,head_px,heart_px,neck_px",
                                listOf(Logbook.now(), Build.MODEL, m, zoom, r.found, st["head"] ?: -1f, st["neck"] ?: -1f, st["heart"] ?: -1f, st["shoulder"] ?: -1f, st["lower chest"] ?: -1f, r.zoneBest?.headPx ?: -1f, r.zoneBest?.heartPx ?: -1f, r.zoneBest?.neckPx ?: -1f))
                            LinkHub.result(id, st["head"] ?: 0f, st["neck"] ?: 0f, st["heart"] ?: 0f, st["shoulder"] ?: 0f, st["lower chest"] ?: 0f, r.found, r.zoneBest?.headPx ?: -1f, r.zoneBest?.heartPx ?: -1f)
                        } else { val v = r.verdict
                            LinkHub.result(id, r.found, r.camSpeed, v?.hit ?: false, v?.zone ?: "none", (v?.reason ?: "no verdict").replace("|", "/")) }
                        baseShow(TestPlan.t("Done.", "Listo."), speak = false)
                    }
                    shoot(fromTest = true)
                }, if (cmd == "Z") 1800 else 600)
            }
            "J" -> {
                ShotJudge.WEAPONS.firstOrNull { it.id == a.getOrNull(1) }?.let { weapon = it }
                baseShow(TestPlan.t("${weapon.name} at $m metres.", "${weapon.name} a $m metros."), speak = false)
                zoomTo(zoomFor(m))
                ui.postDelayed({
                    burstSize = 8
                    onBurstDone = { r ->
                        onBurstDone = null; zoomTo(1f)
                        val v = r.verdict
                        LinkHub.result(id, v?.hit ?: false, v?.zone ?: "none", (v?.reason ?: "no verdict").replace("|", "/"), v?.leadM ?: -1f, v?.flightS ?: -1f, v?.shakeM ?: -1f, r.camSigned ?: -99f, r.best?.distM ?: -1f)
                        baseShow(if (v?.hit == true) "✓ HIT · ${v.zone}" else "✗ MISS", speak = false)
                    }
                    shoot(fromTest = true)
                }, 700)
            }
            "LINK" -> { LinkHub.result(id, "ok"); val t = a.getOrNull(0) ?: "B"; ui.postDelayed({ LinkHub.switchType(this, LinkHub.Type.valueOf(t)); baseShow(TestPlan.t("Switched to ${LinkHub.Type.valueOf(t).title}.", "Cambié a ${LinkHub.Type.valueOf(t).title}.")) }, 700) }
            "SAVE" -> { val r = Logbook.saveToDownloads(this); LinkHub.result(id, r); baseShow(TestPlan.t("Saved. You can pick me up now.", "Guardado. Ya me puedes recoger.")) }
        }
    }

    // ================= self-tests =================

    private var zoneWaiting = false

    private fun startPlan(p: Plan) {
        if (p == Plan.M && !LinkHub.running) {
            val w = TestPlan.t("Start the link first: Phone link screen on both phones, then Start. The helper's phone answers how it is moving.",
                "Primero inicia el enlace: pantalla Phone link en los dos teléfonos y Start. El teléfono del ayudante contesta cómo se mueve.")
            info.text = w; voice.say(w); return
        }
        plan = p; testIdx = 0; testRun++; testDone.clear(); dDone.clear()
        planPanel.visibility = View.GONE; settings.visibility = View.GONE; testPanel.visibility = View.VISIBLE
        testResult.text = ""
        when (p) { Plan.D -> setMode(Mode.LIVE); Plan.Z, Plan.M -> setMode(Mode.SHOT); Plan.B -> setMode(Mode.LIVE) }
        if (p == Plan.Z || p == Plan.M) { burstSize = 8; burstChips.forEachIndexed { i, b -> Hud.setOn(b, i == 1) } }
        prompt()
    }

    private fun total() = when (plan) { Plan.D -> TestPlan.CAM_STEPS.size; Plan.Z -> TestPlan.ZONE_STEPS.size; Plan.M -> TestPlan.MOVE_STEPS.size; Plan.B -> TestPlan.BAT_STEPS.size; null -> 1 }
    private fun bar() { (testBar.layoutParams as FrameLayout.LayoutParams).width = ((testBar.parent as View).width * testIdx / total().coerceAtLeast(1)); testBar.requestLayout() }

    private fun showStep(code: String, words: String, light: Boolean, go: Boolean) {
        testCode.text = "$code · ${testIdx + 1} / ${total()}"; testWords.text = words
        lightRow.visibility = if (light) View.VISIBLE else View.GONE; goBtn.visibility = if (go) View.VISIBLE else View.GONE
        bar(); voice.say(words)
    }

    /** First step of a group, or the next step. */
    private fun prompt() {
        val run = testRun
        when (plan) {
            Plan.D -> { val st = TestPlan.CAM_STEPS[testIdx]
                if (st.tryNo == 1 && !st.maxZoom) showStep(st.code.take(3), TestPlan.t("Helper at ${st.metres} metres, standing, wearing the marker. Then tap the light.", "Ayudante a ${st.metres} metros, de pie, con el marcador. Luego toca la luz."), light = true, go = false)
                else dTry(run) }
            Plan.Z -> { val st = TestPlan.ZONE_STEPS[testIdx]
                if (testIdx == 0 || TestPlan.ZONE_STEPS[testIdx - 1].metres != st.metres) showStep(st.code.take(3), TestPlan.t("Helper at ${st.metres} metres, facing you. Zoom so the body fills about half the screen. Then tap the light.", "Ayudante a ${st.metres} metros, de frente. Haz zoom hasta que el cuerpo llene media pantalla. Luego toca la luz."), light = true, go = false)
                else zTry() }
            Plan.M -> { val st = TestPlan.MOVE_STEPS[testIdx]
                val what = when (st.truth) { "still" -> TestPlan.t("stands still", "se queda quieto"); "walk" -> TestPlan.t("walks the 20 metres", "camina los 20 metros"); else -> TestPlan.t("jogs the 20 metres", "trota los 20 metros") }
                val where = if (st.where == "hand") TestPlan.t("phone in hand", "teléfono en la mano") else TestPlan.t("phone in a pocket", "teléfono en el bolsillo")
                showStep(st.code, TestPlan.t("Helper $what, $where. Keep the helper in the sight. Tap go.", "El ayudante $what, $where. Mantenlo en la mira. Toca ya."), light = false, go = true) }
            Plan.B -> { val st = TestPlan.BAT_STEPS[testIdx]
                showStep(st.code, if (st.mode == "live") TestPlan.t("Ten minutes of live finding. Aim at anything. Tap go.", "Diez minutos de búsqueda en vivo. Apunta a lo que sea. Toca ya.")
                    else TestPlan.t("Ten minutes of shooting: the phone shoots by itself every 20 seconds. Tap go.", "Diez minutos disparando: el teléfono dispara solo cada 20 segundos. Toca ya."), light = false, go = true) }
            null -> {}
        }
    }

    private fun lightPicked(l: String) { light = l; lightRow.visibility = View.GONE; when (plan) { Plan.D -> dTry(testRun); Plan.Z -> zTry(); else -> {} } }

    private fun waitVoice(run: Int, then: () -> Unit) {
        if (run != testRun) return
        if (voice.speaking) ui.postDelayed({ waitVoice(run, then) }, 200) else ui.postDelayed({ if (run == testRun) then() }, 250)
    }
    private fun countdown(run: Int, n: Int, then: () -> Unit) {
        if (run != testRun) return
        if (n == 0) { voice.buzz(220); then(); return }
        ring.label = "$n"; ring.progress = n / 3f; voice.buzz(50)
        ui.postDelayed({ countdown(run, n - 1, then) }, 1000)
    }

    // ---- D ----
    private fun dTry(run: Int) {
        val st = TestPlan.CAM_STEPS[testIdx]
        val z = camera?.cameraInfo?.zoomState?.value
        camera?.cameraControl?.setZoomRatio(if (st.maxZoom) (z?.maxZoomRatio ?: 1f) else 1f)
        val w = if (st.tryNo == 1 && st.maxZoom) TestPlan.t("Zooming all the way in. Aim at the helper. Try 1.", "Zoom al máximo. Apunta al ayudante. Intento 1.") else TestPlan.t("Aim at the helper. Try ${st.tryNo}.", "Apunta al ayudante. Intento ${st.tryNo}.")
        showStep(st.code, w, light = false, go = false)
        waitVoice(run) { countdown(run, 3) {
            sample = TestPlan.CamSample(); testWords.text = TestPlan.t("Measuring… hold still.", "Midiendo… no te muevas.")
            val t0 = SystemClock.uptimeMillis()
            fun fill() { if (run != testRun) return; val p = (SystemClock.uptimeMillis() - t0) / TestPlan.SAMPLE_MS.toFloat(); ring.progress = 1 - p; ring.label = ""
                if (p < 1) ui.postDelayed({ fill() }, 100) else dFinish(run) }
            fill()
        } }
    }
    private fun dFinish(run: Int) {
        val st = TestPlan.CAM_STEPS[testIdx]; val s = sample ?: return; sample = null
        val pass = synchronized(s) { TestPlan.camPass(s) }; val err = s.errorPc(st.metres)
        dDone += st to s
        Logbook.append(this, "camera-tests",
            "time,phone,code,real_m,zoom,light,model,frames,all_four_pc,head_pc,torso_pc,arms_pc,legs_pc,marker_colour,marker_pc,dist_median_m,dist_error_pc,pass",
            listOf(Logbook.now(), Build.MODEL, st.code, st.metres, zoom, light, models[model].first, s.frames, s.pc(s.allFour, s.frames), s.pc(s.head, s.frames),
                s.pc(s.torso, s.frames), s.pc(s.arms, s.frames), s.pc(s.legs, s.frames), colour.name, s.pc(s.markerSeen, s.markerFrames), s.median(), err ?: "", pass))
        result("${st.code} ${if (pass) "✓" else "✗"} body ${s.pc(s.allFour, s.frames)}% marker ${s.pc(s.markerSeen, s.markerFrames)}% " + (if (s.median() > 0) "%.1f m (%+d%%)".format(Locale.US, s.median(), err) else "no distance"), pass)
        advance(run) { a, b -> TestPlan.CAM_STEPS[a].metres != TestPlan.CAM_STEPS[b].metres }
    }

    // ---- Z ----
    private fun zTry() {
        val st = TestPlan.ZONE_STEPS[testIdx]
        showStep(st.code, TestPlan.t("Aim at the ${st.aim}. Press SHOOT.", "Apunta a ${TestPlan.zoneEs(st.aim)}. Presiona SHOOT."), light = false, go = false)
        zoneWaiting = true
        val run = testRun
        onBurstDone = { r -> if (run == testRun && plan == Plan.Z) zFinish(run, r) }
    }
    private fun zFinish(run: Int, r: BurstResult) {
        onBurstDone = null
        val st = TestPlan.ZONE_STEPS[testIdx]; val pass = r.zone == st.aim
        Logbook.append(this, "zone-tests", "time,phone,code,real_m,aimed_at,read_as,found,burst,head_px,heart_px,pass",
            listOf(Logbook.now(), Build.MODEL, st.code, st.metres, st.aim, r.zone, r.found, r.n, r.zoneBest?.headPx ?: -1f, r.zoneBest?.heartPx ?: -1f, pass))
        result("${st.code} aimed ${st.aim} → read ${r.zone} ${if (pass) "✓" else "✗"}", pass, TestPlan.t("Read as ${r.zone}.", "Leído: ${TestPlan.zoneEs(r.zone)}."))
        advance(run) { a, b -> TestPlan.ZONE_STEPS[a].metres != TestPlan.ZONE_STEPS[b].metres }
    }

    // ---- M ----
    private fun goPressed() {
        val run = testRun
        goBtn.visibility = View.GONE
        when (plan) {
            Plan.M -> waitVoice(run) { countdown(run, 3) {
                testWords.text = TestPlan.t("Go… keep aiming.", "Ya… sigue apuntando.")
                voice.say(TestPlan.t("Go.", "Ya."))
                ui.postDelayed({ if (run == testRun) { voice.say(TestPlan.t("Now.", "Ahora.")); onBurstDone = { r -> if (run == testRun) mFinish(run, r) }; shoot(fromTest = true) } }, 4000)
            } }
            Plan.B -> bRun(run)
            else -> {}
        }
    }
    private fun mFinish(run: Int, r: BurstResult) {
        onBurstDone = null
        val st = TestPlan.MOVE_STEPS[testIdx]; val said = r.reply?.state ?: "no answer"
        val pass = said == TestPlan.truthWord(st.truth)
        Logbook.append(this, "move-tests", "time,phone,code,truth,where,target_said,steps,shake,turn,gps_mps,cam_speed_mps,found,reply_ms,pass",
            listOf(Logbook.now(), Build.MODEL, st.code, st.truth, st.where, said, r.reply?.steps ?: "", r.reply?.shake ?: -1f, r.reply?.turn ?: -1f, r.reply?.gpsSpeed ?: -1f, r.camSpeed, r.found, if (r.replyMs >= 0) r.replyMs else "", pass))
        result("${st.code} truth ${st.truth} · phone said $said · camera ${if (r.camSpeed >= 0) "%.1f m/s".format(Locale.US, r.camSpeed) else "–"} ${if (pass) "✓" else "✗"}", pass)
        advance(run) { _, _ -> true }
    }

    // ---- B ----
    private fun bRun(run: Int) {
        val st = TestPlan.BAT_STEPS[testIdx]
        setMode(if (st.mode == "live") Mode.LIVE else Mode.SHOT)
        batStart = LinkHub.battery(this@CameraActivity); batT0 = SystemClock.elapsedRealtime()
        val total = st.minutes * 60_000L
        var nextShot = batT0 + 20_000
        fun tick() {
            if (run != testRun) return
            val el = SystemClock.elapsedRealtime() - batT0
            ring.progress = 1 - el / total.toFloat(); ring.label = "${((total - el) / 60_000) + 1}"; ring.sub = "min"
            testWords.text = TestPlan.t("Battery test running · started at $batStart%", "Prueba de batería · empezó en $batStart%")
            if (st.mode == "shot" && SystemClock.elapsedRealtime() >= nextShot) { nextShot += 20_000; shoot(fromTest = true) }
            if (el >= total) { bFinish(run); return }
            ui.postDelayed({ tick() }, 1000)
        }
        tick()
    }
    private fun bFinish(run: Int) {
        val st = TestPlan.BAT_STEPS[testIdx]; val end = LinkHub.battery(this@CameraActivity)
        Logbook.append(this, "battery-tests", "time,phone,code,minutes,start_pc,end_pc,used_pc,link_on,link_type",
            listOf(Logbook.now(), Build.MODEL, st.code, st.minutes, batStart, end, if (batStart >= 0 && end >= 0) batStart - end else "", LinkHub.running, if (LinkHub.running) LinkHub.type.code else ""))
        ring.sub = ""
        result("${st.code} battery $batStart% → $end%", true, TestPlan.t("Used ${batStart - end} percent.", "Usó ${batStart - end} por ciento."))
        advance(run) { _, _ -> true }
    }

    // ---- shared ----
    private fun result(line: String, pass: Boolean, spoken: String? = null) {
        testDone += line; testResult.text = testDone.takeLast(4).joinToString("\n")
        voice.say(spoken ?: if (pass) TestPlan.t("Got it.", "Bien.") else TestPlan.t("Missed.", "Fallado."))
    }

    /** Next step; [newGroup] says whether the next step needs the group prompt again. */
    private fun advance(run: Int, newGroup: (Int, Int) -> Boolean) {
        testIdx++
        if (testIdx >= total()) { waitVoice(run) { finishPlan() }; return }
        val grp = newGroup(testIdx - 1, testIdx)
        waitVoice(run) { if (grp || plan == Plan.M || plan == Plan.B) prompt() else when (plan) { Plan.D -> dTry(run); Plan.Z -> zTry(); else -> prompt() } }
    }

    private fun skipStep() {
        if (plan == null) return
        testRun++; sample = null; onBurstDone = null; zoneWaiting = false
        testDone += "${testCode.text.toString().substringBefore(" ·")} skipped"; testResult.text = testDone.takeLast(4).joinToString("\n")
        testIdx++
        if (testIdx >= total()) finishPlan() else prompt()
    }

    private fun finishPlan() {
        val p = plan ?: return
        val passed = testDone.count { it.contains("✓") }
        val w = TestPlan.t("Test finished. $passed of ${testDone.size} passed.", "Prueba terminada. Pasaron $passed de ${testDone.size}.")
        voice.say(w); testWords.text = w; testCode.text = "${p.name} · DONE"
        lightRow.visibility = View.GONE; goBtn.visibility = View.GONE
        testResult.text = testDone.takeLast(6).joinToString("\n") + "\n" + TestPlan.t("Saved. Start screen › Save to Downloads.", "Guardado. Inicio › Save to Downloads.")
        plan = null; testRun++; ring.label = ""; ring.progress = 1f; ring.sub = ""
    }

    private fun stopTest() {
        testRun++; plan = null; sample = null; onBurstDone = null; zoneWaiting = false
        testPanel.visibility = View.GONE; ring.label = ""; ring.progress = 1f; ring.sub = ""
        voice.say(TestPlan.t("Test stopped.", "Prueba detenida."))
    }

    // ================= drawing over the camera =================

    inner class Overlay(c: Context) : View(c) {
        private val bone = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = Hud.dp(c, 3f); style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
        private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private var wasOn = false; private var lockAt = 0L
        private val links = listOf(
            "torso" to listOf(11 to 12, 12 to 24, 24 to 23, 23 to 11), "arms" to listOf(11 to 13, 13 to 15, 12 to 14, 14 to 16),
            "legs" to listOf(23 to 25, 25 to 27, 24 to 26, 26 to 28), "head" to listOf(0 to 2, 0 to 5))
        private fun frame(): RectF {
            val aspect = picW.toFloat() / picH; val w = width.toFloat(); val h = height.toFloat()
            return if (w / h > aspect) { val fw = h * aspect; RectF((w - fw) / 2, 0f, (w + fw) / 2, h) } else { val fh = w / aspect; RectF(0f, (h - fh) / 2, w, (h + fh) / 2) }
        }
        override fun onDraw(cv: Canvas) {
            val f = frame(); val cx = f.centerX(); val cy = f.centerY()
            // the sight: a futuristic ring with ticks, amber pip at the centre
            line.color = Hud.LINE; line.strokeWidth = Hud.dp(context, 1.6f); line.setShadowLayer(Hud.dp(context, 4f), 0f, 0f, Hud.LINE)
            val r = Hud.dp(context, 34f)
            cv.drawCircle(cx, cy, r, line)
            for (a in 0 until 4) { val ang = Math.toRadians(a * 90.0); val dx = Math.cos(ang).toFloat(); val dy = Math.sin(ang).toFloat()
                cv.drawLine(cx + dx * (r + Hud.dp(context, 6f)), cy + dy * (r + Hud.dp(context, 6f)), cx + dx * (r + Hud.dp(context, 22f)), cy + dy * (r + Hud.dp(context, 22f)), line) }
            line.clearShadowLayer()
            // steady ring: full when the phone is still, shrinks as the hand shakes
            val steady = (1f - (abs(yawRate) / 1.2f)).coerceIn(0.08f, 1f)
            line.color = 0xFF16343A.toInt(); line.strokeWidth = Hud.dp(context, 3f); val sr = r + Hud.dp(context, 30f)
            cv.drawCircle(cx, cy, sr, line)
            line.color = if (steady > 0.75f) Hud.LINE else Hud.ACT; line.strokeCap = Paint.Cap.ROUND
            cv.drawArc(RectF(cx - sr, cy - sr, cx + sr, cy + sr), -90f, 360f * steady, false, line); line.strokeCap = Paint.Cap.BUTT
            fill.color = Hud.ACT; cv.drawCircle(cx, cy, Hud.dp(context, 3f), fill)
            if (burst != null) { line.color = Hud.ACT; line.strokeWidth = Hud.dp(context, 3f); cv.drawCircle(cx, cy, r + Hud.dp(context, 12f), line) }

            if (mode == Mode.MARKER) {
                val m = lastMarker ?: return; val bx = m.box ?: return
                line.color = colour.argb; line.strokeWidth = Hud.dp(context, 3f)
                cv.drawRect(f.left + bx[0] * f.width(), f.top + bx[1] * f.height(), f.left + bx[2] * f.width(), f.top + bx[3] * f.height(), line); return
            }
            val pose = lastPose ?: return; val b = lastBody
            for ((part, segs) in links) {
                val ok = when (part) { "torso" -> b?.torso; "arms" -> b?.arms; "legs" -> b?.legs; else -> b?.head } == true
                bone.color = if (ok) Hud.OK else Hud.RISK
                for ((a, z) in segs) { val pa = pose[a]; val pz = pose[z]; if (pa.vis < 0.3f || pz.vis < 0.3f) continue
                    cv.drawLine(f.left + pa.x * f.width(), f.top + pa.y * f.height(), f.left + pz.x * f.width(), f.top + pz.y * f.height(), bone) }
            }
            // rangefinder brackets round the body, amber when the sight is on it
            val xs = pose.filter { it.vis > 0.4f }.map { it.x }; val ys = pose.filter { it.vis > 0.4f }.map { it.y }
            if (xs.isNotEmpty()) {
                val l = f.left + xs.min() * f.width() - 12; val t = f.top + ys.min() * f.height() - 16; val rr = f.left + xs.max() * f.width() + 12; val bb = f.top + ys.max() * f.height() + 12
                val on = lastZone?.zone?.let { it != "miss" } == true
                val now = SystemClock.uptimeMillis()
                if (on && !wasOn) lockAt = now; wasOn = on
                val snap = ((now - lockAt) / 300f).coerceIn(0f, 1f)
                if (on && snap < 1f) { val sc = 1.45f - 0.45f * snap; val mx = (l + rr) / 2; val my = (t + bb) / 2; cv.save(); cv.scale(sc, sc, mx, my); postInvalidateOnAnimation() } else cv.save()
                line.color = if (on) Hud.ACT else Hud.LINE; line.strokeWidth = Hud.dp(context, 2.5f); val k = Hud.dp(context, 14f)
                if (on) line.setShadowLayer(Hud.dp(context, 6f), 0f, 0f, Hud.ACT)
                cv.drawLine(l, t, l + k, t, line); cv.drawLine(l, t, l, t + k, line); cv.drawLine(rr, t, rr - k, t, line); cv.drawLine(rr, t, rr, t + k, line)
                cv.drawLine(l, bb, l + k, bb, line); cv.drawLine(l, bb, l, bb - k, line); cv.drawLine(rr, bb, rr - k, bb, line); cv.drawLine(rr, bb, rr, bb - k, line)
                line.clearShadowLayer(); cv.restore()
            }
            // head and heart zones, red
            lastZone?.let { z ->
                line.color = Hud.RISK; line.strokeWidth = Hud.dp(context, 1.5f)
                val sx = f.width() / picW; val hx = f.left + pose[0].x * f.width(); val hy = f.top + pose[0].y * f.height()
                cv.drawCircle(hx, hy, z.headPx / 2 * sx, line)
                val smx = (pose[11].x + pose[12].x) / 2; val smy = (pose[11].y + pose[12].y) / 2; val hmx = (pose[23].x + pose[24].x) / 2; val hmy = (pose[23].y + pose[24].y) / 2
                val ex = smx + (hmx - smx) * 0.32f + (pose[11].x - smx) * 0.28f; val ey = smy + (hmy - smy) * 0.32f
                cv.drawCircle(f.left + ex * f.width(), f.top + ey * f.height(), z.heartPx / 2 * sx, line)
            }
        }
    }
}
