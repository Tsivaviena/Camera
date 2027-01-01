package com.tucana.camera.ui

import android.view.TextureView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cameraswitch
import androidx.compose.material.icons.filled.FlashAuto
import androidx.compose.material.icons.filled.FlashOff
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material.icons.filled.GridOn
import androidx.compose.material.icons.filled.HdrAuto
import androidx.compose.material.icons.filled.HdrOff
import androidx.compose.material.icons.filled.HdrOn
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.tucana.camera.core.CameraMode
import com.tucana.camera.core.CameraUiState
import com.tucana.camera.core.FilterPreset
import com.tucana.camera.core.FlashMode
import com.tucana.camera.core.HalCapabilityProbe
import com.tucana.camera.core.HdrMode
import com.tucana.camera.core.LensKind
import com.tucana.camera.core.TucanaCameraController
import com.tucana.camera.core.TucanaLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

@Composable
fun CameraScreen(
    state: CameraUiState,
    controller: TucanaCameraController
) {
    val context = LocalContext.current
    val exportScope = rememberCoroutineScope()
    var showDiagnostic by remember { mutableStateOf(false) }
    var diagStatus by remember { mutableStateOf<String?>(null) }
    var exportInProgress by remember { mutableStateOf(false) }
    var reportRefreshTick by remember { mutableIntStateOf(0) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(TucanaColors.Bg)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            // Top bar controls
            TopControlBar(
                state = state,
                onCycleHdr = controller::cycleHdrMode,
                onCycleFlash = controller::cycleFlashMode,
                onToggleGrid = controller::toggleGrid,
                onToggleWatermark = controller::toggleWatermark,
                onOpenDiag = {
                    diagStatus = null
                    showDiagnostic = true
                }
            )

            // Viewfinder container (black letterbox around true-aspect preview)
            val currentZoom by rememberUpdatedState(state.zoomRatio)
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .background(Color.Black)
                    .pointerInput(state.maxZoomRatio, state.mode) {
                        detectTransformGestures { _, _, zoomChange, _ ->
                            if (zoomChange != 1f && state.mode != CameraMode.ULTRA_108MP && state.mode != CameraMode.PORTRAIT) {
                                controller.updateZoom(currentZoom * zoomChange, isZooming = true)
                            }
                        }
                    }
            ) {
                Box(
                    modifier = Modifier.aspectRatio(state.previewAspectRatio.coerceIn(0.45f, 1.0f))
                ) {
                    AndroidView(
                        factory = { ctx ->
                            TextureView(ctx).also { tv -> controller.attachTextureView(tv) }
                        },
                        modifier = Modifier.fillMaxSize()
                    )

                    if (state.gridEnabled) {
                        RuleOfThirdsGrid(modifier = Modifier.fillMaxSize())
                    }
                }

                // Subtle pipeline & AI readout
                Column(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(12.dp)
                ) {
                    val masterTag = if (state.usingSatZoom && state.satMasterCameraId != null) {
                        " · MAÎTRE ${state.satMasterCameraId}"
                    } else ""
                    Text(
                        text = "${state.activeLens.shortLabel} · ID ${state.activeCameraId}$masterTag · ${state.activePipelineLabel}",
                        color = TucanaColors.TextPrimary,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier
                            .background(Color(0x99000000), RoundedCornerShape(4.dp))
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                    if (state.mode == CameraMode.AI_CAM && state.aiScene != null) {
                        Spacer(Modifier.height(6.dp))
                        val warning = if (state.aiScene.lensDirtyWarning) " · Lentille sale" else ""
                        Text(
                            text = "AI (${state.aiScene.source}): ${state.aiScene.sceneName}$warning",
                            color = TucanaColors.Brass,
                            fontSize = 11.sp,
                            modifier = Modifier
                                .background(Color(0xB3000000), RoundedCornerShape(4.dp))
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                    if (state.isRecording) {
                        Spacer(Modifier.height(6.dp))
                        val mins = state.recordingSeconds / 60
                        val secs = state.recordingSeconds % 60
                        Text(
                            text = String.format(Locale.US, "REC %02d:%02d · %s", mins, secs, if (state.video4k) "4K" else "1080p"),
                            color = Color.White,
                            fontSize = 12.sp,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier
                                .background(TucanaColors.Danger, RoundedCornerShape(4.dp))
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }

                // Toast / capture feedback
                val banner = state.errorMessage ?: state.lastCaptureMessage
                if (banner != null) {
                    Text(
                        text = banner,
                        color = if (state.errorMessage != null) Color(0xFFFCA5A5) else TucanaColors.TextPrimary,
                        fontSize = 12.sp,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = 64.dp, start = 16.dp, end = 16.dp)
                            .background(Color(0xCC14181F), RoundedCornerShape(8.dp))
                            .clickable { controller.clearMessage() }
                            .padding(horizontal = 12.dp, vertical = 6.dp)
                    )
                }

                // Mode-aware zoom & lens control overlay (MIUI-style)
                if (!state.isFrontCamera) {
                    if (state.mode == CameraMode.ULTRA_108MP) {
                        Text(
                            text = "108 MP natif · Capteur principal 1x (ID 0)",
                            color = TucanaColors.Brass,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(bottom = 16.dp)
                                .background(Color(0xB30B0D10), RoundedCornerShape(16.dp))
                                .padding(horizontal = 14.dp, vertical = 6.dp)
                        )
                    } else {
                        ZoomControlStrip(
                            mode = state.mode,
                            activeLens = state.activeLens,
                            zoomRatio = state.zoomRatio,
                            maxZoom = state.maxZoomRatio,
                            onSelectZoom = { ratio, zooming -> controller.updateZoom(ratio, zooming) },
                            onZoomEnd = controller::finishZoomGesture,
                            onSelectMacro = controller::selectMacroLens,
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(bottom = 12.dp)
                        )
                    }
                }
            }

            // Contextual mode drawer
            ModeParameterPanel(state = state, controller = controller)

            // Mode carousel
            ModeCarousel(
                activeMode = state.mode,
                onSelectMode = controller::setMode
            )

            // Shutter dock
            ShutterDock(
                state = state,
                onShutter = {
                    if (state.mode == CameraMode.VIDEO) controller.toggleVideoRecording()
                    else controller.capturePhoto()
                },
                onSwitchCamera = controller::toggleFrontCamera
            )
        }

        // Front selfie screen-light flash overlay
        if (state.screenLightActive) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0xF5FFF8E7))
            )
        }

        // Diagnostic Sheet
        if (showDiagnostic) {
            DiagnosticSheet(
                controller = controller,
                refreshTick = reportRefreshTick,
                experimentalLogicalMultiCam = state.experimentalLogicalMultiCam,
                statusText = diagStatus,
                exportBusy = exportInProgress,
                onToggleExperimentalLogical = {
                    controller.toggleExperimentalLogicalMultiCam()
                    diagStatus = if (!state.experimentalLogicalMultiCam) {
                        "SAT continu (180/120/60) activé — 0.6x à 50x sans coupure"
                    } else {
                        "Capteurs physiques stables (0/1/20/21/22/23) actifs"
                    }
                    reportRefreshTick++
                },
                onExport = {
                    if (!exportInProgress) {
                        exportInProgress = true
                        exportScope.launch {
                            val uri = withContext(Dispatchers.IO) {
                                val report = controller.getProbeReport()
                                HalCapabilityProbe.exportToDownloads(context, report)
                            }
                            diagStatus = if (uri != null) {
                                "Exporté dans Téléchargements (tucanacam_probe_*.json)"
                            } else {
                                "Échec export JSON"
                            }
                            exportInProgress = false
                            reportRefreshTick++
                        }
                    }
                },
                onResetCache = {
                    controller.resetHalProbeCache()
                    diagStatus = "Cache HAL réinitialisé — relance des sondes"
                    reportRefreshTick++
                },
                onClearLogs = {
                    TucanaLogger.clearLogs()
                    diagStatus = "Journaux et crash précédent effacés"
                    reportRefreshTick++
                },
                onDismiss = { showDiagnostic = false }
            )
        }
    }
}

