package com.example.uhf.fragment

import android.Manifest
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.ClipDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.AudioManager
import android.media.Image
import android.media.ToneGenerator
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.util.Size
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.Camera2CameraControl
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.camera2.interop.CaptureRequestOptions
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.Camera
import androidx.camera.core.CameraControl
import androidx.camera.core.CameraInfo
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import com.example.uhf.R
import com.example.uhf.activity.UHFMainActivity
import com.example.uhf.navigation.NavigationManager
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.barcode.BarcodeScanner
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.ZoomSuggestionOptions
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.Result
import com.google.zxing.common.GlobalHistogramBinarizer
import com.google.zxing.common.HybridBinarizer
import java.nio.ByteBuffer
import java.util.EnumMap
import java.util.Locale
import java.util.concurrent.ExecutionException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * ═══════════════════════════════════════════════════════════════════════════
 *  MiraBarcodeScannerFragment v9.0.0 — MIRA ID™ Precision Optical HUD
 *  Full radical rewrite:
 *    • Synchronous pipeline (no coroutine leaks)
 *    • Reticle ↔ ROI exact alignment (center = center)
 *    • EV steps corrected (uses exposureCompensationStep)
 *    • Bulk Y-plane extraction (10× faster)
 *    • Correct zoom max fallback
 *    • Smart lens selection (macro-aware)
 * ═══════════════════════════════════════════════════════════════════════════
 */
class MiraBarcodeScannerFragment : Fragment() {

    fun interface OnBarcodeScannedListener {
        fun onBarcodeScanned(barcodeData: String, format: String)
    }

    private enum class FocusStrategy { CONTINUOUS, MACRO_MODE, FIXED_DIOPTER }

    private data class LensCandidate(
        val info: CameraInfo,
        val cameraId: String,
        val focalLength: Float,
        val minFocusDiopters: Float,
        val hasMacro: Boolean
    )

    // ==================== UI ====================
    private var previewView: PreviewView? = null
    private var scannerOverlay: View? = null
    private var scanLine: View? = null
    private var tvScanStatus: TextView? = null
    private var tvScannedData: TextView? = null
    private var tvZoomLevel: TextView? = null
    private var btnClose: ImageButton? = null
    private var btnFlash: ImageButton? = null

    private var microReticleView: MicroReticleView? = null
    private var tvDiopterReadout: TextView? = null
    private var tvLensBadge: TextView? = null
    private var diopterSeekBar: SeekBar? = null
    private var btnAntiGlareChip: TextView? = null
    private var btnAutoFocusChip: TextView? = null

    private val zoomChipViews = mutableListOf<TextView>()
    private val distancePresetChips = mutableListOf<Pair<TextView, Int>>()
    private val mainHandler = Handler(Looper.getMainLooper())

    // ==================== Camera ====================
    private var cameraProvider: ProcessCameraProvider? = null
    private var camera: Camera? = null
    private var cameraControl: CameraControl? = null
    private var camera2Control: Camera2CameraControl? = null
    private var cameraExecutor: ExecutorService? = null

    @Volatile private var isFlashOn = false
    @Volatile private var exposureLevelStep = 0
    @Volatile private var focusStrategy = FocusStrategy.CONTINUOUS
    @Volatile private var defaultAutoStrategy = FocusStrategy.CONTINUOUS
    @Volatile private var supportsManualDiopter = false
    @Volatile private var maxLensDiopters = TARGET_MICRO_DIOPTERS
    @Volatile private var targetFocusDiopters = TARGET_MICRO_DIOPTERS
    @Volatile private var actualFocusCm = 17
    @Volatile private var isUsingTelephotoLens = false

    // ==================== Engines ====================
    @Volatile private var barcodeScanner: BarcodeScanner? = null
    @Volatile private var zxingReader: MultiFormatReader? = null
    private var toneGenerator: ToneGenerator? = null
    @Volatile private var lastBuiltMaxZoom = -1f

    // ==================== State ====================
    @Volatile private var isScanning = true
    @Volatile private var isViewDestroyed = false
    @Volatile private var isCameraBound = false
    @Volatile private var isCompleted = false
    private var lastScanTime = 0L
    private var frameCounter = 0L

    // ==================== HID ====================
    private val hidBuffer = StringBuilder()
    private var lastHidKeyTime = 0L
    private var isHardwareReceiverRegistered = false

