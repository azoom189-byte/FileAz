package com.fileaz.app.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.fileaz.app.engine.FileEngine
import com.fileaz.app.engine.SelectedFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs

@Composable
fun InteractiveCropDialog(
    file: SelectedFile,
    onDismiss: () -> Unit,
    onConfirmCrop: (left: Float, top: Float, right: Float, bottom: Float) -> Unit
) {
    val context = LocalContext.current
    var previewBitmap by remember(file.uri) { mutableStateOf<Bitmap?>(null) }

    var left by remember { mutableFloatStateOf(0.1f) }
    var top by remember { mutableFloatStateOf(0.1f) }
    var right by remember { mutableFloatStateOf(0.9f) }
    var bottom by remember { mutableFloatStateOf(0.9f) }
    var selectedPreset by remember { mutableStateOf("Free") }

    LaunchedEffect(file.uri) {
        previewBitmap = withContext(Dispatchers.IO) {
            runCatching { FileEngine.decodeBitmapSafe(context, file.uri, maxDim = 1080) }.getOrNull()
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .padding(14.dp),
            shape = RoundedCornerShape(22.dp),
            color = SurfaceDark
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = "قص الصورة",
                    color = TextPrimary,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.height(4.dp))
                val bmp = previewBitmap
                val cropW = if (bmp != null) ((right - left) * bmp.width).toInt() else 0
                val cropH = if (bmp != null) ((bottom - top) * bmp.height).toInt() else 0
                Text(
                    text = if (bmp != null) "\u200E$cropW × $cropH px  •  اسحب زوايا الإطار" else "جاري تحميل الصورة...",
                    color = TextSecondary,
                    fontSize = 12.sp
                )

                Spacer(modifier = Modifier.height(12.dp))

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .background(BgDark, RoundedCornerShape(14.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    if (bmp != null) {
                        val imgRatio = bmp.width.toFloat() / bmp.height.toFloat()
                        Box(
                            modifier = Modifier
                                .aspectRatio(imgRatio)
                                .fillMaxSize()
                        ) {
                            Image(
                                bitmap = bmp.asImageBitmap(),
                                contentDescription = "Crop preview",
                                contentScale = ContentScale.FillBounds,
                                modifier = Modifier.fillMaxSize()
                            )

                            Canvas(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .pointerInput(Unit) {
                                        var activeCorner = 0
                                        detectDragGestures(
                                            onDragStart = { pos ->
                                                val fx = pos.x / size.width
                                                val fy = pos.y / size.height
                                                val threshold = 0.14f
                                                activeCorner = when {
                                                    abs(fx - left) < threshold && abs(fy - top) < threshold -> 1
                                                    abs(fx - right) < threshold && abs(fy - top) < threshold -> 2
                                                    abs(fx - left) < threshold && abs(fy - bottom) < threshold -> 3
                                                    abs(fx - right) < threshold && abs(fy - bottom) < threshold -> 4
                                                    fx in left..right && fy in top..bottom -> 5
                                                    else -> 0
                                                }
                                            },
                                            onDrag = { _, dragAmount ->
                                                val dx = dragAmount.x / size.width
                                                val dy = dragAmount.y / size.height
                                                val minSize = 0.12f
                                                when (activeCorner) {
                                                    1 -> {
                                                        left = (left + dx).coerceIn(0f, right - minSize)
                                                        top = (top + dy).coerceIn(0f, bottom - minSize)
                                                    }
                                                    2 -> {
                                                        right = (right + dx).coerceIn(left + minSize, 1f)
                                                        top = (top + dy).coerceIn(0f, bottom - minSize)
                                                    }
                                                    3 -> {
                                                        left = (left + dx).coerceIn(0f, right - minSize)
                                                        bottom = (bottom + dy).coerceIn(top + minSize, 1f)
                                                    }
                                                    4 -> {
                                                        right = (right + dx).coerceIn(left + minSize, 1f)
                                                        bottom = (bottom + dy).coerceIn(top + minSize, 1f)
                                                    }
                                                    5 -> {
                                                        val w = right - left
                                                        val h = bottom - top
                                                        val newL = (left + dx).coerceIn(0f, 1f - w)
                                                        val newT = (top + dy).coerceIn(0f, 1f - h)
                                                        left = newL
                                                        right = newL + w
                                                        top = newT
                                                        bottom = newT + h
                                                    }
                                                }
                                            }
                                        )
                                    }
                            ) {
                                val lx = left * size.width
                                val ty = top * size.height
                                val rx = right * size.width
                                val by = bottom * size.height
                                val rectW = rx - lx
                                val rectH = by - ty

                                val dim = Color(0x99000000)
                                drawRect(dim, Offset(0f, 0f), Size(size.width, ty))
                                drawRect(dim, Offset(0f, by), Size(size.width, size.height - by))
                                drawRect(dim, Offset(0f, ty), Size(lx, rectH))
                                drawRect(dim, Offset(rx, ty), Size(size.width - rx, rectH))

                                val gridColor = Color.White.copy(alpha = 0.35f)
                                drawLine(gridColor, Offset(lx + rectW / 3f, ty), Offset(lx + rectW / 3f, by), 1.5f)
                                drawLine(gridColor, Offset(lx + rectW * 2f / 3f, ty), Offset(lx + rectW * 2f / 3f, by), 1.5f)
                                drawLine(gridColor, Offset(lx, ty + rectH / 3f), Offset(rx, ty + rectH / 3f), 1.5f)
                                drawLine(gridColor, Offset(lx, ty + rectH * 2f / 3f), Offset(rx, ty + rectH * 2f / 3f), 1.5f)

                                drawRect(
                                    color = AccentBlue,
                                    topLeft = Offset(lx, ty),
                                    size = Size(rectW, rectH),
                                    style = Stroke(width = 4f)
                                )

                                val handleR = 14f
                                listOf(
                                    Offset(lx, ty),
                                    Offset(rx, ty),
                                    Offset(lx, by),
                                    Offset(rx, by)
                                ).forEach { corner ->
                                    drawCircle(Color.White, radius = handleR, center = corner)
                                    drawCircle(AccentBlue, radius = handleR - 4f, center = corner)
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)
                ) {
                    listOf("Free" to "حر", "1:1" to "1:1", "4:3" to "4:3", "16:9" to "16:9").forEach { (key, label) ->
                        val isActive = selectedPreset == key
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (isActive) AccentBlue else SliceDark)
                                .border(1.dp, if (isActive) AccentBlue else SliceBorder, RoundedCornerShape(10.dp))
                                .clickable {
                                    selectedPreset = key
                                    val b = previewBitmap
                                    if (b != null) {
                                        when (key) {
                                            "Free" -> { left = 0.08f; top = 0.08f; right = 0.92f; bottom = 0.92f }
                                            "1:1" -> applyAspect(b.width, b.height, 1f) { l, t, r, bt ->
                                                left = l; top = t; right = r; bottom = bt
                                            }
                                            "4:3" -> applyAspect(b.width, b.height, 4f / 3f) { l, t, r, bt ->
                                                left = l; top = t; right = r; bottom = bt
                                            }
                                            "16:9" -> applyAspect(b.width, b.height, 16f / 9f) { l, t, r, bt ->
                                                left = l; top = t; right = r; bottom = bt
                                            }
                                        }
                                    }
                                }
                                .padding(horizontal = 14.dp, vertical = 7.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = label,
                                color = Color.White,
                                fontSize = 12.sp,
                                fontWeight = if (isActive) FontWeight.Bold else FontWeight.Medium
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = onDismiss,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("إلغاء", color = TextPrimary)
                    }
                    Button(
                        onClick = { onConfirmCrop(left, top, right, bottom) },
                        colors = ButtonDefaults.buttonColors(containerColor = AccentBlue),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("قص وحفظ", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

private fun applyAspect(
    imgW: Int,
    imgH: Int,
    targetRatio: Float,
    set: (Float, Float, Float, Float) -> Unit
) {
    val imgRatio = imgW.toFloat() / imgH.toFloat()
    if (imgRatio > targetRatio) {
        val fracW = (targetRatio / imgRatio).coerceIn(0.2f, 1f) * 0.9f
        val fracH = 0.9f
        set((1f - fracW) / 2f, (1f - fracH) / 2f, (1f + fracW) / 2f, (1f + fracH) / 2f)
    } else {
        val fracW = 0.9f
        val fracH = (imgRatio / targetRatio).coerceIn(0.2f, 1f) * 0.9f
        set((1f - fracW) / 2f, (1f - fracH) / 2f, (1f + fracW) / 2f, (1f + fracH) / 2f)
    }
}
