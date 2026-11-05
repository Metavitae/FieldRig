package com.metavitae.fieldrig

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
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.util.Size
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.core.AspectRatio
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
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.exp
import kotlin.math.ln

/**
 * Experiments 1 and 2. The back camera looks for a standing person (body mode) or a bright
 * worn marker (marker mode). Pictures are only looked at, never saved.
 */
class CameraActivity : ComponentActivity(), SensorEventListener {
    private lateinit var preview: PreviewView
    private lateinit var overlay: Overlay
    private lateinit var readout: TextView
    private lateinit var saved: TextView
    private lateinit var zoomBar: SeekBar
    private lateinit var zoomText: TextView

    private val exec = Executors.newSingleThreadExecutor()
    private var camera: Camera? = null
    @Volatile private var landmarker: PoseLandmarker? = null
    @Volatile private var busy = false
    @Volatile private var delegateNote = "?"

    // Choices on screen.
    private val modes = listOf("Body finder", "Marker reader")
    private val models = listOf("Model: full" to "pose_landmarker_full.task", "Model: lite" to "pose_landmarker_lite.task")
    private val distances = listOf("Real: not set", "Real: 5 m", "Real: 10 m", "Real: 20 m", "Real: 30 m", "Real: 50 m", "Real: next to")
    private val lights = listOf("Sun", "Shade", "Cloudy", "Dusk")
    private val heights = (150..195 step 5).map { it / 100f }
    @Volatile private var mode = 0
    private var model = 0; private var dist = 0; private var light = 0
    @Volatile private var heightM = 1.70f
    @Volatile private var colour = Geometry.COLOURS[0]

    // Latest numbers.
    @Volatile private var zoom = 1f
    @Volatile private var focalBasePx = 0f // focal length in pixels along the picture height, at zoom 1
    @Volatile private var picH = 640
    @Volatile private var lastBody: BodyRead? = null
    @Volatile private var lastPose: List<P>? = null
    @Volatile private var lastMarker: MarkerRead? = null
    @Volatile private var headingDeg = Float.NaN
    @Volatile private var tiltDeg = Float.NaN
    private val bodyHits = ArrayDeque<Pair<Long, Boolean>>()
    private val markerHits = ArrayDeque<Pair<Long, Boolean>>()
    private val frameTimes = ArrayDeque<Long>()
    private var lastTs = 0L

