package com.khungdep.camera

import android.Manifest
import android.content.ContentValues
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CaptureRequest
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.util.Range
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.camera2.interop.Camera2CameraControl
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.CaptureRequestOptions
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import java.util.concurrent.Executors
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

class MainActivity : ComponentActivity() {
    private var granted by mutableStateOf(false)
    private val ask = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        granted = ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        if (!granted) ask.launch(Manifest.permission.CAMERA)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                if (granted) CameraScreen(this)
                else Box(Modifier.fillMaxSize(), Alignment.Center) { Text("Cần cấp quyền camera để dùng Khung Đẹp") }
            }
        }
    }
}

val GRIDS = listOf("Tắt", "1/3", "Tỉ lệ vàng", "Đường chéo", "Đối xứng")
val TIPS = listOf(
    "Chạm nút tròn để chụp",
    "Đặt chủ thể lên giao điểm 1/3, đường chân trời nằm trên vạch 1/3",
    "Chủ thể gần giao điểm vàng sẽ nhìn tự nhiên hơn",
    "Cho đường dẫn (đường, hàng cây) chạy chéo qua khung hình",
    "Hợp cảnh phản chiếu hoặc kiến trúc: đặt chính giữa"
)
val WBS = listOf(
    "Tự động" to CaptureRequest.CONTROL_AWB_MODE_AUTO,
    "Đèn sợi đốt" to CaptureRequest.CONTROL_AWB_MODE_INCANDESCENT,
    "Huỳnh quang" to CaptureRequest.CONTROL_AWB_MODE_FLUORESCENT,
    "Nắng" to CaptureRequest.CONTROL_AWB_MODE_DAYLIGHT,
    "Trời mây" to CaptureRequest.CONTROL_AWB_MODE_CLOUDY_DAYLIGHT
)

fun DrawScope.drawGrid(g: Int) {
    val w = size.width
    val h = size.height
    val c = Color(0xB3FFFFFF)
    fun l(a: Float, b: Float, x: Float, y: Float) = drawLine(c, Offset(a, b), Offset(x, y), 2f)
    when (g) {
        1 -> for (i in 1..2) { l(w * i / 3, 0f, w * i / 3, h); l(0f, h * i / 3, w, h * i / 3) }
        2 -> for (f in listOf(.382f, .618f)) { l(w * f, 0f, w * f, h); l(0f, h * f, w, h * f) }
        3 -> { l(0f, 0f, w, h); l(w, 0f, 0f, h) }
        4 -> { l(w / 2, 0f, w / 2, h); l(0f, h / 2, w, h / 2) }
    }
}

@Composable
fun Chips(items: List<String>, sel: Int, on: (Int) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        items.forEachIndexed { i, t -> FilterChip(selected = i == sel, onClick = { on(i) }, label = { Text(t) }) }
    }
}

