package com.dsviewer.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.RectF
import android.graphics.drawable.LayerDrawable
import android.util.AttributeSet
import android.view.View
import android.widget.LinearLayout
import androidx.appcompat.widget.AppCompatImageButton
import kotlin.math.roundToInt

/**
 * 필기 도구의 선택 배경은 파란색이다. 흰색 처리는 이 단추에 그릴 때만 한다.
 * 플로팅 툴바와 옵션 창이 같은 Drawable을 참조해도 원래 색과 투명 효과가 유지된다.
 */
class PaletteButton(context: Context, attrs: AttributeSet) : AppCompatImageButton(context, attrs) {
    override fun onDraw(canvas: Canvas) {
        if (!isSelected) {
            super.onDraw(canvas)
            return
        }
        val layer = canvas.saveLayer(0f, 0f, width.toFloat(), height.toFloat(), white)
        super.onDraw(canvas)
        canvas.restoreToCount(layer)
        // 펜·형광펜의 색 띠와 레이저의 발광점 등은 선택한 색을 유지한다.
        val pen = drawable as? ShapePenDrawable
        val mark = (drawable as? LayerDrawable)?.findDrawableByLayerId(R.id.tool_mark)
        if (pen == null && mark == null) return
        val save = canvas.save()
        canvas.translate(paddingLeft.toFloat(), paddingTop.toFloat())
        canvas.concat(imageMatrix)
        pen?.drawMark(canvas)
        mark?.draw(canvas)
        canvas.restoreToCount(save)
    }

    private companion object {
        val white = Paint().apply {
            colorFilter = PorterDuffColorFilter(Color.WHITE, PorterDuff.Mode.SRC_IN)
        }
    }
}

/**
 * 도구를 다른 부모로 옮기지 않고 실제로 보이는 칸 뒤에만 묶음 바탕을 그린다.
 * 저장된 순서, 숨긴 도구, 세로 배치, 붙여넣기 줄이 바뀌어도 같은 방식으로 배치된다.
 */
class ToolPalette(context: Context, attrs: AttributeSet) : LinearLayout(context, attrs) {
    private val d = resources.displayMetrics.density
    private val surface = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val shade = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x15204881 }
    private val box = RectF()
    private val groups = ArrayList<Pair<View, View>>(6)

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        groups.clear()
        val vertical = orientation == VERTICAL
        val undo = findViewById<View>(R.id.toolUndo)?.visibility == VISIBLE
        val spacing = ((if (undo) 10 else 13) * d).roundToInt()
        var slot = 0
        var group = -1
        for (i in 0 until childCount) {
            val v = getChildAt(i)
            if (v.visibility == GONE) continue
            val next = when (v.id) {
                R.id.toolUndoSep, R.id.colorSep, View.NO_ID -> continue
                R.id.toolUndo -> 0
                R.id.colorRow -> 3
                R.id.widthRow -> 4
                R.id.lassoRow -> 5
                else -> if (slot++ < 4) 1 else 2
            }
            val start = next != group
            val gap = if (start && group != -1) spacing else 0
            val lp = v.layoutParams as LayoutParams
            if (v is PaletteButton) {
                val across = if (vertical) lp.width else lp.height
                val along = if (undo) (across * 36f / 38f).roundToInt() else across
                if (vertical) lp.height = along else lp.width = along
            }
            lp.marginStart = if (vertical) 0 else gap
            lp.topMargin = if (vertical) gap else 0
            // LinearLayout은 측정할 때 물리 여백(leftMargin, rightMargin)을 읽는다.
            lp.resolveLayoutDirection(layoutDirection)
            if (start) groups.add(v to v)
            else groups[groups.lastIndex] = groups.last().first to v
            group = next
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    override fun dispatchDraw(canvas: Canvas) {
        val vertical = orientation == VERTICAL
        val pad = 3.2f * d
        val edge = 5.5f * d
        val radius = 11.5f * d
        for ((first, last) in groups) {
            if (vertical) {
                box.set(edge, first.top - pad, width - edge, last.bottom + pad)
            } else {
                box.set(minOf(first.left, last.left) - pad, edge,
                    maxOf(first.right, last.right) + pad, height - edge)
            }
            box.offset(0f, d)
            canvas.drawRoundRect(box, radius, radius, shade)
            box.offset(0f, -d)
            canvas.drawRoundRect(box, radius, radius, surface)
        }
        super.dispatchDraw(canvas)
    }
}
