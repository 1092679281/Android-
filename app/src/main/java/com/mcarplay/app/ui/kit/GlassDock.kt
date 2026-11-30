package com.mcarplay.app.ui.kit

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.util.AttributeSet
import android.view.View
import android.view.animation.PathInterpolator
import android.widget.LinearLayout
import androidx.core.graphics.ColorUtils
import com.mcarplay.app.R

/** Floating navigation. The lens slides between actual child bounds, including RTL and rotation. */
class GlassDock
    @JvmOverloads
    constructor(
        context: Context,
        attrs: AttributeSet? = null,
    ) : LinearLayout(context, attrs) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val lens = RectF()
        private var selectedIndex = 0
        private var motion: ValueAnimator? = null
        private var tint = -1
        private val targetBounds = RectF()

        init {
            setWillNotDraw(false)
            clipToPadding = false
            setGlassTint(65)
        }

        fun setGlassTint(value: Int) {
            val next = value.coerceIn(0, 100)
            if (tint == next) return
            tint = next
            val solid = context.getColor(R.color.ui_card)
            val surface = context.getColor(R.color.ui_glass_surface)
            val light = ColorUtils.blendARGB(surface, solid, tint / 100f)
            val shade = ColorUtils.blendARGB(context.getColor(R.color.ui_glass_shade), solid, tint / 100f)
            background =
                GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(light, shade)).apply {
                    cornerRadius = context.dp(32).toFloat()
                    setStroke(context.dp(1).coerceAtLeast(1), context.getColor(R.color.ui_glass_edge))
                }
            invalidate()
        }

        fun select(
            index: Int,
            animate: Boolean,
        ) {
            if (index !in 0 until childCount) return
            selectedIndex = index
            stopMotion()
            val child = getChildAt(index)
            if (!isLaidOut || child.width == 0) return
            val target = bounds(child)
            targetBounds.set(target)
            if (!animate || !isShown || !isAttachedToWindow || !ValueAnimator.areAnimatorsEnabled() || lens.isEmpty) {
                lens.set(target)
                invalidate()
                return
            }
            val start = RectF(lens)
            motion =
                ValueAnimator.ofFloat(0f, 1f).apply {
                    duration = 320L
                    interpolator = PathInterpolator(0.22f, 0.9f, 0.25f, 1f)
                    addUpdateListener {
                        val f = it.animatedFraction
                        lens.set(
                            start.left + (target.left - start.left) * f,
                            start.top + (target.top - start.top) * f,
                            start.right + (target.right - start.right) * f,
                            start.bottom + (target.bottom - start.bottom) * f,
                        )
                        invalidate()
                    }
                    start()
                }
        }

        private fun stopMotion() {
            motion?.cancel()
            motion = null
        }

        private fun bounds(child: View): RectF {
            val inset = context.dp(3).toFloat()
            return RectF(child.left + inset, child.top + inset, child.right - inset, child.bottom - inset)
        }

        override fun onLayout(
            changed: Boolean,
            l: Int,
            t: Int,
            r: Int,
            b: Int,
        ) {
            super.onLayout(changed, l, t, r, b)
            if (selectedIndex !in 0 until childCount) return
            val target = bounds(getChildAt(selectedIndex))
            // Child bounds can change even when the dock's outer bounds do not.
            if (target != targetBounds || lens.isEmpty || motion?.isRunning != true) {
                stopMotion()
                targetBounds.set(target)
                lens.set(target)
                invalidate()
            }
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            if (lens.isEmpty) return
            val radius = lens.height() / 2f
            paint.style = Paint.Style.FILL
            paint.color = context.getColor(R.color.ui_glass_selection)
            canvas.drawRoundRect(lens, radius, radius, paint)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = context.dp(1).toFloat().coerceAtLeast(1f)
            paint.color = context.getColor(R.color.ui_glass_edge)
            canvas.drawRoundRect(lens, radius, radius, paint)
            paint.style = Paint.Style.FILL
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            select(selectedIndex, animate = false)
        }

        override fun onDetachedFromWindow() {
            stopMotion()
            lens.setEmpty()
            targetBounds.setEmpty()
            super.onDetachedFromWindow()
        }
    }
