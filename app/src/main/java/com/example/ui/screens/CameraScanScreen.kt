package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.util.Log
import android.view.ViewGroup
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.FlashOff
import androidx.compose.material.icons.rounded.FlashOn
import androidx.compose.material.icons.rounded.GridOff
import androidx.compose.material.icons.rounded.GridOn
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.R
import com.example.data.LocalFileStore
import com.example.model.DocType
import com.example.ui.theme.EmeraldPrimary
import java.io.File

@Composable
fun CameraScanScreen(
    initialDocType: DocType,
    batchPageCount: Int,
    isProcessing: Boolean,
    onBack: () -> Unit,
    onImageCaptured: (File, DocType, Boolean) -> Unit,
    onGalleryImagesPicked: (List<android.net.Uri>, DocType) -> Unit,
    onFinishBatchToEditor: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val fileStore = remember { LocalFileStore(context) }

    var activeDocType by remember(initialDocType) { mutableStateOf(initialDocType) }
    var batchMode by remember(initialDocType) { mutableStateOf(initialDocType == DocType.ID_CARD) }
    var flashEnabled by remember { mutableStateOf(false) }
    var showGrid by remember { mutableStateOf(true) }
    var isCapturing by remember { mutableStateOf(false) }
    var cameraError by remember { mutableStateOf<String?>(null) }

    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasCameraPermission = granted
    }

    val galleryLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(maxItems = 15)
    ) { uris ->
        if (uris.isNotEmpty()) {
            onGalleryImagesPicked(uris, activeDocType)
        }
    }

    LaunchedEffect(Unit) {
        if (!hasCameraPermission) {
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    var imageCapture by remember { mutableStateOf<ImageCapture?>(null) }
    var boundCamera by remember { mutableStateOf<androidx.camera.core.Camera?>(null) }

    LaunchedEffect(flashEnabled, boundCamera) {
        boundCamera?.cameraControl?.enableTorch(flashEnabled)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        if (hasCameraPermission && cameraError == null) {
            val previewView = remember {
                PreviewView(context).apply {
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                    scaleType = PreviewView.ScaleType.FILL_CENTER
                }
            }

            DisposableEffect(lifecycleOwner) {
                val cameraProviderFuture = ProcessCameraProvider.getInstance(context)
                val executor = ContextCompat.getMainExecutor(context)
                val listener = Runnable {
                    try {
                        val cameraProvider = cameraProviderFuture.get()
                        val preview = Preview.Builder().build().also {
                            it.surfaceProvider = previewView.surfaceProvider
                        }
                        val capture = ImageCapture.Builder()
                            .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
                            .build()
                        imageCapture = capture
                        cameraProvider.unbindAll()
                        boundCamera = cameraProvider.bindToLifecycle(
                            lifecycleOwner,
                            CameraSelector.DEFAULT_BACK_CAMERA,
                            preview,
                            capture
                        )
                    } catch (e: Exception) {
                        Log.w("CameraScan", "Camera binding failed: ${e.message}")
                        cameraError = context.getString(R.string.camera_init_error)
                    }
                }
                cameraProviderFuture.addListener(listener, executor)
                onDispose {
                    try {
                        cameraProviderFuture.get().unbindAll()
                    } catch (_: Exception) {}
                }
            }

            AndroidView(
                factory = { previewView },
                modifier = Modifier.fillMaxSize()
            )

            // Alignment guide brackets + optional rule-of-thirds grid
            Canvas(modifier = Modifier.fillMaxSize()) {
                val padX = size.width * 0.1f
                val padY = size.height * 0.2f
                val left = padX
                val right = size.width - padX
                val top = padY
                val bottom = size.height - padY
                val bracketLen = 36.dp.toPx()
                val strokeW = 3.dp.toPx()

                if (showGrid) {
                    val thirdW = (right - left) / 3f
                    val thirdH = (bottom - top) / 3f
                    val gridColor = Color.White.copy(alpha = 0.22f)
                    for (i in 1..2) {
                        drawLine(gridColor, Offset(left + thirdW * i, top), Offset(left + thirdW * i, bottom), 1.dp.toPx())
                        drawLine(gridColor, Offset(left, top + thirdH * i), Offset(right, top + thirdH * i), 1.dp.toPx())
                    }
                }

                // Emerald corner viewfinder brackets
                // TL
                drawLine(EmeraldPrimary, Offset(left, top), Offset(left + bracketLen, top), strokeW, StrokeCap.Round)
                drawLine(EmeraldPrimary, Offset(left, top), Offset(left, top + bracketLen), strokeW, StrokeCap.Round)
                // TR
                drawLine(EmeraldPrimary, Offset(right, top), Offset(right - bracketLen, top), strokeW, StrokeCap.Round)
                drawLine(EmeraldPrimary, Offset(right, top), Offset(right, top + bracketLen), strokeW, StrokeCap.Round)
                // BR
                drawLine(EmeraldPrimary, Offset(right, bottom), Offset(right - bracketLen, bottom), strokeW, StrokeCap.Round)
                drawLine(EmeraldPrimary, Offset(right, bottom), Offset(right, bottom - bracketLen), strokeW, StrokeCap.Round)
                // BL
                drawLine(EmeraldPrimary, Offset(left, bottom), Offset(left + bracketLen, bottom), strokeW, StrokeCap.Round)
                drawLine(EmeraldPrimary, Offset(left, bottom), Offset(left, bottom - bracketLen), strokeW, StrokeCap.Round)
            }
        } else {
            // Permission denied or device has no camera: clean fallback with Photo Picker
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.CameraAlt,
                    contentDescription = null,
                    tint = EmeraldPrimary,
                    modifier = Modifier.size(64.dp)
                )
                Spacer(Modifier.height(16.dp))
                Text(
                    text = cameraError ?: stringResource(R.string.camera_permission_title),
                    style = MaterialTheme.typography.titleLarge,
                    color = Color.White,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.camera_permission_desc),
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color.White.copy(alpha = 0.72f),
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(22.dp))
                if (cameraError == null) {
                    Button(
                        onClick = { permissionLauncher.launch(Manifest.permission.CAMERA) },
                        colors = ButtonDefaults.buttonColors(containerColor = EmeraldPrimary)
                    ) {
                        Text(stringResource(R.string.grant_permission), color = Color(0xFF04211A))
                    }
                    Spacer(Modifier.height(12.dp))
                }
                OutlinedButton(
                    onClick = {
                        galleryLauncher.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                        )
                    }
                ) {
                    Icon(Icons.Rounded.PhotoLibrary, contentDescription = null, tint = EmeraldPrimary)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.pick_from_gallery), color = Color.White)
                }
            }
        }

        // Top Controls
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
                .background(Color.Black.copy(alpha = 0.45f))
                .statusBarsPadding()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = stringResource(R.string.back), tint = Color.White)
            }

            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                IconButton(onClick = { flashEnabled = !flashEnabled }, modifier = Modifier.size(48.dp)) {
                    Icon(
                        imageVector = if (flashEnabled) Icons.Rounded.FlashOn else Icons.Rounded.FlashOff,
                        contentDescription = stringResource(R.string.flash),
                        tint = if (flashEnabled) EmeraldPrimary else Color.White
                    )
                }
                IconButton(onClick = { showGrid = !showGrid }, modifier = Modifier.size(48.dp)) {
                    Icon(
                        imageVector = if (showGrid) Icons.Rounded.GridOn else Icons.Rounded.GridOff,
                        contentDescription = stringResource(R.string.grid),
                        tint = if (showGrid) EmeraldPrimary else Color.White
                    )
                }
            }
        }

        // Bottom Controls: Mode selector + Capture + Gallery + Batch Done
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter)
                .background(Color.Black.copy(alpha = 0.72f))
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = activeDocType == DocType.DOCUMENT && !batchMode,
                    onClick = {
                        activeDocType = DocType.DOCUMENT
                        batchMode = false
                    },
                    label = { Text(stringResource(R.string.mode_document)) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = EmeraldPrimary,
                        selectedLabelColor = Color(0xFF04211A),
                        labelColor = Color.White
                    )
                )
                FilterChip(
                    selected = batchMode && activeDocType != DocType.ID_CARD,
                    onClick = {
                        activeDocType = DocType.DOCUMENT
                        batchMode = true
                    },
                    label = { Text(stringResource(R.string.batch_scan)) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = EmeraldPrimary,
                        selectedLabelColor = Color(0xFF04211A),
                        labelColor = Color.White
                    )
                )
                FilterChip(
                    selected = activeDocType == DocType.ID_CARD,
                    onClick = {
                        activeDocType = DocType.ID_CARD
                        batchMode = true
                    },
                    label = { Text(stringResource(R.string.id_cards)) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = EmeraldPrimary,
                        selectedLabelColor = Color(0xFF04211A),
                        labelColor = Color.White
                    )
                )
            }

            Spacer(Modifier.height(14.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                // Gallery Import Button
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .clickable {
                            galleryLauncher.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                            )
                        }
                        .padding(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PhotoLibrary,
                        contentDescription = stringResource(R.string.pick_from_gallery),
                        tint = Color.White,
                        modifier = Modifier.size(28.dp)
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(stringResource(R.string.gallery), style = MaterialTheme.typography.labelSmall, color = Color.White)
                }

                // Shutter Button
                Box(
                    modifier = Modifier
                        .size(74.dp)
                        .clip(CircleShape)
                        .border(3.dp, Color.White, CircleShape)
                        .padding(6.dp)
                        .clip(CircleShape)
                        .background(if (isCapturing || isProcessing) Color.Gray else EmeraldPrimary)
                        .clickable(enabled = hasCameraPermission && cameraError == null && !isCapturing && !isProcessing) {
                            val capture = imageCapture ?: return@clickable
                            isCapturing = true
                            val outFile = fileStore.getTempCaptureFile()
                            val opts = ImageCapture.OutputFileOptions.Builder(outFile).build()
                            capture.takePicture(
                                opts,
                                ContextCompat.getMainExecutor(context),
                                object : ImageCapture.OnImageSavedCallback {
                                    override fun onImageSaved(outputFileResults: ImageCapture.OutputFileResults) {
                                        isCapturing = false
                                        onImageCaptured(outFile, activeDocType, batchMode)
                                    }

                                    override fun onError(exception: ImageCaptureException) {
                                        isCapturing = false
                                        Log.e("CameraScan", "Capture error", exception)
                                    }
                                }
                            )
                        }
                        .testTag("camera_capture_button"),
                    contentAlignment = Alignment.Center
                ) {
                    if (isCapturing || isProcessing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(26.dp),
                            color = Color.White,
                            strokeWidth = 2.5.dp
                        )
                    }
                }

                // Batch Done / Placeholder
                if (batchPageCount > 0) {
                    Surface(
                        onClick = onFinishBatchToEditor,
                        color = EmeraldPrimary,
                        shape = RoundedCornerShape(16.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Rounded.Check, contentDescription = null, tint = Color(0xFF04211A))
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = stringResource(R.string.next_count, batchPageCount),
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFF04211A)
                            )
                        }
                    }
                } else {
                    Spacer(Modifier.width(64.dp))
                }
            }
        }
    }
}
