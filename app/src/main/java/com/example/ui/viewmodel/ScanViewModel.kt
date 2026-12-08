package com.example.ui.viewmodel

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.PendingPagePayload
import com.example.data.ScanRepository
import com.example.imaging.BitmapLoader
import com.example.imaging.DocumentEdgeDetector
import com.example.imaging.DocumentFilterEngine
import com.example.imaging.PdfGenerator
import com.example.imaging.PerspectiveCropper
import com.example.model.DocType
import com.example.model.DocumentCorners
import com.example.model.FilterMode
import com.example.model.PdfQuality
import com.example.model.ScannedDocument
import com.example.model.ScannedPage
import com.example.model.UiState
import com.example.model.UserSettings
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

data class DraftScanItem(
    val id: String = UUID.randomUUID().toString(),
    val sourceBitmap: Bitmap,
    val corners: DocumentCorners,
    val croppedBitmap: Bitmap? = null,
    val filteredBitmap: Bitmap? = null,
    val filterMode: FilterMode = FilterMode.MAGIC_COLOR,
    val rotationDegrees: Int = 0
)

data class ScanDraftState(
    val items: List<DraftScanItem> = emptyList(),
    val activeIndex: Int = 0,
    val docType: DocType = DocType.DOCUMENT,
    val targetDocId: String? = null,
    val targetExistingPageCount: Int = 0,
    val isProcessing: Boolean = false,
    val isInFilterReview: Boolean = false
)