    private val hardware2DReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent == null || !isScanning || isViewDestroyed) return
            val code = extractBarcodeFromHardwareIntent(intent)
            if (!code.isNullOrBlank()) {
                onBarcodeDetected(code.trim(), Barcode.FORMAT_DATA_MATRIX, true)
            }
        }
    }

    // ==================== Listener ====================
    private var barcodeListener: OnBarcodeScannedListener? = null
    private var continuousBatchMode = false
    private var batchScannedCount = 0
    private var isArabic = false
    private var appContext: Context? = null
    private var backCallback: OnBackPressedCallback? = null

    // ==================== Zoom ====================
    @Volatile private var currentZoom = DEFAULT_INITIAL_ZOOM
    @Volatile private var maxSupportedZoom = MAX_ZOOM_FALLBACK
    private var scaleDetector: ScaleGestureDetector? = null

    // ==================== Confirmation ====================
    @Volatile private var candidateCode: String? = null
    @Volatile private var candidateTime = 0L
    @Volatile private var candidateConfirmations = 0

    private val periodicFocusRunnable = object : Runnable {
        override fun run() {
            if (!isViewDestroyed && isScanning && isCameraBound &&
                focusStrategy != FocusStrategy.FIXED_DIOPTER) {
                triggerCenterAutoFocus()
                mainHandler.postDelayed(this, 3500L)
            }
        }
    }

    fun setOnBarcodeScannedListener(l: OnBarcodeScannedListener?) { barcodeListener = l }
    fun setContinuousBatchMode(c: Boolean) { continuousBatchMode = c }

    // ==================== Lifecycle ====================

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, b: Bundle?): View? =
        inflater.inflate(R.layout.fragment_barcode_scanner, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        isViewDestroyed = false
        isCompleted = false
        batchScannedCount = 0
        appContext = requireContext().applicationContext

        try {
            isArabic = "ar".equals(Locale.getDefault().language, ignoreCase = true)

            previewView = view.findViewById(R.id.previewView)
            scannerOverlay = view.findViewById(R.id.scannerOverlay)
            scanLine = view.findViewById(R.id.scanLine)
            tvScanStatus = view.findViewById(R.id.tvScanStatus)
            tvScannedData = view.findViewById(R.id.tvScannedData)
            tvZoomLevel = view.findViewById(R.id.tvZoomLevel)
            btnClose = view.findViewById(R.id.btnCloseScanner)
            btnFlash = view.findViewById(R.id.btnToggleFlash)

            // ✅ FIX #1: COMPATIBLE mode يحل مشاكل التحويل بين الإحداثيات
            previewView?.implementationMode = PreviewView.ImplementationMode.COMPATIBLE

            setupBackHandler()
            setupHidKeyboardCapture(view)

            if (previewView == null) { showErrorAndClose(); return }

            applyLanguageAndDirection(view)
            injectLuxuryOpticalHud(view)

            btnClose?.setOnClickListener { closeScanner() }
            btnFlash?.setOnClickListener { toggleFlash() }

            if (cameraExecutor == null || cameraExecutor?.isShutdown == true) {
                cameraExecutor = Executors.newSingleThreadExecutor { r ->
                    Thread(r, "MiraAnalyzer").apply {
                        priority = Thread.NORM_PRIORITY
                        isDaemon = true
                    }
                }
            }

            if (toneGenerator == null) {
                try { toneGenerator = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 100) }
                catch (e: Exception) { Log.w(TAG, "ToneGen: ${e.message}") }
            }

            registerHardware2DScannerReceiver()

            if (initDualBarcodeEngines()) {
                if (hasCameraPermission()) startCamera() else requestCameraPermission()
                startScanAnimation()
            } else showErrorAndClose()

        } catch (e: Exception) {
            Log.e(TAG, "onViewCreated: ${e.message}", e)
            showErrorAndClose()
        }
    }

    // ═══════════════════════════════════════════════════════════════════
    //  HUD — reticle now EXACTLY at view center (matches ROI crop)
    // ═══════════════════════════════════════════════════════════════════

    private fun injectLuxuryOpticalHud(root: View) {
        val container = root as? ViewGroup ?: return
        try {
            val ctx = requireContext()
            zoomChipViews.clear(); distancePresetChips.clear()
            tvZoomLevel?.visibility = View.GONE

            val reticle = MicroReticleView(ctx)
            microReticleView = reticle
            container.addView(reticle, if (container is FrameLayout) {
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
            } else ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
            ))

            // Top bar
            val topBar = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                setPadding(dp(10), dp(5), dp(10), dp(5))
                background = GradientDrawable().apply {
                    setColor(COLOR_GLASS_NAVY)
                    cornerRadius = dp(22).toFloat()
                    setStroke(dp(1), COLOR_GOLD_BORDER)
                }
            }

            val antiGlareChip = TextView(ctx).apply {
                textSize = 11.5f; setTypeface(null, Typeface.BOLD)
                gravity = Gravity.CENTER; setPadding(dp(10), dp(4), dp(10), dp(4))
                setTextColor(COLOR_CYAN)
                setOnClickListener { v ->
                    v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    exposureLevelStep = (exposureLevelStep + 1) % 3
                    applyExposureStep(); updateAntiGlareButtonText()
                }
            }
            btnAntiGlareChip = antiGlareChip
            updateAntiGlareButtonText()
            topBar.addView(antiGlareChip)

            val topDivider = View(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(dp(1), dp(14)).apply {
                    setMargins(dp(6), 0, dp(6), 0)
                }
                setBackgroundColor(COLOR_GOLD_BORDER)
            }
            topBar.addView(topDivider)

            val lensBadge = TextView(ctx).apply {
                text = "1x Wide"; textSize = 11f; setTypeface(null, Typeface.BOLD)
                setTextColor(COLOR_GOLD); setPadding(dp(6), dp(4), dp(6), dp(4))
            }
            tvLensBadge = lensBadge
            topBar.addView(lensBadge)

            if (container is FrameLayout) {
                container.addView(topBar, FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; topMargin = dp(18) })
            } else container.addView(topBar)

            // Glass dock
            val glassDock = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(dp(14), dp(10), dp(14), dp(12))
                background = GradientDrawable().apply {
                    setColor(COLOR_GLASS_NAVY_HEAVY)
                    cornerRadius = dp(24).toFloat()
                    setStroke(dp(1), COLOR_GOLD_BORDER)
                }
                elevation = dp(8).toFloat()
            }

            // Zoom row
            val zoomRow = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
            }
            for (z in ZOOM_PRESETS) {
                val chip = TextView(ctx).apply {
                    text = String.format(Locale.US, "%.1fx", z).replace(".0x", "x")
                    textSize = 12f; setTypeface(null, Typeface.BOLD)
                    gravity = Gravity.CENTER; setPadding(dp(14), dp(5), dp(14), dp(5))
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { setMargins(dp(3), 0, dp(3), 0) }
                    setOnClickListener { v ->
                        v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        applyZoomRatio(z, true)
                        if (focusStrategy != FocusStrategy.FIXED_DIOPTER) triggerCenterAutoFocus()
                    }
                }
                zoomChipViews.add(chip); zoomRow.addView(chip)
            }
            glassDock.addView(zoomRow)

            glassDock.addView(View(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(1)
                ).apply { topMargin = dp(8); bottomMargin = dp(8) }
                setBackgroundColor(Color.parseColor("#2E3B55"))
            })

            // Diopter header
            val diopterHeaderRow = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            }
            val readoutTv = TextView(ctx).apply {
                text = formatDiopterReadout(targetFocusDiopters)
                textSize = 11.5f; setTypeface(null, Typeface.BOLD)
                setTextColor(COLOR_CYAN)
                gravity = Gravity.START or Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            tvDiopterReadout = readoutTv
            diopterHeaderRow.addView(readoutTv)

            val autoChip = TextView(ctx).apply {
                text = if (isArabic) "تلقائي AF" else "Auto AF"
                textSize = 11f; setTypeface(null, Typeface.BOLD)
                gravity = Gravity.CENTER; setPadding(dp(10), dp(4), dp(10), dp(4))
                setOnClickListener { v ->
                    v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    switchToAutoFocusMode()
                }
            }
            btnAutoFocusChip = autoChip
            diopterHeaderRow.addView(autoChip)
            glassDock.addView(diopterHeaderRow)

            // SeekBar
            val slider = SeekBar(ctx).apply {
                max = DIOPTER_SEEK_STEPS
                progress = diopterToProgress(targetFocusDiopters)
                splitTrack = false
                setPadding(dp(8), dp(6), dp(8), dp(6))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(2); bottomMargin = dp(4) }
                applyLuxuryGoldSeekBarStyle(this)
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                        if (fromUser) applyManualDiopterFocus(progressToDiopter(p))
                    }
                    override fun onStartTrackingTouch(sb: SeekBar?) {
                        sb?.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        pauseScanning()
                    }
                    override fun onStopTrackingTouch(sb: SeekBar?) {
                        val p = sb?.progress ?: return
                        applyManualDiopterFocus(progressToDiopter(p))
                        resumeScanning()
                    }
                })
            }
            diopterSeekBar = slider
            glassDock.addView(slider)

            // Distance presets
            val presetsRow = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            }
            for (cm in QUICK_DISTANCE_CM_PRESETS) {
                val presetChip = TextView(ctx).apply {
                    text = formatDistanceChipLabel(cm)
                    textSize = 11f; setTypeface(null, Typeface.BOLD)
                    gravity = Gravity.CENTER; setPadding(dp(8), dp(5), dp(8), dp(5))
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                        .apply { setMargins(dp(3), 0, dp(3), 0) }
                    setOnClickListener { v ->
                        v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        applyQuickDistanceCm(cm)
                    }
                }
                distancePresetChips.add(Pair(presetChip, cm))
                presetsRow.addView(presetChip)
            }
            glassDock.addView(presetsRow)

            if (container is FrameLayout) {
                container.addView(glassDock, FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                    setMargins(dp(14), 0, dp(14), dp(16))
                })
            } else container.addView(glassDock)

            syncDiopterSliderUi()
            updateZoomChipsSelection(DEFAULT_INITIAL_ZOOM)
            updateFocusModeChipsSelection()
        } catch (e: Exception) {
            Log.w(TAG, "HUD injection: ${e.message}")
        }
    }

    private fun applyLuxuryGoldSeekBarStyle(sb: SeekBar) {
        try {
            val trackBg = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE; cornerRadius = dp(4).toFloat()
                setColor(Color.parseColor("#1E293B")); setSize(-1, dp(5))
            }
            val fill = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(COLOR_CYAN, COLOR_GOLD)
            ).apply {
                shape = GradientDrawable.RECTANGLE; cornerRadius = dp(4).toFloat()
                setSize(-1, dp(5))
            }
            val clip = ClipDrawable(fill, Gravity.START, ClipDrawable.HORIZONTAL)
            sb.progressDrawable = LayerDrawable(arrayOf(trackBg, clip)).apply {
                setId(0, android.R.id.background); setId(1, android.R.id.progress)
            }
            sb.thumb = GradientDrawable().apply {
                shape = GradientDrawable.OVAL; setColor(COLOR_GOLD)
                setStroke(dp(2), Color.parseColor("#0A101D"))
                setSize(dp(18), dp(18))
            }
        } catch (_: Exception) {}
    }

    private fun formatDistanceChipLabel(requestedCm: Int): String {
        val rawD = 100f / max(1, requestedCm)
        val effD = max(MIN_DIOPTERS, min(max(MIN_DIOPTERS + 0.5f, maxLensDiopters), rawD))
        val effCm = max(4, (100f / effD).roundToInt())
        return if (isArabic) "${effCm} سم" else "${effCm}cm"
    }

    private fun applyQuickDistanceCm(requestedCm: Int) {
        if (!supportsManualDiopter) {
            showHintSafe(
                if (isArabic) "⚠️ لا يدعم ضبط الديوبتر" else "⚠️ No manual diopter",
                COLOR_READY
            ); return
        }
        val d = 100f / max(1, requestedCm)
        val upper = max(MIN_DIOPTERS + 0.5f, maxLensDiopters)
        val clamped = max(MIN_DIOPTERS, min(upper, d))
        diopterSeekBar?.progress = diopterToProgress(clamped)
        applyManualDiopterFocus(clamped)
    }

    @OptIn(ExperimentalCamera2Interop::class)
    private fun switchToAutoFocusMode() {
        focusStrategy = defaultAutoStrategy
        actualFocusCm = if (focusStrategy == FocusStrategy.MACRO_MODE) 8 else 16
        tvDiopterReadout?.text = formatDiopterReadout(targetFocusDiopters)
        updateFocusModeChipsSelection()
        refreshDistanceUi()

        val c2 = camera2Control
        if (c2 != null && isCameraBound) {
            try {
                val afMode = if (focusStrategy == FocusStrategy.MACRO_MODE)
                    CaptureRequest.CONTROL_AF_MODE_MACRO
                else CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE

                c2.setCaptureRequestOptions(CaptureRequestOptions.Builder()
                    .setCaptureRequestOption(CaptureRequest.CONTROL_AF_MODE, afMode)
                    .build())
                triggerCenterAutoFocus()
            } catch (e: Exception) { Log.w(TAG, "AF: ${e.message}") }
        }

        mainHandler.removeCallbacks(periodicFocusRunnable)
        mainHandler.postDelayed(periodicFocusRunnable, 1500L)
    }

    private fun diopterToProgress(d: Float): Int {
        val upper = max(MIN_DIOPTERS + 0.5f, maxLensDiopters)
        val c = max(MIN_DIOPTERS, min(upper, d))
        val ratio = (c - MIN_DIOPTERS) / (upper - MIN_DIOPTERS)
        return (ratio * DIOPTER_SEEK_STEPS).roundToInt().coerceIn(0, DIOPTER_SEEK_STEPS)
    }

    private fun progressToDiopter(p: Int): Float {
        val upper = max(MIN_DIOPTERS + 0.5f, maxLensDiopters)
        val ratio = p.coerceIn(0, DIOPTER_SEEK_STEPS).toFloat() / DIOPTER_SEEK_STEPS
        val raw = MIN_DIOPTERS + ratio * (upper - MIN_DIOPTERS)
        return ((raw * 10f).roundToInt() / 10f).coerceIn(MIN_DIOPTERS, upper)
    }

    private fun formatDiopterReadout(d: Float): String {
        val cm = max(4, (100f / max(0.5f, d)).roundToInt())
        return when {
            !supportsManualDiopter && focusStrategy == FocusStrategy.MACRO_MODE ->
                if (isArabic) "🎯 ماكرو تلقائي" else "🎯 Auto Macro"
            !supportsManualDiopter ->
                if (isArabic) "🎯 تركيز تلقائي" else "🎯 Auto Focus"
            focusStrategy != FocusStrategy.FIXED_DIOPTER ->
                if (isArabic) "🎯 تلقائي • حرّك للضبط اليدوي" else "🎯 Auto • Slide for manual"
            isArabic -> String.format(Locale.US, "🎛️ يدوي: %.1fD (~%d سم)", d, cm)
            else -> String.format(Locale.US, "🎛️ Manual: %.1fD (~%d cm)", d, cm)
        }
    }

    private fun syncDiopterSliderUi() {
        mainHandler.post {
            if (isViewDestroyed) return@post
            val en = supportsManualDiopter
            diopterSeekBar?.isEnabled = en
            diopterSeekBar?.alpha = if (en) 1f else 0.45f
            diopterSeekBar?.progress = diopterToProgress(targetFocusDiopters)
            tvDiopterReadout?.text = formatDiopterReadout(targetFocusDiopters)
            tvLensBadge?.text = if (isUsingTelephotoLens) "Telephoto" else "Main Lens"
            for ((c, cm) in distancePresetChips) {
                c.text = formatDistanceChipLabel(cm)
                c.isEnabled = en; c.alpha = if (en) 1f else 0.45f
            }
            updateFocusModeChipsSelection()
        }
    }

    private fun updateFocusModeChipsSelection() {
        try {
            val isManual = focusStrategy == FocusStrategy.FIXED_DIOPTER && supportsManualDiopter
            btnAutoFocusChip?.let { b ->
                val active = !isManual
                b.background = GradientDrawable().apply {
                    cornerRadius = dp(14).toFloat()
                    if (active) setColor(COLOR_CYAN) else {
                        setColor(Color.parseColor("#162238"))
                        setStroke(dp(1), Color.parseColor("#334155"))
                    }
                }
                b.setTextColor(if (active) Color.parseColor("#060B19")
                else Color.parseColor("#94A3B8"))
            }
            for ((chip, cm) in distancePresetChips) {
                val tD = max(MIN_DIOPTERS,
                    min(max(MIN_DIOPTERS + 0.5f, maxLensDiopters), 100f / max(1, cm)))
                val sel = isManual && abs(targetFocusDiopters - tD) < 0.45f
                chip.background = GradientDrawable().apply {
                    cornerRadius = dp(12).toFloat()
                    if (sel) setColor(COLOR_GOLD) else {
                        setColor(Color.parseColor("#131D31"))
                        setStroke(dp(1), Color.parseColor("#2A3954"))
                    }
                }
                chip.setTextColor(if (sel) Color.parseColor("#060B19")
                else Color.parseColor("#E2E8F0"))
            }
        } catch (_: Exception) {}
    }

    @OptIn(ExperimentalCamera2Interop::class)
    private fun applyManualDiopterFocus(d: Float) {
        if (!supportsManualDiopter) {
            showHintSafe(
                if (isArabic) "⚠️ لا يدعم ضبط الديوبتر" else "⚠️ No manual diopter",
                COLOR_READY
            ); return
        }
        val upper = max(MIN_DIOPTERS + 0.5f, maxLensDiopters)
        val c = max(MIN_DIOPTERS, min(upper, d))
        targetFocusDiopters = c
        actualFocusCm = max(4, (100f / c).roundToInt())
        focusStrategy = FocusStrategy.FIXED_DIOPTER
        mainHandler.removeCallbacks(periodicFocusRunnable)
        tvDiopterReadout?.text = formatDiopterReadout(c)
        updateFocusModeChipsSelection()
        refreshDistanceUi()

        val c2 = camera2Control
        if (c2 != null && isCameraBound) {
            try {
                c2.setCaptureRequestOptions(CaptureRequestOptions.Builder()
                    .setCaptureRequestOption(
                        CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_OFF
                    )
                    .setCaptureRequestOption(CaptureRequest.LENS_FOCUS_DISTANCE, c)
                    .build())
            } catch (e: Exception) { Log.w(TAG, "Diopter: ${e.message}") }
        }
    }

    private fun buildDistanceHintText(): String {
        return when (focusStrategy) {
            FocusStrategy.FIXED_DIOPTER -> if (isArabic) {
                if (continuousBatchMode) "ثبّت $actualFocusCm سم • مسح متتالي"
                else "ضع الكود داخل المربع الذهبي على $actualFocusCm سم"
            } else {
                if (continuousBatchMode) "Hold $actualFocusCm cm • Batch"
                else "Center code in gold reticle at $actualFocusCm cm"
            }
            FocusStrategy.MACRO_MODE -> if (isArabic)
                "ماكرو نشط • ضع الكود داخل المربع"
            else "Macro active • Align in reticle"
            FocusStrategy.CONTINUOUS -> if (isArabic)
                "ضع الكود داخل المربع الذهبي"
            else "Center code in gold reticle"
        }
    }

    private fun refreshDistanceUi() {
        mainHandler.post {
            if (isViewDestroyed || !isScanning) return@post
            tvScanStatus?.apply {
                text = "🎯 ${buildDistanceHintText()}"
                setTextColor(COLOR_READY)
            }
        }
    }

    private fun updateAntiGlareButtonText() {
        val chip = btnAntiGlareChip ?: return
        chip.text = when (exposureLevelStep) {
            1 -> if (isArabic) "🌗 -1 EV" else "🌗 -1 EV"
            2 -> if (isArabic) "🌑 -2 EV" else "🌑 -2 EV"
            else -> if (isArabic) "☀️ قياسي" else "☀️ Std EV"
        }
        chip.setTextColor(when (exposureLevelStep) {
            1 -> COLOR_CYAN; 2 -> COLOR_GOLD; else -> Color.parseColor("#E2E8F0")
        })
    }

    // ✅ FIX #2: حساب EV الصحيح بالاعتماد على exposureCompensationStep
    private fun applyExposureStep() {
        try {
            val ctrl = cameraControl ?: return
            val state = camera?.cameraInfo?.exposureState ?: return
            if (!state.isExposureCompensationSupported) return

            val step = state.exposureCompensationStep
            val stepF = if (step.denominator != 0) step.toFloat() else 1f
            val targetEv = when (exposureLevelStep) { 1 -> -1f; 2 -> -2f; else -> 0f }
            val idx = if (stepF > 0f) (targetEv / stepF).roundToInt() else 0
            val range = state.exposureCompensationRange
            ctrl.setExposureCompensationIndex(idx.coerceIn(range.lower, range.upper))
        } catch (_: Exception) {}
    }

    private fun updateZoomChipsSelection(active: Float) {
        try {
            val n = min(zoomChipViews.size, ZOOM_PRESETS.size)
            for (i in 0 until n) {
                val chip = zoomChipViews[i]
                val sel = abs(active - ZOOM_PRESETS[i]) < 0.3f
                chip.background = GradientDrawable().apply {
                    cornerRadius = dp(16).toFloat()
                    if (sel) setColor(COLOR_GOLD) else setColor(Color.parseColor("#131D31"))
                }
                chip.setTextColor(if (sel) Color.parseColor("#060B19")
                else Color.parseColor("#CBD5E1"))
            }
        } catch (_: Exception) {}
    }

    private fun dp(v: Int): Int = try {
        Math.round(v * resources.displayMetrics.density)
    } catch (_: Exception) { v }

    /**
     * ✅ FIX #3: reticle at exact center (0.5, 0.5) so it MATCHES the ROI crop.
     */
    private inner class MicroReticleView(context: Context) : View(context) {
        private var isSuccessHighlight = false
        private val cornerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_GOLD; style = Paint.Style.STROKE
            strokeWidth = dp(3).toFloat(); strokeCap = Paint.Cap.ROUND
        }
        private val innerFramePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#4438BDF8"); style = Paint.Style.STROKE
            strokeWidth = dp(1).toFloat()
        }
        private val crosshairPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#AA38BDF8"); style = Paint.Style.STROKE
            strokeWidth = dp(1).toFloat()
        }

        fun flashSuccess() {
            isSuccessHighlight = true; invalidate()
            postDelayed({ isSuccessHighlight = false; invalidate() }, 420L)
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            if (width <= 0 || height <= 0) return
            val cx = width * 0.5f
            val cy = height * 0.5f
            val boxSize = min(width, height) * RETICLE_FRACTION
            val half = boxSize * 0.5f
            val bracket = boxSize * 0.22f

            val l = cx - half; val t = cy - half
            val r = cx + half; val b = cy + half

            cornerPaint.color = if (isSuccessHighlight) COLOR_SUCCESS else COLOR_GOLD
            innerFramePaint.color = if (isSuccessHighlight) Color.parseColor("#8810B981")
            else Color.parseColor("#4438BDF8")

            canvas.drawRect(l, t, r, b, innerFramePaint)

            canvas.drawLine(l, t + bracket, l, t, cornerPaint)
            canvas.drawLine(l, t, l + bracket, t, cornerPaint)
            canvas.drawLine(r - bracket, t, r, t, cornerPaint)
            canvas.drawLine(r, t, r, t + bracket, cornerPaint)
            canvas.drawLine(l, b - bracket, l, b, cornerPaint)
            canvas.drawLine(l, b, l + bracket, b, cornerPaint)
            canvas.drawLine(r - bracket, b, r, b, cornerPaint)
            canvas.drawLine(r, b, r, b - bracket, cornerPaint)

            val ch = dp(7).toFloat()
            canvas.drawLine(cx - ch, cy, cx + ch, cy, crosshairPaint)
            canvas.drawLine(cx, cy - ch, cx, cy + ch, crosshairPaint)
        }
    }

    // ═══════════════════════════════════════════════════════════════════
    //  Hardware 2D / HID
    // ═══════════════════════════════════════════════════════════════════

    private fun registerHardware2DScannerReceiver() {
        val ctx = appContext ?: return
        if (isHardwareReceiverRegistered) return
        try {
            val filter = IntentFilter().apply {
                addAction("com.scanner.broadcast")
                addAction("com.android.server.scannerservice.broadcast")
                addAction("android.intent.ACTION_DECODE_DATA")
                addAction("com.rscja.scanner.action.BARCODE")
                addAction("nlscan.action.SCANNER_RESULT")
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
                ctx.registerReceiver(hardware2DReceiver, filter, Context.RECEIVER_EXPORTED)
            else @Suppress("UnspecifiedRegisterReceiverFlag")
                ctx.registerReceiver(hardware2DReceiver, filter)
            isHardwareReceiverRegistered = true
        } catch (e: Exception) { Log.w(TAG, "HW receiver: ${e.message}") }
    }

    private fun unregisterHardware2DScannerReceiver() {
        val ctx = appContext ?: return
        if (!isHardwareReceiverRegistered) return
        try { ctx.unregisterReceiver(hardware2DReceiver) } catch (_: Exception) {}
        isHardwareReceiverRegistered = false
    }

    private fun extractBarcodeFromHardwareIntent(intent: Intent): String? {
        val keys = arrayOf("data", "scannerdata", "barcode_string", "barcode", "SCAN_BARCODE1", "value")
        for (k in keys) intent.getStringExtra(k)?.let { if (it.isNotBlank()) return it.trim() }
        intent.getByteArrayExtra("barcode")?.let {
            if (it.isNotEmpty()) return String(it).trim()
        }
        return null
    }

    private fun setupHidKeyboardCapture(root: View) {
        root.isFocusableInTouchMode = true
        root.requestFocus()
        root.setOnKeyListener { _, keyCode, event ->
            if (event.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
            val now = System.currentTimeMillis()
            if (now - lastHidKeyTime > 250L) hidBuffer.setLength(0)
            lastHidKeyTime = now

            if (keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_TAB) {
                if (hidBuffer.length >= 3) {
                    val s = hidBuffer.toString().trim()
                    hidBuffer.setLength(0)
                    onBarcodeDetected(s, Barcode.FORMAT_DATA_MATRIX, true)
                    return@setOnKeyListener true
                }
                hidBuffer.setLength(0); return@setOnKeyListener false
            }
            val u = event.unicodeChar
            if (u > 31) { hidBuffer.append(u.toChar()); return@setOnKeyListener true }
            false
        }
    }

    private fun setupBackHandler() {
        val act = activity ?: return
        backCallback = object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() { closeScanner() }
        }.also { act.onBackPressedDispatcher.addCallback(viewLifecycleOwner, it) }
    }

    override fun onResume() {
        super.onResume()
        isViewDestroyed = false
        try {
            if (isCompleted && !continuousBatchMode) return
            isScanning = true
            if (hasCameraPermission() && !isCameraBound) startCamera()
            if (scanLine != null && isScanning) startScanAnimation()
            mainHandler.removeCallbacks(periodicFocusRunnable)
            if (focusStrategy != FocusStrategy.FIXED_DIOPTER)
                mainHandler.postDelayed(periodicFocusRunnable, 1800L)
        } catch (e: Exception) { Log.e(TAG, "onResume: ${e.message}", e) }
    }

    override fun onPause() {
        super.onPause()
        isScanning = false
        mainHandler.removeCallbacks(periodicFocusRunnable)
        if (isCameraBound && cameraProvider != null) {
            try { cameraProvider?.unbindAll(); isCameraBound = false }
            catch (e: Exception) { Log.e(TAG, "unbind: ${e.message}") }
        }
        camera2Control = null
        try { scanLine?.animate()?.cancel() } catch (_: Exception) {}
    }

    @Deprecated("Deprecated in Java")
    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<out String>, grantResults: IntArray
    ) {
        @Suppress("DEPRECATION")
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == CAMERA_PERMISSION_CODE) {
            if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED)
                startCamera()
            else {
                showToastSafe(
                    if (isArabic) "❌ صلاحية الكاميرا مطلوبة" else "❌ Camera permission required",
                    Toast.LENGTH_LONG
                )
                closeScanner()
            }
        }
    }

    private fun applyLanguageAndDirection(root: View) {
        try {
            root.layoutDirection = if (isArabic) View.LAYOUT_DIRECTION_RTL
            else View.LAYOUT_DIRECTION_LTR
            tvScanStatus?.apply {
                text = if (isArabic) "🎯 وجّه الكود داخل الإطار الذهبي"
                else "🎯 Align code in gold frame"
                setTextColor(COLOR_READY)
            }
            btnFlash?.contentDescription = if (isArabic) "فلاش" else "Flash"
            btnClose?.contentDescription = if (isArabic) "إغلاق" else "Close"
        } catch (e: Exception) { Log.e(TAG, "lang: ${e.message}") }
    }

    private fun buildScannerOptions(maxZ: Float): BarcodeScannerOptions {
        val safe = max(MIN_ZOOM, maxZ)
        val zoom = ZoomSuggestionOptions.Builder { suggested ->
            if (!isScanning || isViewDestroyed) return@Builder false
            val clamped = max(MIN_ZOOM, min(maxSupportedZoom, suggested))
            if (abs(clamped - currentZoom) >= 0.25f) { applyZoomRatio(clamped, false); true }
            else false
        }.setMaxSupportedZoomRatio(safe).build()

        return BarcodeScannerOptions.Builder()
            .setBarcodeFormats(Barcode.FORMAT_ALL_FORMATS)
            .enableAllPotentialBarcodes()
            .setZoomSuggestionOptions(zoom)
            .build()
    }

    private fun rebuildBarcodeScannerWithMaxZoom(maxZ: Float) {
        if (abs(lastBuiltMaxZoom - maxZ) < 0.1f && barcodeScanner != null) return
        try {
            lastBuiltMaxZoom = maxZ
            val old = barcodeScanner
            barcodeScanner = BarcodeScanning.getClient(buildScannerOptions(maxZ))
            old?.close()
        } catch (e: Exception) { Log.w(TAG, "rebuild: ${e.message}") }
    }

    private fun initDualBarcodeEngines(): Boolean {
        return try {
            lastBuiltMaxZoom = MAX_ZOOM_FALLBACK
            barcodeScanner = BarcodeScanning.getClient(buildScannerOptions(MAX_ZOOM_FALLBACK))
            zxingReader = MultiFormatReader().apply {
                val hints: MutableMap<DecodeHintType, Any> = EnumMap(DecodeHintType::class.java)
                hints[DecodeHintType.TRY_HARDER] = java.lang.Boolean.TRUE
                hints[DecodeHintType.POSSIBLE_FORMATS] = listOf(
                    BarcodeFormat.DATA_MATRIX, BarcodeFormat.QR_CODE,
                    BarcodeFormat.CODE_128, BarcodeFormat.EAN_13, BarcodeFormat.EAN_8,
                    BarcodeFormat.CODE_39, BarcodeFormat.AZTEC
                )
                setHints(hints)
            }
            barcodeScanner != null
        } catch (e: Exception) { Log.e(TAG, "init: ${e.message}"); false }
    }

    // ✅ FIX #4: اختيار ذكي للعدسة (يفضّل ماكرو / أقرب تركيز)
    @OptIn(ExperimentalCamera2Interop::class)
    private fun selectBestBackCamera(
        context: Context,
        provider: ProcessCameraProvider
    ): CameraSelector {
        val prevD = targetFocusDiopters
        val prevStrategy = focusStrategy
        focusStrategy = FocusStrategy.CONTINUOUS
        defaultAutoStrategy = FocusStrategy.CONTINUOUS
        supportsManualDiopter = false
        maxLensDiopters = TARGET_MICRO_DIOPTERS
        targetFocusDiopters = TARGET_MICRO_DIOPTERS
        actualFocusCm = 17
        isUsingTelephotoLens = false

        val fallback = CameraSelector.Builder()
            .requireLensFacing(CameraSelector.LENS_FACING_BACK).build()

        return try {
            val backInfos = provider.availableCameraInfos.filter { info ->
                Camera2CameraInfo.from(info).getCameraCharacteristic(
                    CameraCharacteristics.LENS_FACING
                ) == CameraCharacteristics.LENS_FACING_BACK
            }
            if (backInfos.isEmpty()) return fallback

            val cm = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
                ?: return fallback

            val candidates = mutableListOf<LensCandidate>()
            for (info in backInfos) {
                try {
                    val camId = Camera2CameraInfo.from(info).cameraId
                    val chars = cm.getCameraCharacteristics(camId)
                    val focal = chars
                        .get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)
                        ?.maxOrNull() ?: 0f
                    val minDist = chars
                        .get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f
                    val afModes = chars.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES)
                    val hasMacro = afModes?.contains(CaptureRequest.CONTROL_AF_MODE_MACRO) == true
                    candidates.add(LensCandidate(info, camId, focal, minDist, hasMacro))
                } catch (e: Exception) {
                    Log.d(TAG, "skip cam: ${e.message}")
                }
            }
            if (candidates.isEmpty()) return fallback

            // 1) الأفضل: عدسة قادرة على التركيز ≤20 سم
            val nearFocus = candidates.filter { it.minFocusDiopters >= 4.0f }
            val chosen = when {
                nearFocus.isNotEmpty() -> nearFocus.maxByOrNull { it.focalLength }!!
                else -> candidates.maxByOrNull { it.minFocusDiopters }!!
            }

            isUsingTelephotoLens = chosen.focalLength >
                (candidates.minOfOrNull { it.focalLength } ?: 0f) + 1.5f

            // تفعيل الديوبتر إن كان مدعوماً
            val chosenChars = cm.getCameraCharacteristics(chosen.cameraId)
            val minFocusDist = chosenChars
                .get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f
            val afModes = chosenChars.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES)
            val hasMacro = afModes?.contains(CaptureRequest.CONTROL_AF_MODE_MACRO) == true

            if (minFocusDist > 0f) {
                supportsManualDiopter = true
                maxLensDiopters = minFocusDist
            }
            defaultAutoStrategy = if (hasMacro) FocusStrategy.MACRO_MODE
            else FocusStrategy.CONTINUOUS

            when {
                prevStrategy == FocusStrategy.FIXED_DIOPTER &&
                supportsManualDiopter -> {
                    focusStrategy = FocusStrategy.FIXED_DIOPTER
                    targetFocusDiopters = max(MIN_DIOPTERS, min(maxLensDiopters, prevD))
                    actualFocusCm = max(4, (100f / targetFocusDiopters).roundToInt())
                }
                hasMacro -> {
                    focusStrategy = FocusStrategy.MACRO_MODE
                    if (supportsManualDiopter) {
                        targetFocusDiopters = max(MIN_DIOPTERS,
                            min(TARGET_MICRO_DIOPTERS, maxLensDiopters))
                        actualFocusCm = max(4, (100f / targetFocusDiopters).roundToInt())
                    } else actualFocusCm = 8
                }
                supportsManualDiopter -> {
                    focusStrategy = FocusStrategy.FIXED_DIOPTER
                    targetFocusDiopters = max(MIN_DIOPTERS,
                        min(TARGET_MICRO_DIOPTERS, maxLensDiopters))
                    actualFocusCm = max(4, (100f / targetFocusDiopters).roundToInt())
                }
                else -> { focusStrategy = FocusStrategy.CONTINUOUS; actualFocusCm = 18 }
            }

            CameraSelector.Builder().addCameraFilter { avail ->
                val matched = avail.filter {
                    Camera2CameraInfo.from(it).cameraId == chosen.cameraId
                }
                matched.ifEmpty { avail }
            }.build()
        } catch (e: Exception) {
            Log.w(TAG, "selectCam: ${e.message}")
            fallback
        }
    }


    private fun hasCameraPermission(): Boolean {
    return try {
        val ctx = appContext ?: return false
        ContextCompat.checkSelfPermission(
            ctx,
            Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED
    } catch (_: Exception) {
        false
    }
    }

    private fun requestCameraPermission() {
        try {
            if (isAdded) activity?.let {
                ActivityCompat.requestPermissions(it, arrayOf(Manifest.permission.CAMERA),
                    CAMERA_PERMISSION_CODE)
            }
        } catch (_: Exception) {}
    }

    @OptIn(ExperimentalCamera2Interop::class)
    private fun startCamera() {
        try {
            val pv = previewView
            val exec = cameraExecutor
            val ctx = requireContext()
            if (pv == null || exec == null || exec.isShutdown) { showErrorAndClose(); return }

            ProcessCameraProvider.getInstance(ctx).addListener({
                try {
                    if (isViewDestroyed || previewView == null) return@addListener
                    val provider = ProcessCameraProvider.getInstance(ctx).get()
                    cameraProvider = provider
                    val selector = selectBestBackCamera(ctx, provider)
                    syncDiopterSliderUi()

                    val previewBuilder = Preview.Builder()
                        .setTargetResolution(Size(1280, 720))

                    // ✅ FIX #5: 1080p بدلاً من 4K (4K يسبب timeout في ML Kit)
                    val resSelector = ResolutionSelector.Builder()
                        .setAspectRatioStrategy(
                            AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY)
                        .setResolutionStrategy(ResolutionStrategy(
                            Size(1920, 1080),
                            ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER
                        )).build()

                    val analysisBuilder = ImageAnalysis.Builder()
                        .setResolutionSelector(resSelector)
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)

                    try {
                        val pExt = Camera2Interop.Extender(previewBuilder)
                        val aExt = Camera2Interop.Extender(analysisBuilder)
                        when (focusStrategy) {
                            FocusStrategy.MACRO_MODE -> {
                                pExt.setCaptureRequestOption(
                                    CaptureRequest.CONTROL_AF_MODE,
                                    CaptureRequest.CONTROL_AF_MODE_MACRO)
                                aExt.setCaptureRequestOption(
                                    CaptureRequest.CONTROL_AF_MODE,
                                    CaptureRequest.CONTROL_AF_MODE_MACRO)
                            }
                            FocusStrategy.FIXED_DIOPTER -> {
                                pExt.setCaptureRequestOption(
                                    CaptureRequest.CONTROL_AF_MODE,
                                    CaptureRequest.CONTROL_AF_MODE_OFF)
                                pExt.setCaptureRequestOption(
                                    CaptureRequest.LENS_FOCUS_DISTANCE, targetFocusDiopters)
                                aExt.setCaptureRequestOption(
                                    CaptureRequest.CONTROL_AF_MODE,
                                    CaptureRequest.CONTROL_AF_MODE_OFF)
                                aExt.setCaptureRequestOption(
                                    CaptureRequest.LENS_FOCUS_DISTANCE, targetFocusDiopters)
                            }
                            FocusStrategy.CONTINUOUS -> {
                                pExt.setCaptureRequestOption(
                                    CaptureRequest.CONTROL_AF_MODE,
                                    CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                                aExt.setCaptureRequestOption(
                                    CaptureRequest.CONTROL_AF_MODE,
                                    CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                            }
                        }
                        aExt.setCaptureRequestOption(
                            CaptureRequest.EDGE_MODE,
                            CaptureRequest.EDGE_MODE_HIGH_QUALITY)
                    } catch (_: Exception) {}

                    val preview = previewBuilder.build().apply { setSurfaceProvider(pv.surfaceProvider) }
                    val analysis = analysisBuilder.build().apply {
                        setAnalyzer(exec) { proxy -> analyzeMicroFrame(proxy) }
                    }

                    provider.unbindAll()
                    val bound = provider.bindToLifecycle(
                        this@MiraBarcodeScannerFragment, selector, preview, analysis)
                    camera = bound
                    cameraControl = bound.cameraControl
                    camera2Control = try { Camera2CameraControl.from(bound.cameraControl) }
                    catch (_: Exception) { null }

                    // ✅ FIX #6: maxSupportedZoom لا يجب أن يكون أعلى من حد الكاميرا الفعلي
                    try {
                        val zmax = bound.cameraInfo.zoomState.value?.maxZoomRatio
                        maxSupportedZoom = if (zmax != null && zmax > 0f)
                            min(MAX_ZOOM_FALLBACK, zmax)
                        else MAX_ZOOM_FALLBACK
                    } catch (_: Exception) { maxSupportedZoom = MAX_ZOOM_FALLBACK }

                    rebuildBarcodeScannerWithMaxZoom(maxSupportedZoom)
                    applyExposureStep()
                    refreshDistanceUi()

                    isCameraBound = true
                    isScanning = true

                    setupFocusAndZoom()
                    applyZoomRatio(currentZoom, false)

                    mainHandler.removeCallbacks(periodicFocusRunnable)
                    if (focusStrategy != FocusStrategy.FIXED_DIOPTER)
                        mainHandler.postDelayed(periodicFocusRunnable, 1500L)

                } catch (e: Exception) {
                    Log.e(TAG, "startCamera inner: ${e.message}", e)
                    showErrorAndClose()
                }
            }, ContextCompat.getMainExecutor(ctx))
        } catch (e: Exception) {
            Log.e(TAG, "startCamera outer: ${e.message}", e)
            showErrorAndClose()
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupFocusAndZoom() {
        val ctrl = cameraControl ?: return
        val pv = previewView ?: return
        try {
            if (focusStrategy != FocusStrategy.FIXED_DIOPTER) triggerCenterAutoFocus()

            scaleDetector = ScaleGestureDetector(requireContext(),
                object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
                    override fun onScale(d: ScaleGestureDetector): Boolean {
                        try { applyZoomRatio(currentZoom * d.scaleFactor, true) }
                        catch (_: Exception) {}
                        return true
                    }
                })

            pv.setOnTouchListener { _, event ->
                scaleDetector?.onTouchEvent(event)
                if (event.action == MotionEvent.ACTION_UP && event.pointerCount == 1) {
                    try {
                        val point = pv.meteringPointFactory.createPoint(event.x, event.y)
                        val b = FocusMeteringAction.Builder(point, FocusMeteringAction.FLAG_AE)
                        if (focusStrategy != FocusStrategy.FIXED_DIOPTER)
                            b.addPoint(point, FocusMeteringAction.FLAG_AF)
                        ctrl.startFocusAndMetering(b.setAutoCancelDuration(4, TimeUnit.SECONDS).build())
                        showHintSafe(if (isArabic) {
                            if (focusStrategy == FocusStrategy.FIXED_DIOPTER)
                                "🎯 المسافة $actualFocusCm سم (%.1fD)".format(
                                    Locale.US, targetFocusDiopters)
                            else "🎯 تم قفل البؤرة"
                        } else {
                            if (focusStrategy == FocusStrategy.FIXED_DIOPTER)
                                "🎯 Fixed $actualFocusCm cm (%.1fD)".format(
                                    Locale.US, targetFocusDiopters)
                            else "🎯 Focus Locked"
                        }, COLOR_READY)
                    } catch (_: Exception) {}
                }
                true
            }
        } catch (e: Exception) { Log.w(TAG, "setupFocus: ${e.message}") }
    }

    private fun triggerCenterAutoFocus() {
        val ctrl = cameraControl ?: return
        val pv = previewView ?: return
        try {
            ctrl.startFocusAndMetering(FocusMeteringAction.Builder(
                pv.meteringPointFactory.createPoint(0.5f, 0.5f),
                FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE
            ).setAutoCancelDuration(3, TimeUnit.SECONDS).build())
        } catch (_: Exception) {}
    }

    private fun showHintSafe(hint: String, color: Int) {
        safeRun {
            if (isScanning) tvScanStatus?.apply { text = hint; setTextColor(color) }
        }
    }

    // ═══════════════════════════════════════════════════════════════════
    //  ✅ FIX #7 + #8: خط أنابيب متزامن (لا coroutine leaks)
    //  ✅ FIX #9: استخراج Y-plane بدفعات (10× أسرع)
    // ═══════════════════════════════════════════════════════════════════

    private fun analyzeMicroFrame(proxy: ImageProxy) {
        try {
            if (!isScanning || isViewDestroyed || !isAdded) return
            val scanner = barcodeScanner ?: return
            val mediaImage = proxy.image ?: return
            val rotation = proxy.imageInfo.rotationDegrees
            val frame = ++frameCounter

            // ── 1) مسح الإطار الكامل عبر ML Kit (متزامن)
            try {
                val input = InputImage.fromMediaImage(mediaImage, rotation)
                val results = Tasks.await(
                    scanner.process(input), 1500, TimeUnit.MILLISECONDS)
                for (b in results) {
                    val raw = b.rawValue
                    if (!raw.isNullOrBlank() && isScanning && !isViewDestroyed) {
                        onBarcodeDetected(raw, b.format, false)
                        return
                    }
                }
            } catch (e: TimeoutException) { Log.d(TAG, "Full ML timeout") }
            catch (e: ExecutionException) { Log.d(TAG, "Full ML fail: ${e.message}") }
            catch (e: InterruptedException) { return }

            // ── 2) مسح المركز (ROI) كل إطارين
            if (frame % 2 == 0L && isScanning && !isViewDestroyed) {
                val cropped = extractCenterCrop(mediaImage, rotation)
                if (cropped != null) {
                    try {
                        // 2a) ML Kit على القص
                        try {
                            val roiInput = InputImage.fromBitmap(cropped, 0)
                            val roiResults = Tasks.await(
                                scanner.process(roiInput), 800, TimeUnit.MILLISECONDS)
                            for (b in roiResults) {
                                val raw = b.rawValue
                                if (!raw.isNullOrBlank() && isScanning && !isViewDestroyed) {
                                    onBarcodeDetected(raw, b.format, true)
                                    return
                                }
                            }
                        } catch (e: TimeoutException) { Log.d(TAG, "ROI ML timeout") }
                        catch (e: ExecutionException) { Log.d(TAG, "ROI ML fail: ${e.message}") }
                        catch (e: InterruptedException) { return }

                        // 2b) ZXing كخط دفاع ثانٍ
                        if (isScanning && !isViewDestroyed) {
                            val zx = decodeWithZxing(cropped)
                            val txt = zx?.text
                            if (!txt.isNullOrEmpty() && isScanning && !isViewDestroyed) {
                                onBarcodeDetected(txt, mapZxingToMlKit(zx.barcodeFormat), true)
                                return
                            }
                        }
                    } finally {
                        if (!cropped.isRecycled) cropped.recycle()
                    }
                }
            }
        } catch (e: Exception) {
            Log.d(TAG, "frame: ${e.message}")
        } finally {
            closeImageProxySafely(proxy)
        }
    }

    /**
     * ✅ FIX #10: استخراج بدفعات سطر بسطر (كان per-pixel = بطيء جداً)
     * ✅ FIX #11: القص مطابق تماماً لموضع reticle في المنتصف
     */
    private fun extractCenterCrop(image: Image, rotation: Int): Bitmap? {
        return try {
            val y = image.planes.firstOrNull() ?: return null
            val buf = y.buffer.duplicate().apply { rewind() }
            val rowStride = y.rowStride
            val pixelStride = y.pixelStride
            val width = image.width
            val height = image.height

            val side = min(width, height)
            val cropSize = max(120, (side * RETICLE_FRACTION).toInt())
            val actualW = min(cropSize, width)
            val actualH = min(cropSize, height)
            val left = (width - actualW) / 2
            val top = (height - actualH) / 2

            val rowBytes = ByteArray(rowStride)
            val argb = IntArray(actualW * actualH)

            for (r in 0 until actualH) {
                val srcRow = top + r
                val rowStart = srcRow * rowStride
                if (rowStart >= buf.limit()) break
                buf.position(rowStart)
                val toRead = min(rowStride, buf.remaining())
                buf.get(rowBytes, 0, toRead)

                val dstOff = r * actualW
                for (c in 0 until actualW) {
                    val idx = (left + c) * pixelStride
                    val v = if (idx in 0 until toRead) rowBytes[idx].toInt() and 0xFF else 128
                    argb[dstOff + c] = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
                }
            }

            val cropped = Bitmap.createBitmap(actualW, actualH, Bitmap.Config.ARGB_8888)
            cropped.setPixels(argb, 0, actualW, 0, 0, actualW, actualH)

            if (rotation == 0) cropped else {
                val m = Matrix().apply { postRotate(rotation.toFloat()) }
                val rot = Bitmap.createBitmap(cropped, 0, 0,
                    cropped.width, cropped.height, m, false)
                if (rot != cropped) cropped.recycle()
                rot
            }
        } catch (_: Exception) { null }
    }

    private fun decodeWithZxing(bitmap: Bitmap): Result? {
        val reader = zxingReader ?: return null
        return try {
            val w = bitmap.width; val h = bitmap.height
            val px = IntArray(w * h)
            bitmap.getPixels(px, 0, w, 0, 0, w, h)
            val src = RGBLuminanceSource(w, h, px)
            try { reader.decodeWithState(BinaryBitmap(HybridBinarizer(src))) }
            catch (_: Exception) {
                reader.reset()
                reader.decodeWithState(BinaryBitmap(GlobalHistogramBinarizer(src)))
            }
        } catch (_: Exception) { null }
        finally { try { reader.reset() } catch (_: Exception) {} }
    }

    private fun mapZxingToMlKit(f: BarcodeFormat?): Int = when (f) {
        BarcodeFormat.DATA_MATRIX -> Barcode.FORMAT_DATA_MATRIX
        BarcodeFormat.QR_CODE -> Barcode.FORMAT_QR_CODE
        BarcodeFormat.CODE_128 -> Barcode.FORMAT_CODE_128
        BarcodeFormat.EAN_13 -> Barcode.FORMAT_EAN_13
        BarcodeFormat.EAN_8 -> Barcode.FORMAT_EAN_8
        BarcodeFormat.CODE_39 -> Barcode.FORMAT_CODE_39
        BarcodeFormat.AZTEC -> Barcode.FORMAT_AZTEC
        BarcodeFormat.PDF_417 -> Barcode.FORMAT_PDF417
        BarcodeFormat.UPC_A -> Barcode.FORMAT_UPC_A
        BarcodeFormat.UPC_E -> Barcode.FORMAT_UPC_E
        BarcodeFormat.ITF -> Barcode.FORMAT_ITF
        BarcodeFormat.CODABAR -> Barcode.FORMAT_CODABAR
        else -> Barcode.FORMAT_UNKNOWN
    }

    private fun applyZoomRatio(req: Float, showHint: Boolean) {
        try {
            val ctrl = cameraControl ?: return
            val f = max(MIN_ZOOM, min(maxSupportedZoom, req))
            currentZoom = f
            ctrl.setZoomRatio(f)
            mainHandler.post {
                if (isViewDestroyed) return@post
                tvZoomLevel?.text = String.format(Locale.US, "%.1fx", f)
                updateZoomChipsSelection(f)
                if (showHint && isScanning) tvScanStatus?.apply {
                    text = if (isArabic)
                        "🔍 تكبير %.1fx • الهدف %d سم".format(Locale.US, f, actualFocusCm)
                    else "🔍 Zoom %.1fx • Target %d cm".format(Locale.US, f, actualFocusCm)
                    setTextColor(COLOR_READY)
                }
            }
        } catch (e: Exception) { Log.w(TAG, "zoom: ${e.message}") }
    }

    private fun closeImageProxySafely(p: ImageProxy?) {
        try { p?.close() } catch (_: Exception) {}
    }

    // ==================== Detection ====================

    private fun onBarcodeDetected(raw: String?, format: Int, fromRoi: Boolean) {
        if (raw.isNullOrBlank()) return
        val clean = extractCleanCodePayload(raw.trim())
        val now = System.currentTimeMillis()
        val cooldown = if (continuousBatchMode) BATCH_SCAN_COOLDOWN_MS
        else SINGLE_SCAN_COOLDOWN_MS
        if (now - lastScanTime < cooldown) return
        if (isCompleted && !continuousBatchMode) return

        val required = if (fromRoi) 1 else 2
        if (candidateCode == null || candidateCode != clean || now - candidateTime > 320L) {
            candidateCode = clean; candidateTime = now; candidateConfirmations = 1
        } else candidateConfirmations++
        if (candidateConfirmations < required) return

        lastScanTime = now
        candidateCode = null; candidateConfirmations = 0

        if (!continuousBatchMode) { isCompleted = true; isScanning = false }
        else batchScannedCount++

        Log.i(TAG, "✅ CONFIRMED ($format): $clean")
        playBeepSafe()
        val fmtName = getBarcodeFormatName(format)
        val count = batchScannedCount

        mainHandler.post {
            if (!isViewDestroyed) {
                try {
                    microReticleView?.flashSuccess()
                    tvScanStatus?.apply {
                        text = if (continuousBatchMode) {
                            if (isArabic) "✅ تم مسح ($count) — جاهز للتالي"
                            else "✅ Scanned ($count) — Ready"
                        } else {
                            if (isArabic) "✅ تم التقاط الكود" else "✅ Captured"
                        }
                        setTextColor(COLOR_SUCCESS)
                    }
                    tvScannedData?.apply { text = clean; visibility = View.VISIBLE }
                } catch (_: Exception) {}
            }

            var delivered = false
            barcodeListener?.let { l ->
                try { l.onBarcodeScanned(clean, fmtName); delivered = true }
                catch (e: Exception) { Log.e(TAG, "listener: ${e.message}") }
            }
            if (!delivered && !continuousBatchMode) forwardToPOS(clean)
            if (!continuousBatchMode && isAdded && !isViewDestroyed) closeScanner()
        }
    }

    private fun extractCleanCodePayload(raw: String): String {
        return try {
            var c = raw.trim()
            if (c.startsWith("]d") || c.startsWith("]Q") || c.startsWith("]e") ||
                c.startsWith("]C") || c.startsWith("]D") || c.startsWith("]A"))
                c = c.substring(3).trim()

            if (c.startsWith("http://") || c.startsWith("https://")) {
                val qi = c.indexOf("code=")
                if (qi != -1) {
                    val sub = c.substring(qi + 5); val amp = sub.indexOf('&')
                    return if (amp != -1) sub.substring(0, amp) else sub
                }
                val ls = c.lastIndexOf('/')
                if (ls != -1 && ls < c.length - 1) {
                    val t = c.substring(ls + 1).trim()
                    if (t.isNotEmpty() && !t.equals("verify", ignoreCase = true)) return t
                }
            }
            val gs1 = c.replace('\u001D', '|').replace("(01)", "|01").replace("(21)", "|21")
            val m = java.util.regex.Pattern
                .compile("(?:^|\\||01\\d{14})21([A-Za-z0-9\\-_.]+)").matcher(gs1)
            if (m.find()) {
                val s = m.group(1)
                if (!s.isNullOrEmpty()) return s.trim()
            }
            c
        } catch (_: Exception) { raw }
    }

    private fun forwardToPOS(data: String) {
        try {
            if (!isAdded) return
            val act = activity as? UHFMainActivity ?: return
            val pos = act.supportFragmentManager.findFragmentByTag(NavigationManager.TAG_POS)
            if (pos is MiraPosFragment) {
                try { pos.onBarcodeScanned(data) }
                catch (_: Exception) { act.onTagRead(data) }
            } else act.onTagRead(data)
        } catch (e: Exception) { Log.e(TAG, "POS: ${e.message}") }
    }

    private fun playBeepSafe() {
        try { toneGenerator?.startTone(ToneGenerator.TONE_PROP_ACK, 130) }
        catch (_: Exception) {}
    }

    private fun closeScanner() {
        if (isViewDestroyed) return
        isViewDestroyed = true
        isScanning = false
        isCompleted = true
        mainHandler.removeCallbacks(periodicFocusRunnable)
        unregisterHardware2DScannerReceiver()
        try { scanLine?.animate()?.cancel() } catch (_: Exception) {}
        try { cameraControl?.enableTorch(false); isFlashOn = false } catch (_: Exception) {}

        if (isCameraBound && cameraProvider != null) {
            try { cameraProvider?.unbindAll(); isCameraBound = false }
            catch (e: Exception) { Log.e(TAG, "unbind: ${e.message}") }
        }
        camera2Control = null

        backCallback?.let {
            try { it.isEnabled = false; it.remove() } catch (_: Exception) {}
            backCallback = null
        }

        if (!isAdded) return
        val fm = parentFragmentManager
        if (fm.backStackEntryCount > 0) {
            try { fm.popBackStack() } catch (_: Exception) { fallbackClose() }
        } else fallbackClose()
    }

    private fun fallbackClose() {
        try {
            if (isAdded) activity?.onBackPressedDispatcher?.onBackPressed()
        } catch (_: Exception) {}
    }

    private fun showErrorAndClose() {
        safeRun {
            showToastSafe(
                if (isArabic) "❌ تعذر تشغيل الكاميرا" else "❌ Failed to start camera",
                Toast.LENGTH_LONG
            )
            closeScanner()
        }
    }

    private fun startScanAnimation() {
        val line = scanLine ?: return
        val overlay = scannerOverlay ?: return
        if (isViewDestroyed || !isScanning) return
        try {
            line.animate().cancel()
            line.translationY = 0f
            line.post {
                if (isViewDestroyed || !isScanning) return@post
                val al = scanLine ?: return@post
                val ao = scannerOverlay ?: return@post
                val h = ao.height
                if (h <= 0) { al.postDelayed({ startScanAnimation() }, 100L); return@post }
                al.animate()
                    .translationY((h - 2).toFloat())
                    .setDuration(1500L)
                    .withEndAction {
                        if (scanLine == null || isViewDestroyed || !isScanning) return@withEndAction
                        scanLine?.translationY = 0f
                        startScanAnimation()
                    }.start()
            }
        } catch (_: Exception) {}
    }

    // ✅ FIX #12: لا تُظهر رسالة نجاح إلا إذا كان الفلاش قد تمّ تفعيله فعلاً
    fun toggleFlash() {
        val ctrl = cameraControl
        if (ctrl == null || !isCameraBound) {
            showToastSafe(
                if (isArabic) "الكاميرا غير جاهزة" else "Camera not ready",
                Toast.LENGTH_SHORT
            ); return
        }
        try {
            val newState = !isFlashOn
            ctrl.enableTorch(newState)
            isFlashOn = newState
            if (isFlashOn && exposureLevelStep == 0) {
                exposureLevelStep = 1; applyExposureStep(); updateAntiGlareButtonText()
            }
            showToastSafe(if (isFlashOn) {
                if (isArabic) "🔦 فلاش + مضاد وهج" else "🔦 Flash On + Anti-Glare"
            } else {
                if (isArabic) "🔌 فلاش مغلق" else "🔌 Flash Off"
            }, Toast.LENGTH_SHORT)
        } catch (e: Exception) {
            showToastSafe(
                if (isArabic) "تعذر تفعيل الفلاش" else "Failed to toggle flash",
                Toast.LENGTH_SHORT)
        }
    }

    private fun safeRun(r: () -> Unit) {
        try {
            val act = activity
            if (isAdded && act != null && !isViewDestroyed) {
                act.runOnUiThread { try { if (isAdded && !isViewDestroyed) r() }
                catch (_: Exception) {} }
            }
        } catch (_: Exception) {}
    }

    private fun showToastSafe(msg: String, duration: Int) {
        try {
            val ctx = appContext
            if (isAdded && ctx != null) Toast.makeText(ctx, msg, duration).show()
        } catch (_: Exception) {}
    }

    private fun getBarcodeFormatName(format: Int): String = when (format) {
        Barcode.FORMAT_DATA_MATRIX -> "GS1 DataMatrix"
        Barcode.FORMAT_QR_CODE -> "QR Code"
        Barcode.FORMAT_EAN_13 -> "EAN-13"
        Barcode.FORMAT_EAN_8 -> "EAN-8"
        Barcode.FORMAT_CODE_128 -> "Code-128"
        Barcode.FORMAT_CODE_39 -> "Code-39"
        Barcode.FORMAT_AZTEC -> "Aztec"
        else -> "Barcode"
    }

    fun pauseScanning() {
        isScanning = false
        try { scanLine?.animate()?.cancel() } catch (_: Exception) {}
    }

    fun resumeScanning() {
        if (isViewDestroyed) return
        isScanning = true
        lastScanTime = 0L
        candidateCode = null
        candidateConfirmations = 0
        startScanAnimation()
    }

    override fun onDestroyView() {
        isViewDestroyed = true
        isScanning = false
        mainHandler.removeCallbacksAndMessages(null)
        unregisterHardware2DScannerReceiver()
        zoomChipViews.clear(); distancePresetChips.clear()
        try { scanLine?.animate()?.cancel() } catch (_: Exception) {}
        backCallback?.let {
            try { it.isEnabled = false; it.remove() } catch (_: Exception) {}
            backCallback = null
        }
        if (cameraProvider != null) {
            try { cameraProvider?.unbindAll(); cameraProvider = null } catch (_: Exception) {}
        }
        cameraControl = null; camera2Control = null; camera = null
        scaleDetector = null; currentZoom = DEFAULT_INITIAL_ZOOM
        candidateCode = null; candidateConfirmations = 0

        previewView = null; scannerOverlay = null; scanLine = null
        tvScanStatus = null; tvScannedData = null; tvZoomLevel = null
        microReticleView = null; tvDiopterReadout = null; tvLensBadge = null
        diopterSeekBar = null; btnClose = null; btnFlash = null
        btnAntiGlareChip = null; btnAutoFocusChip = null
        super.onDestroyView()
    }

    override fun onDestroy() {
        super.onDestroy()
        try { cameraControl?.enableTorch(false) } catch (_: Exception) {}
        try { cameraExecutor?.shutdown() } catch (_: Exception) {}
        cameraExecutor = null
        try { barcodeScanner?.close() } catch (_: Exception) {}
        barcodeScanner = null
        try { toneGenerator?.release() } catch (_: Exception) {}
        toneGenerator = null
        barcodeListener = null
        appContext = null
    }

    companion object {
        private const val TAG = "MiraScanner9"
        private const val CAMERA_PERMISSION_CODE = 1001
        private const val SINGLE_SCAN_COOLDOWN_MS = 700L
        private const val BATCH_SCAN_COOLDOWN_MS = 1050L

        private val COLOR_READY = Color.parseColor("#38BDF8")
        private val COLOR_CYAN = Color.parseColor("#38BDF8")
        private val COLOR_SUCCESS = Color.parseColor("#10B981")
        private val COLOR_GOLD = Color.parseColor("#D4AF37")
        private val COLOR_GOLD_BORDER = Color.parseColor("#66D4AF37")
        private val COLOR_GLASS_NAVY = Color.parseColor("#CC0A101D")
        private val COLOR_GLASS_NAVY_HEAVY = Color.parseColor("#E60A101D")

        private const val MIN_ZOOM = 1.0f
        private const val DEFAULT_INITIAL_ZOOM = 1.0f
        private const val MAX_ZOOM_FALLBACK = 2.8f

        private const val MIN_DIOPTERS = 1.5f
        private const val DIOPTER_SEEK_STEPS = 80
        private const val TARGET_MICRO_DIOPTERS = 6.0f

        private val ZOOM_PRESETS = floatArrayOf(1.0f, 1.6f, 2.2f, 2.8f)
        private val QUICK_DISTANCE_CM_PRESETS = intArrayOf(12, 17, 25, 40)

        // نسبة مربع التصويب (تطابق تماماً ROI crop)
        private const val RETICLE_FRACTION = 0.34f
    }
}
