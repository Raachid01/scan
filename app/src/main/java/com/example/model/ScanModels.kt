package com.example.model

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

enum class FilterMode(val labelResName: String) {
    MAGIC_COLOR("MAGIC_COLOR"),
    ORIGINAL("ORIGINAL"),
    BW("BW"),
    GRAYSCALE("GRAYSCALE"),
    LIGHTEN("LIGHTEN");

    companion object {
        fun fromRaw(raw: String?): FilterMode =
            entries.firstOrNull { it.name == raw } ?: MAGIC_COLOR
    }
}

enum class PdfQuality(val maxDimensionPx: Int, val jpegQuality: Int) {
    HIGH(2480, 92),
    STANDARD(1754, 84),
    COMPACT(1240, 72);

    companion object {
        fun fromRaw(raw: String?): PdfQuality =
            entries.firstOrNull { it.name == raw } ?: HIGH
    }
}

enum class DocType {
    DOCUMENT,
    ID_CARD,
    RECEIPT,
    PDF_IMPORT;

    companion object {
        fun fromRaw(raw: String?): DocType =
            entries.firstOrNull { it.name == raw } ?: DOCUMENT
    }
}

enum class SyncStatus {
    SYNCED,
    LOCAL;

    companion object {
        fun fromRaw(raw: String?): SyncStatus =
            entries.firstOrNull { it.name == raw } ?: SYNCED
    }
}

@Keep
@IgnoreExtraProperties
data class UserSettings(
    @DocumentId val id: String = "",
    val userId: String = "",
    val displayName: String = "",
    val email: String = "",
    val defaultFilter: String = FilterMode.MAGIC_COLOR.name,
    val defaultPdfQuality: String = PdfQuality.HIGH.name,
    val autoCropEnabled: Boolean = true,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class ScannedDocument(
    @DocumentId val id: String = "",
    val userId: String = "",
    val title: String = "",
    val docType: String = DocType.DOCUMENT.name,
    val folder: String = "All",
    val pageCount: Long = 0L,
    val thumbnailBase64: String? = null,
    val extractedText: String? = null,
    val syncStatus: String = SyncStatus.SYNCED.name,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class ScannedPage(
    @DocumentId val id: String = "",
    val userId: String = "",
    val documentId: String = "",
    val pageIndex: Long = 0L,
    val filterMode: String = FilterMode.MAGIC_COLOR.name,
    val rotationDegrees: Long = 0L,
    val imageBase64: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

data class NormPoint(val x: Float, val y: Float)

data class DocumentCorners(
    val topLeft: NormPoint = NormPoint(0.08f, 0.08f),
    val topRight: NormPoint = NormPoint(0.92f, 0.08f),
    val bottomRight: NormPoint = NormPoint(0.92f, 0.92f),
    val bottomLeft: NormPoint = NormPoint(0.08f, 0.92f)
) {
    fun asList(): List<NormPoint> = listOf(topLeft, topRight, bottomRight, bottomLeft)

    companion object {
        val FullFrame = DocumentCorners(
            topLeft = NormPoint(0.02f, 0.02f),
            topRight = NormPoint(0.98f, 0.02f),
            bottomRight = NormPoint(0.98f, 0.98f),
            bottomLeft = NormPoint(0.02f, 0.98f)
        )
    }
}

sealed interface UiState<out T> {
    data object Loading : UiState<Nothing>
    data class Success<T>(val data: T) : UiState<T>
    data class Error(val message: String) : UiState<Nothing>
}
