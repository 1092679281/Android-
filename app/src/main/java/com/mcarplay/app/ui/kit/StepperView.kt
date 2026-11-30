package com.mcarplay.app.ui.kit

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import android.view.animation.PathInterpolator
import androidx.annotation.ColorRes
import androidx.core.graphics.ColorUtils
import com.mcarplay.app.R
import com.mcarplay.app.diagnostics.ConnectionProgress

/**
 * 分层进度条：每层一段圆角色条，段数随 [ConnectionProgress.LAYERS]。
 * 已完成 = accent，进行中 = 半透明 accent，失败 = error，主动停止 = 次要文字色，未到达 = track。
 * 只负责画；文字（当前层名称与耗时）由 [StatusCard] 之类的宿主给出。
 */
class StepperView
    @JvmOverloads
    constructor(
        context: Context,
        attrs: AttributeSet? = null,
        defStyleAttr: Int = 0,
    ) : View(context, attrs, defStyleAttr) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val rect = RectF()
        private var steps: List<ConnectionProgress.StepState> = emptyList()
        private val gap = context.dp(4)
        private val barHeight = context.dp(6)
        private var transition: ValueAnimator? = null
        private var previousColors = intArrayOf()
        private var fraction = 1f

        /** 传 null 或空表示没有进度（整条按未到达画一个占位）。 */
        fun setSteps(value: List<ConnectionProgress.Step>?) {
            val next = value?.map { it.state }.orEmpty()
            if (next == steps) return
            val before = displayStates()
            val colors = IntArray(before.size) { index -> displayedColor(index, before[index]) }
            transition?.cancel()
            steps = next
            val after = displayStates()
            previousColors = colors
            fraction = 1f
            if (isShown && isAttachedToWindow && before.size == after.size && ValueAnimator.areAnimatorsEnabled()) {
                fraction = 0f
                transition =
                    ValueAnimator.ofFloat(0f, 1f).apply {
                        duration = 240L
                        interpolator = PathInterpolator(0.22f, 0.85f, 0.25f, 1f)
                        addUpdateListener {
                            fraction = it.animatedValue as Float
                            invalidate()
                        }
                        start()
                    }
            }
            invalidate()
        }

        override fun onMeasure(
            widthMeasureSpec: Int,
            heightMeasureSpec: Int,
        ) {
            setMeasuredDimension(getDefaultSize(suggestedMinimumWidth, widthMeasureSpec), barHeight)
        }

        private fun displayStates(): List<ConnectionProgress.StepState> =
            steps.ifEmpty { ConnectionProgress.LAYERS.map { ConnectionProgress.StepState.PENDING } }

        private fun displayedColor(
            index: Int,
            state: ConnectionProgress.StepState,
        ): Int {
            val target = context.getColor(colorFor(state))
            return if (fraction < 1f && index < previousColors.size) {
                ColorUtils.blendARGB(previousColors[index], target, fraction)
            } else {
                target
            }
        }

        override fun onDetachedFromWindow() {
            transition?.cancel()
            transition = null
            fraction = 1f
            super.onDetachedFromWindow()
        }

        override fun onDraw(canvas: Canvas) {
            val states = displayStates()
            val count = states.size
            val segment = (width - paddingLeft - paddingRight - gap * (count - 1)).toFloat() / count
            if (segment <= 0f) return
            val radius = barHeight / 2f
            states.forEachIndexed { index, state ->
                paint.color = displayedColor(index, state)
                val left = paddingLeft + index * (segment + gap)
                rect.set(left, 0f, left + segment, barHeight.toFloat())
                canvas.drawRoundRect(rect, radius, radius, paint)
            }
        }

        companion object {
            @ColorRes
            fun colorFor(state: ConnectionProgress.StepState): Int =
                when (state) {
                    ConnectionProgress.StepState.DONE -> R.color.ui_accent
                    ConnectionProgress.StepState.ACTIVE -> R.color.ui_accent_soft
                    ConnectionProgress.StepState.FAILED -> R.color.ui_error
                    ConnectionProgress.StepState.STOPPED -> R.color.ui_text_secondary
                    ConnectionProgress.StepState.PENDING -> R.color.ui_track
                }
        }
    }
