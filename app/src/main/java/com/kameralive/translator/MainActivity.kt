package com.kameralive.translator

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.Tasks
import com.google.android.material.button.MaterialButton
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class MainActivity : AppCompatActivity() {

    private lateinit var previewView: PreviewView
    private lateinit var frozenImageView: ImageView
    private lateinit var overlayView: TranslationOverlayView
    private lateinit var tvStatus: TextView
    private lateinit var btnFreeze: MaterialButton
    private lateinit var btnFlash: MaterialButton

    private lateinit var cameraExecutor: ExecutorService
    private lateinit var translator: Translator
    private val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)

    private var camera: Camera? = null
    private var isModelReady = false
    private var isFrozen = false
    private var isTorchOn = false

    private var lastProcessedTime = 0L
    private val isProcessing = AtomicBoolean(false)
    private val translationCache = ConcurrentHashMap<String, String>()

    private val requestPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            startCamera()
        } else {
            Toast.makeText(this, "Izin kamera wajib diberikan", Toast.LENGTH_LONG).show()
            finish()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        previewView = findViewById(R.id.previewView)
        frozenImageView = findViewById(R.id.frozenImageView)
        overlayView = findViewById(R.id.overlayView)
        tvStatus = findViewById(R.id.tvStatus)
        btnFreeze = findViewById(R.id.btnFreeze)
        btnFlash = findViewById(R.id.btnFlash)

        cameraExecutor = Executors.newSingleThreadExecutor()

        setupTranslator()
        setupButtons()

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
            == PackageManager.PERMISSION_GRANTED
        ) {
            startCamera()
        } else {
            requestPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    private fun setupTranslator() {
        val options = TranslatorOptions.Builder()
            .setSourceLanguage(TranslateLanguage.ENGLISH)
            .setTargetLanguage(TranslateLanguage.INDONESIAN)
            .build()
        translator = Translation.getClient(options)

        val conditions = DownloadConditions.Builder().build()
        tvStatus.text = "Mengunduh kamus offline EN → ID (~30MB)..."

        translator.downloadModelIfNeeded(conditions)
            .addOnSuccessListener {
                isModelReady = true
                tvStatus.text = "Siap (Mode Live EN → ID)"
            }
            .addOnFailureListener { e ->
                tvStatus.text = "Gagal unduh kamus. Pastikan internet aktif pertama kali."
                Toast.makeText(this, "Error: ${e.localizedMessage}", Toast.LENGTH_LONG).show()
            }
    }

    private fun setupButtons() {
        btnFreeze.setOnClickListener {
            isFrozen = !isFrozen
            if (isFrozen) {
                val bitmap = previewView.bitmap
                if (bitmap != null) {
                    frozenImageView.setImageBitmap(bitmap)
                    frozenImageView.visibility = View.VISIBLE
                }
                btnFreeze.text = "Lanjut (Live)"
                tvStatus.text = "Layar Dibekukan (Mode Baca)"
            } else {
                frozenImageView.visibility = View.GONE
                frozenImageView.setImageBitmap(null)
                btnFreeze.text = "Bekukan (Baca)"
                tvStatus.text = if (isModelReady) "Siap (Mode Live EN → ID)" else "Menyiapkan kamus..."
            }
        }

        btnFlash.setOnClickListener {
            val cam = camera ?: return@setOnClickListener
            if (cam.cameraInfo.hasFlashUnit()) {
                isTorchOn = !isTorchOn
                cam.cameraControl.enableTorch(isTorchOn)
                btnFlash.text = if (isTorchOn) "Senter: ON" else "Senter: OFF"
            } else {
                Toast.makeText(this, "Perangkat tidak memiliki flash", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun startCamera() {
        val cameraProviderFuture = ProcessCameraProvider.getInstance(this)
        cameraProviderFuture.addListener({
            val cameraProvider = cameraProviderFuture.get()

            val preview = Preview.Builder().build().also {
                it.setSurfaceProvider(previewView.surfaceProvider)
            }

            val imageAnalyzer = ImageAnalysis.Builder()
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build()
                .also {
                    it.setAnalyzer(cameraExecutor) { imageProxy ->
                        processImageProxy(imageProxy)
                    }
                }

            try {
                cameraProvider.unbindAll()
                camera = cameraProvider.bindToLifecycle(
                    this,
                    CameraSelector.DEFAULT_BACK_CAMERA,
                    preview,
                    imageAnalyzer
                )
            } catch (e: Exception) {
                Toast.makeText(this, "Gagal membuka kamera: ${e.message}", Toast.LENGTH_SHORT).show()
            }
        }, ContextCompat.getMainExecutor(this))
    }

    @OptIn(ExperimentalGetImage::class)
    private fun processImageProxy(imageProxy: ImageProxy) {
        val now = System.currentTimeMillis()
        // Batasi pemrosesan setiap 450ms agar stabil dan hemat baterai
        if (isFrozen || !isModelReady || now - lastProcessedTime < 450L || !isProcessing.compareAndSet(false, true)) {
            imageProxy.close()
            return
        }
        lastProcessedTime = now

        val mediaImage = imageProxy.image
        if (mediaImage == null) {
            isProcessing.set(false)
            imageProxy.close()
            return
        }

        val rotation = imageProxy.imageInfo.rotationDegrees
        val uprightWidth = if (rotation == 90 || rotation == 270) imageProxy.height else imageProxy.width
        val uprightHeight = if (rotation == 90 || rotation == 270) imageProxy.width else imageProxy.height

        val inputImage = InputImage.fromMediaImage(mediaImage, rotation)

        recognizer.process(inputImage)
            .addOnSuccessListener { visionText ->
                if (isFrozen) return@addOnSuccessListener

                val validBlocks = visionText.textBlocks.filter {
                    it.boundingBox != null && it.text.isNotBlank()
                }

                if (validBlocks.isEmpty()) {
                    runOnUiThread { if (!isFrozen) overlayView.clear() }
                    return@addOnSuccessListener
                }

                val tasks = mutableListOf<Task<TranslatedBlock>>()

                for (block in validBlocks) {
                    val rect = block.boundingBox ?: continue
                    val cleanText = block.text.replace("\n", " ").trim()

                    val cached = translationCache[cleanText]
                    if (cached != null) {
                        tasks.add(Tasks.forResult(TranslatedBlock(rect, cached)))
                    } else {
                        val translateTask = translator.translate(cleanText)
                            .continueWith { t ->
                                val result = if (t.isSuccessful && t.result != null) {
                                    translationCache[cleanText] = t.result!!
                                    t.result!!
                                } else {
                                    cleanText
                                }
                                TranslatedBlock(rect, result)
                            }
                        tasks.add(translateTask)
                    }
                }

                Tasks.whenAllComplete(tasks).addOnCompleteListener {
                    if (isFrozen) return@addOnCompleteListener
                    val translatedList = tasks.mapNotNull { if (it.isSuccessful) it.result else null }
                    runOnUiThread {
                        if (!isFrozen) {
                            overlayView.updateBlocks(translatedList, uprightWidth, uprightHeight)
                        }
                    }
                }
            }
            .addOnCompleteListener {
                imageProxy.close()
                isProcessing.set(false)
            }
    }

    override fun onDestroy() {
        super.onDestroy()
        cameraExecutor.shutdown()
        recognizer.close()
        translator.close()
    }
}
