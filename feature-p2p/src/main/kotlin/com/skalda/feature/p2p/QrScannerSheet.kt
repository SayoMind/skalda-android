package com.skalda.feature.p2p

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CameraAlt
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.QrCode2
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.zxing.*
import com.google.zxing.common.HybridBinarizer
import com.skalda.core.designsystem.LocalSkaldaPalette
import com.skalda.core.designsystem.OneUiSquircleIsland
import com.skalda.core.designsystem.OneUiTonalIconButton
import com.skalda.core.designsystem.SkaldaPrimaryButton
import com.skalda.core.designsystem.SkaldaSelectablePill
import com.skalda.core.designsystem.concentricInnerRadius
import com.skalda.core.designsystem.skaldaOutlinedTextFieldColors
import com.skalda.core.designsystem.R as DsR
import com.skalda.core.p2p.P2PConnectUri
import com.skalda.core.p2p.P2PQrPayload
import java.util.concurrent.Executors

/**
 * Unified One UI 9 QR Pairing Bottom Sheet combining:
 * 1. "My QR Code" (ready to scan from Windows PC or another phone)
 * 2. "Scan Camera" (CameraX + ZXing live scanner with clean link paste fallback)
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QrPairingBottomSheet(
    myQrPayload: String?,
    pageTitle: String,
    initialScanTab: Boolean = false,
    onQrScanned: (P2PConnectUri) -> Unit,
    onDismiss: () -> Unit
) {
    val palette = LocalSkaldaPalette.current
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var scanMode by remember { mutableStateOf(initialScanTab || myQrPayload == null) }

    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        )
    }
    var manualUri by remember { mutableStateOf("") }
    var parseError by remember { mutableStateOf(false) }
    var handled by remember { mutableStateOf(false) }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasCameraPermission = granted
    }

    LaunchedEffect(scanMode) {
        if (scanMode && !hasCameraPermission) {
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = palette.elevatedMenuSurface,
        contentColor = palette.inkPrimary
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(DsR.string.p2p_qr_sheet_title),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = palette.inkPrimary,
                    modifier = Modifier.weight(1f)
                )
                OneUiTonalIconButton(
                    icon = Icons.Outlined.Close,
                    contentDescription = stringResource(DsR.string.common_close),
                    onClick = onDismiss
                )
            }

            if (myQrPayload != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    SkaldaSelectablePill(
                        text = stringResource(DsR.string.p2p_qr_tab_my),
                        selected = !scanMode,
                        icon = Icons.Outlined.QrCode2,
                        onClick = { scanMode = false },
                        modifier = Modifier.weight(1f)
                    )
                    SkaldaSelectablePill(
                        text = stringResource(DsR.string.p2p_qr_tab_scan),
                        selected = scanMode,
                        icon = Icons.Outlined.QrCodeScanner,
                        onClick = { scanMode = true },
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            if (!scanMode && myQrPayload != null) {
                val bitmap = remember(myQrPayload) { renderQrBitmap(myQrPayload, 560) }
                OneUiSquircleIsland(
                    containerColor = palette.cardSurface,
                    contentPadding = PaddingValues(20.dp)
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            text = pageTitle,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = palette.inkPrimary,
                            textAlign = TextAlign.Center
                        )
                        if (bitmap != null) {
                            Image(
                                bitmap = bitmap.asImageBitmap(),
                                contentDescription = stringResource(DsR.string.p2p_qr_tab_my),
                                modifier = Modifier
                                    .size(228.dp)
                                    .clip(RoundedCornerShape(20.dp))
                            )
                        }
                        Text(
                            text = stringResource(DsR.string.p2p_qr_my_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.inkSecondary,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            } else {
                if (hasCameraPermission) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(248.dp)
                                .clip(RoundedCornerShape(24.dp))
                                .background(palette.tonalSurface),
                            contentAlignment = Alignment.Center
                        ) {
                            CameraQrPreview(
                                lifecycleOwner = lifecycleOwner,
                                onRawText = { raw ->
                                    if (!handled) {
                                        val parsed = P2PQrPayload.tryParseUri(raw)
                                        if (parsed != null) {
                                            handled = true
                                            onQrScanned(parsed)
                                        }
                                    }
                                }
                            )
                        }
                        Text(
                            text = stringResource(DsR.string.p2p_qr_scan_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.inkSecondary,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                } else {
                    OneUiSquircleIsland(
                        containerColor = palette.cardSurface,
                        contentPadding = PaddingValues(18.dp)
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                Icons.Outlined.CameraAlt,
                                contentDescription = null,
                                tint = palette.accentText,
                                modifier = Modifier.size(32.dp)
                            )
                            Text(
                                text = stringResource(DsR.string.p2p_camera_perm_needed),
                                style = MaterialTheme.typography.bodyMedium,
                                color = palette.inkPrimary,
                                textAlign = TextAlign.Center
                            )
                            SkaldaPrimaryButton(
                                text = stringResource(DsR.string.p2p_camera_perm_grant),
                                onClick = { permissionLauncher.launch(Manifest.permission.CAMERA) }
                            )
                        }
                    }
                }

                OutlinedTextField(
                    value = manualUri,
                    onValueChange = { manualUri = it; parseError = false },
                    label = { Text(stringResource(DsR.string.p2p_paste_link_label)) },
                    singleLine = true,
                    isError = parseError,
                    shape = RoundedCornerShape(concentricInnerRadius(28.dp, 14.dp)),
                    colors = skaldaOutlinedTextFieldColors(),
                    modifier = Modifier.fillMaxWidth()
                )
                if (parseError) {
                    Text(
                        text = stringResource(DsR.string.p2p_invalid_uri),
                        color = palette.dangerText,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    SkaldaPrimaryButton(
                        text = stringResource(DsR.string.action_connect),
                        onClick = {
                            val parsed = P2PQrPayload.tryParseUri(manualUri)
                            if (parsed == null) {
                                parseError = true
                            } else {
                                onQrScanned(parsed)
                            }
                        }
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
private fun CameraQrPreview(
    lifecycleOwner: androidx.lifecycle.LifecycleOwner,
    onRawText: (String) -> Unit
) {
    val executor = remember { Executors.newSingleThreadExecutor() }
    val reader = remember {
        MultiFormatReader().apply {
            setHints(mapOf(DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE)))
        }
    }
    val providerHolder = remember { arrayOfNulls<ProcessCameraProvider>(1) }
    val disposedFlag = remember { java.util.concurrent.atomic.AtomicBoolean(false) }

    DisposableEffect(Unit) {
        onDispose {
            disposedFlag.set(true)
            runCatching { providerHolder[0]?.unbindAll() }
            providerHolder[0] = null
            executor.shutdownNow()
        }
    }

    AndroidView(
        factory = { ctx ->
            val previewView = PreviewView(ctx)
            val cameraProviderFuture = ProcessCameraProvider.getInstance(ctx)
            cameraProviderFuture.addListener({
                if (disposedFlag.get()) return@addListener
                runCatching {
                    val cameraProvider = cameraProviderFuture.get()
                    if (disposedFlag.get()) {
                        cameraProvider.unbindAll()
                        return@addListener
                    }
                    providerHolder[0] = cameraProvider
                    val preview = Preview.Builder().build().also {
                        it.surfaceProvider = previewView.surfaceProvider
                    }
                    val analysis = ImageAnalysis.Builder()
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .build()
                    analysis.setAnalyzer(executor) { imageProxy ->
                        try {
                            if (!disposedFlag.get()) {
                                decodeQrFromImageProxy(reader, imageProxy)?.let { text ->
                                    previewView.post { onRawText(text) }
                                }
                            }
                        } finally {
                            imageProxy.close()
                        }
                    }
                    cameraProvider.unbindAll()
                    cameraProvider.bindToLifecycle(
                        lifecycleOwner,
                        CameraSelector.DEFAULT_BACK_CAMERA,
                        preview,
                        analysis
                    )
                }
            }, ContextCompat.getMainExecutor(ctx))
            previewView
        },
        modifier = Modifier.fillMaxSize()
    )
}

private fun decodeQrFromImageProxy(reader: MultiFormatReader, image: ImageProxy): String? {
    val plane = image.planes.firstOrNull() ?: return null
    val buffer = plane.buffer
    val data = ByteArray(buffer.remaining())
    buffer.get(data)
    val source = PlanarYUVLuminanceSource(
        data,
        plane.rowStride,
        image.height,
        0,
        0,
        image.width,
        image.height,
        false
    )
    val bitmap = BinaryBitmap(HybridBinarizer(source))
    return runCatching { reader.decodeWithState(bitmap).text }.getOrNull().also { reader.reset() }
}
