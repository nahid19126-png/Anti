package com.example.ui.views

import android.content.Context
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

class TorchGaugeView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var brightnessPercent: Int = 80
    private var isTorchActive: Boolean = false
    private var isRecording: Boolean = false

    private val density = resources.displayMetrics.density

    private val outerGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val ringGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        maskFilter = BlurMaskFilter(10f * density, BlurMaskFilter.Blur.NORMAL)
    }
    private val innerDiscPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val innerRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val beamPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val activeTickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeCap = Paint.Cap.ROUND
    }
    private val inactiveTickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeCap = Paint.Cap.ROUND
        color = Color.argb(95, 160, 172, 185)
    }
    private val pointerTickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeCap = Paint.Cap.ROUND
    }
    private val percentTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.LEFT
        isFakeBoldText = false
    }

    private val beamPath = Path()

    init {
        setLayerType(LAYER_TYPE_SOFTWARE, null)
    }

    fun setBrightnessPercent(percent: Int) {
        val clamped = percent.coerceIn(5, 100)
        if (brightnessPercent != clamped) {
            brightnessPercent = clamped
            invalidate()
        }
    }

    fun setTorchActive(active: Boolean) {
        if (isTorchActive != active) {
            isTorchActive = active
            invalidate()
        }
    }

    fun setRecording(recording: Boolean) {
        if (isRecording != recording) {
            isRecording = recording
            invalidate()
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val cx = w / 2f
        val cy = h / 2f
        val maxRadius = min(w, h) / 2f

        val ringRadius = maxRadius * 0.72f
        val discRadius = maxRadius * 0.64f
        val tickInnerRadius = maxRadius * 0.80f
        val tickOuterRadius = maxRadius * 0.865f

        val accentColor = when {
            isRecording -> Color.rgb(255, 82, 82)
            isTorchActive -> Color.rgb(128, 222, 234)
            else -> Color.rgb(77, 208, 225)
        }
        val glowCenterAlpha = when {
            isRecording -> 105
            isTorchActive -> 130
            else -> 68
        }

        // 1. Soft atmospheric radial glow behind the orb
        outerGlowPaint.shader = RadialGradient(
            cx,
            cy,
            maxRadius * 0.96f,
            intArrayOf(
                Color.argb(glowCenterAlpha, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor)),
                Color.argb(glowCenterAlpha / 3, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor)),
                Color.TRANSPARENT
            ),
            floatArrayOf(0.45f, 0.72f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, maxRadius * 0.96f, outerGlowPaint)

        // 2. Glowing outer cyan ring
        ringGlowPaint.color = Color.argb(if (isTorchActive || isRecording) 190 else 135, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor))
        ringGlowPaint.strokeWidth = 6f * density
        canvas.drawCircle(cx, cy, ringRadius, ringGlowPaint)

        ringPaint.color = accentColor
        ringPaint.strokeWidth = 2.4f * density
        canvas.drawCircle(cx, cy, ringRadius, ringPaint)

        // 3. Frosted-glass inner disc
        innerDiscPaint.shader = RadialGradient(
            cx,
            cy - discRadius * 0.25f,
            discRadius * 1.25f,
            intArrayOf(
                if (isTorchActive) Color.argb(235, 42, 56, 64) else Color.argb(230, 38, 43, 50),
                Color.argb(242, 24, 27, 32),
                Color.argb(248, 19, 21, 26)
            ),
            floatArrayOf(0f, 0.65f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, discRadius, innerDiscPaint)

        // Frosted inner glass rim highlight
        innerRimPaint.shader = LinearGradient(
            cx - discRadius,
            cy - discRadius,
            cx + discRadius,
            cy + discRadius,
            intArrayOf(
                Color.argb(90, 220, 240, 248),
                Color.argb(26, 255, 255, 255),
                Color.argb(60, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor))
            ),
            null,
            Shader.TileMode.CLAMP
        )
        innerRimPaint.strokeWidth = 1.4f * density
        canvas.drawCircle(cx, cy, discRadius, innerRimPaint)

        // 4. Subtle upward flashlight beam inside the glass orb
        val beamBottomY = cy - discRadius * 0.26f
        val beamTopY = cy - discRadius * 0.88f
        val beamHalfBottom = discRadius * 0.14f
        val beamHalfTop = discRadius * 0.44f

        beamPath.reset()
        beamPath.moveTo(cx - beamHalfBottom, beamBottomY)
        beamPath.lineTo(cx - beamHalfTop, beamTopY)
        beamPath.lineTo(cx + beamHalfTop, beamTopY)
        beamPath.lineTo(cx + beamHalfBottom, beamBottomY)
        beamPath.close()

        val beamAlpha = when {
            isRecording -> 55
            isTorchActive -> 115
            else -> 45
        }
        beamPaint.shader = LinearGradient(
            cx,
            beamBottomY,
            cx,
            beamTopY,
            Color.argb(beamAlpha, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor)),
            Color.TRANSPARENT,
            Shader.TileMode.CLAMP
        )
        canvas.save()
        val clipCircle = Path().apply { addCircle(cx, cy, discRadius - 1.5f * density, Path.Direction.CW) }
        canvas.clipPath(clipCircle)
        canvas.drawPath(beamPath, beamPaint)
        canvas.restore()

        // 5. Top-right radial brightness tick gauge (-95 deg to +5 deg)
        val totalTicks = 42
        val startDeg = -95f
        val sweepDeg = 100f
        val activeFraction = brightnessPercent / 100f
        val activeTicksCount = (activeFraction * totalTicks).toInt().coerceIn(1, totalTicks)

        activeTickPaint.color = Color.argb(220, 210, 244, 250)
        activeTickPaint.strokeWidth = 1.25f * density
        inactiveTickPaint.strokeWidth = 1.15f * density

        for (i in 0..totalTicks) {
            val fraction = i.toFloat() / totalTicks
            val angleRad = Math.toRadians((startDeg + sweepDeg * fraction).toDouble())
            val cosA = cos(angleRad).toFloat()
            val sinA = sin(angleRad).toFloat()

            val x1 = cx + tickInnerRadius * cosA
            val y1 = cy + tickInnerRadius * sinA
            val x2 = cx + tickOuterRadius * cosA
            val y2 = cy + tickOuterRadius * sinA

            val paint = if (i <= activeTicksCount) activeTickPaint else inactiveTickPaint
            canvas.drawLine(x1, y1, x2, y2, paint)
        }

        // Pointer needle tick at current brightness angle
        val pointerAngleRad = Math.toRadians((startDeg + sweepDeg * activeFraction).toDouble())
        val pCos = cos(pointerAngleRad).toFloat()
        val pSin = sin(pointerAngleRad).toFloat()
        pointerTickPaint.color = accentColor
        pointerTickPaint.strokeWidth = 2.0f * density
        canvas.drawLine(
            cx + (tickInnerRadius - 4f * density) * pCos,
            cy + (tickInnerRadius - 4f * density) * pSin,
            cx + (tickOuterRadius + 6f * density) * pCos,
            cy + (tickOuterRadius + 6f * density) * pSin,
            pointerTickPaint
        )

        // Percentage label on upper-right outside tick arc
        val labelAngleRad = Math.toRadians(-40.0)
        val labelRadius = tickOuterRadius + 10f * density
        val lx = cx + labelRadius * cos(labelAngleRad).toFloat()
        val ly = cy + labelRadius * sin(labelAngleRad).toFloat()
        percentTextPaint.color = accentColor
        percentTextPaint.textSize = 13f * resources.displayMetrics.scaledDensity
        canvas.drawText("$brightnessPercent%", lx, ly, percentTextPaint)
    }
}
