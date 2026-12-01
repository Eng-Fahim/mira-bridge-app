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
import android.graphics.drawable.GradientDrawable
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
import androidx.lifecycle.lifecycleScope
import com.example.uhf.R
import com.example.uhf.activity.UHFMainActivity
import com.example.uhf.manager.MiraOrgProfileManager
import com.example.uhf.navigation.NavigationManager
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.nio.ByteBuffer
import java.util.EnumMap
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * ═══════════════════════════════════════════════════════════════════════════
 *  MiraBarcodeScannerFragment v7.8 — Balanced Diopter & Telephoto-Aware Lens
 * ═══════════════════════════════════════════════════════════════════════════
 */
class MiraBarcodeScannerFragment : Fragment() {

    fun interface OnBarcodeScannedListener {
        fun onBarcodeScanned(barcodeData: String, format: String)
    }

    private enum class FocusStrategy {
        CONTINUOUS,
        MACRO_MODE,
        FIXED_DIOPTER
    }

    // ==================== UI ====================
    private var previewView: PreviewView? = null
    private var scannerOverlay: View? = null
    private var scanLine: View? = null
    private var tvScanStatus: TextView? = null
    private var tvScannedData: TextView? = null
    private var tvZoomLevel: TextView? = null
    private var tvDistanceHint: TextView? = null
    private var tvDiopterReadout: TextView? = null
    private var diopterSeekBar: SeekBar? = null
    private var btnClose: ImageButton? = null
    private var btnFlash: ImageButton? = null
    private var btnAntiGlareChip: TextView? = null

    private val zoomChipViews = mutableListOf<TextView>()
    private val mainHandler = Handler(Looper.getMainLooper())

    // ==================== Camera ====================
    private var cameraProvider: ProcessCameraProvider? = null
    private var camera: Camera? = null
    private var cameraControl: CameraControl? = null
    private var camera2Control: Camera2CameraControl? = null

    @Volatile
    private var isFlashOn = false
    private var exposureLevelStep = 0 // 0 = قياسي، 1 = ضد الوهج (-1 EV)، 2 = إزالة انعكاس الذهب (-2 EV)
    private var cameraExecutor: ExecutorService? = null

    @Volatile
    private var focusStrategy = FocusStrategy.CONTINUOUS

    @Volatile
    private var supportsManualDiopter = false

    @Volatile
    private var maxLensDiopters = TARGET_MICRO_DIOPTERS

    @Volatile
    private var targetFocusDiopters = TARGET_MICRO_DIOPTERS

    @Volatile
    private var actualFocusCm = 17

    @Volatile
    private var isUsingTelephotoLens = false

    // ==================== Dual Scanner Engines ====================
    @Volatile
    private var barcodeScanner: BarcodeScanner? = null

    @Volatile
    private var zxingReader: MultiFormatReader? = null
    private var toneGenerator: ToneGenerator? = null

    @Volatile
    private var lastBuiltMaxZoom = -1f

    @Volatile
    private var isScanning = true

    @Volatile
    private var isViewDestroyed = false
    private var lastScanTime = 0L
    private var frameCounter = 0L

    // ==================== Hardware 2D & HID Buffer ====================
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

    // ==================== Listeners & Mode ====================
    private var barcodeListener: OnBarcodeScannedListener? = null
    private var continuousBatchMode = false
    private var batchScannedCount = 0
    private var isArabic = false
    private var orgProfile: MiraOrgProfileManager? = null
    private var appContext: Context? = null

    private var backCallback: OnBackPressedCallback? = null

    @Volatile
    private var isCompleted = false

    @Volatile
    private var isCameraBound = false

    // ==================== Zoom & Focus ====================
    @Volatile
    private var currentZoom = DEFAULT_INITIAL_ZOOM

    @Volatile
    private var maxSupportedZoom = MAX_ZOOM_FALLBACK
    private var scaleDetector: ScaleGestureDetector? = null

    // ==================== Confirmation ====================
    @Volatile
    private var candidateCode: String? = null

    @Volatile
    private var candidateTime = 0L

    @Volatile
    private var candidateConfirmations = 0

    private val periodicFocusRunnable = object : Runnable {
        override fun run() {
            if (!isViewDestroyed && isScanning && isCameraBound && focusStrategy != FocusStrategy.FIXED_DIOPTER) {
                triggerCenterAutoFocus()
                mainHandler.postDelayed(this, 3500L)
            }
        }
    }

    fun setOnBarcodeScannedListener(listener: OnBarcodeScannedListener?) {
        this.barcodeListener = listener
    }

    fun setContinuousBatchMode(continuous: Boolean) {
        this.continuousBatchMode = continuous
    }

    // ==================== Lifecycle ====================

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View? {
        return inflater.inflate(R.layout.fragment_barcode_scanner, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        isViewDestroyed = false
        isCompleted = false
        batchScannedCount = 0
        appContext = requireContext().applicationContext

        try {
            isArabic = "ar".equals(Locale.getDefault().language, ignoreCase = true)
            orgProfile = MiraOrgProfileManager.getInstance(requireContext().applicationContext)

            previewView = view.findViewById(R.id.previewView)
            scannerOverlay = view.findViewById(R.id.scannerOverlay)
            scanLine = view.findViewById(R.id.scanLine)
            tvScanStatus = view.findViewById(R.id.tvScanStatus)
            tvScannedData = view.findViewById(R.id.tvScannedData)
            tvZoomLevel = view.findViewById(R.id.tvZoomLevel)
            btnClose = view.findViewById(R.id.btnCloseScanner)
            btnFlash = view.findViewById(R.id.btnToggleFlash)

            setupBackHandler()
            setupHidKeyboardCapture(view)

            if (previewView == null) {
                Log.e(TAG, "previewView not found in layout!")
                showErrorAndClose()
                return
            }

            applyLanguageAndDirection(view)
            injectMicroControlOverlay(view)

            btnClose?.setOnClickListener { closeScanner() }
            btnFlash?.setOnClickListener { toggleFlash() }

            if (cameraExecutor == null || cameraExecutor?.isShutdown == true) {
                cameraExecutor = Executors.newSingleThreadExecutor { runnable ->
                    Thread(runnable, "MiraKotlinMicroAnalyzer").apply {
                        priority = Thread.MAX_PRIORITY
                        isDaemon = true
                    }
                }
            }

            if (toneGenerator == null) {
                try {
                    toneGenerator = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 100)
                } catch (e: Exception) {
                    Log.w(TAG, "ToneGenerator init failed: ${e.message}")
                }
            }

            registerHardware2DScannerReceiver()

            if (initDualBarcodeEngines()) {
                if (hasCameraPermission()) {
                    startCamera()
                } else {
                    requestCameraPermission()
                }
                startScanAnimation()
            } else {
                showErrorAndClose()
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error in onViewCreated: ${e.message}", e)
            showErrorAndClose()
        }
    }

    private fun injectMicroControlOverlay(root: View) {
        val container = root as? ViewGroup ?: return
        try {
            val ctx = requireContext()
            zoomChipViews.clear()

            val barWrapper = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
            }

            val diopterBox = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(dp(12), dp(8), dp(12), dp(8))
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#D90A1124"))
                    cornerRadius = dp(18).toFloat()
                    setStroke(dp(1), Color.parseColor("#6638BDF8"))
                }
            }

