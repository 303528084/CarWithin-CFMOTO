// Portions derived from MoreLife (c) 2026, MIT. See docs/android-morelife-port.md.
package com.example.carwithin

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView as CameraPreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.example.carwithin.ui.theme.CarWithinTheme
import com.google.mlkit.vision.barcode.BarcodeScanner
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import java.util.concurrent.Executors

/**
 * 扫仪表上的配对二维码，解析出热点 SSID / 密码 / 仪表 IP。
 *
 * 解析失败**不猜**：认不出的码给出「换一个码或手动输入」的提示，绝不拿半截 SSID 去连。
 * 相机不可用（权限被拒/机型没有）时，保留「粘贴文本」这条兜底路径。
 */
class ScanActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { CarWithinTheme { Screen() } }
    }

    private fun finishWith(vehicle: QrVehicle) {
        val data = Intent().apply {
            putExtra(EXTRA_SSID, vehicle.ssid)
            putExtra(EXTRA_PASSWORD, vehicle.password)
            putExtra(EXTRA_HOST, vehicle.host)
            putExtra(EXTRA_NAME, vehicle.name)
            putExtra(EXTRA_MODEL, vehicle.modelId)
            putExtra(EXTRA_MAC, vehicle.mac)
            putExtra(EXTRA_RAW, vehicle.raw)
        }
        setResult(RESULT_OK, data)
        finish()
    }

    @Composable
    private fun Screen() {
        val context = LocalContext.current
        var hint by remember { mutableStateOf("把仪表上的配对二维码放进框内") }
        var manual by remember { mutableStateOf(false) }
        var text by remember { mutableStateOf("") }
        var cameraGranted by remember {
            mutableStateOf(
                ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                    PackageManager.PERMISSION_GRANTED,
            )
        }
        val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            cameraGranted = granted
            if (!granted) hint = "相机权限被拒：可以点「粘贴文本」手动填入二维码内容"
        }
        LaunchedEffect(Unit) {
            if (!cameraGranted) permission.launch(Manifest.permission.CAMERA)
        }

        val gallery = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
            if (uri == null) return@rememberLauncherForActivityResult
            runCatching { InputImage.fromFilePath(context, uri) }.onSuccess { image ->
                val scanner = scanner()
                scanner.process(image)
                    .addOnSuccessListener { barcodes ->
                        val raw = barcodes.firstOrNull()?.rawValue
                        val vehicle = QrVehicleParser.parse(raw)
                        if (vehicle != null) finishWith(vehicle) else hint = "这张图里的码认不出来，换一张或手动输入"
                    }
                    .addOnFailureListener { hint = "图片解析失败：" + (it.message ?: "未知原因") }
                    .addOnCompleteListener { scanner.close() }
            }.onFailure { hint = "读不到这张图片：" + (it.message ?: "未知原因") }
        }

        Box(Modifier.fillMaxSize().background(Color.Black)) {
            if (cameraGranted && !manual) {
                CameraPreview(
                    onResult = { raw ->
                        val vehicle = QrVehicleParser.parse(raw)
                        if (vehicle != null) finishWith(vehicle)
                        else hint = "这个码里没有热点信息，换一个或手动输入"
                    },
                    onHint = { hint = it },
                )
            }
            Column(Modifier.fillMaxSize()) {
                // 顶栏与主界面同一套：56dp、左返回、中标题。
                Box(Modifier.fillMaxWidth().statusBarsPadding().height(56.dp).padding(horizontal = 12.dp)) {
                    IconButton(onClick = { finish() }, modifier = Modifier.align(Alignment.CenterStart)) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, "返回", tint = Color.White)
                    }
                    Text(
                        "扫码连接车辆",
                        modifier = Modifier.align(Alignment.Center),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White,
                    )
                }
                Text(
                    hint,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 6.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.White.copy(alpha = .8f),
                )
                Box(Modifier.weight(1f))
                if (manual) {
                    OutlinedTextField(
                        value = text,
                        onValueChange = { text = it },
                        label = { Text("二维码全文 / 热点名,密码") },
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp),
                        minLines = 3,
                        textStyle = MaterialTheme.typography.bodySmall,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = Color.White,
                            unfocusedTextColor = Color.White,
                            focusedBorderColor = Color(0xFF2AC7A8),
                            unfocusedBorderColor = Color.White.copy(alpha = .35f),
                            focusedLabelColor = Color(0xFF2AC7A8),
                            unfocusedLabelColor = Color.White.copy(alpha = .65f),
                            cursorColor = Color(0xFF2AC7A8),
                        ),
                    )
                    Button(
                        onClick = {
                            val vehicle = QrVehicleParser.parse(text)
                            if (vehicle != null) finishWith(vehicle) else hint = "这段文本里没有可识别的热点信息"
                        },
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 10.dp)
                            .heightIn(min = 52.dp),
                        shape = RoundedCornerShape(999.dp),
                    ) { Text("解析并连接") }
                }
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 12.dp).navigationBarsPadding(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = { manual = !manual }) {
                        Text(if (manual) "用相机扫" else "粘贴文本", color = Color.White)
                    }
                    TextButton(onClick = { gallery.launch("image/*") }) {
                        Text("从相册选择", color = Color.White)
                    }
                    Box(Modifier.weight(1f))
                    TextButton(onClick = { finish() }) {
                        Text("取消", color = Color.White.copy(alpha = .8f))
                    }
                }
            }
        }
    }

    @Composable
    private fun CameraPreview(onResult: (String) -> Unit, onHint: (String) -> Unit) {
        val context = LocalContext.current
        val executor = remember { Executors.newSingleThreadExecutor() }
        val scanner = remember { scanner() }
        val provider = remember { mutableStateOf<ProcessCameraProvider?>(null) }
        val analysis = remember { mutableStateOf<ImageAnalysis?>(null) }
        val disposed = remember { java.util.concurrent.atomic.AtomicBoolean(false) }
        DisposableEffect(Unit) {
            onDispose {
                // 离开相机界面（切「粘贴文本」/退出）必须解绑，否则相机会一直亮着，
                // 而且帧还会派发给已经 shutdown 的执行器。
                disposed.set(true)
                analysis.value?.clearAnalyzer()
                runCatching { provider.value?.unbindAll() }
                provider.value = null
                analysis.value = null
                runCatching { scanner.close() }
                executor.shutdown()
            }
        }
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { viewContext ->
                val previewView = CameraPreviewView(viewContext)
                val future = ProcessCameraProvider.getInstance(context)
                future.addListener({
                    runCatching {
                        val bound = future.get()
                        if (disposed.get()) {
                            // 用户在 provider 就绪前就离开了：别把一个已离开的页面重新绑上相机。
                            bound.unbindAll()
                            return@runCatching
                        }
                        provider.value = bound
                        val preview = Preview.Builder().build().also {
                            it.setSurfaceProvider(previewView.surfaceProvider)
                        }
                        val useCase = ImageAnalysis.Builder()
                            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                            .build().also { case ->
                                case.setAnalyzer(executor) { imageProxy ->
                                    val media = imageProxy.image
                                    if (media == null) {
                                        imageProxy.close()
                                        return@setAnalyzer
                                    }
                                    val image = InputImage.fromMediaImage(media, imageProxy.imageInfo.rotationDegrees)
                                    scanner.process(image)
                                        .addOnSuccessListener { barcodes ->
                                            barcodes.firstOrNull()?.rawValue?.let(onResult)
                                        }
                                        .addOnFailureListener { onHint("识别失败，继续对准二维码") }
                                        .addOnCompleteListener { imageProxy.close() }
                                }
                            }
                        analysis.value = useCase
                        bound.unbindAll()
                        bound.bindToLifecycle(
                            context as ComponentActivity,
                            CameraSelector.DEFAULT_BACK_CAMERA,
                            preview,
                            useCase,
                        )
                    }.onFailure { onHint("相机不可用：" + (it.message ?: "未知原因")) }
                }, ContextCompat.getMainExecutor(context))
                previewView
            },
        )
    }

    private fun scanner(): BarcodeScanner = BarcodeScanning.getClient(
        BarcodeScannerOptions.Builder()
            .setBarcodeFormats(Barcode.FORMAT_QR_CODE, Barcode.FORMAT_DATA_MATRIX, Barcode.FORMAT_AZTEC)
            .build(),
    )

    companion object {
        const val EXTRA_SSID = "qr_ssid"
        const val EXTRA_PASSWORD = "qr_password"
        const val EXTRA_HOST = "qr_host"
        const val EXTRA_NAME = "qr_name"
        const val EXTRA_MODEL = "qr_model"
        const val EXTRA_MAC = "qr_mac"
        const val EXTRA_RAW = "qr_raw"

        fun read(intent: Intent?): QrVehicle? {
            val ssid = intent?.getStringExtra(EXTRA_SSID)?.takeIf { it.isNotBlank() } ?: return null
            return QrVehicle(
                ssid = ssid,
                password = intent.getStringExtra(EXTRA_PASSWORD).orEmpty(),
                host = intent.getStringExtra(EXTRA_HOST)?.takeIf { it.isNotBlank() },
                name = intent.getStringExtra(EXTRA_NAME),
                modelId = intent.getStringExtra(EXTRA_MODEL),
                mac = intent.getStringExtra(EXTRA_MAC)?.takeIf { it.isNotBlank() },
                raw = intent.getStringExtra(EXTRA_RAW).orEmpty(),
            )
        }
    }
}
