package app.calorietracker.ui

import app.calorietracker.ui.glass.GlassHeader
import app.calorietracker.ui.glass.GlassIconButton
import app.calorietracker.ui.glass.GlassIcons
import app.calorietracker.ui.glass.HeaderTitle
import app.calorietracker.ui.glass.TopChrome
import app.calorietracker.ui.glass.chromePadding
import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.LifecycleOwner
import app.calorietracker.AppViewModel
import app.calorietracker.BarcodeResult
import app.calorietracker.R
import app.calorietracker.core.CoreException
import app.calorietracker.core.OffFoodView
import app.calorietracker.core.normalizeBarcode
import kotlinx.coroutines.launch
import zxingcpp.BarcodeReader
import java.util.concurrent.Executors

/** What the scanner screen shows below the camera. */
private sealed interface ScanStatus {
    data object Scanning : ScanStatus

    data class LookingUp(
        val barcode: String,
    ) : ScanStatus

    data class Unknown(
        val barcode: String,
    ) : ScanStatus

    data class Offline(
        val barcode: String,
    ) : ScanStatus

    data class Failed(
        val error: CoreException,
    ) : ScanStatus
}

@Composable
fun ScanScreen(
    vm: AppViewModel,
    onBack: () -> Unit,
    onFound: (Long) -> Unit,
    onIncomplete: (OffFoodView) -> Unit,
    onCreate: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    var status by remember { mutableStateOf<ScanStatus>(ScanStatus.Scanning) }
    var typed by remember { mutableStateOf("") }
    var typedInvalid by remember { mutableStateOf(false) }
    var cameraFailed by remember { mutableStateOf(false) }
    var hasCamera by remember {
        mutableStateOf(context.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
    }
    val askCamera = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { hasCamera = it }

    fun lookUp(barcode: String) {
        if (status is ScanStatus.LookingUp) return
        status = ScanStatus.LookingUp(barcode)
        scope.launch {
            status =
                try {
                    when (val r = vm.lookupBarcode(barcode)) {
                        is BarcodeResult.Found -> {
                            onFound(r.foodId)
                            return@launch
                        }
                        is BarcodeResult.Incomplete -> {
                            onIncomplete(r.off)
                            return@launch
                        }
                        is BarcodeResult.Unknown -> ScanStatus.Unknown(r.barcode)
                        is BarcodeResult.Offline -> ScanStatus.Offline(r.barcode)
                    }
                } catch (e: CoreException) {
                    ScanStatus.Failed(e)
                }
        }
    }

    TopChrome {
        GlassHeader {
            GlassIconButton(GlassIcons.Back, stringResource(R.string.back), onBack)
            HeaderTitle(stringResource(R.string.scan_barcode), Modifier.weight(1f))
        }
    }
    val chrome = chromePadding()
    Column(
        Modifier
            .fillMaxSize()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(chrome),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (hasCamera) {
                Box(Modifier.fillMaxWidth().aspectRatio(4f / 3f).clip(RoundedCornerShape(16.dp))) {
                    CameraBarcodeView(
                        active = status == ScanStatus.Scanning,
                        onCameraError = { cameraFailed = true },
                        onBarcode = { code ->
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            lookUp(code)
                        },
                    )
                }
                if (cameraFailed) {
                    InfoNote(stringResource(R.string.camera_failed))
                } else if (status == ScanStatus.Scanning) {
                    Text(stringResource(R.string.scan_hint))
                }
            } else {
                Text(stringResource(R.string.camera_needed))
                Button(onClick = { askCamera.launch(Manifest.permission.CAMERA) }) {
                    Text(stringResource(R.string.allow_camera))
                }
            }

            when (val s = status) {
                ScanStatus.Scanning -> {}
                is ScanStatus.LookingUp ->
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator()
                        Text(stringResource(R.string.looking_up, s.barcode))
                    }
                is ScanStatus.Unknown -> NotFound(stringResource(R.string.barcode_unknown, s.barcode), s.barcode, onCreate) {
                    status = ScanStatus.Scanning
                }
                is ScanStatus.Offline -> NotFound(stringResource(R.string.barcode_offline, s.barcode), s.barcode, onCreate) {
                    status = ScanStatus.Scanning
                }
                is ScanStatus.Failed -> Text(s.error.describe(), color = MaterialTheme.colorScheme.error)
            }

            // Typing the number under the barcode: for a camera that can't focus, or a damaged code.
            OutlinedTextField(
                value = typed,
                onValueChange = {
                    typed = it
                    typedInvalid = false
                },
                label = { Text(stringResource(R.string.type_barcode)) },
                singleLine = true,
                isError = typedInvalid,
                supportingText = if (typedInvalid) ({ Text(stringResource(R.string.barcode_invalid)) }) else null,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Search),
                keyboardActions =
                    KeyboardActions(onSearch = {
                        normalizeBarcode(typed)?.let(::lookUp) ?: run { typedInvalid = true }
                    }),
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedButton(onClick = { normalizeBarcode(typed)?.let(::lookUp) ?: run { typedInvalid = true } }) {
                Text(stringResource(R.string.look_up))
            }
        }
    }
}

@Composable
private fun NotFound(
    message: String,
    barcode: String,
    onCreate: (String) -> Unit,
    onScanAgain: () -> Unit,
) {
    InfoNote(message)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = { onCreate(barcode) }) { Text(stringResource(R.string.create_with_barcode)) }
        OutlinedButton(onClick = onScanAgain) { Text(stringResource(R.string.scan_again)) }
    }
}

/**
 * Camera preview that decodes retail barcodes (EAN/UPC) in the background with zxing-cpp.
 * Calls [onBarcode] with a validated code; frames are ignored while [active] is false.
 */
@Composable
private fun CameraBarcodeView(
    active: Boolean,
    onCameraError: () -> Unit,
    onBarcode: (String) -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = context as LifecycleOwner // the activity
    val isActive by rememberUpdatedState(active)
    val report by rememberUpdatedState(onBarcode)
    val previewView = remember { PreviewView(context) }
    val executor = remember { Executors.newSingleThreadExecutor() }

    DisposableEffect(Unit) {
        val reader =
            BarcodeReader(BarcodeReader.Options(formats = setOf(BarcodeReader.Format.EAN_UPC), tryRotate = true))
        val analysis =
            ImageAnalysis
                .Builder()
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build()
        // The same code must be read twice in a row before it counts, so a misread frame is never looked up.
        var last: String? = null
        analysis.setAnalyzer(executor) { image ->
            image.use {
                if (!isActive) return@use
                val code = reader.read(it).firstNotNullOfOrNull { r -> r.text?.let(::normalizeBarcode) }
                if (code != null && code == last) {
                    last = null
                    previewView.post { if (isActive) report(code) }
                } else {
                    last = code
                }
            }
        }
        val preview = Preview.Builder().build().also { it.surfaceProvider = previewView.surfaceProvider }
        val providerFuture = ProcessCameraProvider.getInstance(context)
        providerFuture.addListener({
            runCatching {
                val provider = providerFuture.get()
                provider.unbindAll()
                provider.bindToLifecycle(lifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
            }.onFailure { onCameraError() }
        }, context.mainExecutor)
        onDispose {
            runCatching { providerFuture.get().unbindAll() }
            executor.shutdown()
        }
    }
    AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize())
}
