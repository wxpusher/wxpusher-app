package com.smjcco.wxpusher.custom

import android.annotation.SuppressLint
import android.view.MotionEvent
import android.view.View
import androidx.dynamicanimation.animation.DynamicAnimation
import androidx.dynamicanimation.animation.SpringAnimation
import androidx.dynamicanimation.animation.SpringForce

/**
 * 基于 Jetpack DynamicAnimation 的 Q 弹按压触感与轻跳动画工具。
 */
object BouncyTouchHelper {

    @SuppressLint("ClickableViewAccessibility")
    fun attach(view: View, pressedScale: Float = 0.96f) {
        view.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> animateScale(v, pressedScale, SpringForce.STIFFNESS_MEDIUM)
                MotionEvent.ACTION_UP,
                MotionEvent.ACTION_CANCEL -> animateScale(v, 1.0f, SpringForce.STIFFNESS_LOW)
            }
            false
        }
    }

    fun pop(view: View, scale: Float = 1.08f) {
        view.scaleX = scale
        view.scaleY = scale
        animateScale(view, 1.0f, SpringForce.STIFFNESS_MEDIUM)
    }

    private fun animateScale(view: View, target: Float, stiffness: Float) {
        val springX = SpringAnimation(view, DynamicAnimation.SCALE_X, target).apply {
            spring.dampingRatio = 0.56f
            spring.stiffness = stiffness
        }
        val springY = SpringAnimation(view, DynamicAnimation.SCALE_Y, target).apply {
            spring.dampingRatio = 0.56f
            spring.stiffness = stiffness
        }
        springX.start()
        springY.start()
    }
}