@Composable
private fun TopControlBar(
    state: CameraUiState,
    onCycleHdr: () -> Unit,
    onCycleFlash: () -> Unit,
    onToggleGrid: () -> Unit,
    onToggleWatermark: () -> Unit,
    onOpenDiag: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(TucanaColors.Bg)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(onClick = onCycleFlash) {
            val icon = when (state.flashMode) {
                FlashMode.OFF -> Icons.Filled.FlashOff
                FlashMode.AUTO -> Icons.Filled.FlashAuto
                FlashMode.ON, FlashMode.TORCH -> Icons.Filled.FlashOn
            }
            Icon(
                icon,
                contentDescription = state.flashMode.label,
                tint = if (state.flashMode == FlashMode.OFF) TucanaColors.TextSecondary else TucanaColors.Brass
            )
        }
        IconButton(onClick = onCycleHdr) {
            val icon = when (state.hdrMode) {
                HdrMode.OFF -> Icons.Filled.HdrOff
                HdrMode.AUTO -> Icons.Filled.HdrAuto
                HdrMode.ON -> Icons.Filled.HdrOn
            }
            Icon(
                icon,
                contentDescription = state.hdrMode.label,
                tint = if (state.hdrMode == HdrMode.OFF) TucanaColors.TextSecondary else TucanaColors.Brass
            )
        }
        Text(
            text = if (state.watermarkEnabled) "WM On" else "WM Off",
            color = if (state.watermarkEnabled) TucanaColors.Brass else TucanaColors.TextSecondary,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier
                .clickable(onClick = onToggleWatermark)
                .padding(horizontal = 8.dp, vertical = 6.dp)
        )
        IconButton(onClick = onToggleGrid) {
            Icon(
                Icons.Filled.GridOn,
                contentDescription = "Grille",
                tint = if (state.gridEnabled) TucanaColors.Brass else TucanaColors.TextSecondary
            )
        }
        IconButton(onClick = onOpenDiag) {
            Icon(Icons.Filled.Info, contentDescription = "Diagnostic HAL", tint = TucanaColors.TextPrimary)
        }
    }
}

