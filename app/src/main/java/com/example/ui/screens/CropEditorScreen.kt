package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.RotateRight
import androidx.compose.material.icons.rounded.AddPhotoAlternate
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Crop
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.DocType
import com.example.model.DocumentCorners
import com.example.model.FilterMode
import com.example.model.NormPoint
import com.example.ui.theme.EmeraldPrimary
import com.example.ui.viewmodel.ScanDraftState
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.hypot
import kotlin.math.min

@Composable
fun CropEditorScreen(
    draftState: ScanDraftState,
    onBack: () -> Unit,
    onCornersChange: (DocumentCorners) -> Unit,
    onAutoDetect: () -> Unit,
    onRotate: () -> Unit,
    onApplyCrop: () -> Unit,
    onSelectFilter: (FilterMode) -> Unit,
    onSelectPageIndex: (Int, Boolean) -> Unit,
    onAddMoreFromGallery: (List<Uri>) -> Unit,
    onSaveAndSync: (title: String, folder: String) -> Unit
) {
    BackHandler {
        if (draftState.isInFilterReview) {
            onSelectPageIndex(draftState.activeIndex, false)
        } else {
            onBack()
        }
    }

    val activeItem = draftState.items.getOrNull(draftState.activeIndex)
    val idCardPrefix = stringResource(R.string.default_id_card_prefix)
    val defaultName = remember(draftState.docType, idCardPrefix) {
        val stamp = SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.US).format(Date())
        if (draftState.docType == DocType.ID_CARD) "$idCardPrefix $stamp" else "ScanPDF $stamp"
    }
    var docTitle by remember(defaultName) { mutableStateOf(defaultName) }
    var selectedFolder by remember { mutableStateOf("All") }

    val addMoreLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(maxItems = 10)
    ) { uris ->
        if (uris.isNotEmpty()) onAddMoreFromGallery(uris)
    }

    if (activeItem == null) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background),
            contentAlignment = Alignment.Center
        ) {
            CircularProgressIndicator(color = EmeraldPrimary)
        }
        return
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0E1012))
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        // Top Toolbar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    onClick = {
                        if (draftState.isInFilterReview) {
                            onSelectPageIndex(draftState.activeIndex, false)
                        } else {
                            onBack()
                        }
                    }
                ) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = stringResource(R.string.back), tint = Color.White)
                }
                Text(
                    text = if (draftState.isInFilterReview) {
                        stringResource(R.string.enhance_and_save_pdf, draftState.items.size)
                    } else {
                        stringResource(R.string.crop_title)
                    },
                    style = MaterialTheme.typography.titleMedium,
                    color = Color.White
                )
            }

            if (draftState.items.size > 1) {
                Text(
                    text = "${draftState.activeIndex + 1} / ${draftState.items.size}",
                    style = MaterialTheme.typography.labelLarge,
                    color = EmeraldPrimary,
                    modifier = Modifier.padding(end = 8.dp)
                )
            }
        }

        // Main Workspace
        if (!draftState.isInFilterReview) {
            // Interactive 4-Corner Perspective Crop Canvas
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .padding(16.dp),
                contentAlignment = Alignment.Center
            ) {
                PerspectiveCornerEditor(
                    bitmap = activeItem.sourceBitmap,
                    corners = activeItem.corners,
                    onCornersChange = onCornersChange
                )

                if (draftState.isProcessing) {
                    Surface(
                        color = Color.Black.copy(alpha = 0.65f),
                        shape = RoundedCornerShape(16.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 18.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(20.dp), color = EmeraldPrimary)
                            Spacer(Modifier.width(10.dp))
                            Text(stringResource(R.string.cropping_enhancing), color = Color.White)
                        }
                    }
                }
            }

            // Bottom Crop Action Bar
            Surface(
                color = MaterialTheme.colorScheme.surface,
                shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly
                    ) {
                        CropToolIconButton(
                            icon = Icons.Rounded.AutoFixHigh,
                            label = stringResource(R.string.auto_detect),
                            onClick = onAutoDetect
                        )
                        CropToolIconButton(
                            icon = Icons.Rounded.Fullscreen,
                            label = stringResource(R.string.full_frame),
                            onClick = { onCornersChange(DocumentCorners.FullFrame) }
                        )
                        CropToolIconButton(
                            icon = Icons.AutoMirrored.Rounded.RotateRight,
                            label = stringResource(R.string.rotate_90),
                            onClick = onRotate
                        )
                    }

                    Spacer(Modifier.height(14.dp))

                    Button(
                        onClick = onApplyCrop,
                        enabled = !draftState.isProcessing,
                        colors = ButtonDefaults.buttonColors(containerColor = EmeraldPrimary),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp)
                            .testTag("apply_crop_button")
                    ) {
                        Icon(Icons.Rounded.Crop, contentDescription = null, tint = Color(0xFF04211A))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.apply_crop),
                            color = Color(0xFF04211A),
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        } else {
            // Filter & Save PDF Review Mode
            val previewBmp = activeItem.filteredBitmap ?: activeItem.croppedBitmap ?: activeItem.sourceBitmap
            val previewImageBmp = remember(previewBmp) { previewBmp.asImageBitmap() }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                contentAlignment = Alignment.Center
            ) {
                Image(
                    bitmap = previewImageBmp,
                    contentDescription = stringResource(R.string.cropped_preview_cd),
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(RoundedCornerShape(12.dp))
                )

                if (draftState.isProcessing) {
                    CircularProgressIndicator(color = EmeraldPrimary)
                }
            }

            Surface(
                color = MaterialTheme.colorScheme.surface,
                shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // Page Thumbnails Strip + Add Page
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        contentPadding = PaddingValues(horizontal = 2.dp)
                    ) {
                        itemsIndexed(draftState.items) { idx, item ->
                            val thumb = item.filteredBitmap ?: item.croppedBitmap ?: item.sourceBitmap
                            val selected = idx == draftState.activeIndex
                            Box(
                                modifier = Modifier
                                    .size(width = 50.dp, height = 64.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .border(
                                        width = if (selected) 2.dp else 1.dp,
                                        color = if (selected) EmeraldPrimary else MaterialTheme.colorScheme.outline,
                                        shape = RoundedCornerShape(8.dp)
                                    )
                                    .clickable { onSelectPageIndex(idx, true) }
                            ) {
                                Image(
                                    bitmap = thumb.asImageBitmap(),
                                    contentDescription = stringResource(R.string.page_number, idx + 1),
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize()
                                )
                            }
                        }

                        item {
                            Box(
                                modifier = Modifier
                                    .size(width = 50.dp, height = 64.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(MaterialTheme.colorScheme.surfaceVariant)
                                    .clickable {
                                        addMoreLauncher.launch(
                                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                        )
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.AddPhotoAlternate,
                                    contentDescription = stringResource(R.string.add_page),
                                    tint = EmeraldPrimary
                                )
                            }
                        }
                    }

                    // Filter Chips
                    val filterOptions = listOf(
                        FilterMode.MAGIC_COLOR to stringResource(R.string.filter_magic_color),
                        FilterMode.ORIGINAL to stringResource(R.string.filter_original),
                        FilterMode.BW to stringResource(R.string.filter_bw),
                        FilterMode.GRAYSCALE to stringResource(R.string.filter_grayscale),
                        FilterMode.LIGHTEN to stringResource(R.string.filter_lighten)
                    )
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        itemsIndexed(filterOptions) { _, (mode, label) ->
                            FilterChip(
                                selected = activeItem.filterMode == mode,
                                onClick = { onSelectFilter(mode) },
                                label = { Text(label) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = EmeraldPrimary.copy(alpha = 0.22f),
                                    selectedLabelColor = EmeraldPrimary
                                )
                            )
                        }
                    }

                    // Document Title (when creating new document)
                    if (draftState.targetDocId == null) {
                        OutlinedTextField(
                            value = docTitle,
                            onValueChange = { docTitle = it },
                            label = { Text(stringResource(R.string.pdf_file_name_label)) },
                            singleLine = true,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Surface(
                            onClick = { onSelectPageIndex(draftState.activeIndex, false) },
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .height(50.dp)
                                .weight(0.38f)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(stringResource(R.string.edit_crop), style = MaterialTheme.typography.labelLarge)
                            }
                        }

                        Button(
                            onClick = { onSaveAndSync(docTitle, selectedFolder) },
                            enabled = !draftState.isProcessing,
                            colors = ButtonDefaults.buttonColors(containerColor = EmeraldPrimary),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .height(50.dp)
                                .weight(0.62f)
                                .testTag("save_sync_pdf_button")
                        ) {
                            Icon(Icons.Rounded.Check, contentDescription = null, tint = Color(0xFF04211A))
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.save_and_sync_pdf),
                                color = Color(0xFF04211A),
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CropToolIconButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp)
    ) {
        Icon(icon, contentDescription = label, tint = EmeraldPrimary, modifier = Modifier.size(24.dp))
        Spacer(Modifier.height(4.dp))
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
private fun PerspectiveCornerEditor(
    bitmap: android.graphics.Bitmap,
    corners: DocumentCorners,
    onCornersChange: (DocumentCorners) -> Unit
) {
    var boxSize by remember { mutableStateOf(IntSize.Zero) }
    var activeHandleIndex by remember { mutableIntStateOf(-1) }
    var localCorners by remember(bitmap) { mutableStateOf(corners) }

    LaunchedEffect(corners, activeHandleIndex) {
        if (activeHandleIndex == -1) {
            localCorners = corners
        }
    }

    val currentCorners by rememberUpdatedState(localCorners)
    val currentOnCornersChange by rememberUpdatedState(onCornersChange)
    val cachedImageBitmap = remember(bitmap) { bitmap.asImageBitmap() }

    // Compute exact rendered image rect inside Box (ContentScale.Fit)
    val imgRect = remember(boxSize, bitmap.width, bitmap.height) {
        if (boxSize.width <= 0 || boxSize.height <= 0) {
            Rect.Zero
        } else {
            val scale = min(
                boxSize.width.toFloat() / bitmap.width.toFloat(),
                boxSize.height.toFloat() / bitmap.height.toFloat()
            )
            val drawW = bitmap.width * scale
            val drawH = bitmap.height * scale
            val left = (boxSize.width - drawW) * 0.5f
            val top = (boxSize.height - drawH) * 0.5f
            Rect(left, top, left + drawW, top + drawH)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged { boxSize = it }
            .pointerInput(imgRect) {
                detectDragGestures(
                    onDragStart = { startOffset ->
                        if (imgRect.width <= 0f || imgRect.height <= 0f) return@detectDragGestures
                        val pts = currentCorners.asList().map { p ->
                            Offset(imgRect.left + p.x * imgRect.width, imgRect.top + p.y * imgRect.height)
                        }
                        var closestIdx = -1
                        var minDist = 76.dp.toPx()
                        pts.forEachIndexed { idx, pt ->
                            val d = hypot(pt.x - startOffset.x, pt.y - startOffset.y)
                            if (d < minDist) {
                                minDist = d
                                closestIdx = idx
                            }
                        }
                        activeHandleIndex = closestIdx
                    },
                    onDragEnd = {
                        if (activeHandleIndex in 0..3) {
                            currentOnCornersChange(localCorners)
                        }
                        activeHandleIndex = -1
                    },
                    onDragCancel = {
                        if (activeHandleIndex in 0..3) {
                            currentOnCornersChange(localCorners)
                        }
                        activeHandleIndex = -1
                    },
                    onDrag = { change, dragAmount ->
                        if (activeHandleIndex !in 0..3 || imgRect.width <= 0f || imgRect.height <= 0f) return@detectDragGestures
                        change.consume()
                        val list = localCorners.asList().toMutableList()
                        val current = list[activeHandleIndex]
                        val newX = (current.x + dragAmount.x / imgRect.width).coerceIn(0.01f, 0.99f)
                        val newY = (current.y + dragAmount.y / imgRect.height).coerceIn(0.01f, 0.99f)
                        list[activeHandleIndex] = NormPoint(newX, newY)
                        localCorners = DocumentCorners(list[0], list[1], list[2], list[3])
                    }
                )
            }
    ) {
        Image(
            bitmap = cachedImageBitmap,
            contentDescription = stringResource(R.string.crop_image_cd),
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize()
        )

        Canvas(modifier = Modifier.fillMaxSize()) {
            if (imgRect.width <= 0f || imgRect.height <= 0f) return@Canvas
            val normPts = localCorners.asList()
            val pts = normPts.map { p ->
                Offset(imgRect.left + p.x * imgRect.width, imgRect.top + p.y * imgRect.height)
            }

            // Quadrilateral border
            val path = Path().apply {
                moveTo(pts[0].x, pts[0].y)
                lineTo(pts[1].x, pts[1].y)
                lineTo(pts[2].x, pts[2].y)
                lineTo(pts[3].x, pts[3].y)
                close()
            }

            drawPath(
                path = path,
                color = EmeraldPrimary.copy(alpha = 0.14f)
            )
            drawPath(
                path = path,
                color = EmeraldPrimary,
                style = Stroke(width = 2.8.dp.toPx())
            )

            // 4 Draggable Corner Handles
            pts.forEachIndexed { idx, pt ->
                val isDragging = idx == activeHandleIndex
                val outerR = if (isDragging) 18.dp.toPx() else 12.dp.toPx()
                drawCircle(
                    color = EmeraldPrimary.copy(alpha = 0.35f),
                    radius = outerR + 4.dp.toPx(),
                    center = pt
                )
                drawCircle(
                    color = EmeraldPrimary,
                    radius = outerR,
                    center = pt
                )
                drawCircle(
                    color = Color.White,
                    radius = if (isDragging) 7.dp.toPx() else 4.5.dp.toPx(),
                    center = pt
                )
            }

            // Precision Magnifier Loupe while dragging a corner
            if (activeHandleIndex in 0..3) {
                val normPt = normPts[activeHandleIndex]
                val loupeRadius = 46.dp.toPx()
                val loupeMargin = 14.dp.toPx()
                val placeRight = normPt.x < 0.5f
                val cx = if (placeRight) size.width - loupeRadius - loupeMargin else loupeRadius + loupeMargin
                val cy = loupeRadius + loupeMargin
                val center = Offset(cx, cy)

                val cropHalfPx = (min(bitmap.width, bitmap.height) * 0.08f).toInt().coerceAtLeast(24)
                val targetX = (normPt.x * bitmap.width).toInt().coerceIn(0, bitmap.width - 1)
                val targetY = (normPt.y * bitmap.height).toInt().coerceIn(0, bitmap.height - 1)
                val sx = (targetX - cropHalfPx).coerceIn(0, (bitmap.width - 2).coerceAtLeast(0))
                val sy = (targetY - cropHalfPx).coerceIn(0, (bitmap.height - 2).coerceAtLeast(0))
                val ex = (targetX + cropHalfPx).coerceIn(sx + 1, bitmap.width)
                val ey = (targetY + cropHalfPx).coerceIn(sy + 1, bitmap.height)

                val loupePath = Path().apply {
                    addOval(Rect(cx - loupeRadius, cy - loupeRadius, cx + loupeRadius, cy + loupeRadius))
                }
                drawCircle(color = Color.Black, radius = loupeRadius + 2.dp.toPx(), center = center)
                clipPath(loupePath) {
                    drawImage(
                        image = cachedImageBitmap,
                        srcOffset = IntOffset(sx, sy),
                        srcSize = IntSize((ex - sx).coerceAtLeast(1), (ey - sy).coerceAtLeast(1)),
                        dstOffset = IntOffset((cx - loupeRadius).toInt(), (cy - loupeRadius).toInt()),
                        dstSize = IntSize((loupeRadius * 2).toInt(), (loupeRadius * 2).toInt())
                    )
                    drawLine(
                        color = EmeraldPrimary,
                        start = Offset(cx - 14.dp.toPx(), cy),
                        end = Offset(cx + 14.dp.toPx(), cy),
                        strokeWidth = 2.dp.toPx()
                    )
                    drawLine(
                        color = EmeraldPrimary,
                        start = Offset(cx, cy - 14.dp.toPx()),
                        end = Offset(cx, cy + 14.dp.toPx()),
                        strokeWidth = 2.dp.toPx()
                    )
                }
                drawCircle(
                    color = EmeraldPrimary,
                    radius = loupeRadius,
                    center = center,
                    style = Stroke(width = 3.dp.toPx())
                )
            }
        }
    }
}