class ScanViewModel(
    private val repository: ScanRepository,
    val currentUserId: String,
    userDisplayName: String,
    userEmail: String?
) : ViewModel() {

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _selectedFolder = MutableStateFlow("All")
    val selectedFolder: StateFlow<String> = _selectedFolder.asStateFlow()

    private val _selectedDocIds = MutableStateFlow<Set<String>>(emptySet())
    val selectedDocIds: StateFlow<Set<String>> = _selectedDocIds.asStateFlow()

    private val _draftState = MutableStateFlow(ScanDraftState())
    val draftState: StateFlow<ScanDraftState> = _draftState.asStateFlow()

    private val _isSyncing = MutableStateFlow(false)
    val isSyncing: StateFlow<Boolean> = _isSyncing.asStateFlow()

    private val _toastMessage = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val toastMessage = _toastMessage.asSharedFlow()

    val documentsState: StateFlow<UiState<List<ScannedDocument>>> =
        repository.observeDocuments(currentUserId)
            .map<List<ScannedDocument>, UiState<List<ScannedDocument>>> { UiState.Success(it) }
            .catch { error ->
                val firestoreError = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (firestoreError == null && error is CancellationException) throw error
                val rootError = firestoreError ?: error
                Log.w(TAG, "Error observing documents", rootError)
                emit(UiState.Error(rootError.localizedMessage ?: "تعذر تحميل المستندات"))
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = UiState.Loading
            )

    val filteredDocumentsState: StateFlow<UiState<List<ScannedDocument>>> =
        combine(documentsState, _searchQuery, _selectedFolder) { state, query, folder ->
            when (state) {
                is UiState.Loading -> UiState.Loading
                is UiState.Error -> state
                is UiState.Success -> {
                    val q = query.trim()
                    val filtered = state.data.filter { doc ->
                        val matchesFolder = folder == "All" ||
                            (folder == "ID_CARD" && doc.docType == DocType.ID_CARD.name) ||
                            doc.folder == folder
                        val matchesQuery = q.isEmpty() ||
                            doc.title.contains(q, ignoreCase = true) ||
                            (doc.extractedText?.contains(q, ignoreCase = true) == true)
                        matchesFolder && matchesQuery
                    }
                    UiState.Success(filtered)
                }
            }
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = UiState.Loading
        )

    val userSettings: StateFlow<UserSettings?> =
        repository.observeUserSettings(currentUserId)
            .catch { error ->
                val firestoreError = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (firestoreError == null && error is CancellationException) throw error
                emit(null)
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = null
            )

    init {
        viewModelScope.launch {
            repository.ensureUserSettings(userDisplayName, userEmail)
        }
    }

    fun setSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun setSelectedFolder(folder: String) {
        _selectedFolder.value = folder
    }

    fun toggleDocumentSelection(docId: String) {
        val current = _selectedDocIds.value.toMutableSet()
        if (!current.add(docId)) current.remove(docId)
        _selectedDocIds.value = current
    }

    fun clearDocumentSelection() {
        _selectedDocIds.value = emptySet()
    }

    fun defaultFilter(): FilterMode = FilterMode.fromRaw(userSettings.value?.defaultFilter)
    fun defaultPdfQuality(): PdfQuality = PdfQuality.fromRaw(userSettings.value?.defaultPdfQuality)
    fun isAutoCropEnabled(): Boolean = userSettings.value?.autoCropEnabled ?: true

    fun startDraftFromUris(
        context: Context,
        uris: List<Uri>,
        docType: DocType,
        targetDocId: String? = null,
        existingPageCount: Int = 0,
        appendToDraft: Boolean = false,
        onReady: () -> Unit
    ) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            _draftState.value = _draftState.value.copy(isProcessing = true)
            val autoCrop = isAutoCropEnabled()
            val defFilter = defaultFilter()
            val items = withContext(Dispatchers.Default) {
                uris.mapNotNull { uri ->
                    val bmp = BitmapLoader.decodeUriOriented(context, uri, maxSidePx = 2200)
                        ?: return@mapNotNull null
                    val corners = if (autoCrop) {
                        DocumentEdgeDetector.detectCorners(bmp)
                    } else {
                        DocumentCorners.FullFrame
                    }
                    DraftScanItem(
                        sourceBitmap = bmp,
                        corners = corners,
                        filterMode = defFilter
                    )
                }
            }
            if (items.isEmpty()) {
                _draftState.value = _draftState.value.copy(isProcessing = false)
                _toastMessage.tryEmit("تعذر قراءة الصور المختارة")
                return@launch
            }
            val current = _draftState.value
            if (appendToDraft && current.items.isNotEmpty()) {
                val combined = current.items + items
                _draftState.value = current.copy(
                    items = combined,
                    activeIndex = current.items.size,
                    isProcessing = false,
                    isInFilterReview = false
                )
            } else {
                _draftState.value = ScanDraftState(
                    items = items,
                    activeIndex = 0,
                    docType = docType,
                    targetDocId = targetDocId,
                    targetExistingPageCount = existingPageCount,
                    isProcessing = false,
                    isInFilterReview = false
                )
            }
            onReady()
        }
    }

    fun startOrAppendDraftFromFile(
        file: File,
        docType: DocType,
        targetDocId: String? = null,
        existingPageCount: Int = 0,
        appendToDraft: Boolean = false,
        onReady: () -> Unit
    ) {
        viewModelScope.launch {
            _draftState.value = _draftState.value.copy(isProcessing = true)
            val autoCrop = isAutoCropEnabled()
            val defFilter = defaultFilter()
            val newItem = withContext(Dispatchers.Default) {
                val bmp = BitmapLoader.decodeFileOriented(file, maxSidePx = 2200)
                    ?: return@withContext null
                val corners = if (autoCrop) {
                    DocumentEdgeDetector.detectCorners(bmp)
                } else {
                    DocumentCorners.FullFrame
                }
                DraftScanItem(
                    sourceBitmap = bmp,
                    corners = corners,
                    filterMode = defFilter
                )
            }
            if (newItem == null) {
                _draftState.value = _draftState.value.copy(isProcessing = false)
                _toastMessage.tryEmit("تعذر معالجة الصورة الملتقطة")
                return@launch
            }

            val current = _draftState.value
            if (appendToDraft && current.items.isNotEmpty()) {
                val updatedList = current.items + newItem
                _draftState.value = current.copy(
                    items = updatedList,
                    activeIndex = updatedList.lastIndex,
                    isProcessing = false,
                    isInFilterReview = false
                )
            } else {
                _draftState.value = ScanDraftState(
                    items = listOf(newItem),
                    activeIndex = 0,
                    docType = docType,
                    targetDocId = targetDocId,
                    targetExistingPageCount = existingPageCount,
                    isProcessing = false,
                    isInFilterReview = false
                )
            }
            onReady()
        }
    }

    fun updateActiveCorners(corners: DocumentCorners) {
        val state = _draftState.value
        val idx = state.activeIndex
        val item = state.items.getOrNull(idx) ?: return
        val updated = state.items.toMutableList()
        updated[idx] = item.copy(corners = corners)
        _draftState.value = state.copy(items = updated)
    }

    fun autoRedetectActiveCorners() {
        val state = _draftState.value
        val idx = state.activeIndex
        val item = state.items.getOrNull(idx) ?: return
        viewModelScope.launch {
            val detected = withContext(Dispatchers.Default) {
                DocumentEdgeDetector.detectCorners(item.sourceBitmap)
            }
            val latest = _draftState.value
            val latestItem = latest.items.getOrNull(idx) ?: return@launch
            val updated = latest.items.toMutableList()
            updated[idx] = latestItem.copy(corners = detected)
            _draftState.value = latest.copy(items = updated)
        }
    }

    fun rotateActiveItem() {
        val state = _draftState.value
        val idx = state.activeIndex
        val item = state.items.getOrNull(idx) ?: return
        viewModelScope.launch {
            _draftState.value = state.copy(isProcessing = true)
            val newRot = (item.rotationDegrees + 90) % 360
            val filtered = item.croppedBitmap?.let { cropped ->
                withContext(Dispatchers.Default) {
                    val rotatedCrop = PerspectiveCropper.rotateBitmap(cropped, 90)
                    val applied = DocumentFilterEngine.applyFilter(rotatedCrop, item.filterMode)
                    rotatedCrop to applied
                }
            }
            val latest = _draftState.value
            val updated = latest.items.toMutableList()
            val cur = updated.getOrNull(idx) ?: return@launch
            updated[idx] = if (filtered != null) {
                cur.copy(
                    rotationDegrees = newRot,
                    croppedBitmap = filtered.first,
                    filteredBitmap = filtered.second
                )
            } else {
                cur.copy(rotationDegrees = newRot)
            }
            _draftState.value = latest.copy(items = updated, isProcessing = false)
        }
    }

    fun applyCropForActiveItem() {
        val state = _draftState.value
        val idx = state.activeIndex
        val item = state.items.getOrNull(idx) ?: return
        viewModelScope.launch {
            _draftState.value = state.copy(isProcessing = true)
            val (cropped, filtered) = withContext(Dispatchers.Default) {
                val c = PerspectiveCropper.warpAndCrop(
                    source = item.sourceBitmap,
                    corners = item.corners,
                    rotationDegrees = item.rotationDegrees,
                    maxOutputDim = defaultPdfQuality().maxDimensionPx
                )
                val f = DocumentFilterEngine.applyFilter(c, item.filterMode)
                c to f
            }
            val latest = _draftState.value
            val updated = latest.items.toMutableList()
            val cur = updated.getOrNull(idx) ?: return@launch
            updated[idx] = cur.copy(croppedBitmap = cropped, filteredBitmap = filtered)
            _draftState.value = latest.copy(
                items = updated,
                isProcessing = false,
                isInFilterReview = true
            )
        }
    }

    fun setFilterForActiveItem(mode: FilterMode) {
        val state = _draftState.value
        val idx = state.activeIndex
        val item = state.items.getOrNull(idx) ?: return
        val base = item.croppedBitmap ?: return
        viewModelScope.launch {
            _draftState.value = state.copy(isProcessing = true)
            val filtered = withContext(Dispatchers.Default) {
                DocumentFilterEngine.applyFilter(base, mode)
            }
            val latest = _draftState.value
            val updated = latest.items.toMutableList()
            val cur = updated.getOrNull(idx) ?: return@launch
            updated[idx] = cur.copy(filterMode = mode, filteredBitmap = filtered)
            _draftState.value = latest.copy(items = updated, isProcessing = false)
        }
    }

    fun selectDraftIndex(index: Int, inFilterReview: Boolean) {
        val state = _draftState.value
        if (index !in state.items.indices) return
        _draftState.value = state.copy(activeIndex = index, isInFilterReview = inFilterReview)
    }

    fun saveDraftAndSync(
        titleInput: String,
        folderInput: String,
        onSaved: (String) -> Unit
    ) {
        val state = _draftState.value
        if (state.items.isEmpty()) return

        viewModelScope.launch {
            _draftState.value = state.copy(isProcessing = true)
            val payloads = withContext(Dispatchers.Default) {
                state.items.map { item ->
                    val finalBmp = item.filteredBitmap ?: run {
                        val cropped = PerspectiveCropper.warpAndCrop(
                            source = item.sourceBitmap,
                            corners = item.corners,
                            rotationDegrees = item.rotationDegrees,
                            maxOutputDim = defaultPdfQuality().maxDimensionPx
                        )
                        DocumentFilterEngine.applyFilter(cropped, item.filterMode)
                    }
                    PendingPagePayload(
                        bitmap = finalBmp,
                        filterMode = item.filterMode,
                        rotationDegrees = item.rotationDegrees
                    )
                }
            }

            val stamp = SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.US).format(Date())
            val defaultTitle = if (state.docType == DocType.ID_CARD) {
                "بطاقة هوية $stamp"
            } else {
                "ScanPDF $stamp"
            }
            val finalTitle = titleInput.trim().ifBlank { defaultTitle }

            val targetId = state.targetDocId
            val result = if (targetId != null) {
                repository.addPagesToDocument(targetId, state.targetExistingPageCount, payloads)
                    .map { targetId }
            } else {
                repository.createDocumentWithPages(
                    title = finalTitle,
                    docType = state.docType,
                    folder = folderInput,
                    pages = payloads
                )
            }

            result.onSuccess { docId ->
                _draftState.value = ScanDraftState()
                _toastMessage.tryEmit("تم حفظ المستند ومزامنته مع حساب جوجل")
                onSaved(docId)
            }.onFailure { err ->
                _draftState.value = _draftState.value.copy(isProcessing = false)
                _toastMessage.tryEmit(err.localizedMessage ?: "فشل الحفظ والمزامنة")
            }
        }
    }

    fun clearDraft() {
        _draftState.value = ScanDraftState()
    }

    fun observePages(docId: String) =
        repository.observePages(currentUserId, docId)
            .map<List<ScannedPage>, UiState<List<ScannedPage>>> { UiState.Success(it) }
            .catch { error ->
                val firestoreError = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (firestoreError == null && error is CancellationException) throw error
                emit(UiState.Error((firestoreError ?: error).localizedMessage ?: "تعذر تحميل الصفحات"))
            }

    fun loadPageBitmap(docId: String, page: ScannedPage): Bitmap? {
        return repository.localStore.loadLocalPageOrDecodeCloud(
            userId = currentUserId,
            docId = docId,
            pageId = page.id,
            cloudBase64 = page.imageBase64
        )
    }

    fun decodeDocThumbnail(doc: ScannedDocument): Bitmap? {
        return repository.localStore.decodeBase64Bitmap(doc.thumbnailBase64)
    }

    suspend fun generatePdfForDocument(
        doc: ScannedDocument,
        quality: PdfQuality = defaultPdfQuality()
    ): Result<File> = withContext(Dispatchers.IO) {
        val pagesResult = repository.getPagesOnce(currentUserId, doc.id)
        val pages = pagesResult.getOrElse { return@withContext Result.failure(it) }
        val bitmaps = pages.mapNotNull { page ->
            repository.localStore.loadLocalPageOrDecodeCloud(
                userId = currentUserId,
                docId = doc.id,
                pageId = page.id,
                cloudBase64 = page.imageBase64
            )
        }
        if (bitmaps.isEmpty()) {
            return@withContext Result.failure(IllegalStateException("لا توجد صفحات صالحة لإنشاء ملف PDF"))
        }
        val outFile = repository.localStore.getPdfFile(currentUserId, doc.id, doc.title)
        PdfGenerator.generatePdf(
            pages = bitmaps,
            outputFile = outFile,
            quality = quality,
            docType = DocType.fromRaw(doc.docType)
        )
    }

    fun renameDocument(docId: String, newTitle: String, folder: String) {
        viewModelScope.launch {
            repository.renameDocument(docId, newTitle, folder)
                .onSuccess { _toastMessage.tryEmit("تم تحديث اسم المستند") }
                .onFailure { _toastMessage.tryEmit(it.localizedMessage ?: "تعذر تحديث الاسم") }
        }
    }

    fun saveExtractedText(docId: String, text: String) {
        viewModelScope.launch {
            repository.updateExtractedText(docId, text)
                .onSuccess { _toastMessage.tryEmit("تم حفظ الملاحظات النصية ومزامنتها") }
                .onFailure { _toastMessage.tryEmit(it.localizedMessage ?: "تعذر حفظ النص") }
        }
    }

    fun rotateAndSavePage(docId: String, page: ScannedPage) {
        viewModelScope.launch {
            val bmp = withContext(Dispatchers.IO) { loadPageBitmap(docId, page) } ?: return@launch
            val rotated = withContext(Dispatchers.Default) { PerspectiveCropper.rotateBitmap(bmp, 90) }
            val newRot = ((page.rotationDegrees.toInt() + 90) % 360)
            repository.updatePageVisuals(
                docId = docId,
                page = page,
                updatedBitmap = rotated,
                newFilterMode = FilterMode.fromRaw(page.filterMode),
                newRotationDegrees = newRot
            ).onSuccess {
                _toastMessage.tryEmit("تم تدوير الصفحة ومزامنتها")
            }.onFailure {
                _toastMessage.tryEmit(it.localizedMessage ?: "تعذر تدوير الصفحة")
            }
        }
    }

    fun deletePage(docId: String, page: ScannedPage, allPages: List<ScannedPage>) {
        if (allPages.size <= 1) {
            _toastMessage.tryEmit("لا يمكن حذف الصفحة الوحيدة. يمكنك حذف المستند بالكامل.")
            return
        }
        viewModelScope.launch {
            val remaining = allPages.filter { it.id != page.id }
            val firstThumb = remaining.firstOrNull()?.let { first ->
                withContext(Dispatchers.IO) { loadPageBitmap(docId, first) }
            }
            repository.deletePage(docId, page.id, remaining, firstThumb)
                .onSuccess { _toastMessage.tryEmit("تم حذف الصفحة") }
                .onFailure { _toastMessage.tryEmit(it.localizedMessage ?: "تعذر حذف الصفحة") }
        }
    }

    fun deleteDocument(docId: String, onDeleted: () -> Unit = {}) {
        viewModelScope.launch {
            repository.deleteDocument(docId)
                .onSuccess {
                    _selectedDocIds.value = _selectedDocIds.value - docId
                    _toastMessage.tryEmit("تم حذف المستند")
                    onDeleted()
                }
                .onFailure { _toastMessage.tryEmit(it.localizedMessage ?: "تعذر حذف المستند") }
        }
    }

    fun deleteSelectedDocuments(allDocs: List<ScannedDocument>) {
        val selected = _selectedDocIds.value
        if (selected.isEmpty()) return
        viewModelScope.launch {
            selected.forEach { id ->
                repository.deleteDocument(id)
            }
            clearDocumentSelection()
            _toastMessage.tryEmit("تم حذف المستندات المحددة")
        }
    }

    fun mergeSelectedDocuments(allDocs: List<ScannedDocument>, mergedTitle: String) {
        val selectedIds = _selectedDocIds.value
        val toMerge = allDocs.filter { it.id in selectedIds }
        if (toMerge.size < 2) {
            _toastMessage.tryEmit("اختر مستندين على الأقل للدمج")
            return
        }
        viewModelScope.launch {
            _isSyncing.value = true
            repository.mergeDocuments(
                newTitle = mergedTitle.ifBlank { "مستند مدمج PDF" },
                sourceDocs = toMerge
            ).onSuccess {
                clearDocumentSelection()
                _toastMessage.tryEmit("تم دمج المستندات في ملف PDF جديد")
            }.onFailure {
                _toastMessage.tryEmit(it.localizedMessage ?: "تعذر الدمج")
            }
            _isSyncing.value = false
        }
    }

    fun updatePreferences(
        defaultFilter: FilterMode,
        defaultPdfQuality: PdfQuality,
        autoCropEnabled: Boolean
    ) {
        viewModelScope.launch {
            repository.updateUserPreferences(defaultFilter, defaultPdfQuality, autoCropEnabled)
                .onSuccess { _toastMessage.tryEmit("تم حفظ الإعدادات ومزامنتها") }
                .onFailure { _toastMessage.tryEmit(it.localizedMessage ?: "تعذر حفظ الإعدادات") }
        }
    }

    fun triggerCloudSync() {
        viewModelScope.launch {
            _isSyncing.value = true
            val count = (documentsState.value as? UiState.Success)?.data?.size ?: 0
            repository.ensureUserSettings(
                userSettings.value?.displayName ?: "ScanPDF User",
                userSettings.value?.email
            )
            _isSyncing.value = false
            _toastMessage.tryEmit("تمت المزامنة مع حساب جوجل ($count مستند)")
        }
    }

    private companion object {
        const val TAG = "ScanViewModel"
        const val STOP_TIMEOUT_MILLIS = 5000L
    }
}
