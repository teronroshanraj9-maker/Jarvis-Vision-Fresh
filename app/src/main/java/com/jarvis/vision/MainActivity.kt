package com.jarvis.vision

import android.Manifest
import android.content.pm.PackageManager
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.objects.ObjectDetection
import com.google.mlkit.vision.objects.defaults.ObjectDetectorOptions
import java.util.Locale
import java.util.concurrent.Executors

class MainActivity : ComponentActivity(), TextToSpeech.OnInitListener {

    private lateinit var previewView: PreviewView
    private lateinit var statusText: TextView
    private lateinit var detectedText: TextView
    private lateinit var voiceBtn: Button

    private var tts: TextToSpeech? = null
    private var speechRecognizer: SpeechRecognizer? = null
    private var cameraSelector = CameraSelector.DEFAULT_BACK_CAMERA
    private var lastSpeakTime = 0L
    private val detectedLabels = mutableSetOf<String>()

    private val cameraPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) startCamera() else statusText.text = "Camera permission is required."
        }
    private val audioPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        createLayout()
        tts = TextToSpeech(this, this)

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            startCamera()
        } else {
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
        audioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
    }

    private fun createLayout() {
        val root = FrameLayout(this)
        previewView = PreviewView(this).apply { implementationMode = PreviewView.ImplementationMode.COMPATIBLE }
        root.addView(previewView, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        statusText = TextView(this).apply {
            text = "JARVIS VISION"
            setTextColor(Color.WHITE); textSize = 18f
            setPadding(32, 24, 32, 24); setBackgroundColor(Color.DKGRAY); gravity = Gravity.CENTER
        }
        root.addView(statusText, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP))

        detectedText = TextView(this).apply {
            text = "Point camera at objects..."
            setTextColor(Color.YELLOW); textSize = 16f
            setPadding(32, 24, 32, 24); setBackgroundColor(Color.argb(150, 0, 0, 0))
        }
        root.addView(detectedText, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))

        voiceBtn = Button(this).apply {
            text = "🎤 TAP TO SPEAK"
            setBackgroundColor(Color.RED); setTextColor(Color.WHITE)
            setOnClickListener { startListening() }
        }
        val btnParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM)
        btnParams.setMargins(32, 0, 32, 80)
        root.addView(voiceBtn, btnParams)

        val flipBtn = Button(this).apply {
            text = "FLIP CAMERA"
            setOnClickListener {
                cameraSelector = if (cameraSelector == CameraSelector.DEFAULT_BACK_CAMERA) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
                startCamera()
            }
        }
        root.addView(flipBtn, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))

        window.statusBarColor = Color.BLACK
        window.navigationBarColor = Color.BLACK
        setContentView(root)
    }

    private fun startCamera() {
        statusText.text = "Starting camera..."
        val cameraProviderFuture = ProcessCameraProvider.getInstance(this)
        cameraProviderFuture.addListener({
            try {
                val cameraProvider = cameraProviderFuture.get()
                // FIXED LINE - was it.surfaceProvider = ...
                val preview = Preview.Builder().build()
                preview.setSurfaceProvider(previewView.surfaceProvider)

                val options = ObjectDetectorOptions.Builder()
                    .setDetectorMode(ObjectDetectorOptions.STREAM_MODE)
                    .enableClassification()
                    .build()
                val detector = ObjectDetection.getClient(options)

                val analysis = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()
                analysis.setAnalyzer(Executors.newSingleThreadExecutor()) { imageProxy ->
                    processImage(imageProxy, detector)
                }

                cameraProvider.unbindAll()
                cameraProvider.bindToLifecycle(this, cameraSelector, preview, analysis)
                statusText.text = "JARVIS VISION - AI ACTIVE"
            } catch (e: Exception) {
                statusText.text = "Camera error: ${e.localizedMessage}"
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun processImage(imageProxy: ImageProxy, detector: com.google.mlkit.vision.objects.ObjectDetector) {
        val mediaImage = imageProxy.image
        if (mediaImage != null) {
            val image = InputImage.fromMediaImage(mediaImage, imageProxy.imageInfo.rotationDegrees)
            detector.process(image)
                .addOnSuccessListener { objects ->
                    if (objects.isNotEmpty()) {
                        val labels = objects.mapNotNull { it.labels.firstOrNull()?.text ?: "Object" }
                        detectedLabels.clear(); detectedLabels.addAll(labels)
                        val display = "Detected: " + labels.distinct().joinToString(", ")
                        runOnUiThread { detectedText.text = display }
                        val now = System.currentTimeMillis()
                        if (now - lastSpeakTime > 4000 && labels.isNotEmpty()) {
                            lastSpeakTime = now
                            speak("I see ${labels.firstOrNull()}")
                        }
                    }
                }
                .addOnCompleteListener { imageProxy.close() }
        } else imageProxy.close()
    }

    private fun startListening() {
        if (speechRecognizer == null) {
            speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this)
            speechRecognizer?.setRecognitionListener(object : RecognitionListener {
                override fun onResults(results: Bundle?) {
                    val list = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    val command = list?.firstOrNull()?.lowercase(Locale.ROOT) ?: ""
                    handleVoiceCommand(command)
                }
                override fun onError(error: Int) { statusText.text = "Voice error, try again" }
                override fun onReadyForSpeech(p: Bundle?) {}
                override fun onBeginningOfSpeech() { statusText.text = "Listening..." }
                override fun onRmsChanged(v: Float) {}
                override fun onBufferReceived(b: ByteArray?) {}
                override fun onEndOfSpeech() {}
                override fun onPartialResults(p: Bundle?) {}
                override fun onEvent(e: Int, p: Bundle?) {}
            })
        }
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault())
        }
        speechRecognizer?.startListening(intent)
        statusText.text = "Listening... Speak now"
    }

    private fun handleVoiceCommand(cmd: String) {
        statusText.text = "You said: $cmd"
        when {
            cmd.contains("what do you see") || cmd.contains("what can you see") -> {
                if (detectedLabels.isEmpty()) speak("I don't see anything clear yet. Point camera at an object.")
                else speak("I see ${detectedLabels.joinToString(", ")}")
            }
            cmd.contains("flip") || cmd.contains("switch camera") -> {
                speak("Switching camera")
                cameraSelector = if (cameraSelector == CameraSelector.DEFAULT_BACK_CAMERA) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
                startCamera()
            }
            cmd.contains("hello") || cmd.contains("hey jarvis") || cmd.contains("hi") -> speak("Hello sir. I am Jarvis Vision. I can see objects and listen to you.")
            cmd.contains("stop") || cmd.contains("quiet") -> speak("Okay, I will stay quiet.")
            else -> speak("You said $cmd. Try saying what do you see, or flip camera.")
        }
    }

    private fun speak(text: String) {
        tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, null)
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            tts?.language = Locale.getDefault()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        tts?.stop(); tts?.shutdown()
        speechRecognizer?.destroy()
    }
}astSpoken = text
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            tts?.language = Locale.getDefault()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        tts?.stop(); tts?.shutdown()
        speechRecognizer?.destroy()
    }
}