@Composable
private fun ZoomControlStrip(
    mode: CameraMode,
    activeLens: LensKind,
    zoomRatio: Float,
    maxZoom: Float,
    onSelectZoom: (Float, Boolean) -> Unit,
    onZoomEnd: () -> Unit,
    onSelectMacro: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isPortrait = mode == CameraMode.PORTRAIT
    val isMacro = activeLens == LensKind.MACRO && !isPortrait
    val stops = when {
        isPortrait -> listOf(1.0f, 2.0f)
        maxZoom >= 45f -> listOf(0.6f, 1.0f, 2.0f, 3.7f, 10.0f, 50.0f)
        else -> listOf(0.6f, 1.0f, 2.0f, 3.7f, 10.0f)
    }
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Row(
            modifier = Modifier
                .background(Color(0xB30B0D10), RoundedCornerShape(20.dp))
                .padding(horizontal = 8.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            stops.forEach { stop ->
                val selected = !isMacro && kotlin.math.abs(zoomRatio - stop) < if (stop >= 10f) 1.0f else 0.25f
                Text(
                    text = if (stop == stop.toInt().toFloat()) "${stop.toInt()}x" else "${stop}x",
                    color = if (selected) TucanaColors.Brass else TucanaColors.TextPrimary,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                    modifier = Modifier
                        .clickable { onSelectZoom(stop, false) }
                        .padding(horizontal = 6.dp, vertical = 4.dp)
                )
            }
            if (!isPortrait) {
                Text(
                    text = "Macro",
                    color = if (isMacro) TucanaColors.Brass else TucanaColors.TextSecondary,
                    fontSize = 11.sp,
                    fontWeight = if (isMacro) FontWeight.Bold else FontWeight.Normal,
                    modifier = Modifier
                        .clickable(onClick = onSelectMacro)
                        .padding(horizontal = 6.dp, vertical = 4.dp)
                )
            }
        }
        if (isMacro) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = "Macro dédié · Distance ~2 cm · 2 MP (ID 4)",
                color = TucanaColors.Brass,
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier
                    .background(Color(0x990B0D10), RoundedCornerShape(10.dp))
                    .padding(horizontal = 10.dp, vertical = 4.dp)
            )
        } else if (!isPortrait) {
            Spacer(Modifier.height(4.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth(0.76f)
                    .background(Color(0x990B0D10), RoundedCornerShape(12.dp))
                    .padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = String.format(Locale.US, "%.1fx", zoomRatio),
                    color = TucanaColors.Brass,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.width(40.dp)
                )
                val minZ = 0.6
                val maxZ = maxZoom.toDouble().coerceAtLeast(1.0)
                val logMin = kotlin.math.ln(minZ)
                val logMax = kotlin.math.ln(maxZ)
                val sliderPos = ((kotlin.math.ln(zoomRatio.toDouble().coerceIn(minZ, maxZ)) - logMin) / (logMax - logMin))
                    .toFloat()
                    .coerceIn(0f, 1f)
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .weight(1f)
                        .height(34.dp)
                        .pointerInput(maxZoom) {
                            detectTapGestures { offset ->
                                val t = (offset.x / size.width.toFloat().coerceAtLeast(1f)).coerceIn(0f, 1f)
                                val z = kotlin.math.exp(logMin + t * (logMax - logMin)).toFloat()
                                onSelectZoom(z, false)
                            }
                        }
                        .pointerInput(maxZoom) {
                            detectHorizontalDragGestures(
                                onDragEnd = onZoomEnd,
                                onDragCancel = onZoomEnd
                            ) { change, _ ->
                                change.consume()
                                val t = (change.position.x / size.width.toFloat().coerceAtLeast(1f)).coerceIn(0f, 1f)
                                val z = kotlin.math.exp(logMin + t * (logMax - logMin)).toFloat()
                                onSelectZoom(z, true)
                            }
                        }
                ) {
                    Canvas(modifier = Modifier.fillMaxWidth().height(18.dp)) {
                        val cy = size.height / 2f
                        val trackW = size.width
                        val thumbX = trackW * sliderPos
                        // Inactive thin rail
                        drawLine(
                            color = Color(0x66FFFFFF),
                            start = Offset(0f, cy),
                            end = Offset(trackW, cy),
                            strokeWidth = 3f
                        )
                        // Active brass rail
                        drawLine(
                            color = TucanaColors.Brass,
                            start = Offset(0f, cy),
                            end = Offset(thumbX, cy),
                            strokeWidth = 4f
                        )
                        // Optical stop ticks
                        stops.forEach { stop ->
                            val tickT = ((kotlin.math.ln(stop.toDouble().coerceIn(minZ, maxZ)) - logMin) / (logMax - logMin))
                                .toFloat()
                                .coerceIn(0f, 1f)
                            val tx = trackW * tickT
                            drawCircle(
                                color = if (tickT <= sliderPos) TucanaColors.Brass else Color(0x99FFFFFF),
                                radius = 3.5f,
                                center = Offset(tx, cy)
                            )
                        }
                        // Clean circular thumb
                        drawCircle(
                            color = Color.Black,
                            radius = 15f,
                            center = Offset(thumbX, cy)
                        )
                        drawCircle(
                            color = TucanaColors.Brass,
                            radius = 12f,
                            center = Offset(thumbX, cy)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ModeParameterPanel(state: CameraUiState, controller: TucanaCameraController) {
    when (state.mode) {
        CameraMode.PORTRAIT -> {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(TucanaColors.Surface)
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = String.format(Locale.US, "Bokeh f/%.1f", state.portraitFNumber),
                    color = TucanaColors.Brass,
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.width(96.dp)
                )
                Slider(
                    value = state.portraitFNumber,
                    onValueChange = controller::setPortraitFNumber,
                    valueRange = 1.4f..16f,
                    colors = SliderDefaults.colors(
                        thumbColor = TucanaColors.Brass,
                        activeTrackColor = TucanaColors.Brass
                    ),
                    modifier = Modifier.weight(1f)
                )
            }
        }
        CameraMode.FILTERS -> {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(TucanaColors.Surface)
                    .padding(vertical = 8.dp)
            ) {
                Row(
                    modifier = Modifier
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterPreset.entries.forEach { preset ->
                        val active = state.activeFilter == preset
                        Text(
                            text = preset.label,
                            color = if (active) TucanaColors.Bg else TucanaColors.TextPrimary,
                            fontSize = 12.sp,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                            modifier = Modifier
                                .background(
                                    if (active) TucanaColors.Brass else TucanaColors.SurfaceElevated,
                                    RoundedCornerShape(6.dp)
                                )
                                .clickable { controller.setFilter(preset) }
                                .padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                }
            }
        }
        CameraMode.PRO -> {
            ProControlsBar(state = state, controller = controller)
        }
        CameraMode.VIDEO -> {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(TucanaColors.Surface)
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                Text(
                    text = if (state.video4k) "Résolution : 4K" else "Résolution : 1080p",
                    color = TucanaColors.Brass,
                    fontSize = 12.sp,
                    modifier = Modifier
                        .clickable { controller.toggleVideo4k() }
                        .padding(8.dp)
                )
                Text(
                    text = if (state.eisEnabled) "EIS : Activé" else "EIS : Désactivé",
                    color = if (state.eisEnabled) TucanaColors.Brass else TucanaColors.TextSecondary,
                    fontSize = 12.sp,
                    modifier = Modifier
                        .clickable { controller.toggleEis() }
                        .padding(8.dp)
                )
            }
        }
        else -> Unit
    }
}

@Composable
private fun ProControlsBar(state: CameraUiState, controller: TucanaCameraController) {
    val p = state.proParams
    var selectedParam by remember { mutableStateOf("ISO") }
    val canManualFocus = state.activeSensorSupportsAf && state.activeSensorMinFocusDistance > 0f
    val isoMin = state.activeSensorIsoMin.toFloat()
    val isoMax = state.activeSensorIsoMax.coerceAtLeast(state.activeSensorIsoMin + 1).toFloat()
    val expMin = state.activeSensorExposureMinNs.coerceAtLeast(1_000L).toDouble()
    val expMax = state.activeSensorExposureMaxNs.coerceAtLeast(state.activeSensorExposureMinNs + 1_000L).toDouble()
    val logMin = kotlin.math.ln(expMin)
    val logMax = kotlin.math.ln(expMax)

    val shutterLabel = if (p.autoShutter) {
        "S Auto"
    } else if (p.shutterNs >= 1_000_000_000L) {
        String.format(Locale.US, "%.1fs", p.shutterNs / 1_000_000_000.0)
    } else {
        "1/${(1_000_000_000L / p.shutterNs.coerceAtLeast(1L))}s"
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(TucanaColors.Surface)
            .padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        // Mini luminance histogram
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(28.dp)
                .background(TucanaColors.Bg, RoundedCornerShape(4.dp))
        ) {
            val count = state.histogram.size
            val barW = size.width / count.toFloat()
            state.histogram.forEachIndexed { idx, value ->
                val h = size.height * value.coerceIn(0f, 1f)
                drawLine(
                    color = TucanaColors.Brass.copy(alpha = 0.78f),
                    start = Offset(idx * barW + barW / 2f, size.height),
                    end = Offset(idx * barW + barW / 2f, size.height - h),
                    strokeWidth = barW * 0.75f
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = if (p.autoIso) "ISO Auto" else "ISO ${p.iso}",
                color = if (selectedParam == "ISO" && !p.autoIso) TucanaColors.Brass else TucanaColors.TextPrimary,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier.clickable {
                    if (selectedParam == "ISO" || p.autoIso) {
                        controller.updateProParams { it.copy(autoIso = !it.autoIso) }
                    }
                    selectedParam = "ISO"
                }
            )
            Text(
                text = shutterLabel,
                color = if (selectedParam == "S" && !p.autoShutter) TucanaColors.Brass else TucanaColors.TextPrimary,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier.clickable {
                    if (selectedParam == "S" || p.autoShutter) {
                        controller.updateProParams { it.copy(autoShutter = !it.autoShutter) }
                    }
                    selectedParam = "S"
                }
            )
            if (canManualFocus) {
                Text(
                    text = if (p.autoFocus) "AF" else String.format(Locale.US, "MF %.1fd", p.focusDistance),
                    color = if (selectedParam == "MF" && !p.autoFocus) TucanaColors.Brass else TucanaColors.TextPrimary,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.clickable {
                        if (selectedParam == "MF" || p.autoFocus) {
                            controller.updateProParams { it.copy(autoFocus = !it.autoFocus) }
                        }
                        selectedParam = "MF"
                    }
                )
            }
            Text(
                text = if (p.autoWb) "WB Auto" else "${p.wbKelvin}K",
                color = if (selectedParam == "WB" && !p.autoWb) TucanaColors.Brass else TucanaColors.TextPrimary,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier.clickable {
                    if (selectedParam == "WB" || p.autoWb) {
                        controller.updateProParams { it.copy(autoWb = !it.autoWb) }
                    }
                    selectedParam = "WB"
                }
            )
            Text(
                text = when {
                    !state.activeSensorSupportsRaw -> "RAW N/A"
                    p.captureRaw -> "RAW On"
                    else -> "JPEG"
                },
                color = when {
                    !state.activeSensorSupportsRaw -> TucanaColors.TextSecondary.copy(alpha = 0.5f)
                    p.captureRaw -> TucanaColors.Brass
                    else -> TucanaColors.TextSecondary
                },
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier.clickable(enabled = state.activeSensorSupportsRaw) {
                    controller.updateProParams { it.copy(captureRaw = !it.captureRaw) }
                }
            )
        }
        when {
            selectedParam == "ISO" && !p.autoIso -> {
                Slider(
                    value = p.iso.toFloat().coerceIn(isoMin, isoMax),
                    onValueChange = { v -> controller.updateProParams { it.copy(iso = v.toInt()) } },
                    valueRange = isoMin..isoMax,
                    colors = SliderDefaults.colors(thumbColor = TucanaColors.Brass, activeTrackColor = TucanaColors.Brass)
                )
            }
            selectedParam == "S" && !p.autoShutter && logMax > logMin -> {
                val sliderVal = ((kotlin.math.ln(p.shutterNs.toDouble().coerceIn(expMin, expMax)) - logMin) / (logMax - logMin))
                    .toFloat()
                    .coerceIn(0f, 1f)
                Slider(
                    value = sliderVal,
                    onValueChange = { t ->
                        val ns = kotlin.math.exp(logMin + t * (logMax - logMin)).toLong()
                        controller.updateProParams { it.copy(shutterNs = ns) }
                    },
                    valueRange = 0f..1f,
                    colors = SliderDefaults.colors(thumbColor = TucanaColors.Brass, activeTrackColor = TucanaColors.Brass)
                )
            }
            selectedParam == "MF" && !p.autoFocus && canManualFocus -> {
                Slider(
                    value = p.focusDistance.coerceIn(0f, state.activeSensorMinFocusDistance),
                    onValueChange = { v -> controller.updateProParams { it.copy(focusDistance = v) } },
                    valueRange = 0f..state.activeSensorMinFocusDistance,
                    colors = SliderDefaults.colors(thumbColor = TucanaColors.Brass, activeTrackColor = TucanaColors.Brass)
                )
            }
            selectedParam == "WB" && !p.autoWb -> {
                Slider(
                    value = p.wbKelvin.toFloat().coerceIn(2500f, 8500f),
                    onValueChange = { v -> controller.updateProParams { it.copy(wbKelvin = v.toInt()) } },
                    valueRange = 2500f..8500f,
                    colors = SliderDefaults.colors(thumbColor = TucanaColors.Brass, activeTrackColor = TucanaColors.Brass)
                )
            }
        }
    }
}

@Composable
private fun ModeCarousel(activeMode: CameraMode, onSelectMode: (CameraMode) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(TucanaColors.Bg)
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(20.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        CameraMode.entries.forEach { mode ->
            val selected = mode == activeMode
            Text(
                text = mode.label,
                color = if (selected) TucanaColors.Brass else TucanaColors.TextSecondary,
                fontSize = 13.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                modifier = Modifier
                    .clickable { onSelectMode(mode) }
                    .padding(vertical = 4.dp)
            )
        }
    }
}

@Composable
private fun ShutterDock(
    state: CameraUiState,
    onShutter: () -> Unit,
    onSwitchCamera: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(TucanaColors.Bg)
            .padding(horizontal = 32.dp, vertical = 18.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Spacer(Modifier.size(48.dp))

        Box(
            modifier = Modifier
                .size(72.dp)
                .border(3.dp, Color.White, CircleShape)
                .padding(5.dp)
                .clip(CircleShape)
                .background(
                    when {
                        state.mode == CameraMode.VIDEO -> TucanaColors.Danger
                        state.isCapturing -> TucanaColors.Brass
                        else -> Color.White
                    }
                )
                .clickable(onClick = onShutter),
            contentAlignment = Alignment.Center
        ) {
            if (state.isRecording) {
                Icon(Icons.Filled.Stop, contentDescription = "Arrêter", tint = Color.White, modifier = Modifier.size(30.dp))
            }
        }

        IconButton(
            onClick = onSwitchCamera,
            modifier = Modifier
                .size(48.dp)
                .background(TucanaColors.SurfaceElevated, CircleShape)
        ) {
            Icon(Icons.Filled.Cameraswitch, contentDescription = "Changer de caméra", tint = Color.White)
        }
    }
}

@Composable
private fun RuleOfThirdsGrid(modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val c = Color.White.copy(alpha = 0.22f)
        drawLine(c, Offset(size.width / 3f, 0f), Offset(size.width / 3f, size.height), 1f)
        drawLine(c, Offset(2f * size.width / 3f, 0f), Offset(2f * size.width / 3f, size.height), 1f)
        drawLine(c, Offset(0f, size.height / 3f), Offset(size.width, size.height / 3f), 1f)
        drawLine(c, Offset(0f, 2f * size.height / 3f), Offset(size.width, 2f * size.height / 3f), 1f)
    }
}

@Composable
private fun DiagnosticSheet(
    controller: TucanaCameraController,
    refreshTick: Int,
    experimentalLogicalMultiCam: Boolean,
    statusText: String?,
    exportBusy: Boolean,
    onToggleExperimentalLogical: () -> Unit,
    onExport: () -> Unit,
    onResetCache: () -> Unit,
    onClearLogs: () -> Unit,
    onDismiss: () -> Unit
) {
    val report = remember(refreshTick) { controller.getProbeReport() }
    val heapUsed = report.runtimeSnapshot["heapUsedMb"]?.toString() ?: "?"
    val heapMax = report.runtimeSnapshot["heapMaxMb"]?.toString() ?: "?"
    val storageFree = report.runtimeSnapshot["storageFreeMb"]?.toString() ?: "?"
    val okTags = report.vendorTagStats.count { it.okCount > 0 }
    val totalTags = report.vendorTagStats.size

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xDD0B0D10))
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(20.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(TucanaColors.Surface, RoundedCornerShape(14.dp))
                .padding(16.dp)
        ) {
            Text("Diagnostic HAL Tucana", color = TucanaColors.TextPrimary, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(4.dp))
            Text(
                "${report.deviceModel} · Android ${report.androidVersion} (SDK ${report.sdkInt})",
                color = TucanaColors.TextSecondary,
                fontSize = 12.sp
            )
            Text(
                "VendorTag: ${if (report.vendorTagReflectionAllowed) "OK" else "Bloqué"} ($okTags/$totalTags) · SYSTEM_CAMERA: ${if (report.systemCameraGranted) "Accordée" else "Absente"}",
                color = if (report.vendorTagReflectionAllowed && report.systemCameraGranted) TucanaColors.Ok else TucanaColors.Brass,
                fontSize = 12.sp
            )
            Text(
                "RAM Heap: $heapUsed/$heapMax MB · Stockage libre: $storageFree MB · Logiques refusés: ${if (report.failedLogicalCameraIds.isEmpty()) "aucun" else report.failedLogicalCameraIds.joinToString()}",
                color = TucanaColors.TextSecondary,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace
            )
            Spacer(Modifier.height(8.dp))
            Button(
                onClick = onToggleExperimentalLogical,
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (experimentalLogicalMultiCam) TucanaColors.Brass else TucanaColors.SurfaceElevated
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = if (experimentalLogicalMultiCam) {
                        "SAT continu (180/120/60) : ACTIF (0.6x–50x)"
                    } else {
                        "Capteurs physiques stables — activer SAT continu (180/120/60)"
                    },
                    color = if (experimentalLogicalMultiCam) TucanaColors.Bg else TucanaColors.TextPrimary,
                    fontSize = 11.sp
                )
            }
            Spacer(Modifier.height(10.dp))

            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
            ) {
                val lastCrashText = report.lastCrash
                if (!lastCrashText.isNullOrBlank()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Color(0x33EF4444), RoundedCornerShape(8.dp))
                            .border(1.dp, TucanaColors.Danger, RoundedCornerShape(8.dp))
                            .padding(10.dp)
                    ) {
                        Text(
                            "Dernier crash enregistré",
                            color = Color(0xFFFCA5A5),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            lastCrashText.lines().take(6).joinToString("\n"),
                            color = Color(0xFFFECACA),
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                }

                if (report.processExitReasons.isNotEmpty()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Color(0x28F59E0B), RoundedCornerShape(8.dp))
                            .border(1.dp, TucanaColors.Brass, RoundedCornerShape(8.dp))
                            .padding(10.dp)
                    ) {
                        Text(
                            "Arrêts système Android récents (ANR / Natif)",
                            color = TucanaColors.Brass,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(Modifier.height(4.dp))
                        report.processExitReasons.take(4).forEach { entry ->
                            Text(
                                entry,
                                color = TucanaColors.TextPrimary,
                                fontSize = 9.sp,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                }

                if (report.vendorTagReflectionError.isNotBlank()) {
                    Text(
                        "Erreur réflexion: ${report.vendorTagReflectionError}",
                        color = Color(0xFFFCA5A5),
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace
                    )
                    Spacer(Modifier.height(6.dp))
                }

                Text(
                    "IDs listés: ${report.listedCameraIds.joinToString()} · Sondés: ${report.cameras.size}",
                    color = TucanaColors.Brass,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.height(4.dp))
                report.auxSystemProps.forEach { (k, v) ->
                    Text(
                        text = "$k = ${if (v.isBlank()) "(vide)" else v}",
                        color = TucanaColors.TextSecondary,
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }
                Spacer(Modifier.height(8.dp))
                report.cameras.forEach { cam ->
                    val tag = if (cam.listedInIdList) "LISTÉ" else "CACHÉ"
                    Text(
                        text = "[$tag] ID ${cam.id} · role ${cam.roleId} · ${cam.lensKind.name} · ${cam.focalLengthMm}mm · ${cam.pixelArraySize.width}x${cam.pixelArraySize.height} · ${cam.hardwareLevel}",
                        color = TucanaColors.TextPrimary,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    "Sessions acceptées : ${report.acceptedSessionPairs.sorted().joinToString()}",
                    color = TucanaColors.Ok,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace
                )
                Text(
                    "Sessions refusées (repli actif) : ${report.rejectedSessionPairs.sorted().joinToString()}",
                    color = TucanaColors.Brass,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    "Sessions récentes (${report.recentLogs.size})",
                    color = TucanaColors.Brass,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold
                )
                report.recentLogs.take(15).forEach { log ->
                    Text(
                        text = "[${log.status}] ${log.mode} req=${log.requestedSessionType} → ${log.actualSessionType}: ${log.detail}",
                        color = TucanaColors.TextSecondary,
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    "Journal diagnostic (${report.diagEvents.size})",
                    color = TucanaColors.Brass,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold
                )
                report.diagEvents.take(40).forEach { ev ->
                    val evColor = when (ev.level) {
                        "FATAL", "ERROR" -> Color(0xFFFCA5A5)
                        "WARN" -> TucanaColors.Brass
                        else -> TucanaColors.TextSecondary
                    }
                    val suffix = if (ev.detail.isNotBlank()) " · ${ev.detail.replace('\n', ' ').take(100)}" else ""
                    Text(
                        text = "[${ev.level}][${ev.category}] ${ev.message}$suffix",
                        color = evColor,
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }
            }

            if (statusText != null) {
                Spacer(Modifier.height(8.dp))
                Text(statusText, color = TucanaColors.Brass, fontSize = 12.sp)
            }
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                Button(
                    onClick = onExport,
                    enabled = !exportBusy,
                    colors = ButtonDefaults.buttonColors(containerColor = TucanaColors.Brass),
                    modifier = Modifier.weight(1f)
                ) {
                    Text(if (exportBusy) "Export..." else "Exporter JSON", color = TucanaColors.Bg, fontSize = 12.sp)
                }
                Button(
                    onClick = onResetCache,
                    colors = ButtonDefaults.buttonColors(containerColor = TucanaColors.SurfaceElevated),
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Re-sonder", color = TucanaColors.TextPrimary, fontSize = 12.sp)
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                Button(
                    onClick = onClearLogs,
                    colors = ButtonDefaults.buttonColors(containerColor = TucanaColors.SurfaceElevated),
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Vider logs", color = TucanaColors.TextSecondary, fontSize = 12.sp)
                }
                Button(
                    onClick = onDismiss,
                    colors = ButtonDefaults.buttonColors(containerColor = TucanaColors.Bg),
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Fermer", color = TucanaColors.TextPrimary, fontSize = 12.sp)
                }
            }
        }
    }
}
