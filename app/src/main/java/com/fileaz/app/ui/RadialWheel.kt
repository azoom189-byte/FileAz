package com.fileaz.app.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fileaz.app.engine.WheelMode
import com.fileaz.app.engine.WheelSlice
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

@Composable
fun RadialWheel(
    slices: List<WheelSlice>,
    mode: WheelMode,
    centerTitle: String,
    centerSubtitle: String,
    isProcessing: Boolean,
    progress: Float,
    showSuccessTick: Boolean,
    onSliceSelected: (WheelSlice) -> Unit,
    onCenterTapped: () -> Unit,
    modifier: Modifier = Modifier
) {
    var activeSliceIndex by remember(slices) { mutableIntStateOf(-1) }
    val animatedProgress by animateFloatAsState(
        targetValue = progress.coerceIn(0f, 1f),
        animationSpec = tween(durationMillis = 220),
        label = "wheel_progress"
    )

    BoxWithConstraints(
        modifier = modifier,
        contentAlignment = Alignment.Center
    ) {
        val wheelDp = min(maxWidth.value, 360f).dp
        val density = LocalDensity.current
        val sizePx = with(density) { wheelDp.toPx() }
        val cx = sizePx / 2f
        val cy = sizePx / 2f
        val outerR = sizePx * 0.48f
        val innerR = sizePx * 0.22f
        val midR = (outerR + innerR) / 2f
        val sliceCount = slices.size.coerceAtLeast(1)
        val sweep = 360f / sliceCount

        fun hitTestSlice(pos: Offset): Int {
            val dx = pos.x - cx
            val dy = pos.y - cy
            val dist = hypot(dx.toDouble(), dy.toDouble()).toFloat()
            if (dist < innerR) return -2
            if (dist > outerR * 1.04f) return -1
            val angleDeg = (Math.toDegrees(atan2(dy.toDouble(), dx.toDouble())) + 360.0 + 90.0 + (sweep / 2.0)) % 360.0
            return (angleDeg / sweep).toInt() % sliceCount
        }

        Box(
            modifier = Modifier
                .size(wheelDp)
                .pointerInput(slices, isProcessing) {
                    detectTapGestures(
                        onPress = { offset ->
                            if (!isProcessing) {
                                val hit = hitTestSlice(offset)
                                activeSliceIndex = if (hit >= 0) hit else -1
                                tryAwaitRelease()
                                activeSliceIndex = -1
                            }
                        },
                        onTap = { offset ->
                            if (!isProcessing) {
                                val hit = hitTestSlice(offset)
                                if (hit == -2) {
                                    onCenterTapped()
                                } else if (hit in slices.indices) {
                                    onSliceSelected(slices[hit])
                                }
                            }
                        }
                    )
                }
                .pointerInput(slices, isProcessing) {
                    detectDragGestures(
                        onDragStart = { offset ->
                            if (!isProcessing) {
                                val hit = hitTestSlice(offset)
                                activeSliceIndex = if (hit >= 0) hit else -1
                            }
                        },
                        onDrag = { change, _ ->
                            if (!isProcessing) {
                                val hit = hitTestSlice(change.position)
                                activeSliceIndex = if (hit >= 0) hit else -1
                            }
                        },
                        onDragEnd = {
                            if (!isProcessing && activeSliceIndex in slices.indices) {
                                onSliceSelected(slices[activeSliceIndex])
                            }
                            activeSliceIndex = -1
                        },
                        onDragCancel = {
                            activeSliceIndex = -1
                        }
                    )
                },
            contentAlignment = Alignment.Center
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val gapDeg = 2.6f
                val center = Offset(size.width / 2f, size.height / 2f)

                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            Color(0x283B82F6),
                            Color(0x000D0F14)
                        ),
                        center = center,
                        radius = outerR * 1.12f
                    ),
                    radius = outerR * 1.12f,
                    center = center
                )

                for (i in 0 until sliceCount) {
                    val isSelected = (i == activeSliceIndex)
                    val startAngle = i * sweep - 90f - (sweep / 2f) + (gapDeg / 2f)
                    val actualSweep = sweep - gapDeg
                    val sliceOuter = if (isSelected) outerR * 1.03f else outerR
                    val sliceInner = innerR + 6f

                    val path = Path().apply {
                        val startRad = Math.toRadians(startAngle.toDouble())
                        val endRad = Math.toRadians((startAngle + actualSweep).toDouble())
                        moveTo(
                            center.x + (sliceInner * cos(startRad)).toFloat(),
                            center.y + (sliceInner * sin(startRad)).toFloat()
                        )
                        lineTo(
                            center.x + (sliceOuter * cos(startRad)).toFloat(),
                            center.y + (sliceOuter * sin(startRad)).toFloat()
                        )
                        arcTo(
                            rect = Rect(
                                left = center.x - sliceOuter,
                                top = center.y - sliceOuter,
                                right = center.x + sliceOuter,
                                bottom = center.y + sliceOuter
                            ),
                            startAngleDegrees = startAngle,
                            sweepAngleDegrees = actualSweep,
                            forceMoveTo = false
                        )
                        lineTo(
                            center.x + (sliceInner * cos(endRad)).toFloat(),
                            center.y + (sliceInner * sin(endRad)).toFloat()
                        )
                        arcTo(
                            rect = Rect(
                                left = center.x - sliceInner,
                                top = center.y - sliceInner,
                                right = center.x + sliceInner,
                                bottom = center.y + sliceInner
                            ),
                            startAngleDegrees = startAngle + actualSweep,
                            sweepAngleDegrees = -actualSweep,
                            forceMoveTo = false
                        )
                        close()
                    }

                    val highlightColor = Color(slices[i].accentHex)
                    drawPath(
                        path = path,
                        color = if (isSelected) highlightColor.copy(alpha = 0.28f) else SliceDark
                    )
                    drawPath(
                        path = path,
                        color = if (isSelected) highlightColor else SliceBorder,
                        style = Stroke(width = if (isSelected) 4f else 2f)
                    )
                }

                drawCircle(
                    color = HubDark,
                    radius = innerR,
                    center = center
                )

                val hubStrokeColor = when {
                    showSuccessTick -> AccentGreen
                    isProcessing -> AccentPurple
                    mode == WheelMode.CONVERT -> AccentRed
                    else -> AccentBlue
                }

                drawCircle(
                    color = hubStrokeColor.copy(alpha = 0.35f),
                    radius = innerR,
                    center = center,
                    style = Stroke(width = 6f)
                )

                if (isProcessing) {
                    drawArc(
                        brush = Brush.sweepGradient(
                            colors = listOf(AccentBlue, AccentPurple, AccentGreen, AccentBlue)
                        ),
                        startAngle = -90f,
                        sweepAngle = animatedProgress * 360f,
                        useCenter = false,
                        topLeft = Offset(center.x - innerR, center.y - innerR),
                        size = Size(innerR * 2f, innerR * 2f),
                        style = Stroke(width = 10f, cap = StrokeCap.Round)
                    )
                } else {
                    drawCircle(
                        color = hubStrokeColor,
                        radius = innerR,
                        center = center,
                        style = Stroke(width = 4f)
                    )
                }
            }

            // Use absoluteOffset so Arabic RTL NEVER mirrors labels away from their touch slices!
            slices.forEachIndexed { idx, slice ->
                val midAngleRad = Math.toRadians((idx * sweep - 90f).toDouble())
                val offsetX = (midR * cos(midAngleRad)).roundToInt()
                val offsetY = (midR * sin(midAngleRad)).roundToInt()
                val isSelected = idx == activeSliceIndex

                Column(
                    modifier = Modifier.absoluteOffset { IntOffset(offsetX, offsetY) },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Icon(
                        imageVector = slice.icon,
                        contentDescription = slice.title,
                        tint = if (isSelected) Color.White else TextPrimary,
                        modifier = Modifier.size(21.dp)
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = slice.title,
                        color = Color.White,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center
                    )
                    Text(
                        text = slice.badge,
                        color = if (isSelected) Color.White.copy(alpha = 0.9f) else TextSecondary,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1
                    )
                }
            }

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
                modifier = Modifier.size((wheelDp.value * 0.40f).dp)
            ) {
                when {
                    showSuccessTick -> {
                        Icon(
                            imageVector = Icons.Rounded.CheckCircle,
                            contentDescription = "Done",
                            tint = AccentGreen,
                            modifier = Modifier.size(44.dp)
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "تم بنجاح!",
                            color = AccentGreen,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    isProcessing -> {
                        Text(
                            text = "${(animatedProgress * 100).roundToInt()}%",
                            color = Color.White,
                            fontSize = 24.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                        Text(
                            text = "جاري المعالجة...",
                            color = TextSecondary,
                            fontSize = 11.sp
                        )
                    }
                    else -> {
                        Text(
                            text = centerTitle,
                            color = Color.White,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.ExtraBold,
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = centerSubtitle,
                            color = TextSecondary,
                            fontSize = 10.sp,
                            textAlign = TextAlign.Center,
                            maxLines = 2
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.SwapHoriz,
                                contentDescription = "Switch mode",
                                tint = if (mode == WheelMode.CONVERT) AccentRed else AccentBlue,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(modifier = Modifier.width(3.dp))
                            Text(
                                text = if (mode == WheelMode.CONVERT) "التعديل" else "التحويل",
                                color = if (mode == WheelMode.CONVERT) AccentRed else AccentBlue,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }
        }
    }
}
