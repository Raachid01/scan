package com.example.ui.screens

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.RotateRight
import androidx.compose.material.icons.rounded.AddAPhoto
import androidx.compose.material.icons.rounded.AddPhotoAlternate
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.NoteAlt
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.imaging.PdfGenerator
import com.example.model.ScannedDocument
import com.example.model.ScannedPage
import com.example.model.UiState
import com.example.ui.theme.CloudBlue
import com.example.ui.theme.EmeraldPrimary
import com.example.ui.theme.PdfCoral
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun DocumentDetailScreen(
    doc: ScannedDocument,
    pagesState: UiState<List<ScannedPage>>,
    loadPageBitmap: (String, ScannedPage) -> Bitmap?,
    onGeneratePdf: suspend (ScannedDocument) -> Result<File>,
    onBack: () -> Unit,
    onAddPagesFromCamera: (Int) -> Unit,
    onAddPagesFromGallery: (List<Uri>, Int) -> Unit,
    onRotatePage: (ScannedPage) -> Unit,
    onDeletePage: (ScannedPage, List<ScannedPage>) -> Unit,
    onRenameDocument: (String, String) -> Unit,
    onSaveNotes: (String) -> Unit,
    onDeleteDocument: () -> Unit,
    onShowMessage: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var showRenameDialog by remember { mutableStateOf(false) }
    var renameText by remember(doc.title) { mutableStateOf(doc.title) }
    var showNotesDialog by remember { mutableStateOf(false) }
    var notesText by remember(doc.extractedText) { mutableStateOf(doc.extractedText ?: "") }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var isExportingPdf by remember { mutableStateOf(false) }
    var activePdfPreviewFile by remember { mutableStateOf<File?>(null) }
    var pendingSaveFile by remember { mutableStateOf<File?>(null) }

    BackHandler {
        if (activePdfPreviewFile != null) {
            activePdfPreviewFile = null
        } else {
            onBack()
        }
    }

    val createPdfLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/pdf")
    ) { targetUri ->
        val src = pendingSaveFile
        if (targetUri != null && src != null) {
            val ok = PdfExportHelper.copyFileToUri(context, src, targetUri)
            onShowMessage(if (ok) "تم حفظ ملف PDF على الجهاز بنجاح" else "فشل حفظ الملف")
        }
        pendingSaveFile = null
    }

    val addGalleryLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(maxItems = 10)
    ) { uris ->
        if (uris.isNotEmpty()) {
            val count = (pagesState as? UiState.Success)?.data?.size ?: doc.pageCount.toInt()
            onAddPagesFromGallery(uris, count)
        }
    }

    if (activePdfPreviewFile != null) {
        PdfPreviewViewer(
            pdfFile = activePdfPreviewFile!!,
            title = doc.title,
            onClose = { activePdfPreviewFile = null },
            onShare = { PdfExportHelper.sharePdfFile(context, activePdfPreviewFile!!, doc.title) },
            onSaveToDevice = {
                pendingSaveFile = activePdfPreviewFile
                createPdfLauncher.launch("${doc.title}.pdf")
            }
        )
        return
    }

    val pages = (pagesState as? UiState.Success)?.data ?: emptyList()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        // Top Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "رجوع")
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = doc.title,
                    style = MaterialTheme.typography.titleLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.CloudDone, contentDescription = null, tint = CloudBlue, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = "${pages.size.coerceAtLeast(doc.pageCount.toInt())} صفحة • متزامن",
                        style = MaterialTheme.typography.labelSmall,
                        color = CloudBlue
                    )
                }
            }
            IconButton(onClick = { showRenameDialog = true }, modifier = Modifier.size(48.dp)) {
                Icon(Icons.Rounded.Edit, contentDescription = "تعديل الاسم")
            }
            IconButton(onClick = { showNotesDialog = true }, modifier = Modifier.size(48.dp)) {
                Icon(Icons.Rounded.NoteAlt, contentDescription = "ملاحظات النص", tint = EmeraldPrimary)
            }
            IconButton(onClick = { showDeleteConfirm = true }, modifier = Modifier.size(48.dp)) {
                Icon(Icons.Rounded.DeleteOutline, contentDescription = "حذف", tint = PdfCoral)
            }
        }

        // Pages List
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        ) {
            when (pagesState) {
                is UiState.Loading -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = EmeraldPrimary)
                    }
                }
                is UiState.Error -> {
                    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                        Text(pagesState.message, color = MaterialTheme.colorScheme.error)
                    }
                }
                is UiState.Success -> {
                    LazyColumn(
                        contentPadding = PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        itemsIndexed(pages, key = { _, p -> p.id }) { idx, page ->
                            var bmp by remember(page.id, page.updatedAt, page.imageBase64.length) {
                                mutableStateOf<Bitmap?>(null)
                            }
                            LaunchedEffect(page.id, page.updatedAt, page.imageBase64) {
                                bmp = withContext(Dispatchers.IO) { loadPageBitmap(doc.id, page) }
                            }

                            Card(
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                                shape = RoundedCornerShape(16.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.padding(12.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(
                                            text = "صفحة ${idx + 1}",
                                            style = MaterialTheme.typography.titleSmall,
                                            color = EmeraldPrimary
                                        )
                                        Row {
                                            IconButton(onClick = { onRotatePage(page) }) {
                                                Icon(
                                                    Icons.AutoMirrored.Rounded.RotateRight,
                                                    contentDescription = "تدوير"
                                                )
                                            }
                                            IconButton(onClick = { onDeletePage(page, pages) }) {
                                                Icon(
                                                    Icons.Rounded.DeleteOutline,
                                                    contentDescription = "حذف الصفحة",
                                                    tint = PdfCoral
                                                )
                                            }
                                        }
                                    }

                                    Spacer(Modifier.height(6.dp))

                                    if (bmp != null) {
                                        Image(
                                            bitmap = bmp!!.asImageBitmap(),
                                            contentDescription = "صفحة ${idx + 1}",
                                            contentScale = ContentScale.FillWidth,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(10.dp))
                                        )
                                    } else {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(220.dp),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            CircularProgressIndicator(color = EmeraldPrimary)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Bottom PDF Export & Add Pages Bar
        Surface(
            color = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = { onAddPagesFromCamera(pages.size) },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Rounded.AddAPhoto, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("تصوير صفحة")
                    }
                    OutlinedButton(
                        onClick = {
                            addGalleryLauncher.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                            )
                        },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Rounded.AddPhotoAlternate, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("إضافة صور")
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = {
                            scope.launch {
                                isExportingPdf = true
                                val res = onGeneratePdf(doc)
                                isExportingPdf = false
                                res.onSuccess { file ->
                                    activePdfPreviewFile = file
                                }.onFailure { err ->
                                    onShowMessage(err.localizedMessage ?: "تعذر إنشاء ملف PDF")
                                }
                            }
                        },
                        enabled = !isExportingPdf && pages.isNotEmpty(),
                        colors = ButtonDefaults.buttonColors(containerColor = EmeraldPrimary),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("view_pdf_button")
                    ) {
                        if (isExportingPdf) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), color = Color(0xFF04211A), strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.Rounded.PictureAsPdf, contentDescription = null, tint = Color(0xFF04211A), modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("معاينة وتصدير PDF", color = Color(0xFF04211A), fontWeight = FontWeight.Bold)
                        }
                    }

                    Button(
                        onClick = {
                            scope.launch {
                                isExportingPdf = true
                                val res = onGeneratePdf(doc)
                                isExportingPdf = false
                                res.onSuccess { file ->
                                    PdfExportHelper.sharePdfFile(context, file, doc.title)
                                }.onFailure { err ->
                                    onShowMessage(err.localizedMessage ?: "تعذر مشاركة PDF")
                                }
                            }
                        },
                        enabled = !isExportingPdf && pages.isNotEmpty(),
                        colors = ButtonDefaults.buttonColors(containerColor = CloudBlue),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("share_pdf_button")
                    ) {
                        Icon(Icons.Rounded.Share, contentDescription = stringResource(R.string.action_share))
                    }
                }
            }
        }
    }

    if (showRenameDialog) {
        AlertDialog(
            onDismissRequest = { showRenameDialog = false },
            title = { Text("تغيير اسم المستند") },
            text = {
                OutlinedTextField(
                    value = renameText,
                    onValueChange = { renameText = it },
                    label = { Text("الاسم الجديد") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showRenameDialog = false
                        onRenameDocument(renameText, doc.folder)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = EmeraldPrimary)
                ) { Text("حفظ", color = Color(0xFF04211A)) }
            },
            dismissButton = { TextButton(onClick = { showRenameDialog = false }) { Text("إلغاء") } }
        )
    }

    if (showNotesDialog) {
        AlertDialog(
            onDismissRequest = { showNotesDialog = false },
            title = { Text("ملاحظات ونص المستند") },
            text = {
                OutlinedTextField(
                    value = notesText,
                    onValueChange = { notesText = it },
                    label = { Text("أضف ملاحظات أو نصوصاً للمستند") },
                    minLines = 4,
                    maxLines = 8,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showNotesDialog = false
                        onSaveNotes(notesText)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = EmeraldPrimary)
                ) { Text("حفظ", color = Color(0xFF04211A)) }
            },
            dismissButton = { TextButton(onClick = { showNotesDialog = false }) { Text("إلغاء") } }
        )
    }

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text("حذف المستند") },
            text = { Text("هل تريد حذف \"${doc.title}\" نهائياً من الجهاز والسحابة؟") },
            confirmButton = {
                Button(
                    onClick = {
                        showDeleteConfirm = false
                        onDeleteDocument()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = PdfCoral)
                ) { Text("حذف") }
            },
            dismissButton = { TextButton(onClick = { showDeleteConfirm = false }) { Text("إلغاء") } }
        )
    }
}

