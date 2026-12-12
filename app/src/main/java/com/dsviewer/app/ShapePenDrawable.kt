package com.dsviewer.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import androidx.appcompat.content.res.AppCompatResources

/**
 * 일반 펜과 같은 펜촉 아래에 현재 펜 색으로 f(x)를 표시한다.
 * 글자의 아래 끝은 다른 도구의 색 줄과 같은 높이(24 격자의 22.75)에 맞춘다.
 */
class ShapePenDrawable(ctx: Context) : Drawable() {

    private val body = AppCompatResources.getDrawable(ctx, R.drawable.palette_shape_body)!!.mutate()
    private val size = (24 * ctx.resources.displayMetrics.density).toInt()
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD_ITALIC)
        textSize = MEASURE
    }

    /** 글자 크기 [MEASURE]에서 실제로 칠해지는 범위. 기기마다 글꼴이 달라도 높이가 같도록 이것으로 크기와 자리를 정한다 */
    private val ink = Rect().also { text.getTextBounds(LABEL, 0, LABEL.length, it) }

    var markColor: Int = 0xFF000000.toInt()
        set(v) { field = v; invalidateSelf() }

    override fun draw(canvas: Canvas) {
        val b = bounds
        canvas.save()
        canvas.translate(b.left.toFloat(), b.top.toFloat())
        body.setBounds(0, 0, b.width(), b.height())
        body.draw(canvas)
        canvas.restore()
        drawMark(canvas)
    }

    internal fun drawMark(canvas: Canvas) {
        if (ink.isEmpty) return
        val s = bounds.width() / 24f
        // 높이 6.9에 맞추되 폭이 18을 넘으면 폭에 맞춘다
        val k = minOf(6.9f / ink.height(), 18f / ink.width())
        canvas.save()
        canvas.translate(bounds.left.toFloat(), bounds.top.toFloat())
        canvas.scale(s * k, s * k)
        text.color = markColor
        canvas.drawText(LABEL, 12f / k - ink.exactCenterX(), 22.75f / k - ink.bottom, text)
        canvas.restore()
    }

    override fun isStateful() = true
    override fun onStateChange(state: IntArray): Boolean = body.setState(state)

    override fun getIntrinsicWidth() = size
    override fun getIntrinsicHeight() = size

    override fun setAlpha(alpha: Int) {
        body.alpha = alpha
        text.alpha = alpha
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        body.colorFilter = colorFilter
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT

    private companion object {
        const val LABEL = "f(x)"
        const val MEASURE = 100f
    }
}
