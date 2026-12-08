package com.example.data

import android.content.Context
import android.graphics.Bitmap
import com.example.R
import com.example.model.DocType
import com.example.model.FilterMode
import com.example.model.PdfQuality
import com.example.model.ScannedDocument
import com.example.model.ScannedPage
import com.example.model.SyncStatus
import com.example.model.UserSettings
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await

data class PendingPagePayload(
    val bitmap: Bitmap,
    val filterMode: FilterMode,
    val rotationDegrees: Int = 0
)

class ScanRepository(
    private val db: FirebaseFirestore,
    val localStore: LocalFileStore,
    private val auth: FirebaseAuth = Firebase.auth
) {
    constructor(context: Context) : this(
        db = FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        ),
        localStore = LocalFileStore(context.applicationContext)
    )

    private fun requireUserId(): String {
        return auth.currentUser?.uid
            ?: throw IllegalStateException("User must be signed in with Google before accessing Firestore.")
    }

    fun observeDocuments(userId: String): Flow<List<ScannedDocument>> = flow {
        val uid = requireUserId()
        check(uid == userId) { "Signed-in user mismatch" }
        val path = "users/$uid/documents"
        emitAll(
            db.collection("users")
                .document(uid)
                .collection("documents")
                .orderBy("updatedAt", Query.Direction.DESCENDING)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        ScannedDocument::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(exceptionToLog, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    fun observePages(userId: String, docId: String): Flow<List<ScannedPage>> = flow {
        val uid = requireUserId()
        check(uid == userId && docId.isNotBlank()) { "Invalid user or document ID" }
        val path = "users/$uid/documents/$docId/pages"
        emitAll(
            db.collection("users")
                .document(uid)
                .collection("documents")
                .document(docId)
                .collection("pages")
                .orderBy("pageIndex", Query.Direction.ASCENDING)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        ScannedPage::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(exceptionToLog, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    fun observeUserSettings(userId: String): Flow<UserSettings?> = flow {
        val uid = requireUserId()
        check(uid == userId) { "Signed-in user mismatch" }
        val path = "users/$uid"
        emitAll(
            db.collection("users")
                .document(uid)
                .snapshots()
                .map { snapshot ->
                    if (snapshot.exists()) {
                        snapshot.toObject(
                            UserSettings::class.java,
                            DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                        )
                    } else null
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(exceptionToLog, OperationType.GET, path)
                    }
                    throw error
                }
        )
    }

    suspend fun ensureUserSettings(
        displayName: String,
        email: String?
    ): Result<Unit> {
        var docPath = "users/unauthenticated"
        return try {
            val uid = requireUserId()
            val userRef = db.collection("users").document(uid)
            docPath = userRef.path
            val snap = userRef.get().await()
            val safeName = displayName.trim().ifBlank { "ScanPDF User" }.take(100)
            val safeEmail = email?.trim()?.take(150)?.takeIf { it.isNotBlank() }

            if (!snap.exists()) {
                val payload = mapOf(
                    "userId" to uid,
                    "displayName" to safeName,
                    "email" to safeEmail,
                    "defaultFilter" to FilterMode.MAGIC_COLOR.name,
                    "defaultPdfQuality" to PdfQuality.HIGH.name,
                    "autoCropEnabled" to true,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                ).filterValues { it != null } as Map<String, Any>
                userRef.set(payload).await()
            } else {
                val updates = mapOf(
                    "displayName" to safeName,
                    "email" to safeEmail,
                    "updatedAt" to FieldValue.serverTimestamp()
                ).filterValues { it != null } as Map<String, Any>
                userRef.update(updates).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docPath)
            Result.failure(e)
        }
    }

    suspend fun updateUserPreferences(
        defaultFilter: FilterMode,
        defaultPdfQuality: PdfQuality,
        autoCropEnabled: Boolean
    ): Result<Unit> {
        var docPath = "users/unauthenticated"
        return try {
            val uid = requireUserId()
            val userRef = db.collection("users").document(uid)
            docPath = userRef.path
            userRef.update(
                mapOf(
                    "defaultFilter" to defaultFilter.name,
                    "defaultPdfQuality" to defaultPdfQuality.name,
                    "autoCropEnabled" to autoCropEnabled,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun createDocumentWithPages(
        title: String,
        docType: DocType,
        folder: String,
        pages: List<PendingPagePayload>,
        extractedText: String? = null
    ): Result<String> {
        var docPath = "users/unauthenticated/documents"
        return try {
            val uid = requireUserId()
            require(pages.isNotEmpty()) { "At least one page is required." }
            val safeTitle = title.trim().ifBlank { "ScanPDF Document" }.take(120)
            val safeFolder = folder.trim().ifBlank { "All" }.take(40)
            val safeText = extractedText?.trim()?.take(30_000)?.takeIf { it.isNotBlank() }

            val docRef = db.collection("users").document(uid).collection("documents").document()
            val docId = docRef.id
            docPath = docRef.path

            val thumbBase64 = localStore.encodeThumbnailBase64(pages.first().bitmap)
            val batch = db.batch()

            val docPayload = mapOf(
                "userId" to uid,
                "title" to safeTitle,
                "docType" to docType.name,
                "folder" to safeFolder,
                "pageCount" to pages.size.coerceAtMost(100),
                "thumbnailBase64" to thumbBase64,
                "extractedText" to safeText,
                "syncStatus" to SyncStatus.SYNCED.name,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            ).filterValues { it != null } as Map<String, Any>

            batch.set(docRef, docPayload)

            pages.take(100).forEachIndexed { index, page ->
                val pageRef = docRef.collection("pages").document("page_${index}_${System.currentTimeMillis()}")
                localStore.saveHighResPage(uid, docId, pageRef.id, page.bitmap)
                val cloudBase64 = localStore.encodeCloudPageBase64(page.bitmap)
                val pagePayload = mapOf(
                    "userId" to uid,
                    "documentId" to docId,
                    "pageIndex" to index,
                    "filterMode" to page.filterMode.name,
                    "rotationDegrees" to ((page.rotationDegrees % 360 + 360) % 360),
                    "imageBase64" to cloudBase64,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                batch.set(pageRef, pagePayload)
            }

            batch.commit().await()
            Result.success(docId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun getPagesOnce(userId: String, docId: String): Result<List<ScannedPage>> {
        var path = "users/$userId/documents/$docId/pages"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user mismatch" }
            val ref = db.collection("users").document(uid).collection("documents").document(docId).collection("pages")
            path = ref.path
            val snap = ref.orderBy("pageIndex", Query.Direction.ASCENDING).get().await()
            val list = snap.toObjects(ScannedPage::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
            Result.success(list)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.LIST, path)
            Result.failure(e)
        }
    }

    suspend fun renameDocument(docId: String, newTitle: String, folder: String): Result<Unit> {
        var path = "users/unauthenticated/documents/$docId"
        return try {
            val uid = requireUserId()
            val safeTitle = newTitle.trim().take(120)
            require(safeTitle.isNotEmpty()) { "Title cannot be empty" }
            val safeFolder = folder.trim().ifBlank { "All" }.take(40)
            val docRef = db.collection("users").document(uid).collection("documents").document(docId)
            path = docRef.path
            docRef.update(
                mapOf(
                    "title" to safeTitle,
                    "folder" to safeFolder,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun updateExtractedText(docId: String, text: String): Result<Unit> {
        var path = "users/unauthenticated/documents/$docId"
        return try {
            val uid = requireUserId()
            val safeText = text.trim().take(30_000)
            val docRef = db.collection("users").document(uid).collection("documents").document(docId)
            path = docRef.path
            docRef.update(
                mapOf(
                    "extractedText" to safeText,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun addPagesToDocument(
        docId: String,
        existingPageCount: Int,
        newPages: List<PendingPagePayload>
    ): Result<Unit> {
        var path = "users/unauthenticated/documents/$docId"
        return try {
            val uid = requireUserId()
            require(newPages.isNotEmpty()) { "No pages to add" }
            val docRef = db.collection("users").document(uid).collection("documents").document(docId)
            path = docRef.path
            val batch = db.batch()

            newPages.forEachIndexed { offset, page ->
                val idx = existingPageCount + offset
                val pageRef = docRef.collection("pages").document("page_${idx}_${System.currentTimeMillis()}")
                localStore.saveHighResPage(uid, docId, pageRef.id, page.bitmap)
                val cloudBase64 = localStore.encodeCloudPageBase64(page.bitmap)
                batch.set(
                    pageRef,
                    mapOf(
                        "userId" to uid,
                        "documentId" to docId,
                        "pageIndex" to idx,
                        "filterMode" to page.filterMode.name,
                        "rotationDegrees" to ((page.rotationDegrees % 360 + 360) % 360),
                        "imageBase64" to cloudBase64,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
            }

            val totalCount = (existingPageCount + newPages.size).coerceAtMost(100)
            batch.update(
                docRef,
                mapOf(
                    "pageCount" to totalCount,
                    "syncStatus" to SyncStatus.SYNCED.name,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            )
            batch.commit().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun updatePageVisuals(
        docId: String,
        page: ScannedPage,
        updatedBitmap: Bitmap,
        newFilterMode: FilterMode,
        newRotationDegrees: Int
    ): Result<Unit> {
        var path = "users/unauthenticated/documents/$docId/pages/${page.id}"
        return try {
            val uid = requireUserId()
            val docRef = db.collection("users").document(uid).collection("documents").document(docId)
            val pageRef = docRef.collection("pages").document(page.id)
            path = pageRef.path

            localStore.saveHighResPage(uid, docId, page.id, updatedBitmap)
            val cloudBase64 = localStore.encodeCloudPageBase64(updatedBitmap)
            val normRot = ((newRotationDegrees % 360) + 360) % 360

            val batch = db.batch()
            batch.update(
                pageRef,
                mapOf(
                    "pageIndex" to page.pageIndex.toInt(),
                    "filterMode" to newFilterMode.name,
                    "rotationDegrees" to normRot,
                    "imageBase64" to cloudBase64,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            )
            if (page.pageIndex == 0L) {
                val thumb = localStore.encodeThumbnailBase64(updatedBitmap)
                batch.update(
                    docRef,
                    mapOf(
                        "thumbnailBase64" to thumb,
                        "syncStatus" to SyncStatus.SYNCED.name,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
            }
            batch.commit().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun deletePage(docId: String, pageId: String, remainingPages: List<ScannedPage>, firstPageThumb: Bitmap?): Result<Unit> {
        var path = "users/unauthenticated/documents/$docId/pages/$pageId"
        return try {
            val uid = requireUserId()
            val docRef = db.collection("users").document(uid).collection("documents").document(docId)
            val pageRef = docRef.collection("pages").document(pageId)
            path = pageRef.path

            val batch = db.batch()
            batch.delete(pageRef)
            remainingPages.forEachIndexed { idx, p ->
                val pRef = docRef.collection("pages").document(p.id)
                batch.update(
                    pRef,
                    mapOf(
                        "pageIndex" to idx,
                        "filterMode" to p.filterMode,
                        "rotationDegrees" to p.rotationDegrees.toInt(),
                        "imageBase64" to p.imageBase64,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
            }
            val thumbBase64 = firstPageThumb?.let { localStore.encodeThumbnailBase64(it) }
            val docUpdate = mutableMapOf<String, Any>(
                "pageCount" to remainingPages.size,
                "syncStatus" to SyncStatus.SYNCED.name,
                "updatedAt" to FieldValue.serverTimestamp()
            )
            if (thumbBase64 != null) {
                docUpdate["thumbnailBase64"] = thumbBase64
            }
            batch.update(docRef, docUpdate)
            batch.commit().await()
            localStore.getPageFile(uid, docId, pageId).delete()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    suspend fun deleteDocument(docId: String): Result<Unit> {
        var path = "users/unauthenticated/documents/$docId"
        return try {
            val uid = requireUserId()
            val docRef = db.collection("users").document(uid).collection("documents").document(docId)
            path = docRef.path
            val pagesSnap = docRef.collection("pages").get().await()
            val batch = db.batch()
            pagesSnap.documents.forEach { batch.delete(it.reference) }
            batch.delete(docRef)
            batch.commit().await()
            localStore.deleteDocumentFiles(uid, docId)
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    suspend fun mergeDocuments(
        newTitle: String,
        sourceDocs: List<ScannedDocument>
    ): Result<String> {
        var path = "users/unauthenticated/documents"
        return try {
            val uid = requireUserId()
            require(sourceDocs.size >= 2) { "Select at least 2 documents to merge" }
            val mergedPages = ArrayList<PendingPagePayload>()

            for (doc in sourceDocs) {
                val pagesSnap = db.collection("users").document(uid)
                    .collection("documents").document(doc.id)
                    .collection("pages")
                    .orderBy("pageIndex", Query.Direction.ASCENDING)
                    .get()
                    .await()
                val pages = pagesSnap.toObjects(ScannedPage::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                for (p in pages) {
                    val bmp = localStore.loadLocalPageOrDecodeCloud(uid, doc.id, p.id, p.imageBase64)
                    if (bmp != null) {
                        mergedPages.add(
                            PendingPagePayload(
                                bitmap = bmp,
                                filterMode = FilterMode.fromRaw(p.filterMode),
                                rotationDegrees = p.rotationDegrees.toInt()
                            )
                        )
                    }
                }
            }
            require(mergedPages.isNotEmpty()) { "Selected documents contain no pages" }
            createDocumentWithPages(
                title = newTitle,
                docType = DocType.DOCUMENT,
                folder = "All",
                pages = mergedPages
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }
}
