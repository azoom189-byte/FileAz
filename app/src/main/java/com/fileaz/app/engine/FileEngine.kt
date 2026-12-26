package com.fileaz.app.engine

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.core.content.FileProvider
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.multipdf.PDFMergerUtility
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.text.Normalizer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

object FileEngine {

    @Volatile
    private var pdfBoxReady = false

    private fun ensurePdfBox(context: Context) {
        if (!pdfBoxReady) {
            synchronized(this) {
                if (!pdfBoxReady) {
                    PDFBoxResourceLoader.init(context.applicationContext)
                    pdfBoxReady = true
                }
            }
        }
    }

    fun inspectUri(context: Context, uri: Uri): SelectedFile {
        var name = "file_${System.currentTimeMillis()}"
        var size = 0L
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
            if (cursor.moveToFirst()) {
                if (nameIdx >= 0) name = cursor.getString(nameIdx) ?: name
                if (sizeIdx >= 0) size = cursor.getLong(sizeIdx)
            }
        }
        val mime = context.contentResolver.getType(uri) ?: "application/octet-stream"
        val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
        return SelectedFile(
            uri = uri,
            name = name,
            extension = ext,
            mimeType = mime,
            sizeBytes = size
        )
    }

    fun decodeBitmapSafe(context: Context, uri: Uri, maxDim: Int = 2400): Bitmap {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, opts)
        }
        var sample = 1
        while (opts.outWidth / sample > maxDim || opts.outHeight / sample > maxDim) {
            sample *= 2
        }
        val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
        return context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, decodeOpts)
        } ?: throw IllegalArgumentException("تعذّر قراءة الصورة المختارة")
    }

    private fun baseNameOf(name: String): String {
        val clean = name.substringBeforeLast('.')
        return clean.ifBlank { "file" }.replace(Regex("[^a-zA-Z0-9_\\-\\u0600-\\u06FF ]"), "_")
    }

    private fun timestamp(): String =
        SimpleDateFormat("HHmmss", Locale.US).format(Date())

    private fun saveOutput(
        context: Context,
        fileName: String,
        mimeType: String,
        writer: (OutputStream) -> Unit
    ): Pair<Uri, Long> {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                put(MediaStore.Downloads.MIME_TYPE, mimeType)
                put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/FileAz")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("تعذّر إنشاء الملف في مجلد التنزيلات")
            var writtenSize = 0L
            resolver.openOutputStream(uri)?.use { os ->
                val counting = CountingOutputStream(os)
                writer(counting)
                counting.flush()
                writtenSize = counting.count
            }
            values.clear()
            values.put(MediaStore.Downloads.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            return Pair(uri, writtenSize)
        } else {
            val dir = File(
                context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS),
                "FileAz"
            )
            if (!dir.exists()) dir.mkdirs()
            val outFile = File(dir, fileName)
            var writtenSize = 0L
            FileOutputStream(outFile).use { fos ->
                val counting = CountingOutputStream(fos)
                writer(counting)
                counting.flush()
                writtenSize = counting.count
            }
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                outFile
            )
            return Pair(uri, writtenSize)
        }
    }

    private class CountingOutputStream(private val delegate: OutputStream) : OutputStream() {
        var count: Long = 0L
        override fun write(b: Int) {
            delegate.write(b)
            count++
        }
        override fun write(b: ByteArray, off: Int, len: Int) {
            delegate.write(b, off, len)
            count += len
        }
        override fun flush() = delegate.flush()
        override fun close() = delegate.close()
    }

    @Suppress("DEPRECATION")
    private fun webpFormat(): Bitmap.CompressFormat {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Bitmap.CompressFormat.WEBP_LOSSY
        } else {
            Bitmap.CompressFormat.WEBP
        }
    }

    suspend fun convertImagesFormat(
        context: Context,
        files: List<SelectedFile>,
        targetExt: String,
        quality: Int = 92,
        onProgress: (Float) -> Unit
    ): ConversionResult = withContext(Dispatchers.IO) {
        val images = files.filter { it.isImage }
        if (images.isEmpty()) throw IllegalArgumentException("اختر صورة واحدة على الأقل للتحويل إلى ${targetExt.uppercase(Locale.ROOT)}")

        val format = when (targetExt.lowercase(Locale.ROOT)) {
            "png" -> Bitmap.CompressFormat.PNG
            "webp" -> webpFormat()
            else -> Bitmap.CompressFormat.JPEG
        }
        val mime = when (targetExt.lowercase(Locale.ROOT)) {
            "png" -> "image/png"
            "webp" -> "image/webp"
            else -> "image/jpeg"
        }

        val totalOrig = images.sumOf { it.sizeBytes }

        if (images.size == 1) {
            val src = images.first()
            onProgress(0.25f)
            val bmp = decodeBitmapSafe(context, src.uri)
            onProgress(0.65f)
            val outName = "${baseNameOf(src.name)}_${timestamp()}.$targetExt"
            val (outUri, outSize) = saveOutput(context, outName, mime) { os ->
                bmp.compress(format, quality, os)
            }
            bmp.recycle()
            onProgress(1f)
            ConversionResult(
                outputUri = outUri,
                fileName = outName,
                mimeType = mime,
                originalSizeBytes = totalOrig,
                outputSizeBytes = outSize,
                summary = "تم التحويل إلى ${targetExt.uppercase(Locale.ROOT)} وحُفظ في Downloads/FileAz"
            )
        } else {
            val outName = "Converted_${targetExt.uppercase(Locale.ROOT)}_${timestamp()}.zip"
            val (outUri, outSize) = saveOutput(context, outName, "application/zip") { os ->
                ZipOutputStream(os).use { zos ->
                    images.forEachIndexed { idx, file ->
                        val bmp = decodeBitmapSafe(context, file.uri)
                        val entryName = "${baseNameOf(file.name)}_${idx + 1}.$targetExt"
                        zos.putNextEntry(ZipEntry(entryName))
                        bmp.compress(format, quality, zos)
                        zos.closeEntry()
                        bmp.recycle()
                        onProgress((idx + 1).toFloat() / images.size)
                    }
                }
            }
            ConversionResult(
                outputUri = outUri,
                fileName = outName,
                mimeType = "application/zip",
                originalSizeBytes = totalOrig,
                outputSizeBytes = outSize,
                summary = "تم تحويل ${images.size} صور إلى ${targetExt.uppercase(Locale.ROOT)} داخل ملف ZIP واحد"
            )
        }
    }

    suspend fun imagesOrPdfsToPdf(
        context: Context,
        files: List<SelectedFile>,
        mergeMode: Boolean,
        onProgress: (Float) -> Unit
    ): ConversionResult = withContext(Dispatchers.IO) {
        val valid = files.filter { it.isImage || it.isPdf || it.isText }
        if (valid.isEmpty()) throw IllegalArgumentException("اختر صورًا أو ملفات PDF أو نصًا للتحويل أو الدمج")

        // Fast lossless merge when all selected files are PDFs
        if (valid.all { it.isPdf } && valid.size >= 2) {
            ensurePdfBox(context)
            val totalOrig = valid.sumOf { it.sizeBytes }
            val merger = PDFMergerUtility()
            val destDoc = PDDocument()
            val openSources = mutableListOf<PDDocument>()
            var totalPages = 0
            try {
                valid.forEachIndexed { idx, pdfFile ->
                    context.contentResolver.openInputStream(pdfFile.uri)?.use { input ->
                        val srcDoc = PDDocument.load(input)
                        openSources.add(srcDoc)
                        totalPages += srcDoc.numberOfPages
                        merger.appendDocument(destDoc, srcDoc)
                    }
                    onProgress(((idx + 1).toFloat() / valid.size) * 0.8f)
                }
                val outName = "Merged_${timestamp()}.pdf"
                val (outUri, outSize) = saveOutput(context, outName, "application/pdf") { os ->
                    destDoc.save(os)
                }
                onProgress(1f)
                return@withContext ConversionResult(
                    outputUri = outUri,
                    fileName = outName,
                    mimeType = "application/pdf",
                    originalSizeBytes = totalOrig,
                    outputSizeBytes = outSize,
                    summary = "تم دمج ${valid.size} ملفات PDF ($totalPages صفحة) بدون فقدان جودة النص"
                )
            } finally {
                destDoc.close()
                openSources.forEach { runCatching { it.close() } }
            }
        }

        val totalOrig = valid.sumOf { it.sizeBytes }
        val doc = PdfDocument()
        var pageNum = 1

        try {
            valid.forEachIndexed { idx, file ->
                when {
                    file.isImage -> {
                        val bmp = decodeBitmapSafe(context, file.uri, maxDim = 2000)
                        val pageInfo = PdfDocument.PageInfo.Builder(bmp.width, bmp.height, pageNum++).create()
                        val page = doc.startPage(pageInfo)
                        page.canvas.drawColor(Color.WHITE)
                        page.canvas.drawBitmap(bmp, 0f, 0f, null)
                        doc.finishPage(page)
                        bmp.recycle()
                    }
                    file.isText -> {
                        val text = context.contentResolver.openInputStream(file.uri)
                            ?.bufferedReader()?.use { it.readText() } ?: ""
                        pageNum = drawTextPagesToPdf(doc, text.ifBlank { "(ملف فارغ)" }, pageNum)
                    }
                    file.isPdf -> {
                        context.contentResolver.openFileDescriptor(file.uri, "r")?.use { pfd ->
                            PdfRenderer(pfd).use { renderer ->
                                for (p in 0 until renderer.pageCount) {
                                    renderer.openPage(p).use { pdfPage ->
                                        val scale = 2
                                        val w = (pdfPage.width * scale).coerceAtMost(2000)
                                        val h = (pdfPage.height * scale).coerceAtMost(2800)
                                        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                                        bmp.eraseColor(Color.WHITE)
                                        pdfPage.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)

                                        val pageInfo = PdfDocument.PageInfo.Builder(w, h, pageNum++).create()
                                        val outPage = doc.startPage(pageInfo)
                                        outPage.canvas.drawBitmap(bmp, 0f, 0f, null)
                                        doc.finishPage(outPage)
                                        bmp.recycle()
                                    }
                                }
                            }
                        }
                    }
                }
                onProgress(((idx + 1).toFloat() / valid.size) * 0.85f)
            }

            val prefix = if (mergeMode) "Merged" else baseNameOf(valid.first().name)
            val outName = "${prefix}_${timestamp()}.pdf"
            val (outUri, outSize) = saveOutput(context, outName, "application/pdf") { os ->
                doc.writeTo(os)
            }
            onProgress(1f)
            ConversionResult(
                outputUri = outUri,
                fileName = outName,
                mimeType = "application/pdf",
                originalSizeBytes = totalOrig,
                outputSizeBytes = outSize,
                summary = "تم إنشاء PDF من ${pageNum - 1} صفحة في Downloads/FileAz"
            )
        } finally {
            doc.close()
        }
    }

    private fun drawTextPagesToPdf(doc: PdfDocument, text: String, startPageNum: Int): Int {
        val pageW = 595
        val pageH = 842
        val margin = 44
        val contentW = pageW - margin * 2
        val contentH = pageH - margin * 2

        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = 13.5f
        }

        val fullLayout = StaticLayout.Builder
            .obtain(text, 0, text.length, paint, contentW)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setLineSpacing(4f, 1.2f)
            .setIncludePad(true)
            .build()

        var pageNum = startPageNum
        var currentLine = 0
        val totalLines = fullLayout.lineCount

        while (currentLine < totalLines) {
            val pageTopY = fullLayout.getLineTop(currentLine)
            var lastLineOnPage = currentLine
            while (lastLineOnPage < totalLines &&
                fullLayout.getLineBottom(lastLineOnPage) - pageTopY <= contentH
            ) {
                lastLineOnPage++
            }
            if (lastLineOnPage == currentLine) lastLineOnPage++

            val sliceStart = fullLayout.getLineStart(currentLine)
            val sliceEnd = fullLayout.getLineEnd(lastLineOnPage - 1)
            val pageText = text.substring(sliceStart, sliceEnd)

            val pageLayout = StaticLayout.Builder
                .obtain(pageText, 0, pageText.length, paint, contentW)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setLineSpacing(4f, 1.2f)
                .setIncludePad(true)
                .build()

            val pageInfo = PdfDocument.PageInfo.Builder(pageW, pageH, pageNum++).create()
            val page = doc.startPage(pageInfo)
            page.canvas.drawColor(Color.WHITE)
            page.canvas.save()
            page.canvas.translate(margin.toFloat(), margin.toFloat())
            pageLayout.draw(page.canvas)
            page.canvas.restore()
            doc.finishPage(page)

            currentLine = lastLineOnPage
        }
        return pageNum
    }

    suspend fun pdfToPng(
        context: Context,
        files: List<SelectedFile>,
        onProgress: (Float) -> Unit
    ): ConversionResult = withContext(Dispatchers.IO) {
        val pdf = files.firstOrNull { it.isPdf }
            ?: throw IllegalArgumentException("اختر ملف PDF لتحويل صفحاته إلى صور PNG")

        val pfd = context.contentResolver.openFileDescriptor(pdf.uri, "r")
            ?: throw IllegalArgumentException("تعذّر فتح ملف PDF")

        pfd.use { descriptor ->
            PdfRenderer(descriptor).use { renderer ->
                val count = renderer.pageCount
                if (count <= 0) throw IllegalArgumentException("ملف PDF فارغ")

                if (count == 1) {
                    renderer.openPage(0).use { page ->
                        val w = (page.width * 2).coerceAtMost(2200)
                        val h = (page.height * 2).coerceAtMost(3000)
                        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                        bmp.eraseColor(Color.WHITE)
                        page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        onProgress(0.6f)
                        val outName = "${baseNameOf(pdf.name)}_page1_${timestamp()}.png"
                        val (outUri, outSize) = saveOutput(context, outName, "image/png") { os ->
                            bmp.compress(Bitmap.CompressFormat.PNG, 100, os)
                        }
                        bmp.recycle()
                        onProgress(1f)
                        ConversionResult(
                            outputUri = outUri,
                            fileName = outName,
                            mimeType = "image/png",
                            originalSizeBytes = pdf.sizeBytes,
                            outputSizeBytes = outSize,
                            summary = "تم تحويل صفحة PDF إلى صورة PNG عالية الدقة"
                        )
                    }
                } else {
                    val outName = "${baseNameOf(pdf.name)}_pages_${timestamp()}.zip"
                    val (outUri, outSize) = saveOutput(context, outName, "application/zip") { os ->
                        ZipOutputStream(os).use { zos ->
                            for (i in 0 until count) {
                                renderer.openPage(i).use { page ->
                                    val w = (page.width * 2).coerceAtMost(2000)
                                    val h = (page.height * 2).coerceAtMost(2800)
                                    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                                    bmp.eraseColor(Color.WHITE)
                                    page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                    val entryTitle = String.format(Locale.US, "page_%02d.png", i + 1)
                                    zos.putNextEntry(ZipEntry(entryTitle))
                                    bmp.compress(Bitmap.CompressFormat.PNG, 100, zos)
                                    zos.closeEntry()
                                    bmp.recycle()
                                }
                                onProgress((i + 1).toFloat() / count)
                            }
                        }
                    }
                    ConversionResult(
                        outputUri = outUri,
                        fileName = outName,
                        mimeType = "application/zip",
                        originalSizeBytes = pdf.sizeBytes,
                        outputSizeBytes = outSize,
                        summary = "تم تحويل $count صفحات من PDF إلى صور PNG داخل ملف ZIP"
                    )
                }
            }
        }
    }

    suspend fun filesToOneZip(
        context: Context,
        files: List<SelectedFile>,
        onProgress: (Float) -> Unit
    ): ConversionResult = withContext(Dispatchers.IO) {
        if (files.isEmpty()) throw IllegalArgumentException("اختر ملفًا واحدًا على الأقل لضغطه")

        val totalOrig = files.sumOf { it.sizeBytes }
        val base = if (files.size == 1) baseNameOf(files.first().name) else "FileAz_Bundle"
        val outName = "${base}_${timestamp()}.zip"
        val usedNames = mutableSetOf<String>()

        val (outUri, outSize) = saveOutput(context, outName, "application/zip") { os ->
            ZipOutputStream(os).use { zos ->
                val buffer = ByteArray(16 * 1024)
                files.forEachIndexed { idx, file ->
                    var entryName = file.name
                    var counter = 1
                    while (!usedNames.add(entryName)) {
                        val b = file.name.substringBeforeLast('.')
                        val e = file.name.substringAfterLast('.', "")
                        entryName = if (e.isNotEmpty()) "${b}_$counter.$e" else "${b}_$counter"
                        counter++
                    }
                    zos.putNextEntry(ZipEntry(entryName))
                    context.contentResolver.openInputStream(file.uri)?.use { input ->
                        var read: Int
                        while (input.read(buffer).also { read = it } != -1) {
                            zos.write(buffer, 0, read)
                        }
                    }
                    zos.closeEntry()
                    onProgress((idx + 1).toFloat() / files.size)
                }
            }
        }

        ConversionResult(
            outputUri = outUri,
            fileName = outName,
            mimeType = "application/zip",
            originalSizeBytes = totalOrig,
            outputSizeBytes = outSize,
            summary = "تم ضغط ${files.size} ملف/ملفات داخل أرشيف ZIP واحد"
        )
    }

    suspend fun unzipArchive(
        context: Context,
        files: List<SelectedFile>,
        onProgress: (Float) -> Unit
    ): ConversionResult = withContext(Dispatchers.IO) {
        val zipFile = files.firstOrNull { it.isZip }
            ?: throw IllegalArgumentException("اختر ملف ZIP لفك ضغطه")

        var extractedCount = 0
        var lastUri: Uri = zipFile.uri
        var lastName = zipFile.name
        var lastMime = "application/octet-stream"
        var totalExtractedBytes = 0L

        context.contentResolver.openInputStream(zipFile.uri)?.use { input ->
            ZipInputStream(input).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    if (!entry.isDirectory) {
                        val safeName = File(entry.name).name.ifBlank { "item_$extractedCount" }
                        val ext = safeName.substringAfterLast('.', "").lowercase(Locale.ROOT)
                        val mime = when (ext) {
                            "jpg", "jpeg" -> "image/jpeg"
                            "png" -> "image/png"
                            "webp" -> "image/webp"
                            "pdf" -> "application/pdf"
                            "txt", "md", "json", "csv" -> "text/plain"
                            "mp4" -> "video/mp4"
                            "mp3" -> "audio/mpeg"
                            else -> "application/octet-stream"
                        }
                        val baos = ByteArrayOutputStream()
                        val buf = ByteArray(8192)
                        var len: Int
                        while (zis.read(buf).also { len = it } != -1) {
                            baos.write(buf, 0, len)
                        }
                        val data = baos.toByteArray()
                        val (uri, size) = saveOutput(context, safeName, mime) { os ->
                            os.write(data)
                        }
                        lastUri = uri
                        lastName = safeName
                        lastMime = mime
                        totalExtractedBytes += size
                        extractedCount++
                        onProgress((extractedCount % 10) / 10f)
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }
        }

        if (extractedCount == 0) throw IllegalArgumentException("ملف ZIP فارغ أو غير صالح")
        onProgress(1f)
        ConversionResult(
            outputUri = lastUri,
            fileName = if (extractedCount == 1) lastName else "$extractedCount ملفات مستخرجة",
            mimeType = lastMime,
            originalSizeBytes = zipFile.sizeBytes,
            outputSizeBytes = totalExtractedBytes,
            summary = "تم استخراج $extractedCount ملفات إلى مجلد Downloads/FileAz"
        )
    }

    suspend fun filesToTxt(
        context: Context,
        files: List<SelectedFile>,
        onProgress: (Float) -> Unit
    ): ConversionResult = withContext(Dispatchers.IO) {
        val supported = files.filter { it.isPdf || it.isText }
        if (supported.isEmpty()) {
            throw IllegalArgumentException("اختر ملف PDF أو ملفًا نصيًا (TXT, MD, JSON, CSV, HTML) لتحويله إلى TXT")
        }

        val hasPdf = supported.any { it.isPdf }
        if (hasPdf) ensurePdfBox(context)

        val totalOrig = supported.sumOf { it.sizeBytes }
        val sb = StringBuilder()
        var extractedPdfPages = 0

        supported.forEachIndexed { fileIdx, file ->
            if (supported.size > 1) {
                sb.append("=== ").append(file.name).append(" ===\n\n")
            }

            if (file.isPdf) {
                val inputStream = context.contentResolver.openInputStream(file.uri)
                    ?: throw IllegalArgumentException("تعذّر قراءة ملف PDF: ${file.name}")

                inputStream.use { stream ->
                    PDDocument.load(stream).use { doc ->
                        val pageCount = doc.numberOfPages
                        val stripper = PDFTextStripper().apply {
                            sortByPosition = true
                        }
                        for (p in 1..pageCount) {
                            stripper.startPage = p
                            stripper.endPage = p
                            val rawPage = stripper.getText(doc) ?: ""
                            val normalized = Normalizer.normalize(rawPage, Normalizer.Form.NFKC)
                                .replace("\u0000", "")
                                .trim()
                            if (normalized.isNotEmpty()) {
                                if (pageCount > 1) {
                                    sb.append("--- صفحة ").append(p).append(" ---\n")
                                }
                                sb.append(normalized).append("\n\n")
                                extractedPdfPages++
                            }
                            val fileFrac = (fileIdx.toFloat() + (p.toFloat() / pageCount.coerceAtLeast(1))) / supported.size
                            onProgress((fileFrac * 0.9f).coerceIn(0.05f, 0.92f))
                        }
                    }
                }
            } else {
                val raw = context.contentResolver.openInputStream(file.uri)?.bufferedReader()?.use { it.readText() } ?: ""
                val cleaned = if (file.extension == "html" || file.extension == "xml") {
                    raw.replace(Regex("<[^>]*>"), " ").replace(Regex("\\s+"), " ").trim()
                } else {
                    raw
                }
                sb.append(cleaned).append("\n\n")
                onProgress(((fileIdx + 1).toFloat() / supported.size) * 0.9f)
            }
        }

        val finalText = sb.toString().trim()
        if (finalText.isEmpty()) {
            throw IllegalArgumentException(
                "هذا الـ PDF عبارة عن صفحات مصوّرة (سكان) بدون طبقة نصية قابلة للاستخراج. يمكنك تحويله إلى صور من خيار PDF→PNG."
            )
        }

        val outName = "${baseNameOf(supported.first().name)}_${timestamp()}.txt"
        val bytes = finalText.toByteArray(Charsets.UTF_8)
        val (outUri, outSize) = saveOutput(context, outName, "text/plain") { os ->
            os.write(bytes)
        }
        onProgress(1f)

        val summaryMsg = if (hasPdf) {
            "تم استخراج النص من $extractedPdfPages صفحة إلى ملف TXT وحُفظ في Downloads/FileAz"
        } else {
            "تم تحويل/دمج النصوص في ملف TXT بنجاح"
        }

        ConversionResult(
            outputUri = outUri,
            fileName = outName,
            mimeType = "text/plain",
            originalSizeBytes = totalOrig,
            outputSizeBytes = outSize,
            summary = summaryMsg
        )
    }

    suspend fun rotateImage90(
        context: Context,
        files: List<SelectedFile>,
        onProgress: (Float) -> Unit
    ): ConversionResult = withContext(Dispatchers.IO) {
        val img = files.firstOrNull { it.isImage }
            ?: throw IllegalArgumentException("اختر صورة لتدويرها")

        onProgress(0.25f)
        val src = decodeBitmapSafe(context, img.uri)
        val matrix = Matrix().apply { postRotate(90f) }
        val rotated = Bitmap.createBitmap(src, 0, 0, src.width, src.height, matrix, true)
        src.recycle()
        onProgress(0.7f)

        val outName = "${baseNameOf(img.name)}_rot90_${timestamp()}.jpg"
        val (outUri, outSize) = saveOutput(context, outName, "image/jpeg") { os ->
            rotated.compress(Bitmap.CompressFormat.JPEG, 92, os)
        }
        rotated.recycle()
        onProgress(1f)
        ConversionResult(
            outputUri = outUri,
            fileName = outName,
            mimeType = "image/jpeg",
            originalSizeBytes = img.sizeBytes,
            outputSizeBytes = outSize,
            summary = "تم تدوير الصورة 90° وحفظها في Downloads/FileAz"
        )
    }

    suspend fun halfSizeImage(
        context: Context,
        files: List<SelectedFile>,
        onProgress: (Float) -> Unit
    ): ConversionResult = withContext(Dispatchers.IO) {
        val img = files.firstOrNull { it.isImage }
            ?: throw IllegalArgumentException("اختر صورة لتصغير أبعادها إلى النصف")

        onProgress(0.25f)
        val src = decodeBitmapSafe(context, img.uri, maxDim = 4000)
        val newW = (src.width / 2).coerceAtLeast(1)
        val newH = (src.height / 2).coerceAtLeast(1)
        val scaled = Bitmap.createScaledBitmap(src, newW, newH, true)
        src.recycle()
        onProgress(0.7f)

        val outName = "${baseNameOf(img.name)}_50pct_${timestamp()}.jpg"
        val (outUri, outSize) = saveOutput(context, outName, "image/jpeg") { os ->
            scaled.compress(Bitmap.CompressFormat.JPEG, 88, os)
        }
        scaled.recycle()
        onProgress(1f)
        ConversionResult(
            outputUri = outUri,
            fileName = outName,
            mimeType = "image/jpeg",
            originalSizeBytes = img.sizeBytes,
            outputSizeBytes = outSize,
            summary = "تم تصغير الأبعاد إلى ${newW}×${newH} بكسل (50%)"
        )
    }

    suspend fun compressImageSmart(
        context: Context,
        files: List<SelectedFile>,
        onProgress: (Float) -> Unit
    ): ConversionResult = convertImagesFormat(
        context = context,
        files = files,
        targetExt = "jpg",
        quality = 52,
        onProgress = onProgress
    )

    suspend fun mergeImagesVertical(
        context: Context,
        files: List<SelectedFile>,
        onProgress: (Float) -> Unit
    ): ConversionResult = withContext(Dispatchers.IO) {
        val imgs = files.filter { it.isImage }
        if (imgs.size < 2) throw IllegalArgumentException("اختر صورتين أو أكثر لدمجهما معًا")

        val totalOrig = imgs.sumOf { it.sizeBytes }
        val decoded = imgs.mapIndexed { idx, f ->
            onProgress((idx + 1).toFloat() / imgs.size * 0.45f)
            decodeBitmapSafe(context, f.uri, maxDim = 1600)
        }

        val targetW = decoded.maxOf { it.width }.coerceAtMost(1600)
        val resized = decoded.map { bmp ->
            val ratio = targetW.toFloat() / bmp.width.toFloat()
            val newH = (bmp.height * ratio).toInt().coerceAtLeast(1)
            val s = Bitmap.createScaledBitmap(bmp, targetW, newH, true)
            if (s != bmp) bmp.recycle()
            s
        }

        val totalH = resized.sumOf { it.height }
        val resultBmp = Bitmap.createBitmap(targetW, totalH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(resultBmp)
        canvas.drawColor(Color.WHITE)
        var yOffset = 0f
        resized.forEach { bmp ->
            canvas.drawBitmap(bmp, 0f, yOffset, null)
            yOffset += bmp.height
            bmp.recycle()
        }
        onProgress(0.8f)

        val outName = "Merged_Images_${timestamp()}.jpg"
        val (outUri, outSize) = saveOutput(context, outName, "image/jpeg") { os ->
            resultBmp.compress(Bitmap.CompressFormat.JPEG, 90, os)
        }
        resultBmp.recycle()
        onProgress(1f)
        ConversionResult(
            outputUri = outUri,
            fileName = outName,
            mimeType = "image/jpeg",
            originalSizeBytes = totalOrig,
            outputSizeBytes = outSize,
            summary = "تم دمج ${imgs.size} صور في صورة واحدة (${targetW}×${totalH})"
        )
    }

    suspend fun applyFilter(
        context: Context,
        files: List<SelectedFile>,
        mode: FilterMode,
        onProgress: (Float) -> Unit
    ): ConversionResult = withContext(Dispatchers.IO) {
        val img = files.firstOrNull { it.isImage }
            ?: throw IllegalArgumentException("اختر صورة لتطبيق الفلتر عليها")

        onProgress(0.25f)
        val src = decodeBitmapSafe(context, img.uri)
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val cm = ColorMatrix()

        when (mode) {
            FilterMode.GRAYSCALE -> cm.setSaturation(0f)
            FilterMode.VIVID -> cm.setSaturation(1.55f)
            FilterMode.HIGH_CONTRAST -> {
                val c = 1.35f
                val t = (-0.5f * c + 0.5f) * 255f
                cm.set(floatArrayOf(
                    c, 0f, 0f, 0f, t,
                    0f, c, 0f, 0f, t,
                    0f, 0f, c, 0f, t,
                    0f, 0f, 0f, 1f, 0f
                ))
            }
            FilterMode.WARM -> {
                cm.set(floatArrayOf(
                    1.15f, 0f, 0f, 0f, 10f,
                    0f, 1.05f, 0f, 0f, 5f,
                    0f, 0f, 0.85f, 0f, 0f,
                    0f, 0f, 0f, 1f, 0f
                ))
            }
        }

        val paint = Paint().apply { colorFilter = ColorMatrixColorFilter(cm) }
        canvas.drawBitmap(src, 0f, 0f, paint)
        src.recycle()
        onProgress(0.75f)

        val outName = "${baseNameOf(img.name)}_${mode.name.lowercase(Locale.ROOT)}_${timestamp()}.jpg"
        val (outUri, outSize) = saveOutput(context, outName, "image/jpeg") { os ->
            out.compress(Bitmap.CompressFormat.JPEG, 92, os)
        }
        out.recycle()
        onProgress(1f)
        ConversionResult(
            outputUri = outUri,
            fileName = outName,
            mimeType = "image/jpeg",
            originalSizeBytes = img.sizeBytes,
            outputSizeBytes = outSize,
            summary = "تم تطبيق فلتر (${mode.label}) بنجاح"
        )
    }

    suspend fun cropImageNormalized(
        context: Context,
        file: SelectedFile,
        leftFrac: Float,
        topFrac: Float,
        rightFrac: Float,
        bottomFrac: Float,
        onProgress: (Float) -> Unit
    ): ConversionResult = withContext(Dispatchers.IO) {
        onProgress(0.2f)
        val src = decodeBitmapSafe(context, file.uri, maxDim = 3000)
        val x = (leftFrac.coerceIn(0f, 0.95f) * src.width).toInt()
        val y = (topFrac.coerceIn(0f, 0.95f) * src.height).toInt()
        val r = (rightFrac.coerceIn(leftFrac + 0.05f, 1f) * src.width).toInt()
        val b = (bottomFrac.coerceIn(topFrac + 0.05f, 1f) * src.height).toInt()
        val w = (r - x).coerceAtLeast(1)
        val h = (b - y).coerceAtLeast(1)

        val cropped = Bitmap.createBitmap(src, x, y, w, h)
        src.recycle()
        onProgress(0.7f)

        val outName = "${baseNameOf(file.name)}_crop_${timestamp()}.jpg"
        val (outUri, outSize) = saveOutput(context, outName, "image/jpeg") { os ->
            cropped.compress(Bitmap.CompressFormat.JPEG, 94, os)
        }
        cropped.recycle()
        onProgress(1f)
        ConversionResult(
            outputUri = outUri,
            fileName = outName,
            mimeType = "image/jpeg",
            originalSizeBytes = file.sizeBytes,
            outputSizeBytes = outSize,
            summary = "تم قص الصورة إلى ${w}×${h} بكسل وحفظها بنجاح"
        )
    }
}