            val readoutTv = TextView(ctx).apply {
                text = formatDiopterReadout(targetFocusDiopters)
                textSize = 11.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor("#38BDF8"))
                gravity = Gravity.CENTER
            }
            tvDiopterReadout = readoutTv
            diopterBox.addView(readoutTv)

            val slider = SeekBar(ctx).apply {
                max = DIOPTER_SEEK_STEPS
                progress = diopterToProgress(targetFocusDiopters)
                layoutParams = LinearLayout.LayoutParams(dp(240), ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(4)
                }
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                        if (!fromUser) return
                        val diopters = progressToDiopter(progress)
                        applyManualDiopterFocus(diopters, updateUiOnly = false)
                    }

                    override fun onStartTrackingTouch(seekBar: SeekBar?) {
                        seekBar?.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        pauseScanning()
                    }

                    override fun onStopTrackingTouch(seekBar: SeekBar?) {
                        val p = seekBar?.progress ?: return
                        val diopters = progressToDiopter(p)
                        applyManualDiopterFocus(diopters, updateUiOnly = false)
                        resumeScanning()
                    }
                })
            }
            diopterSeekBar = slider
            diopterBox.addView(slider)

            val diopterLp = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(8)
            }
            barWrapper.addView(diopterBox, diopterLp)

            val antiGlareChip = TextView(ctx).apply {
                textSize = 11.5f
                setTypeface(null, Typeface.BOLD)
                gravity = Gravity.CENTER
                setPadding(dp(14), dp(6), dp(14), dp(6))
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#CC0F172A"))
                    cornerRadius = dp(20).toFloat()
                    setStroke(dp(1), Color.parseColor("#8838BDF8"))
                }
                setTextColor(Color.parseColor("#38BDF8"))
                setOnClickListener { v ->
                    v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    exposureLevelStep = (exposureLevelStep + 1) % 3
                    applyExposureStep()
                    updateAntiGlareButtonText()
                }
            }
            btnAntiGlareChip = antiGlareChip
            updateAntiGlareButtonText()

            val glareLp = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(6)
            }
            barWrapper.addView(antiGlareChip, glareLp)

            val hintLabel = TextView(ctx).apply {
                text = buildDistanceHintText()
                setTextColor(Color.parseColor("#E2E8F0"))
                textSize = 11f
                gravity = Gravity.CENTER
                setPadding(dp(12), dp(2), dp(12), dp(6))
            }
            tvDistanceHint = hintLabel
            barWrapper.addView(hintLabel)

            val pillRow = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                setPadding(dp(8), dp(6), dp(8), dp(6))
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#CC0A1124"))
                    cornerRadius = dp(28).toFloat()
                    setStroke(dp(1), Color.parseColor("#66D4AF37"))
                }
            }

            for (zoomFactor in ZOOM_PRESETS) {
                val chip = TextView(ctx).apply {
                    text = String.format(Locale.US, "%.1fx", zoomFactor).replace(".0x", "x")
                    textSize = 12f
                    setTypeface(null, Typeface.BOLD)
                    gravity = Gravity.CENTER
                    setPadding(dp(14), dp(6), dp(14), dp(6))
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply {
                        setMargins(dp(3), 0, dp(3), 0)
                    }
                    setOnClickListener { v ->
                        v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        applyZoomRatio(zoomFactor, true)
                        if (focusStrategy != FocusStrategy.FIXED_DIOPTER) {
                            triggerCenterAutoFocus()
                        }
                    }
                }
                zoomChipViews.add(chip)
                pillRow.addView(chip)
            }

            barWrapper.addView(pillRow)

            if (container is FrameLayout) {
                val params = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                    bottomMargin = dp(24)
                }
                container.addView(barWrapper, params)
            } else {
                container.addView(barWrapper)
            }

            syncDiopterSliderUi()
            updateZoomChipsSelection(DEFAULT_INITIAL_ZOOM)
        } catch (e: Exception) {
            Log.w(TAG, "injectMicroControlOverlay error: ${e.message}")
        }
    }

    private fun diopterToProgress(diopters: Float): Int {
        val upper = max(MIN_DIOPTERS + 0.5f, maxLensDiopters)
        val clamped = max(MIN_DIOPTERS, min(upper, diopters))
        val ratio = (clamped - MIN_DIOPTERS) / (upper - MIN_DIOPTERS)
        return (ratio * DIOPTER_SEEK_STEPS).roundToInt().coerceIn(0, DIOPTER_SEEK_STEPS)
    }

    private fun progressToDiopter(progress: Int): Float {
        val upper = max(MIN_DIOPTERS + 0.5f, maxLensDiopters)
        val ratio = progress.coerceIn(0, DIOPTER_SEEK_STEPS).toFloat() / DIOPTER_SEEK_STEPS.toFloat()
        val raw = MIN_DIOPTERS + ratio * (upper - MIN_DIOPTERS)
        return ((raw * 10f).roundToInt() / 10f).coerceIn(MIN_DIOPTERS, upper)
    }

    private fun formatDiopterReadout(diopters: Float): String {
        val cm = max(4, (100f / max(0.5f, diopters)).roundToInt())
        val lensTag = if (isUsingTelephotoLens) " • Tele" else ""
        return if (!supportsManualDiopter && focusStrategy == FocusStrategy.MACRO_MODE) {
            if (isArabic) "🎛️ ديوبتر يدوي غير مدعوم • وضع الماكرو نشط" else "🎛️ Manual diopter N/A • Macro active"
        } else if (!supportsManualDiopter) {
            if (isArabic) "🎛️ ديوبتر يدوي غير مدعوم على هذه العدسة" else "🎛️ Manual diopter unsupported on lens"
        } else if (isArabic) {
            String.format(Locale.US, "🎛️ تركيز يدوي: %.1fD (~%d سم)%s", diopters, cm, lensTag)
        } else {
            String.format(Locale.US, "🎛️ Manual Focus: %.1fD (~%d cm)%s", diopters, cm, lensTag)
        }
    }

    private fun syncDiopterSliderUi() {
        mainHandler.post {
            if (isViewDestroyed) return@post
            val enabled = supportsManualDiopter
            diopterSeekBar?.isEnabled = enabled
            diopterSeekBar?.alpha = if (enabled) 1.0f else 0.45f
            diopterSeekBar?.progress = diopterToProgress(targetFocusDiopters)
            tvDiopterReadout?.text = formatDiopterReadout(targetFocusDiopters)
        }
    }

    @OptIn(ExperimentalCamera2Interop::class)
    private fun applyManualDiopterFocus(diopters: Float, updateUiOnly: Boolean) {
        if (!supportsManualDiopter) {
            showHintSafe(
                if (isArabic) "⚠️ هذه العدسة لا تدعم ضبط الديوبتر يدوياً" else "⚠️ Lens does not support manual diopter",
                COLOR_READY
            )
            return
        }
        val upper = max(MIN_DIOPTERS + 0.5f, maxLensDiopters)
        val clamped = max(MIN_DIOPTERS, min(upper, diopters))
        targetFocusDiopters = clamped
        actualFocusCm = max(4, (100f / clamped).roundToInt())
        focusStrategy = FocusStrategy.FIXED_DIOPTER
        mainHandler.removeCallbacks(periodicFocusRunnable)
        tvDiopterReadout?.text = formatDiopterReadout(clamped)
        refreshDistanceUi()

        if (updateUiOnly) return

        val c2 = camera2Control
        if (c2 != null && isCameraBound) {
            try {
                val options = CaptureRequestOptions.Builder()
                    .setCaptureRequestOption(
                        CaptureRequest.CONTROL_AF_MODE,
                        CaptureRequest.CONTROL_AF_MODE_OFF
                    )
                    .setCaptureRequestOption(
                        CaptureRequest.LENS_FOCUS_DISTANCE,
                        clamped
                    )
                    .build()
                c2.setCaptureRequestOptions(options)
            } catch (e: Exception) {
                Log.w(TAG, "Live diopter update failed: ${e.message}")
            }
        }
    }

    private fun buildDistanceHintText(): String {
        return when (focusStrategy) {
            FocusStrategy.FIXED_DIOPTER -> {
                if (isArabic) {
                    if (continuousBatchMode) {
                        "ثبّت المسافة $actualFocusCm سم (%.1fD) • مسح متتالي".format(Locale.US, targetFocusDiopters)
                    } else {
                        "ثبّت المسافة $actualFocusCm سم (%.1fD) • زوم حتى 2.8x".format(Locale.US, targetFocusDiopters)
                    }
                } else {
                    if (continuousBatchMode) {
                        "Hold $actualFocusCm cm (%.1fD) • Batch Scan".format(Locale.US, targetFocusDiopters)
                    } else {
                        "Hold $actualFocusCm cm (%.1fD) • Zoom up to 2.8x".format(Locale.US, targetFocusDiopters)
                    }
                }
            }
            FocusStrategy.MACRO_MODE -> {
                if (isArabic) {
                    "وضع الماكرو نشط • قرّب تدريجياً مع الحفاظ على الوضوح"
                } else {
                    "Macro mode active • Adjust distance for sharp focus"
                }
            }
            FocusStrategy.CONTINUOUS -> {
                if (isArabic) {
                    "أبعد الكاميرا 15-20 سم واضبط الزوم بين 1.6x و2.2x"
                } else {
                    "Hold 15-20 cm away • Keep zoom around 1.6x-2.2x"
                }
            }
        }
    }

    private fun refreshDistanceUi() {
        mainHandler.post {
            if (isViewDestroyed) return@post
            tvDistanceHint?.text = buildDistanceHintText()
            if (isScanning) {
                tvScanStatus?.apply {
                    text = "🎯 ${buildDistanceHintText()}"
                    setTextColor(COLOR_READY)
                }
            }
        }
    }

    private fun updateAntiGlareButtonText() {
        val chip = btnAntiGlareChip ?: return
        chip.text = when (exposureLevelStep) {
            1 -> if (isArabic) "🌗 مضاد وهج البطاقات (نشط)" else "🌗 Anti-Glare Mode (Active)"
            2 -> if (isArabic) "🌑 إزالة انعكاس الذهب والليزر" else "🌑 Gold/Laser Glare Shield"
            else -> if (isArabic) "☀️ إضاءة قياسية" else "☀️ Standard Exposure"
        }
    }

    private fun applyExposureStep() {
        try {
            val cam = camera ?: return
            val ctrl = cameraControl ?: return
            val expState = cam.cameraInfo.exposureState
            if (!expState.isExposureCompensationSupported) return

            val range = expState.exposureCompensationRange
            val target = when (exposureLevelStep) {
                0 -> 0
                1 -> max(range.lower, -1)
                else -> max(range.lower, -2)
            }
            ctrl.setExposureCompensationIndex(target)
        } catch (_: Exception) {
        }
    }

    private fun updateZoomChipsSelection(activeZoom: Float) {
        try {
            val count = min(zoomChipViews.size, ZOOM_PRESETS.size)
            for (i in 0 until count) {
                val chip = zoomChipViews[i]
                val preset = ZOOM_PRESETS[i]
                val isSelected = abs(activeZoom - preset) < 0.3f

                chip.background = GradientDrawable().apply {
                    cornerRadius = dp(20).toFloat()
                    if (isSelected) {
                        setColor(COLOR_GOLD)
                    } else {
                        setColor(Color.TRANSPARENT)
                    }
                }
                chip.setTextColor(
                    if (isSelected) Color.parseColor("#060B19")
                    else Color.parseColor("#CBD5E1")
                )
            }
        } catch (_: Exception) {
        }
    }

    private fun dp(value: Int): Int {
        return try {
            Math.round(value * resources.displayMetrics.density)
        } catch (_: Exception) {
            value
        }
    }

    // ==================== Hardware 2D Scanner & HID Support ====================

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

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                ctx.registerReceiver(hardware2DReceiver, filter, Context.RECEIVER_EXPORTED)
            } else {
                @Suppress("UnspecifiedRegisterReceiverFlag")
                ctx.registerReceiver(hardware2DReceiver, filter)
            }
            isHardwareReceiverRegistered = true
        } catch (e: Exception) {
            Log.w(TAG, "Hardware 2D receiver registration skipped: ${e.message}")
        }
    }

    private fun unregisterHardware2DScannerReceiver() {
        val ctx = appContext ?: return
        if (!isHardwareReceiverRegistered) return
        try {
            ctx.unregisterReceiver(hardware2DReceiver)
        } catch (_: Exception) {
        }
        isHardwareReceiverRegistered = false
    }

    private fun extractBarcodeFromHardwareIntent(intent: Intent): String? {
        val keys = arrayOf("data", "scannerdata", "barcode_string", "barcode", "SCAN_BARCODE1", "value")
        for (key in keys) {
            val value = intent.getStringExtra(key)
            if (!value.isNullOrBlank()) return value.trim()
        }
        val rawBytes = intent.getByteArrayExtra("barcode")
        if (rawBytes != null && rawBytes.isNotEmpty()) {
            return String(rawBytes).trim()
        }
        return null
    }

    private fun setupHidKeyboardCapture(root: View) {
        root.isFocusableInTouchMode = true
        root.requestFocus()
        root.setOnKeyListener { _, keyCode, event ->
            if (event.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
            val now = System.currentTimeMillis()
            if (now - lastHidKeyTime > 250L) {
                hidBuffer.setLength(0)
            }
            lastHidKeyTime = now

            if (keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_TAB) {
                if (hidBuffer.length >= 3) {
                    val scanned = hidBuffer.toString().trim()
                    hidBuffer.setLength(0)
                    onBarcodeDetected(scanned, Barcode.FORMAT_DATA_MATRIX, true)
                    return@setOnKeyListener true
                }
                hidBuffer.setLength(0)
                return@setOnKeyListener false
            }

            val unicode = event.unicodeChar
            if (unicode > 31) {
                hidBuffer.append(unicode.toChar())
                return@setOnKeyListener true
            }
            false
        }
    }

    private fun setupBackHandler() {
        val act = activity ?: return
        backCallback = object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                closeScanner()
            }
        }.also { callback ->
            act.onBackPressedDispatcher.addCallback(viewLifecycleOwner, callback)
        }
    }

    override fun onResume() {
        super.onResume()
        isViewDestroyed = false

        try {
            if (isCompleted && !continuousBatchMode) return

            isScanning = true
            if (hasCameraPermission() && !isCameraBound) {
                startCamera()
            }
            if (scanLine != null && isScanning) {
                startScanAnimation()
            }
            mainHandler.removeCallbacks(periodicFocusRunnable)
            if (focusStrategy != FocusStrategy.FIXED_DIOPTER) {
                mainHandler.postDelayed(periodicFocusRunnable, 1800L)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error in onResume: ${e.message}", e)
        }
    }

    override fun onPause() {
        super.onPause()
        isScanning = false
        mainHandler.removeCallbacks(periodicFocusRunnable)

        if (isCameraBound && cameraProvider != null) {
            try {
                cameraProvider?.unbindAll()
                isCameraBound = false
            } catch (e: Exception) {
                Log.e(TAG, "Error unbinding camera: ${e.message}")
            }
        }
        camera2Control = null

        try {
            scanLine?.animate()?.cancel()
        } catch (_: Exception) {
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        @Suppress("DEPRECATION")
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == CAMERA_PERMISSION_CODE) {
            if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                startCamera()
            } else {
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
            root.layoutDirection = if (isArabic) {
                View.LAYOUT_DIRECTION_RTL
            } else {
                View.LAYOUT_DIRECTION_LTR
            }
            tvScanStatus?.apply {
                text = if (isArabic) {
                    "🎯 وجّه الكاميرا نحو الكود المجهري"
                } else {
                    "🎯 Point camera at the micro-code"
                }
                setTextColor(COLOR_READY)
            }
            btnFlash?.contentDescription = if (isArabic) "فلاش" else "Flash"
            btnClose?.contentDescription = if (isArabic) "إغلاق" else "Close"
        } catch (e: Exception) {
            Log.e(TAG, "Error applying language: ${e.message}")
        }
    }

    private fun buildScannerOptions(maxZoomForOptions: Float): BarcodeScannerOptions {
        val safeMaxZoom = max(MIN_ZOOM, maxZoomForOptions)
        val zoomOptions = ZoomSuggestionOptions.Builder { suggestedZoom ->
            if (!isScanning || isViewDestroyed) return@Builder false
            val clamped = max(MIN_ZOOM, min(maxSupportedZoom, suggestedZoom))
            if (abs(clamped - currentZoom) >= 0.25f) {
                applyZoomRatio(clamped, false)
                true
            } else {
                false
            }
        }.setMaxSupportedZoomRatio(safeMaxZoom).build()

        return BarcodeScannerOptions.Builder()
            .setBarcodeFormats(Barcode.FORMAT_ALL_FORMATS)
            .enableAllPotentialBarcodes()
            .setZoomSuggestionOptions(zoomOptions)
            .build()
    }

    private fun rebuildBarcodeScannerWithMaxZoom(maxZoomForOptions: Float) {
        if (abs(lastBuiltMaxZoom - maxZoomForOptions) < 0.1f && barcodeScanner != null) return
        try {
            lastBuiltMaxZoom = maxZoomForOptions
            val oldScanner = barcodeScanner
            barcodeScanner = BarcodeScanning.getClient(buildScannerOptions(maxZoomForOptions))
            oldScanner?.close()
        } catch (e: Exception) {
            Log.w(TAG, "Error rebuilding barcodeScanner: ${e.message}")
        }
    }

    private fun initDualBarcodeEngines(): Boolean {
        return try {
            lastBuiltMaxZoom = MAX_ZOOM_FALLBACK
            barcodeScanner = BarcodeScanning.getClient(buildScannerOptions(MAX_ZOOM_FALLBACK))

            zxingReader = MultiFormatReader().apply {
                val hints: MutableMap<DecodeHintType, Any> = EnumMap(DecodeHintType::class.java)
                hints[DecodeHintType.TRY_HARDER] = java.lang.Boolean.TRUE
                hints[DecodeHintType.POSSIBLE_FORMATS] = listOf(
                    BarcodeFormat.DATA_MATRIX,
                    BarcodeFormat.QR_CODE,
                    BarcodeFormat.CODE_128,
                    BarcodeFormat.EAN_13,
                    BarcodeFormat.EAN_8,
                    BarcodeFormat.CODE_39,
                    BarcodeFormat.AZTEC
                )
                setHints(hints)
            }

            barcodeScanner != null
        } catch (e: Exception) {
            Log.e(TAG, "Error initializing barcode engines: ${e.message}")
            false
        }
    }

    @OptIn(ExperimentalCamera2Interop::class)
    private fun selectBestBackCameraAndInspect(
        context: Context,
        provider: ProcessCameraProvider,
        preserveManualDiopter: Boolean
    ): CameraSelector {
        val prevDiopters = targetFocusDiopters
        val prevStrategy = focusStrategy
        focusStrategy = FocusStrategy.CONTINUOUS
        supportsManualDiopter = false
        maxLensDiopters = TARGET_MICRO_DIOPTERS
        targetFocusDiopters = TARGET_MICRO_DIOPTERS
        actualFocusCm = 17
        isUsingTelephotoLens = false

        val defaultSelector = CameraSelector.Builder()
            .requireLensFacing(CameraSelector.LENS_FACING_BACK)
            .build()

        return try {
            val backInfos = provider.availableCameraInfos.filter { info ->
                Camera2CameraInfo.from(info).getCameraCharacteristic(
                    CameraCharacteristics.LENS_FACING
                ) == CameraCharacteristics.LENS_FACING_BACK
            }
            if (backInfos.isEmpty()) return defaultSelector

            // اختيار عدسة التيليفوتو فقط إذا كان بعدها البؤري أطول وتدعم تركيزاً قريباً عملياً (<= 40 سم)
            val candidates = backInfos.map { info ->
                val c2Info = Camera2CameraInfo.from(info)
                val focal = c2Info.getCameraCharacteristic(CameraCharacteristics.LENS_INFO_FOCAL_LENGTH) ?: 0f
                val minDist = c2Info.getCameraCharacteristic(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f
                Triple(info, focal, minDist)
            }

            val standardLens = candidates.first()
            val telephotoLens = candidates
                .filter { (_, focal, minDist) -> focal > standardLens.second + 1.5f && (minDist == 0f || minDist >= 2.5f) }
                .maxByOrNull { it.second }

            val chosenInfo: CameraInfo = if (telephotoLens != null) {
                isUsingTelephotoLens = true
                telephotoLens.first
            } else {
                standardLens.first
            }

            val chosenCameraId = Camera2CameraInfo.from(chosenInfo).cameraId
            val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
            if (cameraManager != null) {
                val chars = cameraManager.getCameraCharacteristics(chosenCameraId)
                val afModes = chars.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES)
                val minFocusDist = chars.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE)

                if (minFocusDist != null && minFocusDist > 0f) {
                    supportsManualDiopter = true
                    maxLensDiopters = minFocusDist
                }

                if (preserveManualDiopter && supportsManualDiopter && prevStrategy == FocusStrategy.FIXED_DIOPTER) {
                    focusStrategy = FocusStrategy.FIXED_DIOPTER
                    targetFocusDiopters = max(MIN_DIOPTERS, min(maxLensDiopters, prevDiopters))
                    actualFocusCm = max(4, (100f / targetFocusDiopters).roundToInt())
                } else if (afModes?.contains(CaptureRequest.CONTROL_AF_MODE_MACRO) == true) {
                    focusStrategy = FocusStrategy.MACRO_MODE
                    if (supportsManualDiopter) {
                        targetFocusDiopters = max(MIN_DIOPTERS, min(TARGET_MICRO_DIOPTERS, maxLensDiopters))
                        actualFocusCm = max(4, (100f / targetFocusDiopters).roundToInt())
                    } else {
                        actualFocusCm = 8
                    }
                } else if (supportsManualDiopter) {
                    focusStrategy = FocusStrategy.FIXED_DIOPTER
                    targetFocusDiopters = max(MIN_DIOPTERS, min(TARGET_MICRO_DIOPTERS, maxLensDiopters))
                    actualFocusCm = max(4, (100f / targetFocusDiopters).roundToInt())
                } else {
                    focusStrategy = FocusStrategy.CONTINUOUS
                    actualFocusCm = 18
                }
            }

            CameraSelector.Builder()
                .addCameraFilter { available ->
                    val matched = available.filter {
                        Camera2CameraInfo.from(it).cameraId == chosenCameraId
                    }
                    matched.ifEmpty { available }
                }
                .build()
        } catch (e: Exception) {
            Log.w(TAG, "Back camera inspection fallback: ${e.message}")
            defaultSelector
        }
    }

    private fun hasCameraPermission(): Boolean {
        return try {
            val ctx = appContext ?: return false
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        } catch (_: Exception) {
            false
        }
    }

    private fun requestCameraPermission() {
        try {
            val act = activity ?: return
            if (isAdded) {
                ActivityCompat.requestPermissions(
                    act,
                    arrayOf(Manifest.permission.CAMERA),
                    CAMERA_PERMISSION_CODE
                )
            }
        } catch (_: Exception) {
        }
    }

    @OptIn(ExperimentalCamera2Interop::class)
    private fun startCamera() {
        try {
            val pv = previewView
            val exec = cameraExecutor
            val ctx = requireContext()
            if (pv == null || exec == null || exec.isShutdown) {
                showErrorAndClose()
                return
            }

            val future = ProcessCameraProvider.getInstance(ctx)
            future.addListener({
                try {
                    if (isViewDestroyed || previewView == null) return@addListener

                    val provider = future.get()
                    cameraProvider = provider

                    val selector = selectBestBackCameraAndInspect(
                        context = ctx,
                        provider = provider,
                        preserveManualDiopter = true
                    )
                    syncDiopterSliderUi()

                    val previewBuilder = Preview.Builder()
                        .setTargetResolution(Size(1280, 720))

                    val resolutionSelector = ResolutionSelector.Builder()
                        .setAspectRatioStrategy(AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY)
                        .setResolutionStrategy(
                            ResolutionStrategy(
                                Size(3840, 2160),
                                ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER
                            )
                        )
                        .build()

                    val analysisBuilder = ImageAnalysis.Builder()
                        .setResolutionSelector(resolutionSelector)
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)

                    try {
                        val previewExt = Camera2Interop.Extender(previewBuilder)
                        val analysisExt = Camera2Interop.Extender(analysisBuilder)

                        when (focusStrategy) {
                            FocusStrategy.MACRO_MODE -> {
                                previewExt.setCaptureRequestOption(
                                    CaptureRequest.CONTROL_AF_MODE,
                                    CaptureRequest.CONTROL_AF_MODE_MACRO
                                )
                                analysisExt.setCaptureRequestOption(
                                    CaptureRequest.CONTROL_AF_MODE,
                                    CaptureRequest.CONTROL_AF_MODE_MACRO
                                )
                            }
                            FocusStrategy.FIXED_DIOPTER -> {
                                previewExt.setCaptureRequestOption(
                                    CaptureRequest.CONTROL_AF_MODE,
                                    CaptureRequest.CONTROL_AF_MODE_OFF
                                )
                                previewExt.setCaptureRequestOption(
                                    CaptureRequest.LENS_FOCUS_DISTANCE,
                                    targetFocusDiopters
                                )
                                analysisExt.setCaptureRequestOption(
                                    CaptureRequest.CONTROL_AF_MODE,
                                    CaptureRequest.CONTROL_AF_MODE_OFF
                                )
                                analysisExt.setCaptureRequestOption(
                                    CaptureRequest.LENS_FOCUS_DISTANCE,
                                    targetFocusDiopters
                                )
                            }
                            FocusStrategy.CONTINUOUS -> {
                                previewExt.setCaptureRequestOption(
                                    CaptureRequest.CONTROL_AF_MODE,
                                    CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE
                                )
                                analysisExt.setCaptureRequestOption(
                                    CaptureRequest.CONTROL_AF_MODE,
                                    CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE
                                )
                            }
                        }

                        analysisExt.setCaptureRequestOption(
                            CaptureRequest.EDGE_MODE,
                            CaptureRequest.EDGE_MODE_HIGH_QUALITY
                        )
                    } catch (_: Exception) {
                    }

                    val preview = previewBuilder.build().apply {
                        setSurfaceProvider(pv.surfaceProvider)
                    }

                    val imageAnalysis = analysisBuilder.build().apply {
                        setAnalyzer(exec) { proxy -> analyzeMicroFrame(proxy) }
                    }

                    provider.unbindAll()
                    val boundCamera = provider.bindToLifecycle(
                        this@MiraBarcodeScannerFragment,
                        selector,
                        preview,
                        imageAnalysis
                    )
                    camera = boundCamera
                    cameraControl = boundCamera.cameraControl
                    camera2Control = try {
                        Camera2CameraControl.from(boundCamera.cameraControl)
                    } catch (_: Exception) {
                        null
                    }

                    try {
                        val zoomRatioMax = boundCamera.cameraInfo.zoomState.value?.maxZoomRatio
                        maxSupportedZoom = if (zoomRatioMax != null && zoomRatioMax > 1.0f) {
                            min(MAX_ZOOM_FALLBACK, zoomRatioMax)
                        } else {
                            MAX_ZOOM_FALLBACK
                        }
                    } catch (_: Exception) {
                        maxSupportedZoom = MAX_ZOOM_FALLBACK
                    }

                    rebuildBarcodeScannerWithMaxZoom(maxSupportedZoom)

                    applyExposureStep()
                    refreshDistanceUi()

                    isCameraBound = true
                    isScanning = true

                    setupFocusAndZoom()
                    applyZoomRatio(currentZoom, false)

                    mainHandler.removeCallbacks(periodicFocusRunnable)
                    if (focusStrategy != FocusStrategy.FIXED_DIOPTER) {
                        mainHandler.postDelayed(periodicFocusRunnable, 1500L)
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Error starting camera: ${e.message}", e)
                    showErrorAndClose()
                }
            }, ContextCompat.getMainExecutor(ctx))
        } catch (e: Exception) {
            Log.e(TAG, "Error getting camera provider: ${e.message}", e)
            showErrorAndClose()
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupFocusAndZoom() {
        val ctrl = cameraControl ?: return
        val pv = previewView ?: return

        try {
            if (focusStrategy != FocusStrategy.FIXED_DIOPTER) {
                triggerCenterAutoFocus()
            }

            scaleDetector = ScaleGestureDetector(
                requireContext(),
                object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
                    override fun onScale(detector: ScaleGestureDetector): Boolean {
                        try {
                            val newZoom = currentZoom * detector.scaleFactor
                            applyZoomRatio(newZoom, true)
                        } catch (_: Exception) {
                        }
                        return true
                    }
                }
            )

            pv.setOnTouchListener { _, event ->
                scaleDetector?.onTouchEvent(event)
                if (event.action == MotionEvent.ACTION_UP && event.pointerCount == 1) {
                    try {
                        val point = pv.meteringPointFactory.createPoint(event.x, event.y)
                        val builder = FocusMeteringAction.Builder(point, FocusMeteringAction.FLAG_AE)
                        if (focusStrategy != FocusStrategy.FIXED_DIOPTER) {
                            builder.addPoint(point, FocusMeteringAction.FLAG_AF)
                        }
                        val focus = builder.setAutoCancelDuration(4, TimeUnit.SECONDS).build()
                        ctrl.startFocusAndMetering(focus)
                        showHintSafe(
                            if (isArabic) {
                                if (focusStrategy == FocusStrategy.FIXED_DIOPTER) {
                                    "🎯 المسافة المثبتة $actualFocusCm سم (%.1fD)".format(Locale.US, targetFocusDiopters)
                                } else {
                                    "🎯 تم قفل البؤرة"
                                }
                            } else {
                                if (focusStrategy == FocusStrategy.FIXED_DIOPTER) {
                                    "🎯 Fixed $actualFocusCm cm (%.1fD)".format(Locale.US, targetFocusDiopters)
                                } else {
                                    "🎯 Focus Locked"
                                }
                            },
                            COLOR_READY
                        )
                    } catch (_: Exception) {
                    }
                }
                true
            }
        } catch (e: Exception) {
            Log.w(TAG, "setupFocusAndZoom error: ${e.message}")
        }
    }

    private fun triggerCenterAutoFocus() {
        val ctrl = cameraControl ?: return
        val pv = previewView ?: return
        try {
            val autofocus = FocusMeteringAction.Builder(
                pv.meteringPointFactory.createPoint(0.5f, 0.5f),
                FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE
            ).setAutoCancelDuration(3, TimeUnit.SECONDS).build()
            ctrl.startFocusAndMetering(autofocus)
        } catch (_: Exception) {
        }
    }

    private fun showHintSafe(hint: String, color: Int) {
        safeRun {
            try {
                if (isScanning) {
                    tvScanStatus?.apply {
                        text = hint
                        setTextColor(color)
                    }
                }
            } catch (_: Exception) {
            }
        }
    }

    // ═══════════════════════════════════════════════════════════════════
    //  Non-Blocking Coroutine Pipeline (Full-Frame First + 28% Y-Crop)
    // ═══════════════════════════════════════════════════════════════════

    private suspend fun scanWithMlKit(
        scanner: BarcodeScanner,
        inputImage: InputImage,
        isFallback: Boolean = false
    ): List<Barcode> {
        val timeoutMs = if (isFallback) 900L else 500L
        return withTimeoutOrNull(timeoutMs) {
            suspendCoroutine { cont ->
                var resumed = false
                fun finishOnce(list: List<Barcode>) {
                    if (!resumed) {
                        resumed = true
                        cont.resume(list)
                    }
                }
                try {
                    scanner.process(inputImage)
                        .addOnSuccessListener { finishOnce(it.orEmpty()) }
                        .addOnFailureListener { finishOnce(emptyList()) }
                } catch (_: Exception) {
                    finishOnce(emptyList())
                }
            }
        }.orEmpty()
    }

    @Suppress("UnsafeOptInUsageError")
    private fun analyzeMicroFrame(imageProxy: ImageProxy) {
        val scanner = barcodeScanner
        val mediaImage = imageProxy.image
        if (scanner == null || !isScanning || isViewDestroyed || !isAdded || mediaImage == null) {
            closeImageProxySafely(imageProxy)
            return
        }

        val closed = AtomicBoolean(false)
        val closeOnce = {
            if (closed.compareAndSet(false, true)) {
                closeImageProxySafely(imageProxy)
            }
        }

        val rotation = imageProxy.imageInfo.rotationDegrees
        val currentFrame = ++frameCounter

        viewLifecycleOwner.lifecycleScope.launch(Dispatchers.Default) {
            try {
                if (!isScanning || isViewDestroyed) return@launch

                val fullImage = InputImage.fromMediaImage(mediaImage, rotation)
                val fullResults = scanWithMlKit(scanner, fullImage, isFallback = false)
                for (b in fullResults) {
                    val raw = b.rawValue
                    if (!raw.isNullOrEmpty()) {
                        closeOnce()
                        onBarcodeDetected(raw, b.format, true)
                        return@launch
                    }
                }

                if (currentFrame % 2 == 0L && isScanning && !isViewDestroyed) {
                    val centerGrayBitmap = withContext(Dispatchers.Default) {
                        extractCenterGrayBitmap(mediaImage, rotation)
                    }
                    if (centerGrayBitmap != null) {
                        try {
                            val mlResults = scanWithMlKit(
                                scanner,
                                InputImage.fromBitmap(centerGrayBitmap, 0),
                                isFallback = true
                            )
                            for (b in mlResults) {
                                val raw = b.rawValue
                                if (!raw.isNullOrEmpty()) {
                                    closeOnce()
                                    onBarcodeDetected(raw, b.format, true)
                                    return@launch
                                }
                            }

                            val zxingResult = decodeWithZxing(centerGrayBitmap)
                            val zxingText = zxingResult?.text
                            if (!zxingText.isNullOrEmpty()) {
                                val fmt = mapZxingFormatToMlKit(zxingResult.barcodeFormat)
                                closeOnce()
                                onBarcodeDetected(zxingText, fmt, true)
                                return@launch
                            }

                            if (currentFrame % 4 == 0L && isScanning && !isViewDestroyed) {
                                val enhanced = enhanceMicroContrast(centerGrayBitmap)
                                try {
                                    val enhZxing = decodeWithZxing(enhanced)
                                    val enhText = enhZxing?.text
                                    if (!enhText.isNullOrEmpty()) {
                                        val fmt = mapZxingFormatToMlKit(enhZxing.barcodeFormat)
                                        closeOnce()
                                        onBarcodeDetected(enhText, fmt, true)
                                        return@launch
                                    }
                                } finally {
                                    if (!enhanced.isRecycled) enhanced.recycle()
                                }
                            }
                        } finally {
                            if (!centerGrayBitmap.isRecycled) centerGrayBitmap.recycle()
                        }
                    }
                }
            } catch (e: Exception) {
                Log.d(TAG, "Frame analyze pass: ${e.message}")
            } finally {
                closeOnce()
            }
        }
    }

    private fun extractCenterGrayBitmap(image: Image, rotationDegrees: Int): Bitmap? {
        return try {
            val yPlane = image.planes.firstOrNull() ?: return null
            val buffer: ByteBuffer = yPlane.buffer.duplicate().apply { rewind() }
            val rowStride = yPlane.rowStride
            val pixelStride = yPlane.pixelStride
            val width = image.width
            val height = image.height

            val cropW = max(200, (width * 0.28f).toInt())
            val cropH = max(200, (height * 0.28f).toInt())
            val left = max(0, (width - cropW) / 2)
            val top = max(0, (height - cropH) / 2)
            val actualW = min(cropW, width - left)
            val actualH = min(cropH, height - top)

            val argb = IntArray(actualW * actualH)
            for (r in 0 until actualH) {
                val srcY = top + r
                val rowStart = srcY * rowStride
                val dstRow = r * actualW
                for (c in 0 until actualW) {
                    val srcX = left + c
                    val idx = rowStart + srcX * pixelStride
                    val yVal = if (idx >= 0 && idx < buffer.limit()) {
                        buffer.get(idx).toInt() and 0xFF
                    } else {
                        128
                    }
                    argb[dstRow + c] = (0xFF shl 24) or (yVal shl 16) or (yVal shl 8) or yVal
                }
            }

            val cropped = Bitmap.createBitmap(actualW, actualH, Bitmap.Config.ARGB_8888).apply {
                setPixels(argb, 0, actualW, 0, 0, actualW, actualH)
            }

            if (rotationDegrees == 0) {
                cropped
            } else {
                val matrix = Matrix().apply { postRotate(rotationDegrees.toFloat()) }
                val rotated = Bitmap.createBitmap(
                    cropped, 0, 0, cropped.width, cropped.height, matrix, false
                )
                if (rotated != cropped) {
                    cropped.recycle()
                }
                rotated
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun enhanceMicroContrast(src: Bitmap): Bitmap {
        val dest = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(dest)
        val contrast = 1.45f
        val translate = (-0.5f * contrast + 0.5f) * 255f
        val cm = ColorMatrix(
            floatArrayOf(
                contrast, 0f, 0f, 0f, translate,
                0f, contrast, 0f, 0f, translate,
                0f, 0f, contrast, 0f, translate,
                0f, 0f, 0f, 1f, 0f
            )
        )
        val paint = Paint().apply {
            colorFilter = ColorMatrixColorFilter(cm)
        }
        canvas.drawBitmap(src, 0f, 0f, paint)
        return dest
    }

    private fun decodeWithZxing(bitmap: Bitmap): Result? {
        val reader = zxingReader ?: return null
        return try {
            val w = bitmap.width
            val h = bitmap.height
            val pixels = IntArray(w * h)
            bitmap.getPixels(pixels, 0, w, 0, 0, w, h)

            val source = RGBLuminanceSource(w, h, pixels)
            try {
                reader.decodeWithState(BinaryBitmap(HybridBinarizer(source)))
            } catch (_: Exception) {
                reader.reset()
                reader.decodeWithState(BinaryBitmap(GlobalHistogramBinarizer(source)))
            }
        } catch (_: Exception) {
            null
        } finally {
            try {
                reader.reset()
            } catch (_: Exception) {
            }
        }
    }

    private fun mapZxingFormatToMlKit(fmt: BarcodeFormat?): Int {
        return when (fmt) {
            BarcodeFormat.DATA_MATRIX -> Barcode.FORMAT_DATA_MATRIX
            BarcodeFormat.QR_CODE -> Barcode.FORMAT_QR_CODE
            BarcodeFormat.CODE_128 -> Barcode.FORMAT_CODE_128
            BarcodeFormat.EAN_13 -> Barcode.FORMAT_EAN_13
            BarcodeFormat.EAN_8 -> Barcode.FORMAT_EAN_8
            BarcodeFormat.CODE_39 -> Barcode.FORMAT_CODE_39
            else -> Barcode.FORMAT_UNKNOWN
        }
    }

    private fun applyZoomRatio(requestedZoom: Float, showHudHint: Boolean) {
        try {
            val ctrl = cameraControl ?: return
            val finalZoom = max(MIN_ZOOM, min(maxSupportedZoom, requestedZoom))
            currentZoom = finalZoom
            ctrl.setZoomRatio(finalZoom)

            mainHandler.post {
                if (isViewDestroyed) return@post
                tvZoomLevel?.text = String.format(Locale.US, "%.1fx", finalZoom)
                updateZoomChipsSelection(finalZoom)
                if (showHudHint && isScanning) {
                    tvScanStatus?.apply {
                        text = if (isArabic) {
                            String.format(Locale.US, "🔍 تكبير %.1fx • المسافة المثلى %d سم", finalZoom, actualFocusCm)
                        } else {
                            String.format(Locale.US, "🔍 Zoom %.1fx • Target %d cm", finalZoom, actualFocusCm)
                        }
                        setTextColor(COLOR_READY)
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "applyZoomRatio error: ${e.message}")
        }
    }

    private fun closeImageProxySafely(imageProxy: ImageProxy?) {
        try {
            imageProxy?.close()
        } catch (_: Exception) {
        }
    }

    // ==================== Detection ====================

    private fun onBarcodeDetected(rawData: String?, format: Int, fromHighPrecisionRoi: Boolean) {
        if (rawData.isNullOrBlank()) return
        val cleanData = extractCleanCodePayload(rawData.trim())

        val now = System.currentTimeMillis()
        val cooldown = if (continuousBatchMode) BATCH_SCAN_COOLDOWN_MS else SINGLE_SCAN_COOLDOWN_MS

        if (now - lastScanTime < cooldown) return
        if (isCompleted && !continuousBatchMode) return

        val requiredHits = if (fromHighPrecisionRoi) 1 else 2

        if (candidateCode == null || candidateCode != cleanData || now - candidateTime > 320L) {
            candidateCode = cleanData
            candidateTime = now
            candidateConfirmations = 1
        } else {
            candidateConfirmations++
        }

        if (candidateConfirmations < requiredHits) return

        lastScanTime = now
        candidateCode = null
        candidateConfirmations = 0

        if (!continuousBatchMode) {
            isCompleted = true
            isScanning = false
        } else {
            batchScannedCount++
        }

        Log.i(TAG, "✅ BARCODE CONFIRMED ($format): $cleanData")

        playBeepSafe()
        val formatName = getBarcodeFormatName(format)
        val currentBatchCount = batchScannedCount

        mainHandler.post {
            if (!isViewDestroyed) {
                try {
                    tvScanStatus?.apply {
                        text = if (continuousBatchMode) {
                            if (isArabic) {
                                "✅ تم مسح ($currentBatchCount) — جاهز للقطعة التالية"
                            } else {
                                "✅ Scanned ($currentBatchCount) — Ready for next"
                            }
                        } else {
                            if (isArabic) "✅ تم التقاط الكود بنجاح" else "✅ Code Captured"
                        }
                        setTextColor(COLOR_SUCCESS)
                    }
                    tvScannedData?.apply {
                        text = cleanData
                        visibility = View.VISIBLE
                    }
                } catch (_: Exception) {
                }
            }

            var delivered = false
            val listener = barcodeListener
            if (listener != null) {
                try {
                    listener.onBarcodeScanned(cleanData, formatName)
                    delivered = true
                } catch (e: Exception) {
                    Log.e(TAG, "barcodeListener error: ${e.message}")
                }
            }

            if (!delivered && !continuousBatchMode) {
                forwardToPOS(cleanData)
            }

            if (!continuousBatchMode && isAdded && !isViewDestroyed) {
                closeScanner()
            }
        }
    }

    private fun extractCleanCodePayload(raw: String): String {
        return try {
            var cleaned = raw.trim()

            if (cleaned.startsWith("]d") || cleaned.startsWith("]Q") ||
                cleaned.startsWith("]e") || cleaned.startsWith("]C") ||
                cleaned.startsWith("]D") || cleaned.startsWith("]A")
            ) {
                cleaned = cleaned.substring(3).trim()
            }

            if (cleaned.startsWith("http://") || cleaned.startsWith("https://")) {
                val queryIdx = cleaned.indexOf("code=")
                if (queryIdx != -1) {
                    val sub = cleaned.substring(queryIdx + 5)
                    val amp = sub.indexOf('&')
                    return if (amp != -1) sub.substring(0, amp) else sub
                }
                val lastSlash = cleaned.lastIndexOf('/')
                if (lastSlash != -1 && lastSlash < cleaned.length - 1) {
                    val tail = cleaned.substring(lastSlash + 1).trim()
                    if (tail.isNotEmpty() && !tail.equals("verify", ignoreCase = true)) {
                        return tail
                    }
                }
            }

            val normalizedGs1 = cleaned
                .replace('\u001D', '|')
                .replace("(01)", "|01")
                .replace("(21)", "|21")

            val matcher = java.util.regex.Pattern
                .compile("(?:^|\\||01\\d{14})21([A-Za-z0-9\\-_.]+)")
                .matcher(normalizedGs1)
            if (matcher.find()) {
                val serial = matcher.group(1)
                if (!serial.isNullOrEmpty()) return serial.trim()
            }

            cleaned
        } catch (_: Exception) {
            raw
        }
    }

    private fun forwardToPOS(data: String) {
        try {
            if (!isAdded) return
            val act = activity as? UHFMainActivity ?: return
            val pos = act.supportFragmentManager.findFragmentByTag(NavigationManager.TAG_POS)

            if (pos is MiraPosFragment) {
                try {
                    pos.onBarcodeScanned(data)
                } catch (_: Exception) {
                    act.onTagRead(data)
                }
            } else {
                act.onTagRead(data)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error forwarding to POS: ${e.message}")
        }
    }

    private fun playBeepSafe() {
        try {
            toneGenerator?.startTone(ToneGenerator.TONE_PROP_ACK, 130)
        } catch (_: Exception) {
        }
    }

    private fun closeScanner() {
        if (isViewDestroyed) return
        isViewDestroyed = true
        isScanning = false
        isCompleted = true
        mainHandler.removeCallbacks(periodicFocusRunnable)
        unregisterHardware2DScannerReceiver()

        try {
            scanLine?.animate()?.cancel()
        } catch (_: Exception) {
        }

        try {
            cameraControl?.enableTorch(false)
            isFlashOn = false
        } catch (_: Exception) {
        }

        if (isCameraBound && cameraProvider != null) {
            try {
                cameraProvider?.unbindAll()
                isCameraBound = false
            } catch (e: Exception) {
                Log.e(TAG, "Error unbinding: ${e.message}")
            }
        }
        camera2Control = null

        backCallback?.let {
            try {
                it.isEnabled = false
                it.remove()
            } catch (_: Exception) {
            }
            backCallback = null
        }

        if (!isAdded) return

        val fm = parentFragmentManager
        if (fm.backStackEntryCount > 0) {
            try {
                fm.popBackStack()
            } catch (_: Exception) {
                fallbackClose()
            }
        } else {
            fallbackClose()
        }
    }

    private fun fallbackClose() {
        try {
            if (isAdded) {
                activity?.onBackPressedDispatcher?.onBackPressed()
            }
        } catch (_: Exception) {
        }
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
                val activeLine = scanLine ?: return@post
                val activeOverlay = scannerOverlay ?: return@post

                val height = activeOverlay.height
                if (height <= 0) {
                    activeLine.postDelayed({ startScanAnimation() }, 100L)
                    return@post
                }

                activeLine.animate()
                    .translationY((height - 2).toFloat())
                    .setDuration(1500L)
                    .withEndAction {
                        if (scanLine == null || isViewDestroyed || !isScanning) return@withEndAction
                        scanLine?.translationY = 0f
                        startScanAnimation()
                    }
                    .start()
            }
        } catch (_: Exception) {
        }
    }

    fun toggleFlash() {
        try {
            val ctrl = cameraControl ?: return
            isFlashOn = !isFlashOn
            ctrl.enableTorch(isFlashOn)
            if (isFlashOn && exposureLevelStep == 0) {
                exposureLevelStep = 1
                applyExposureStep()
                updateAntiGlareButtonText()
            }
            showToastSafe(
                if (isFlashOn) {
                    if (isArabic) "🔦 تم تشغيل الإضاءة + حماية الوهج" else "🔦 Flash On + Anti-Glare"
                } else {
                    if (isArabic) "🔌 تم إطفاء الإضاءة" else "🔌 Flash Off"
                },
                Toast.LENGTH_SHORT
            )
        } catch (_: Exception) {
        }
    }

    private fun safeRun(r: () -> Unit) {
        try {
            val act = activity
            if (isAdded && act != null && !isViewDestroyed) {
                act.runOnUiThread {
                    try {
                        if (isAdded && !isViewDestroyed) r()
                    } catch (_: Exception) {
                    }
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun showToastSafe(msg: String, duration: Int) {
        try {
            val ctx = appContext
            if (isAdded && ctx != null) {
                Toast.makeText(ctx, msg, duration).show()
            }
        } catch (_: Exception) {
        }
    }

    private fun getBarcodeFormatName(format: Int): String {
        return when (format) {
            Barcode.FORMAT_DATA_MATRIX -> "GS1 DataMatrix"
            Barcode.FORMAT_QR_CODE -> "QR Code"
            Barcode.FORMAT_EAN_13 -> "EAN-13"
            Barcode.FORMAT_EAN_8 -> "EAN-8"
            Barcode.FORMAT_CODE_128 -> "Code-128"
            Barcode.FORMAT_CODE_39 -> "Code-39"
            else -> "Barcode"
        }
    }

    fun pauseScanning() {
        isScanning = false
        try {
            scanLine?.animate()?.cancel()
        } catch (_: Exception) {
        }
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
        zoomChipViews.clear()

        try {
            scanLine?.animate()?.cancel()
        } catch (_: Exception) {
        }

        backCallback?.let {
            try {
                it.isEnabled = false
                it.remove()
            } catch (_: Exception) {
            }
            backCallback = null
        }

        if (cameraProvider != null) {
            try {
                cameraProvider?.unbindAll()
                cameraProvider = null
            } catch (_: Exception) {
            }
        }
        cameraControl = null
        camera2Control = null
        camera = null

        scaleDetector = null
        currentZoom = DEFAULT_INITIAL_ZOOM
        candidateCode = null
        candidateConfirmations = 0

        previewView = null
        scannerOverlay = null
        scanLine = null
        tvScanStatus = null
        tvScannedData = null
        tvZoomLevel = null
        tvDistanceHint = null
        tvDiopterReadout = null
        diopterSeekBar = null
        btnClose = null
        btnFlash = null
        btnAntiGlareChip = null

        super.onDestroyView()
    }

    override fun onDestroy() {
        super.onDestroy()
        try {
            cameraControl?.enableTorch(false)
        } catch (_: Exception) {
        }

        try {
            cameraExecutor?.shutdown()
        } catch (_: Exception) {
        }
        cameraExecutor = null

        try {
            barcodeScanner?.close()
        } catch (_: Exception) {
        }
        barcodeScanner = null

        try {
            toneGenerator?.release()
        } catch (_: Exception) {
        }
        toneGenerator = null

        barcodeListener = null
        appContext = null
    }

    companion object {
        private const val TAG = "MiraKotlinMicro"
        private const val CAMERA_PERMISSION_CODE = 1001

        private const val SINGLE_SCAN_COOLDOWN_MS = 700L
        private const val BATCH_SCAN_COOLDOWN_MS = 1050L

        private val COLOR_READY = Color.parseColor("#38BDF8")
        private val COLOR_SUCCESS = Color.parseColor("#10B981")
        private val COLOR_GOLD = Color.parseColor("#D4AF37")

        private const val MIN_ZOOM = 1.0f
        private const val DEFAULT_INITIAL_ZOOM = 1.0f
        private const val MAX_ZOOM_FALLBACK = 2.8f

        private const val MIN_DIOPTERS = 1.5f
        private const val DIOPTER_SEEK_STEPS = 80

        // 6.0 ديوبتر تعادل تقريباً ~17 سم (100 / 6.0) لتكون في منتصف نطاق الشريط للملصقات المجهرية
        private const val TARGET_MICRO_DIOPTERS = 6.0f

        private val ZOOM_PRESETS = floatArrayOf(1.0f, 1.6f, 2.2f, 2.8f)
    }
}
