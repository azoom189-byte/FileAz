package com.fileaz.app.overlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.SweepGradient
import android.graphics.Typeface
import android.view.MotionEvent
import android.view.View
import com.fileaz.app.engine.WheelActionId
import com.fileaz.app.engine.WheelMode
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin

data class OverlaySliceSpec(
    val id: WheelActionId,
    val title: String,
    val badge: String,
    val accentColor: Int
)

class FloatingWheelView(context: Context) : View(context) {

    var mode: WheelMode = WheelMode.CONVERT
        set(value) {
            field = value
            activeIndex = -1
            invalidate()
        }

    var centerTitle: String = "اختر ملف"
        set(value) {
            field = value
            invalidate()
        }

    var centerSubtitle: String = "اضغط + ملفات"
        set(value) {
            field = value
            invalidate()
        }

    var isProcessing: Boolean = false
        set(value) {
            field = value
            invalidate()
        }

    var progress: Float = 0f
        set(value) {
            field = value.coerceIn(0f, 1f)
            invalidate()
        }

    var showSuccessTick: Boolean = false
        set(value) {
            field = value
            invalidate()
        }

    var onSliceSelected: ((OverlaySliceSpec) -> Unit)? = null
    var onCenterTapped: (() -> Unit)? = null

    private val convertSlices = listOf(
        OverlaySliceSpec(WheelActionId.TO_PNG, "PNG", "صورة", 0xFF3B82F6.toInt()),
        OverlaySliceSpec(WheelActionId.TO_JPG, "JPG", "صورة", 0xFFE53935.toInt()),
        OverlaySliceSpec(WheelActionId.TO_WEBP, "WEBP", "خفيف", 0xFF10B981.toInt()),
        OverlaySliceSpec(WheelActionId.TO_PDF, "PDF", "صور/نص", 0xFFEF4444.toInt()),
        OverlaySliceSpec(WheelActionId.MERGE_PDF, "دمج PDF", "Merge", 0xFFF59E0B.toInt()),
        OverlaySliceSpec(WheelActionId.PDF_TO_PNG, "PDF→PNG", "صفحات", 0xFF8B5CF6.toInt()),
        OverlaySliceSpec(WheelActionId.TO_TXT, "TXT", "PDF/نص", 0xFF06B6D4.toInt()),
        OverlaySliceSpec(WheelActionId.ONE_ZIP, "One ZIP", "ضغط", 0xFF22C55E.toInt())
    )

    private val editSlices = listOf(
        OverlaySliceSpec(WheelActionId.CROP_IMAGE, "قص", "Crop", 0xFF3B82F6.toInt()),
        OverlaySliceSpec(WheelActionId.ROTATE_90, "تدوير 90°", "Rotate", 0xFF06B6D4.toInt()),
        OverlaySliceSpec(WheelActionId.COMPRESS_IMAGE, "ضغط صورة", "Compress", 0xFF22C55E.toInt()),
        OverlaySliceSpec(WheelActionId.HALF_SIZE, "نصف الحجم", "50%", 0xFFF59E0B.toInt()),
        OverlaySliceSpec(WheelActionId.MERGE_IMAGES, "دمج صور", "Merge", 0xFFEC4899.toInt()),
        OverlaySliceSpec(WheelActionId.FILTER_BW, "فلاتر", "Edit", 0xFF8B5CF6.toInt()),
        OverlaySliceSpec(WheelActionId.UNZIP_ARCHIVE, "فك ZIP", "Unzip", 0xFF14B8A6.toInt()),
        OverlaySliceSpec(WheelActionId.EDIT_ONE_ZIP, "One ZIP", "أرشيف", 0xFFE53935.toInt())
    )

    private fun currentSlices(): List<OverlaySliceSpec> =
        if (mode == WheelMode.CONVERT) convertSlices else editSlices

    private var activeIndex = -1
    private var pressedCenter = false

