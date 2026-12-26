package com.fileaz.app.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.BubbleChart
import androidx.compose.material.icons.rounded.BurstMode
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Compress
import androidx.compose.material.icons.rounded.Crop
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Photo
import androidx.compose.material.icons.rounded.PhotoSizeSelectLarge
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.RotateRight
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Unarchive
import androidx.compose.material.icons.rounded.ViewAgenda
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.fileaz.app.engine.ConversionResult
import com.fileaz.app.engine.FileEngine
import com.fileaz.app.engine.FilterMode
import com.fileaz.app.engine.SelectedFile
import com.fileaz.app.engine.SharedFileStore
import com.fileaz.app.engine.WheelActionId
import com.fileaz.app.engine.WheelMode
import com.fileaz.app.engine.WheelSlice
import com.fileaz.app.engine.formatFileSize
import com.fileaz.app.overlay.FloatingWheelService
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale

@Composable
fun MainScreen(
    selectedFiles: List<SelectedFile>,
    onAddUris: (List<Uri>) -> Unit,
    onRemoveFile: (SelectedFile) -> Unit,
    onClearFiles: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    var wheelMode by remember { mutableStateOf(WheelMode.CONVERT) }
    var isProcessing by remember { mutableStateOf(false) }
    var progress by remember { mutableFloatStateOf(0f) }
    var showSuccessTick by remember { mutableStateOf(false) }
    val lastResult by SharedFileStore.lastResult
    val history = SharedFileStore.history

    var cropTarget by remember { mutableStateOf<SelectedFile?>(null) }
    var showFilterPicker by remember { mutableStateOf(false) }

    var bubbleActive by remember {
        mutableStateOf(FloatingWheelService.isRunning || (FloatingWheelService.isBubblePrefEnabled(context) && Settings.canDrawOverlays(context)))
    }
    var waitingForOverlayPerm by remember { mutableStateOf(false) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                val hasPerm = Settings.canDrawOverlays(context)
                if (waitingForOverlayPerm && hasPerm) {
                    waitingForOverlayPerm = false
                    FloatingWheelService.sendAction(context, FloatingWheelService.ACTION_START)
                    bubbleActive = true
                } else {
                    bubbleActive = FloatingWheelService.isRunning && hasPerm
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            onAddUris(uris)
        }
    }

    val convertSlices = remember {
        listOf(
            WheelSlice(WheelActionId.TO_PNG, "PNG", "صورة", Icons.Rounded.Image, 0xFF3B82F6),
            WheelSlice(WheelActionId.TO_JPG, "JPG", "صورة", Icons.Rounded.Photo, 0xFFE53935),
            WheelSlice(WheelActionId.TO_WEBP, "WEBP", "خفيف", Icons.Rounded.BurstMode, 0xFF10B981),
            WheelSlice(WheelActionId.TO_PDF, "PDF", "صور/نص", Icons.Rounded.PictureAsPdf, 0xFFEF4444),
            WheelSlice(WheelActionId.MERGE_PDF, "دمج PDF", "Merge", Icons.Rounded.Layers, 0xFFF59E0B),
            WheelSlice(WheelActionId.PDF_TO_PNG, "PDF→PNG", "صفحات", Icons.Rounded.PhotoSizeSelectLarge, 0xFF8B5CF6),
            WheelSlice(WheelActionId.TO_TXT, "TXT", "PDF/نص", Icons.Rounded.Description, 0xFF06B6D4),
            WheelSlice(WheelActionId.ONE_ZIP, "One ZIP", "ضغط", Icons.Rounded.Archive, 0xFF22C55E)
        )
    }

    val editSlices = remember {
        listOf(
            WheelSlice(WheelActionId.CROP_IMAGE, "قص", "Crop", Icons.Rounded.Crop, 0xFF3B82F6),
            WheelSlice(WheelActionId.ROTATE_90, "تدوير 90°", "Rotate", Icons.Rounded.RotateRight, 0xFF06B6D4),
            WheelSlice(WheelActionId.COMPRESS_IMAGE, "ضغط صورة", "Compress", Icons.Rounded.Compress, 0xFF22C55E),
            WheelSlice(WheelActionId.HALF_SIZE, "نصف الحجم", "50%", Icons.Rounded.PhotoSizeSelectLarge, 0xFFF59E0B),
            WheelSlice(WheelActionId.MERGE_IMAGES, "دمج صور", "Merge", Icons.Rounded.ViewAgenda, 0xFFEC4899),
            WheelSlice(WheelActionId.FILTER_BW, "فلاتر", "Edit", Icons.Rounded.AutoFixHigh, 0xFF8B5CF6),
            WheelSlice(WheelActionId.UNZIP_ARCHIVE, "فك ZIP", "Unzip", Icons.Rounded.Unarchive, 0xFF14B8A6),
            WheelSlice(WheelActionId.EDIT_ONE_ZIP, "One ZIP", "أرشيف", Icons.Rounded.Archive, 0xFFE53935)
        )
    }

    fun toggleFloatingBubble(enable: Boolean) {
        if (enable) {
            if (!Settings.canDrawOverlays(context)) {
                waitingForOverlayPerm = true
                Toast.makeText(
                    context,
                    "فعّل إذن الظهور فوق التطبيقات الأخرى لـ FileAz ثم ارجع",
                    Toast.LENGTH_LONG
                ).show()
                val intent = Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:${context.packageName}")
                )
                runCatching { context.startActivity(intent) }
                return
            }
            FloatingWheelService.sendAction(context, FloatingWheelService.ACTION_START)
            bubbleActive = true
        } else {
            FloatingWheelService.sendAction(context, FloatingWheelService.ACTION_STOP)
            bubbleActive = false
        }
    }

    fun runTask(block: suspend ((Float) -> Unit) -> ConversionResult) {
        if (selectedFiles.isEmpty()) {
            Toast.makeText(context, "اختر ملفًا أو أكثر أولاً", Toast.LENGTH_SHORT).show()
            filePicker.launch(arrayOf("*/*"))
            return
        }
        scope.launch {
            isProcessing = true
            showSuccessTick = false
            progress = 0.08f
            try {
                val res = block { p -> progress = p }
                progress = 1f
                showSuccessTick = true
                SharedFileStore.recordResult(res)
                delay(1100)
                showSuccessTick = false
            } catch (e: Exception) {
                Toast.makeText(context, e.message ?: "حدث خطأ أثناء المعالجة", Toast.LENGTH_LONG).show()
            } finally {
                isProcessing = false
                progress = 0f
            }
        }
    }

    fun handleSlice(slice: WheelSlice) {
        if (selectedFiles.isEmpty()) {
            filePicker.launch(arrayOf("*/*"))
            return
        }
        when (slice.id) {
            WheelActionId.TO_PNG -> runTask { p -> FileEngine.convertImagesFormat(context, selectedFiles, "png", 100, p) }
            WheelActionId.TO_JPG -> runTask { p -> FileEngine.convertImagesFormat(context, selectedFiles, "jpg", 92, p) }
            WheelActionId.TO_WEBP -> runTask { p -> FileEngine.convertImagesFormat(context, selectedFiles, "webp", 85, p) }
            WheelActionId.TO_PDF -> runTask { p -> FileEngine.imagesOrPdfsToPdf(context, selectedFiles, false, p) }
            WheelActionId.MERGE_PDF -> runTask { p -> FileEngine.imagesOrPdfsToPdf(context, selectedFiles, true, p) }
            WheelActionId.PDF_TO_PNG -> runTask { p -> FileEngine.pdfToPng(context, selectedFiles, p) }
            WheelActionId.TO_TXT -> runTask { p -> FileEngine.filesToTxt(context, selectedFiles, p) }
            WheelActionId.ONE_ZIP, WheelActionId.EDIT_ONE_ZIP ->
                runTask { p -> FileEngine.filesToOneZip(context, selectedFiles, p) }
            WheelActionId.ROTATE_90 -> runTask { p -> FileEngine.rotateImage90(context, selectedFiles, p) }
            WheelActionId.HALF_SIZE -> runTask { p -> FileEngine.halfSizeImage(context, selectedFiles, p) }
            WheelActionId.COMPRESS_IMAGE -> runTask { p -> FileEngine.compressImageSmart(context, selectedFiles, p) }
            WheelActionId.MERGE_IMAGES -> runTask { p -> FileEngine.mergeImagesVertical(context, selectedFiles, p) }
            WheelActionId.UNZIP_ARCHIVE -> runTask { p -> FileEngine.unzipArchive(context, selectedFiles, p) }
            WheelActionId.CROP_IMAGE -> {
                val img = selectedFiles.firstOrNull { it.isImage }
                if (img == null) {
                    Toast.makeText(context, "اختر صورة لقصها", Toast.LENGTH_SHORT).show()
                } else {
                    cropTarget = img
                }
            }
            WheelActionId.FILTER_BW -> {
                val img = selectedFiles.firstOrNull { it.isImage }
                if (img == null) {
                    Toast.makeText(context, "اختر صورة لتطبيق الفلاتر عليها", Toast.LENGTH_SHORT).show()
                } else {
                    showFilterPicker = true
                }
            }
        }
    }

    val centerTitle = when {
        selectedFiles.isEmpty() -> "اختر ملف"
        selectedFiles.size == 1 -> "\u200E1 × ${selectedFiles.first().extension.uppercase(Locale.ROOT).ifBlank { "FILE" }}"
        else -> "${selectedFiles.size} ملفات"
    }
    val centerSubtitle = when {
        selectedFiles.isEmpty() -> "أو شارك ملفًا للتطبيق"
        selectedFiles.size == 1 -> "\u200E${formatFileSize(selectedFiles.first().sizeBytes)}"
        else -> "\u200E${formatFileSize(selectedFiles.sumOf { it.sizeBytes })}"
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = BgDark
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp),
            contentPadding = PaddingValues(top = 18.dp, bottom = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column {
                        Text(
                            text = "FileAz",
                            color = TextPrimary,
                            fontSize = 22.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                        Text(
                            text = "تحويل وضغط وتعديل فوري • بدون إنترنت",
                            color = TextSecondary,
                            fontSize = 12.sp
                        )
                    }

                    Button(
                        onClick = { filePicker.launch(arrayOf("*/*")) },
                        colors = ButtonDefaults.buttonColors(containerColor = AccentBlue),
                        shape = RoundedCornerShape(14.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("ملفات", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    }
                }
                Spacer(modifier = Modifier.height(12.dp))
            }

            // Floating Bubble Toggle Card
            item {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(
                            1.dp,
                            if (bubbleActive) AccentGreen.copy(alpha = 0.55f) else SliceBorder,
                            RoundedCornerShape(16.dp)
                        ),
                    colors = CardDefaults.cardColors(containerColor = SurfaceDark),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(
                                    (if (bubbleActive) AccentGreen else AccentBlue).copy(alpha = 0.16f)
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.BubbleChart,
                                contentDescription = null,
                                tint = if (bubbleActive) AccentGreen else AccentBlue
                            )
                        }
                        Spacer(modifier = Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "الدائرة العائمة خارج التطبيق",
                                color = TextPrimary,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = if (bubbleActive) "مفعّلة • كرة صغيرة على حافة الشاشة" else "كرة مصغّرة تُفتح بلمسة فوق أي تطبيق",
                                color = if (bubbleActive) AccentGreen else TextSecondary,
                                fontSize = 11.sp
                            )
                        }
                        Switch(
                            checked = bubbleActive,
                            onCheckedChange = { toggleFloatingBubble(it) },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = Color.White,
                                checkedTrackColor = AccentGreen
                            )
                        )
                    }
                }
                Spacer(modifier = Modifier.height(12.dp))
            }

            item {
                if (selectedFiles.isNotEmpty()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "الملفات المحددة (${selectedFiles.size})",
                            color = TextSecondary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium
                        )
                        TextButton(onClick = onClearFiles) {
                            Text("مسح الكل", color = AccentRed, fontSize = 12.sp)
                        }
                    }
                    LazyRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(selectedFiles) { file ->
                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(SurfaceDark)
                                    .border(1.dp, SliceBorder, RoundedCornerShape(12.dp))
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = file.extension.uppercase(Locale.ROOT).ifBlank { "FILE" },
                                    color = AccentBlue,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.ExtraBold
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = file.name,
                                    color = TextPrimary,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.width(130.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "Remove",
                                    tint = TextSecondary,
                                    modifier = Modifier
                                        .size(16.dp)
                                        .clickable { onRemoveFile(file) }
                                )
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                } else {
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { filePicker.launch(arrayOf("*/*")) },
                        colors = CardDefaults.cardColors(containerColor = SurfaceDark),
                        shape = RoundedCornerShape(16.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(CircleShape)
                                    .background(AccentBlue.copy(alpha = 0.15f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.FolderOpen,
                                    contentDescription = null,
                                    tint = AccentBlue
                                )
                            }
                            Spacer(modifier = Modifier.width(12.dp))
                            Column {
                                Text(
                                    text = "اختر ملفاتك أو شاركها من أي تطبيق",
                                    color = TextPrimary,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "يدعم الصور، PDF⇄TXT، دمج PDF، وضغط ZIP",
                                    color = TextSecondary,
                                    fontSize = 11.sp
                                )
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                }
            }

            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth(0.86f)
                        .clip(RoundedCornerShape(16.dp))
                        .background(SurfaceDark)
                        .border(1.dp, SliceBorder, RoundedCornerShape(16.dp))
                        .padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    WheelMode.entries.forEach { m ->
                        val active = wheelMode == m
                        val activeBg = if (m == WheelMode.CONVERT) AccentRed else AccentBlue
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (active) activeBg else Color.Transparent)
                                .clickable { wheelMode = m }
                                .padding(vertical = 10.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = m.titleAr,
                                color = if (active) Color.White else TextSecondary,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
            }

            item {
                RadialWheel(
                    slices = if (wheelMode == WheelMode.CONVERT) convertSlices else editSlices,
                    mode = wheelMode,
                    centerTitle = centerTitle,
                    centerSubtitle = centerSubtitle,
                    isProcessing = isProcessing,
                    progress = progress,
                    showSuccessTick = showSuccessTick,
                    onSliceSelected = { slice -> handleSlice(slice) },
                    onCenterTapped = {
                        if (selectedFiles.isEmpty()) {
                            filePicker.launch(arrayOf("*/*"))
                        } else {
                            wheelMode = if (wheelMode == WheelMode.CONVERT) WheelMode.EDIT else WheelMode.CONVERT
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp)
                )
            }

            item {
                AnimatedVisibility(visible = lastResult != null) {
                    lastResult?.let { res ->
                        Spacer(modifier = Modifier.height(10.dp))
                        ResultCard(
                            result = res,
                            onOpen = { openUri(context, res.outputUri, res.mimeType) },
                            onShare = { shareUri(context, res.outputUri, res.mimeType) }
                        )
                    }
                }
            }

            if (history.size > 1) {
                item {
                    Spacer(modifier = Modifier.height(16.dp))
                    Text(
                        text = "التحويلات الأخيرة",
                        color = TextSecondary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                }
                items(history.drop(1).take(10)) { itemRes ->
                    ResultCard(
                        result = itemRes,
                        onOpen = { openUri(context, itemRes.outputUri, itemRes.mimeType) },
                        onShare = { shareUri(context, itemRes.outputUri, itemRes.mimeType) },
                        modifier = Modifier.padding(bottom = 8.dp)
                    )
                }
            }
        }
    }

    cropTarget?.let { target ->
        InteractiveCropDialog(
            file = target,
            onDismiss = { cropTarget = null },
            onConfirmCrop = { l, t, r, b ->
                cropTarget = null
                runTask { p -> FileEngine.cropImageNormalized(context, target, l, t, r, b, p) }
            }
        )
    }

    if (showFilterPicker) {
        AlertDialog(
            onDismissRequest = { showFilterPicker = false },
            containerColor = SurfaceDark,
            title = { Text("اختر فلتر الصورة", color = TextPrimary, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterMode.entries.forEach { fm ->
                        Button(
                            onClick = {
                                showFilterPicker = false
                                runTask { p -> FileEngine.applyFilter(context, selectedFiles, fm, p) }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = SliceDark),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(fm.label, color = TextPrimary)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showFilterPicker = false }) {
                    Text("إغلاق", color = TextSecondary)
                }
            }
        )
    }
}

@Composable
private fun ResultCard(
    result: ConversionResult,
    onOpen: () -> Unit,
    onShare: () -> Unit,
    modifier: Modifier = Modifier
) {
    val extBadge = result.fileName.substringAfterLast('.', "FILE").uppercase(Locale.ROOT)
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = SurfaceDark),
        shape = RoundedCornerShape(16.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(AccentGreen.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.DownloadDone,
                    contentDescription = null,
                    tint = AccentGreen
                )
            }
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(AccentBlue.copy(alpha = 0.22f))
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = extBadge,
                            color = AccentBlue,
                            fontSize = 9.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = result.fileName,
                        color = TextPrimary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text(
                    text = result.summary,
                    color = TextSecondary,
                    fontSize = 11.sp,
                    maxLines = 2
                )
                val sizeCompare = if (result.originalSizeBytes > 0) {
                    "\u200E${formatFileSize(result.originalSizeBytes)} → ${formatFileSize(result.outputSizeBytes)}"
                } else {
                    "\u200E${formatFileSize(result.outputSizeBytes)}"
                }
                Text(
                    text = sizeCompare,
                    color = AccentGreen,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
            IconButton(onClick = onOpen) {
                Icon(Icons.Rounded.Visibility, contentDescription = "Open", tint = AccentBlue)
            }
            IconButton(onClick = onShare) {
                Icon(Icons.Rounded.Share, contentDescription = "Share", tint = TextPrimary)
            }
        }
    }
}

private fun openUri(context: Context, uri: Uri, mimeType: String) {
    val intent = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(uri, mimeType)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    runCatching {
        context.startActivity(Intent.createChooser(intent, "فتح الملف باستخدام"))
    }.onFailure {
        Toast.makeText(context, "لا يوجد تطبيق مثبت لفتح هذا النوع من الملفات", Toast.LENGTH_SHORT).show()
    }
}

private fun shareUri(context: Context, uri: Uri, mimeType: String) {
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = mimeType
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(intent, "مشاركة الملف"))
}
