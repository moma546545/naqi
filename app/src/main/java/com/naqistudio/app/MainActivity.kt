package com.naqistudio.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.core.content.ContextCompat
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import com.naqistudio.app.ml.cloud.BatchQueueWorker
import com.naqistudio.app.ml.cloud.JobWatchWorker
import com.naqistudio.app.ui.NaqiViewModel
import com.naqistudio.app.ui.home.MainScreen
import com.naqistudio.app.ui.theme.NaqiStudioTheme

class MainActivity : ComponentActivity() {

    private val vm: NaqiViewModel by viewModels()
    private var askedNotificationOnce = false

    private val notifPermLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }
    private val audioPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.inspectMediaUri(uri)
    }
    private val videoPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.inspectMediaUri(uri)
    }
    private val batchPicker = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) vm.loadBatchUris(uris)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleIncomingIntent(intent)

        setContent {
            NaqiStudioTheme(settings = vm.appSettings) {
                MainScreen(
                        vm = vm,
                        onPickAudio = { audioPicker.launch(arrayOf("audio/*")) },
                        onPickVideo = { videoPicker.launch(arrayOf("video/*")) },
                        onPickBatch = { batchPicker.launch(arrayOf("audio/*", "video/*")) },
                        onStartSeparation = {
                            requestNotificationPermissionIfNeeded()
                            vm.startCloudSeparation()
                        },
                        onStartBatch = {
                            requestNotificationPermissionIfNeeded()
                            vm.startBatchSeparation()
                        },
                        onScanServerQr = ::scanServerQr,
                        onShareLastExport = ::shareLastExport
                    )
            }
        }
    }

    override fun onStart() {
        super.onStart()
        vm.refreshProjectsAndStorage()
        vm.checkForAppUpdateIfNeeded()
    }

    override fun onStop() {
        super.onStop()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent == null) return
        if (intent.getBooleanExtra(BatchQueueWorker.EXTRA_OPEN_LIBRARY, false)) {
            vm.selectTab(1)
            return
        }
        val openProjectId = intent.getStringExtra(JobWatchWorker.EXTRA_OPEN_PROJECT_ID)
        if (!openProjectId.isNullOrBlank()) {
            vm.openProjectById(openProjectId)
            return
        }
        if (intent.action != Intent.ACTION_SEND) return
        val uri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(Intent.EXTRA_STREAM)
        }
        if (uri != null) vm.inspectMediaUri(uri)
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (askedNotificationOnce || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            askedNotificationOnce = true
            notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    private fun scanServerQr() {
        val options = GmsBarcodeScannerOptions.Builder()
            .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
            .enableAutoZoom()
            .build()
        val scanner = GmsBarcodeScanning.getClient(this, options)
        scanner.startScan()
            .addOnSuccessListener { barcode -> vm.onQrScanned(barcode.rawValue.orEmpty()) }
            .addOnFailureListener { e ->
                val msg = if (vm.appSettings.isEnglish) "QR scan failed: ${e.localizedMessage}" else "تعذّر مسح الـ QR: ${e.localizedMessage}"
                vm.notifyQrError(msg)
            }
    }

    private fun shareLastExport() {
        val res = vm.lastExport ?: return
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = res.mimeType
            putExtra(Intent.EXTRA_STREAM, res.uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(shareIntent, if (vm.appSettings.isEnglish) "Share" else "مشاركة"))
    }
}