    private val dp = resources.displayMetrics.density
    private val sp = resources.displayMetrics.scaledDensity

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val progressPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF94A3B8.toInt()
        textAlign = Paint.Align.CENTER
    }
    private val centerTitlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val centerSubPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF94A3B8.toInt()
        textAlign = Paint.Align.CENTER
    }
    private val centerActionPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }

    private val outerRect = RectF()
    private val innerRect = RectF()
    private val hubRect = RectF()
    private val slicePath = Path()

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        val size = min(w, h)
        if (size <= 0f) return

        val cx = w / 2f
        val cy = h / 2f
        val outerR = size * 0.47f
        val innerR = size * 0.22f
        val midR = (outerR + innerR) / 2f
        val slices = currentSlices()
        val count = slices.size
        val sweep = 360f / count
        val gapDeg = 2.6f

        titlePaint.textSize = 11.5f * sp
        badgePaint.textSize = 9.2f * sp

        // Draw radial slices (exact physical coordinates — 100% RTL-proof)
        for (i in 0 until count) {
            val isSelected = i == activeIndex
            val startAngle = i * sweep - 90f - (sweep / 2f) + (gapDeg / 2f)
            val actualSweep = sweep - gapDeg
            val sOuter = if (isSelected) outerR * 1.03f else outerR
            val sInner = innerR + 3f * dp

            outerRect.set(cx - sOuter, cy - sOuter, cx + sOuter, cy + sOuter)
            innerRect.set(cx - sInner, cy - sInner, cx + sInner, cy + sInner)

            val startRad = Math.toRadians(startAngle.toDouble())
            val endRad = Math.toRadians((startAngle + actualSweep).toDouble())

            slicePath.reset()
            slicePath.moveTo(
                cx + (sInner * cos(startRad)).toFloat(),
                cy + (sInner * sin(startRad)).toFloat()
            )
            slicePath.lineTo(
                cx + (sOuter * cos(startRad)).toFloat(),
                cy + (sOuter * sin(startRad)).toFloat()
            )
            slicePath.arcTo(outerRect, startAngle, actualSweep, false)
            slicePath.lineTo(
                cx + (sInner * cos(endRad)).toFloat(),
                cy + (sInner * sin(endRad)).toFloat()
            )
            slicePath.arcTo(innerRect, startAngle + actualSweep, -actualSweep, false)
            slicePath.close()

            val accent = slices[i].accentColor
            fillPaint.color = if (isSelected) {
                Color.argb(95, Color.red(accent), Color.green(accent), Color.blue(accent))
            } else {
                0xF21E2330.toInt()
            }
            canvas.drawPath(slicePath, fillPaint)

            strokePaint.color = if (isSelected) accent else 0xFF334155.toInt()
            strokePaint.strokeWidth = if (isSelected) 2.2f * dp else 1.1f * dp
            canvas.drawPath(slicePath, strokePaint)

            // Slice text positioned at polar midpoint
            val midRad = Math.toRadians((i * sweep - 90f).toDouble())
            val tx = cx + (midR * cos(midRad)).toFloat()
            val ty = cy + (midR * sin(midRad)).toFloat()

            // Accent dot above title
            fillPaint.color = accent
            canvas.drawCircle(tx, ty - 14f * dp, 3.5f * dp, fillPaint)

            titlePaint.color = Color.WHITE
            canvas.drawText(slices[i].title, tx, ty + 2f * dp, titlePaint)

            badgePaint.color = if (isSelected) 0xFFE2E8F0.toInt() else 0xFF94A3B8.toInt()
            canvas.drawText(slices[i].badge, tx, ty + 15f * dp, badgePaint)
        }

        // Center hub circle
        fillPaint.color = 0xFA12151E.toInt()
        canvas.drawCircle(cx, cy, innerR, fillPaint)

        val hubColor = when {
            showSuccessTick -> 0xFF22C55E.toInt()
            isProcessing -> 0xFF7C4DFF.toInt()
            mode == WheelMode.CONVERT -> 0xFFE53935.toInt()
            else -> 0xFF3B82F6.toInt()
        }

        strokePaint.color = Color.argb(90, Color.red(hubColor), Color.green(hubColor), Color.blue(hubColor))
        strokePaint.strokeWidth = 3f * dp
        canvas.drawCircle(cx, cy, innerR, strokePaint)

        if (isProcessing) {
            hubRect.set(cx - innerR, cy - innerR, cx + innerR, cy + innerR)
            progressPaint.shader = SweepGradient(
                cx, cy,
                intArrayOf(0xFF3B82F6.toInt(), 0xFF7C4DFF.toInt(), 0xFF22C55E.toInt(), 0xFF3B82F6.toInt()),
                null
            )
            progressPaint.strokeWidth = 5f * dp
            canvas.drawArc(hubRect, -90f, progress * 360f, false, progressPaint)
            progressPaint.shader = null
        } else {
            strokePaint.color = hubColor
            strokePaint.strokeWidth = 2f * dp
            canvas.drawCircle(cx, cy, innerR, strokePaint)
        }

        // Center text
        when {
            showSuccessTick -> {
                centerTitlePaint.color = 0xFF22C55E.toInt()
                centerTitlePaint.textSize = 24f * sp
                canvas.drawText("✓", cx, cy - 2f * dp, centerTitlePaint)
                centerSubPaint.color = 0xFF22C55E.toInt()
                centerSubPaint.textSize = 11.5f * sp
                canvas.drawText("تم بنجاح!", cx, cy + 16f * dp, centerSubPaint)
            }
            isProcessing -> {
                centerTitlePaint.color = Color.WHITE
                centerTitlePaint.textSize = 20f * sp
                canvas.drawText("${(progress * 100).toInt()}%", cx, cy + 2f * dp, centerTitlePaint)
                centerSubPaint.color = 0xFF94A3B8.toInt()
                centerSubPaint.textSize = 10f * sp
                canvas.drawText("جاري المعالجة...", cx, cy + 18f * dp, centerSubPaint)
            }
            else -> {
                centerTitlePaint.color = Color.WHITE
                centerTitlePaint.textSize = 13.5f * sp
                canvas.drawText(centerTitle, cx, cy - 8f * dp, centerTitlePaint)

                centerSubPaint.color = 0xFF94A3B8.toInt()
                centerSubPaint.textSize = 9.5f * sp
                canvas.drawText(centerSubtitle, cx, cy + 7f * dp, centerSubPaint)

                centerActionPaint.color = hubColor
                centerActionPaint.textSize = 10.5f * sp
                val switchLabel = if (mode == WheelMode.CONVERT) "⇄ التعديل" else "⇄ التحويل"
                canvas.drawText(switchLabel, cx, cy + 24f * dp, centerActionPaint)
            }
        }
    }

    private fun hitTest(x: Float, y: Float): Int {
        val cx = width / 2f
        val cy = height / 2f
        val size = min(width, height).toFloat()
        val outerR = size * 0.47f
        val innerR = size * 0.22f
        val dx = x - cx
        val dy = y - cy
        val dist = hypot(dx.toDouble(), dy.toDouble()).toFloat()
        if (dist < innerR) return -2
        if (dist > outerR * 1.06f) return -1
        val count = currentSlices().size
        val sweep = 360.0 / count
        val angle = (Math.toDegrees(atan2(dy.toDouble(), dx.toDouble())) + 360.0 + 90.0 + sweep / 2.0) % 360.0
        return (angle / sweep).toInt() % count
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (isProcessing) return true
        val hit = hitTest(event.x, event.y)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (hit == -1) return false
                pressedCenter = (hit == -2)
                activeIndex = if (hit >= 0) hit else -1
                invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (!pressedCenter) {
                    activeIndex = if (hit >= 0) hit else -1
                    invalidate()
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                val slices = currentSlices()
                if (pressedCenter && hit == -2) {
                    onCenterTapped?.invoke()
                } else if (!pressedCenter && activeIndex in slices.indices) {
                    onSliceSelected?.invoke(slices[activeIndex])
                }
                pressedCenter = false
                activeIndex = -1
                invalidate()
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                pressedCenter = false
                activeIndex = -1
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }
}