@androidx.annotation.OptIn(ExperimentalCamera2Interop::class)
@Composable
fun CameraScreen(owner: LifecycleOwner) {
    val ctx = LocalContext.current
    val provider = remember { ProcessCameraProvider.getInstance(ctx).get() }
    val pvw = remember { PreviewView(ctx) }
    val exec = remember { Executors.newSingleThreadExecutor() }
    var cam by remember { mutableStateOf<Camera?>(null) }
    var cap by remember { mutableStateOf<ImageCapture?>(null) }
    var front by remember { mutableStateOf(false) }
    var wide by remember { mutableStateOf(false) }
    var grid by remember { mutableStateOf(1) }
    var film by remember { mutableStateOf(0) }
    var frame by remember { mutableStateOf(0) }
    var pro by remember { mutableStateOf(false) }
    var manual by remember { mutableStateOf(false) }
    var isoF by remember { mutableStateOf(.3f) }
    var expF by remember { mutableStateOf(.6f) }
    var ev by remember { mutableStateOf(0) }
    var wb by remember { mutableStateOf(0) }
    var mf by remember { mutableStateOf(false) }
    var focusF by remember { mutableStateOf(.5f) }
    var zoom by remember { mutableStateOf(0f) }

    val info = cam?.let { Camera2CameraInfo.from(it.cameraInfo) }
    val isoR = info?.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE) ?: Range(100, 1600)
    val expR = info?.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE) ?: Range(100_000L, 500_000_000L)
    val minFocus = info?.getCameraCharacteristic(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f
    val evR = cam?.cameraInfo?.exposureState?.exposureCompensationRange ?: Range(0, 0)
    val evStep = cam?.cameraInfo?.exposureState?.exposureCompensationStep?.toFloat() ?: 0f

    val iso = (isoR.lower + (min(isoR.upper, 3200) - isoR.lower) * isoF).roundToInt()
    val lo = max(expR.lower, 50_000L).toDouble()
    val hi = min(expR.upper, 500_000_000L).toDouble()
    val expNs = exp(ln(lo) + (ln(hi) - ln(lo)) * expF).toLong()
    val evText = String.format("%.1f", ev * evStep)

    LaunchedEffect(front, wide) {
        val rs = ResolutionSelector.Builder().setAspectRatioStrategy(
            if (wide) AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY else AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY
        ).build()
        val pv = Preview.Builder().setResolutionSelector(rs).build()
        pv.setSurfaceProvider(pvw.surfaceProvider)
        val ic = ImageCapture.Builder().setResolutionSelector(rs)
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY).setJpegQuality(95).build()
        provider.unbindAll()
        cam = provider.bindToLifecycle(
            owner, if (front) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA, pv, ic
        )
        cap = ic
    }
    LaunchedEffect(cam, pro, manual, iso, expNs, wb, mf, focusF) {
        val c = cam ?: return@LaunchedEffect
        val cc = Camera2CameraControl.from(c.cameraControl)
        if (!pro) { cc.clearCaptureRequestOptions(); return@LaunchedEffect }
        val b = CaptureRequestOptions.Builder()
        if (manual) {
            b.setCaptureRequestOption(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_OFF)
            b.setCaptureRequestOption(CaptureRequest.SENSOR_SENSITIVITY, iso)
            b.setCaptureRequestOption(CaptureRequest.SENSOR_EXPOSURE_TIME, expNs)
        }
        b.setCaptureRequestOption(CaptureRequest.CONTROL_AWB_MODE, WBS[wb].second)
        if (mf && minFocus > 0f) {
            b.setCaptureRequestOption(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_OFF)
            b.setCaptureRequestOption(CaptureRequest.LENS_FOCUS_DISTANCE, focusF * minFocus)
        }
        cc.setCaptureRequestOptions(b.build())
    }
    LaunchedEffect(cam, ev) { cam?.cameraControl?.setExposureCompensationIndex(ev) }
    LaunchedEffect(cam, zoom) { cam?.cameraControl?.setLinearZoom(zoom) }

    fun shoot() {
        val ic = cap ?: return
        val cv = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "KD_${System.currentTimeMillis()}")
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            if (Build.VERSION.SDK_INT >= 29) put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/KhungDep")
        }
        val opts = ImageCapture.OutputFileOptions.Builder(ctx.contentResolver, MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv).build()
        val ui = Handler(Looper.getMainLooper())
        ic.takePicture(opts, exec, object : ImageCapture.OnImageSavedCallback {
            override fun onImageSaved(r: ImageCapture.OutputFileResults) {
                r.savedUri?.let { Post.process(ctx, it, film, frame) }
                ui.post { Toast.makeText(ctx, "Đã lưu vào Pictures/KhungDep", Toast.LENGTH_SHORT).show() }
            }
            override fun onError(e: ImageCaptureException) {
                ui.post { Toast.makeText(ctx, "Lỗi: ${e.message}", Toast.LENGTH_SHORT).show() }
            }
        })
    }

    Column(Modifier.fillMaxSize().background(Color.Black)) {
        Box(Modifier.weight(1f).fillMaxWidth(), Alignment.Center) {
            Box(Modifier.aspectRatio(if (wide) 9f / 16f else 3f / 4f)) {
                AndroidView(factory = { pvw }, modifier = Modifier.fillMaxSize())
                Canvas(Modifier.fillMaxSize()) { drawGrid(grid) }
                Text(
                    TIPS[grid], color = Color.White,
                    modifier = Modifier.align(Alignment.BottomCenter).padding(8.dp).background(Color(0x99000000)).padding(6.dp)
                )
            }
        }
        Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (pro) Column(Modifier.heightIn(max = 230.dp).verticalScroll(rememberScrollState())) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Switch(checked = manual, onCheckedChange = { manual = it })
                    Text("  Chỉnh tay ISO và tốc độ (M)")
                }
                if (manual) {
                    Text("ISO $iso"); Slider(isoF, { isoF = it })
                    Text("Tốc độ 1/${(1e9 / expNs).roundToInt()} s"); Slider(expF, { expF = it })
                } else {
                    Text("EV $evText")
                    Slider(ev.toFloat(), { ev = it.roundToInt() }, valueRange = evR.lower.toFloat()..max(evR.upper.toFloat(), evR.lower + 1f))
                }
                Text("Cân bằng trắng"); Chips(WBS.map { it.first }, wb) { wb = it }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Switch(checked = mf, onCheckedChange = { mf = it })
                    Text("  Lấy nét tay (MF)")
                }
                if (mf) Slider(focusF, { focusF = it })
                Text("Zoom"); Slider(zoom, { zoom = it })
                Text("Tỉ lệ ảnh"); Chips(listOf("4:3", "16:9"), if (wide) 1 else 0) { wide = it == 1 }
            }
            Text("Bố cục", color = Color.White); Chips(GRIDS, grid) { grid = it }
            Text("Màu film", color = Color.White); Chips(Post.FILMS.map { it.first }, film) { film = it }
            Text("Khung ảnh", color = Color.White); Chips(Post.FRAMES, frame) { frame = it }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                TextButton({ pro = !pro }) { Text(if (pro) "Tự động" else "Chuyên nghiệp") }
                Box(
                    Modifier.size(70.dp).border(3.dp, Color.White, CircleShape).padding(7.dp)
                        .background(Color.White, CircleShape).clickable { shoot() }
                )
                TextButton({ front = !front }) { Text("Đổi cam") }
            }
        }
    }
}