@Composable
private fun PdfPreviewViewer(
    pdfFile: File,
    title: String,
    onClose: () -> Unit,
    onShare: () -> Unit,
    onSaveToDevice: () -> Unit
) {
    var renderedPages by remember { mutableStateOf<List<Bitmap>>(emptyList()) }
    var isLoading by remember { mutableStateOf(true) }

    LaunchedEffect(pdfFile.absolutePath) {
        isLoading = true
        renderedPages = withContext(Dispatchers.IO) {
            PdfGenerator.renderPdfPages(pdfFile)
        }
        isLoading = false
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF101214))
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surface)
                .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onClose, modifier = Modifier.size(48.dp)) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "إغلاق المعاينة")
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "$title.pdf",
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${renderedPages.size} صفحة • جاهز للمشاركة والحفظ",
                    style = MaterialTheme.typography.labelSmall,
                    color = EmeraldPrimary
                )
            }
            IconButton(onClick = onSaveToDevice, modifier = Modifier.size(48.dp)) {
                Icon(Icons.Rounded.Download, contentDescription = stringResource(R.string.action_save_device), tint = EmeraldPrimary)
            }
            IconButton(onClick = onShare, modifier = Modifier.size(48.dp)) {
                Icon(Icons.Rounded.Share, contentDescription = stringResource(R.string.action_share), tint = CloudBlue)
            }
        }

        if (isLoading) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = EmeraldPrimary)
            }
        } else {
            LazyColumn(
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                itemsIndexed(renderedPages) { idx, bmp ->
                    Card(
                        shape = RoundedCornerShape(10.dp),
                        colors = CardDefaults.cardColors(containerColor = Color.White),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Image(
                            bitmap = bmp.asImageBitmap(),
                            contentDescription = "PDF صفحة ${idx + 1}",
                            contentScale = ContentScale.FillWidth,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
        }
    }
}