    // Self-test (Handloft style): coded steps, spoken, counted down, judged, written to tests.csv.
    private lateinit var voice: Voice
    private lateinit var controls: LinearLayout
    private lateinit var testPanel: LinearLayout
    private lateinit var testWords: TextView
    private lateinit var testResult: TextView
    private lateinit var sunBtn: android.widget.Button
    private lateinit var shadeBtn: android.widget.Button
    private val ui = android.os.Handler(android.os.Looper.getMainLooper())
    @Volatile private var testOn = false
    @Volatile private var sample: TestPlan.CamSample? = null
    private var testIdx = 0
    private var testRun = 0 // a stop or restart makes old timers do nothing
    private var testLight = "Sun"
    private val testDone = mutableListOf<Pair<TestPlan.CamStep, TestPlan.CamSample>>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        preview = PreviewView(this).apply { implementationMode = PreviewView.ImplementationMode.COMPATIBLE; scaleType = PreviewView.ScaleType.FIT_CENTER }
        overlay = Overlay(this)
        val camBox = FrameLayout(this)
        camBox.addView(preview, FrameLayout.LayoutParams(-1, -1))
        camBox.addView(overlay, FrameLayout.LayoutParams(-1, -1))
        readout = TextView(this).apply { textSize = 13f; setTextColor(Color.WHITE); setBackgroundColor(Color.argb(150, 0, 0, 0)); setPadding(dp(8), dp(6), dp(8), dp(6)); typeface = android.graphics.Typeface.MONOSPACE }
        camBox.addView(readout, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))

        controls = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Ui.BG); setPadding(dp(10), dp(4), dp(10), dp(8)) }
        zoomText = TextView(this).apply { setTextColor(Color.WHITE); textSize = 14f }
        zoomBar = SeekBar(this).apply { max = 1000 }
        zoomBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, user: Boolean) { if (user) setZoomFromBar(p) }
            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) {}
        })
        controls.addView(row(zoomText, zoomBar))
        controls.addView(row(spinner(modes) { mode = it; overlay.invalidate() }, spinner(Geometry.COLOURS.map { "Marker: " + it.name }) { colour = Geometry.COLOURS[it] }))
        controls.addView(row(spinner(distances) { dist = it }, spinner(lights) { light = it }))
        controls.addView(row(spinner(heights.map { "Height %.2f m".format(it) }, heights.indexOf(1.70f)) { heightM = heights[it] },
            spinner(models.map { it.first }) { if (model != it) { model = it; loadModel() } }))
        val logBtn = Ui.button(this, "LOG THIS") { logRow() }.apply { textSize = 20f; minHeight = dp(64) }
        val testBtn = Ui.button(this, "TEST") { startTest() }.apply { textSize = 20f; minHeight = dp(64) }
        controls.addView(row(logBtn, testBtn))
        saved = TextView(this).apply { setTextColor(Color.rgb(0xfa, 0xcc, 0x15)); textSize = 13f }
        controls.addView(saved)

        val page = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        page.addView(camBox, LinearLayout.LayoutParams(-1, 0, 1f))
        page.addView(controls, LinearLayout.LayoutParams(-1, -2))
        testPanel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Ui.BG); setPadding(dp(14), dp(10), dp(14), dp(12)); visibility = View.GONE }
        testWords = TextView(this).apply { setTextColor(Color.WHITE); textSize = 20f }
        testResult = TextView(this).apply { setTextColor(Color.rgb(0xfa, 0xcc, 0x15)); textSize = 14f; typeface = android.graphics.Typeface.MONOSPACE }
        sunBtn = Ui.button(this, TestPlan.t("Sun · start", "Sol · empezar")) { lightPicked("Sun") }.apply { textSize = 18f; minHeight = dp(60) }
        shadeBtn = Ui.button(this, TestPlan.t("Shade · start", "Sombra · empezar")) { lightPicked("Shade") }.apply { textSize = 18f; minHeight = dp(60) }
        testPanel.addView(testWords)
        testPanel.addView(row(sunBtn, shadeBtn))
        testPanel.addView(testResult)
        testPanel.addView(row(Ui.button(this, TestPlan.t("Skip this distance", "Saltar esta distancia")) { skipDistance() },
            Ui.button(this, TestPlan.t("Stop test", "Parar prueba")) { stopTest(TestPlan.t("Test stopped.", "Prueba detenida.")) }))
        page.addView(testPanel, LinearLayout.LayoutParams(-1, -2))
        root.addView(page, FrameLayout.LayoutParams(-1, -1))
        setContentView(root)

        voice = Voice(this)
        loadModel()
        startCamera()
        tick()
    }

    // ---------- camera ----------

    private fun startCamera() {
        val fut = ProcessCameraProvider.getInstance(this)
        fut.addListener({
            val provider = fut.get()
            provider.unbindAll()
            val selector4x3 = ResolutionSelector.Builder()
                .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                .setResolutionStrategy(ResolutionStrategy(Size(640, 480), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER))
                .build()
            val pv = Preview.Builder().setResolutionSelector(ResolutionSelector.Builder()
                .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY).build()).build()
                .also { it.setSurfaceProvider(preview.surfaceProvider) }
            val analysis = ImageAnalysis.Builder()
                .setResolutionSelector(selector4x3)
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                .build()
            analysis.setAnalyzer(exec) { proxy ->
                if (busy) { proxy.close(); return@setAnalyzer } // drop frames while the model is still busy (Orbgroove fix)
                val bmp = proxy.toBitmap()
                val rot = proxy.imageInfo.rotationDegrees
                proxy.close()
                val up = if (rot == 0) bmp else Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, Matrix().apply { postRotate(rot.toFloat()) }, false)
                analyse(up)
            }
            try {
                val cam = provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, pv, analysis)
                camera = cam
                readFocal(cam)
                cam.cameraInfo.zoomState.observe(this) { z ->
                    zoom = z.zoomRatio
                    zoomText.text = "Zoom %.1fx  (%.1fx – %.1fx)".format(z.zoomRatio, z.minZoomRatio, z.maxZoomRatio)
                    if (!zoomBar.isPressed) zoomBar.progress = barFromZoom(z.zoomRatio, z.minZoomRatio, z.maxZoomRatio)
                }
            } catch (e: Exception) { saved.text = "Camera problem: ${e.message}" }
        }, mainExecutor)
    }

    /** Focal length in picture pixels along the picture's long side (portrait height), at 1x. */
    private fun readFocal(cam: Camera) {
        try {
            val id = Camera2CameraInfo.from(cam.cameraInfo).cameraId
            val ch = getSystemService(CameraManager::class.java).getCameraCharacteristics(id)
            val f = ch.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull() ?: return
            val sensor = ch.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE) ?: return
            val longMm = maxOf(sensor.width, sensor.height)
            focalBasePx = f / longMm // multiplied by picture height when used
        } catch (_: Exception) {}
    }

    private fun barFromZoom(z: Float, lo: Float, hi: Float): Int =
        if (hi <= lo) 0 else ((ln(z / lo) / ln(hi / lo)) * 1000).toInt().coerceIn(0, 1000)

    private fun setZoomFromBar(p: Int) {
        val z = camera?.cameraInfo?.zoomState?.value ?: return
        val r = z.minZoomRatio * exp(ln(z.maxZoomRatio / z.minZoomRatio) * p / 1000f)
        camera?.cameraControl?.setZoomRatio(r)
    }

    private fun loadModel() {
        val asset = models[model].second
        exec.execute {
            landmarker?.close(); landmarker = null
            fun build(d: Delegate) = PoseLandmarker.createFromOptions(this, PoseLandmarker.PoseLandmarkerOptions.builder()
                .setBaseOptions(BaseOptions.builder().setModelAssetPath(asset).setDelegate(d).build())
                .setNumPoses(1)
                .setMinPoseDetectionConfidence(0.4f).setMinPosePresenceConfidence(0.4f).setMinTrackingConfidence(0.4f)
                .setRunningMode(RunningMode.LIVE_STREAM)
                .setResultListener { r, _ -> onPose(r) }
                .setErrorListener { e -> busy = false; runOnUiThread { saved.text = "Pose model: ${e.message}" } }
                .build())
            landmarker = try { build(Delegate.GPU).also { delegateNote = "GPU" } }
            catch (e: Exception) {
                try { build(Delegate.CPU).also { delegateNote = "CPU" } }
                catch (e2: Exception) { runOnUiThread { saved.text = "Pose model failed to load: ${e2.message}" }; null }
            }
        }
    }

    private fun analyse(up: Bitmap) {
        picH = up.height
        val now = SystemClock.uptimeMillis()
        if (mode == 1 || testOn) {
            // Marker: shrink to about 120 x 160 and look for the largest patch of the colour.
            val w = 120; val h = (120f * up.height / up.width).toInt()
            val small = Bitmap.createScaledBitmap(up, w, h, true)
            val px = IntArray(w * h); small.getPixels(px, 0, w, 0, 0, w, h)
            val m = Geometry.findMarker(px, w, h, colour)
            lastMarker = m
            synchronized(markerHits) { markerHits.addLast(now to m.seen); trim(markerHits, now) }
            sample?.let { synchronized(it) { it.addMarker(m) } }
            if (mode == 1) { countFrame(now); overlay.postInvalidate(); return }
        }
        val lmk = landmarker ?: return
        busy = true
        val ts = maxOf(lastTs + 1, now); lastTs = ts
        try { lmk.detectAsync(BitmapImageBuilder(up).build(), ts) } catch (e: Exception) { busy = false }
    }

    private fun onPose(r: PoseLandmarkerResult) {
        busy = false
        val now = SystemClock.uptimeMillis()
        countFrame(now)
        val pose = r.landmarks().firstOrNull()?.map { P(it.x(), it.y(), it.visibility().orElse(0f)) }?.let { Geometry.upright(it) }
        if (pose == null || pose.size < 33) {
            lastPose = null; lastBody = null
        } else {
            lastPose = pose
            lastBody = Geometry.read(pose, picH, focalBasePx * picH * zoom, heightM)
        }
        synchronized(bodyHits) { bodyHits.addLast(now to (lastBody?.allFour == true)); trim(bodyHits, now) }
        sample?.let { synchronized(it) { it.addBody(lastBody) } }
        overlay.postInvalidate()
    }

    private fun trim(q: ArrayDeque<Pair<Long, Boolean>>, now: Long) { while (q.isNotEmpty() && now - q.first.first > 1000) q.removeFirst() }
    private fun rate(q: ArrayDeque<Pair<Long, Boolean>>): Float = synchronized(q) { trim(q, SystemClock.uptimeMillis()); if (q.isEmpty()) 0f else q.count { it.second }.toFloat() / q.size }
    private fun countFrame(now: Long) = synchronized(frameTimes) { frameTimes.addLast(now); while (frameTimes.isNotEmpty() && now - frameTimes.first > 1000) frameTimes.removeFirst() }
    private fun fps() = synchronized(frameTimes) { frameTimes.size }

    // ---------- readout and log ----------

    private fun tick() {
        val b = lastBody; val m = lastMarker
        fun yn(v: Boolean?) = if (v == true) "✓" else "✗"
        val s = StringBuilder()
        if (mode == 0) {
            s.append("BODY  head ${yn(b?.head)}  torso ${yn(b?.torso)}  arms ${yn(b?.arms)}  legs ${yn(b?.legs)}\n")
            s.append("all four seen: ${(rate(bodyHits) * 100).toInt()}% of last second\n")
            s.append("distance ≈ ${fmtM(b?.distM)}   (whole body ${fmtM(b?.distBodyM)}, torso ${fmtM(b?.distTorsoM)})\n")
        } else {
            s.append("MARKER ${colour.name}: ${if (m?.seen == true) "SEEN" else "not seen"}  size ${"%.1f".format((m?.heightFrac ?: 0f) * 100)}% of height\n")
            s.append("seen: ${(rate(markerHits) * 100).toInt()}% of last second · ${m?.pixels ?: 0} px\n")
        }
        s.append("zoom %.1fx · heading %s · tilt %s · %d fps · %s".format(zoom, deg(headingDeg), deg(tiltDeg), fps(), if (mode == 0) delegateNote else ""))
        readout.text = s
        readout.postDelayed({ if (!isFinishing) tick() }, 250)
    }

    private fun fmtM(v: Float?) = if (v == null || v <= 0) "–" else "%.1f m".format(v)
    private fun deg(v: Float) = if (v.isNaN()) "–" else "%.0f°".format(v)

    private fun logRow() {
        val b = lastBody; val m = lastMarker
        val realDist = when (dist) { 0 -> ""; 6 -> "0"; else -> distances[dist].removePrefix("Real: ").removeSuffix(" m") }
        Logbook.append(this, "camera",
            "time,phone,mode,model,delegate,real_distance_m,light,helper_height_m,zoom,heading_deg,tilt_deg," +
            "head,torso,arms,legs,all_four,all_four_rate_1s,body_frac,torso_frac,dist_body_m,dist_torso_m,dist_best_m," +
            "focal_px,picture_h,fps,marker_colour,marker_seen,marker_pixels,marker_height_frac,marker_seen_rate_1s",
            listOf(Logbook.now(), Build.MODEL, modes[mode], models[model].second.removeSuffix(".task"), delegateNote, realDist,
                lights[light], heightM, zoom, headingDeg.takeUnless { it.isNaN() }, tiltDeg.takeUnless { it.isNaN() },
                b?.head ?: false, b?.torso ?: false, b?.arms ?: false, b?.legs ?: false, b?.allFour ?: false, rate(bodyHits),
                b?.bodyFrac ?: -1f, b?.torsoFrac ?: -1f, b?.distBodyM ?: -1f, b?.distTorsoM ?: -1f, b?.distM ?: -1f,
                focalBasePx * picH * zoom, picH, fps(),
                if (mode == 1) colour.name else "", if (mode == 1) m?.seen ?: false else "", if (mode == 1) m?.pixels ?: 0 else "",
                if (mode == 1) (m?.heightFrac ?: 0f) else -1f, if (mode == 1) rate(markerHits) else -1f))
        val n = Logbook.files(this).firstOrNull { it.name == "camera.csv" }?.readLines()?.size?.minus(1) ?: 0
        saved.text = "Logged row $n · ${distances[dist]} · zoom %.1fx".format(zoom)
        try { getSystemService(Vibrator::class.java)?.vibrate(VibrationEffect.createOneShot(80, VibrationEffect.DEFAULT_AMPLITUDE)) } catch (_: Exception) {}
    }

    // ---------- self-test ----------

    private fun startTest() {
        if (testOn) return
        testOn = true; testRun++; testIdx = 0; testDone.clear(); sample = null
        mode = 0
        controls.visibility = View.GONE; testPanel.visibility = View.VISIBLE
        testResult.text = ""
        promptDistance()
    }

    /** New distance: the person sets the helper there, then picks sun or shade, which also starts the tries. */
    private fun promptDistance() {
        val st = TestPlan.CAM_STEPS[testIdx]
        val w = TestPlan.t("Helper at ${st.metres} metres, standing, wearing the ${colour.name.lowercase()} marker. Then tap Sun or Shade.",
            "Ayudante a ${st.metres} metros, de pie, con el marcador ${colourEs()}. Luego toca Sol o Sombra.")
        testWords.text = "${st.code.take(3)} · " + w
        sunBtn.visibility = View.VISIBLE; shadeBtn.visibility = View.VISIBLE
        voice.say(w)
    }

    private fun colourEs() = when (colour.name) { "Orange" -> "naranja"; "Green" -> "verde"; "Pink" -> "rosa"; else -> "azul" }

    private fun lightPicked(l: String) {
        if (!testOn || sunBtn.visibility != View.VISIBLE) return
        testLight = l
        sunBtn.visibility = View.GONE; shadeBtn.visibility = View.GONE
        runTry()
    }

    private fun runTry() {
        val run = testRun
        val st = TestPlan.CAM_STEPS[testIdx]
        val z = camera?.cameraInfo?.zoomState?.value
        val target = if (st.maxZoom) (z?.maxZoomRatio ?: 1f) else 1f
        camera?.cameraControl?.setZoomRatio(target)
        val w = if (st.tryNo == 1 && st.maxZoom) TestPlan.t("Zooming in all the way. Aim at the helper again. Try 1.", "Zoom al máximo. Apunta otra vez al ayudante. Intento 1.")
            else TestPlan.t("Aim at the helper. Try ${st.tryNo}.", "Apunta al ayudante. Intento ${st.tryNo}.")
        testWords.text = "${st.code} · $w"
        voice.say(w)
        waitVoiceThen(run) { countdown(run, 3) }
    }

    private fun waitVoiceThen(run: Int, then: () -> Unit) {
        if (run != testRun) return
        if (voice.speaking) ui.postDelayed({ waitVoiceThen(run, then) }, 200) else ui.postDelayed({ if (run == testRun) then() }, 300)
    }

    private fun countdown(run: Int, n: Int) {
        if (run != testRun) return
        if (n == 0) {
            voice.buzz(250)
            testWords.text = TestPlan.CAM_STEPS[testIdx].code + " · " + TestPlan.t("Measuring… hold still.", "Midiendo… no te muevas.")
            sample = TestPlan.CamSample()
            ui.postDelayed({ finishTry(run) }, TestPlan.SAMPLE_MS)
            return
        }
        testWords.text = TestPlan.CAM_STEPS[testIdx].code + " · $n"
        voice.buzz(60)
        ui.postDelayed({ countdown(run, n - 1) }, 1000)
    }

    private fun finishTry(run: Int) {
        if (run != testRun) return
        val st = TestPlan.CAM_STEPS[testIdx]
        val s = sample ?: return
        sample = null
        val pass = synchronized(s) { TestPlan.camPass(s) }
        testDone += st to s
        val err = s.errorPc(st.metres)
        Logbook.append(this, "camera-tests",
            "time,phone,code,real_m,zoom,light,model,frames,all_four_pc,head_pc,torso_pc,arms_pc,legs_pc,marker_colour,marker_pc,dist_median_m,dist_error_pc,pass",
            listOf(Logbook.now(), Build.MODEL, st.code, st.metres, zoom, testLight, models[model].second.removeSuffix(".task"), s.frames,
                s.pc(s.allFour, s.frames), s.pc(s.head, s.frames), s.pc(s.torso, s.frames), s.pc(s.arms, s.frames), s.pc(s.legs, s.frames),
                colour.name, s.pc(s.markerSeen, s.markerFrames), s.median(), err ?: "", pass))
        testResult.text = "${st.code}: " + (if (pass) "✓" else "✗") +
            " body ${s.pc(s.allFour, s.frames)}% · marker ${s.pc(s.markerSeen, s.markerFrames)}% · " +
            (if (s.median() > 0) "%.1f m (%+d%%)".format(Locale.US, s.median(), err) else "no distance")
        voice.say(if (pass) TestPlan.t("Got it.", "Bien.") else TestPlan.t("Missed.", "Fallado."))
        testIdx++
        if (testIdx >= TestPlan.CAM_STEPS.size) { waitVoiceThen(run) { finishTest() }; return }
        val next = TestPlan.CAM_STEPS[testIdx]
        waitVoiceThen(run) { if (next.metres != st.metres) promptDistance() else runTry() }
    }

    private fun skipDistance() {
        if (!testOn) return
        val m = TestPlan.CAM_STEPS[testIdx].metres
        testRun++; sample = null
        while (testIdx < TestPlan.CAM_STEPS.size && TestPlan.CAM_STEPS[testIdx].metres == m) testIdx++
        if (testIdx >= TestPlan.CAM_STEPS.size) finishTest() else promptDistance()
    }

    /** One line per distance: body found at 1x and at full zoom, marker seen, distance error. */
    private fun summary(): String = TestPlan.DISTANCES.mapNotNull { m ->
        val rows = testDone.filter { it.first.metres == m }
        if (rows.isEmpty()) return@mapNotNull null
        fun ok(z: Boolean) = rows.filter { it.first.maxZoom == z }.let { r -> "${r.count { TestPlan.camPass(it.second) }}/${r.size}" }
        val mk = rows.map { it.second.pc(it.second.markerSeen, it.second.markerFrames) }.average().toInt()
        val errs = rows.mapNotNull { it.second.errorPc(m) }
        "%2d m  1x %s  max %s  marker %d%%  dist %s".format(Locale.US, m, ok(false), ok(true), mk,
            if (errs.isEmpty()) "–" else "%+d%%".format(errs.sorted()[errs.size / 2]))
    }.joinToString("\n")

    private fun finishTest() {
        testRun++
        val passed = testDone.count { TestPlan.camPass(it.second) }
        val sum = summary()
        val w = TestPlan.t("Test finished. Body found in $passed of ${testDone.size} tries.", "Prueba terminada. Cuerpo encontrado en $passed de ${testDone.size} intentos.")
        Logbook.append(this, "camera-tests", "", listOf(Logbook.now(), Build.MODEL, "SUMMARY", "", "", "", "", "", "", "", "", "", "", colour.name, "", "", "", "$passed/${testDone.size}"))
        voice.say(w)
        testOn = false
        testWords.text = w
        testResult.text = sum + "\n\n" + TestPlan.t("Saved in camera-tests.csv. Back on the start screen: Save logs to Downloads.", "Guardado en camera-tests.csv. En la pantalla de inicio: Save logs to Downloads.")
        sunBtn.visibility = View.GONE; shadeBtn.visibility = View.GONE
        ui.postDelayed({ if (!testOn) { testPanel.visibility = View.GONE; controls.visibility = View.VISIBLE; saved.text = testResult.text } }, 15_000)
    }

    private fun stopTest(msg: String) {
        if (!testOn) { testPanel.visibility = View.GONE; controls.visibility = View.VISIBLE; return }
        testRun++; testOn = false; sample = null
        voice.say(msg)
        testPanel.visibility = View.GONE; controls.visibility = View.VISIBLE
        saved.text = msg + if (testDone.isNotEmpty()) "\n" + summary() else ""
    }

    // ---------- compass and tilt ----------

    override fun onResume() {
        super.onResume()
        val sm = getSystemService(SensorManager::class.java)
        sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_UI) }
    }
    override fun onPause() { super.onPause(); getSystemService(SensorManager::class.java).unregisterListener(this) }
    override fun onAccuracyChanged(s: Sensor?, a: Int) {}
    override fun onSensorChanged(e: SensorEvent) {
        val r = FloatArray(9)
        SensorManager.getRotationMatrixFromVector(r, e.values)
        // The back camera looks along the phone's -Z axis. In world terms (east, north, up):
        val east = -r[2]; val north = -r[5]; val up = -r[8]
        tiltDeg = Math.toDegrees(asin(up.coerceIn(-1f, 1f).toDouble())).toFloat()
        var h = Math.toDegrees(atan2(east.toDouble(), north.toDouble())).toFloat()
        if (h < 0) h += 360f
        headingDeg = h
    }

    override fun onDestroy() { testRun++; voice.close(); exec.execute { landmarker?.close(); landmarker = null }; super.onDestroy() }

    // ---------- drawing ----------

    inner class Overlay(c: Context) : View(c) {
        private val bone = Paint().apply { strokeWidth = 5f; style = Paint.Style.STROKE; isAntiAlias = true }
        private val dot = Paint().apply { isAntiAlias = true }
        private val box = Paint().apply { strokeWidth = 6f; style = Paint.Style.STROKE; color = Color.WHITE }
        private val ok = Color.rgb(0x22, 0xc5, 0x5e); private val no = Color.rgb(0xef, 0x44, 0x44)
        private val links = listOf(
            "torso" to listOf(11 to 12, 12 to 24, 24 to 23, 23 to 11),
            "arms" to listOf(11 to 13, 13 to 15, 12 to 14, 14 to 16),
            "legs" to listOf(23 to 25, 25 to 27, 24 to 26, 26 to 28),
            "head" to listOf(0 to 2, 0 to 5),
        )

        /** Where the 3:4 picture sits inside this view (preview is fit-centre). */
        private fun frame(): RectF {
            val aspect = 3f / 4f
            val w = width.toFloat(); val h = height.toFloat()
            return if (w / h > aspect) { val fw = h * aspect; RectF((w - fw) / 2, 0f, (w + fw) / 2, h) }
            else { val fh = w / aspect; RectF(0f, (h - fh) / 2, w, (h + fh) / 2) }
        }

        override fun onDraw(c: Canvas) {
            val f = frame()
            // Centre cross, like a sight.
            box.color = Color.argb(160, 255, 255, 255); box.strokeWidth = 2f
            c.drawLine(f.centerX() - 30, f.centerY(), f.centerX() + 30, f.centerY(), box)
            c.drawLine(f.centerX(), f.centerY() - 30, f.centerX(), f.centerY() + 30, box)
            if (mode == 0) {
                val pose = lastPose ?: return
                val b = lastBody
                for ((part, segs) in links) {
                    val found = when (part) { "torso" -> b?.torso; "arms" -> b?.arms; "legs" -> b?.legs; else -> b?.head } == true
                    bone.color = if (found) ok else no
                    for ((a, z) in segs) {
                        val pa = pose[a]; val pz = pose[z]
                        if (pa.vis < 0.3f || pz.vis < 0.3f) continue
                        c.drawLine(f.left + pa.x * f.width(), f.top + pa.y * f.height(), f.left + pz.x * f.width(), f.top + pz.y * f.height(), bone)
                    }
                }
                dot.color = if (b?.head == true) ok else no
                pose[0].let { if (it.vis >= 0.3f) c.drawCircle(f.left + it.x * f.width(), f.top + it.y * f.height(), 14f, dot) }
            } else {
                val m = lastMarker ?: return
                val bx = m.box ?: return
                box.color = colour.argb; box.strokeWidth = 6f
                c.drawRect(f.left + bx[0] * f.width(), f.top + bx[1] * f.height(), f.left + bx[2] * f.width(), f.top + bx[3] * f.height(), box)
            }
        }
    }

    // ---------- small helpers ----------

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun row(a: View, b: View) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        addView(a, LinearLayout.LayoutParams(0, -2, 1f)); addView(b, LinearLayout.LayoutParams(0, -2, 1f))
    }

    private fun spinner(items: List<String>, start: Int = 0, onPick: (Int) -> Unit) = Spinner(this).apply {
        adapter = object : ArrayAdapter<String>(this@CameraActivity, android.R.layout.simple_spinner_item, items) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View =
                (super.getView(position, convertView, parent) as TextView).apply { setTextColor(Color.WHITE); textSize = 13f }
        }.also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
        setSelection(start)
        onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) = onPick(pos)
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }
    }
}
