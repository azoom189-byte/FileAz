package com.fileaz.app.engine

import android.net.Uri
import androidx.compose.ui.graphics.vector.ImageVector
import java.util.Locale

data class SelectedFile(
    val uri: Uri,
    val name: String,
    val extension: String,
    val mimeType: String,
    val sizeBytes: Long
) {
    val isImage: Boolean
        get() = mimeType.startsWith("image/") || extension in setOf("jpg", "jpeg", "png", "webp", "bmp", "heic", "gif")

    val isPdf: Boolean
        get() = mimeType == "application/pdf" || extension == "pdf"

    val isZip: Boolean
        get() = mimeType == "application/zip" || extension == "zip"

    val isText: Boolean
        get() = mimeType.startsWith("text/") || extension in setOf("txt", "md", "json", "csv", "xml", "html", "log")
}

enum class WheelMode(val titleAr: String, val subtitleEn: String) {
    CONVERT("تحويل الصيغ", "CONVERT"),
    EDIT("تعديل وضغط", "EDIT & TOOLS")
}

enum class WheelActionId {
    TO_PNG,
    TO_JPG,
    TO_WEBP,
    TO_PDF,
    MERGE_PDF,
    PDF_TO_PNG,
    TO_TXT,
    ONE_ZIP,

    CROP_IMAGE,
    ROTATE_90,
    COMPRESS_IMAGE,
    HALF_SIZE,
    MERGE_IMAGES,
    FILTER_BW,
    UNZIP_ARCHIVE,
    EDIT_ONE_ZIP
}

data class WheelSlice(
    val id: WheelActionId,
    val title: String,
    val badge: String,
    val icon: ImageVector,
    val accentHex: Long = 0xFFE53935
)

data class ConversionResult(
    val outputUri: Uri,
    val fileName: String,
    val mimeType: String,
    val originalSizeBytes: Long,
    val outputSizeBytes: Long,
    val summary: String,
    val timestamp: Long = System.currentTimeMillis()
)

enum class FilterMode(val label: String) {
    GRAYSCALE("أبيض وأسود"),
    VIVID("ألوان زاهية"),
    HIGH_CONTRAST("تباين عالٍ"),
    WARM("دافئ")
}

fun formatFileSize(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return String.format(Locale.US, "%.1f KB", kb)
    val mb = kb / 1024.0
    return String.format(Locale.US, "%.2f MB", mb)
}
