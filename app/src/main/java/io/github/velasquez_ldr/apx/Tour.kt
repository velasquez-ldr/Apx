package io.github.velasquez_ldr.apx

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import kotlin.math.hypot
import kotlin.math.min

/**
 * Tutorial guiado: oscurece la pantalla con una capa translúcida y abre un círculo de luz sobre
 * el botón que se explica, con una tarjeta al lado. Un paso sin [Step.target] se muestra
 * centrado, sin círculo (para explicar algo general).
 *
 * Se recorre con «Siguiente», tocando dentro del círculo o con «Omitir»; atrás también lo cierra.
 */
class Tour(
    private val activity: AppCompatActivity,
    private val steps: List<Step>,
    private val onFinish: () -> Unit = {},
) {
    class Step(val target: View?, val title: CharSequence, val body: CharSequence)

    private val overlay = SpotlightView(activity)
    private val card: View = LayoutInflater.from(activity).inflate(R.layout.view_tour_card, overlay, false)
    private val counter: TextView = card.findViewById(R.id.tour_counter)
    private val title: TextView = card.findViewById(R.id.tour_title)
    private val body: TextView = card.findViewById(R.id.tour_body)
    private val next: TextView = card.findViewById(R.id.tour_next)
    private val skip: View = card.findViewById(R.id.tour_skip)
    private var index = -1
    private var moving: ValueAnimator? = null

    private val back = object : OnBackPressedCallback(true) {
        override fun handleOnBackPressed() = finish()
    }

    /** Pasos que se pueden enseñar ahora: sin objetivo, o con un objetivo visible y ya medido. */
    private val visibleSteps get() = steps.filter { it.target == null || it.target.isShown && it.target.width > 0 }

    fun start() {
        if (visibleSteps.isEmpty()) return onFinish()
        val decor = activity.window.decorView as ViewGroup
        decor.addView(overlay, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        overlay.addView(card)
        overlay.onHoleTapped = ::advance
        next.setOnClickListener { advance() }
        skip.setOnClickListener { finish() }
        activity.onBackPressedDispatcher.addCallback(activity, back)
        overlay.alpha = 0f
        overlay.animate().alpha(1f).setDuration(220).start()
        overlay.startPulse()
        overlay.post { advance() }
    }

    private fun advance() {
        val shown = visibleSteps
        index++
        if (index >= shown.size) return finish()
        val step = shown[index]
        counter.text = activity.getString(R.string.tour_counter, index + 1, shown.size)
        title.text = step.title
        body.text = step.body
        next.setText(if (index == shown.lastIndex) R.string.tour_done else R.string.tour_next)
        skip.visibility = if (index == shown.lastIndex) View.INVISIBLE else View.VISIBLE

        val target = step.target
        if (target == null) return moveTo(null)
        // Si el botón está fuera de la pantalla (pantallas pequeñas, listas con scroll), se trae
        // primero a la vista y se mide después.
        val visible = Rect()
        if (!target.getGlobalVisibleRect(visible) || visible.height() < target.height) {
            target.requestRectangleOnScreen(Rect(0, 0, target.width, target.height), true)
            target.postDelayed({ moveTo(target) }, 250)
        } else {
            moveTo(target)
        }
    }

    /** Lleva el círculo (animado) hasta [target] y coloca la tarjeta donde haya sitio. */
    private fun moveTo(target: View?) {
        val (toX, toY, toR) = holeFor(target)
        val fromX = overlay.cx
        val fromY = overlay.cy
        // La primera vez el círculo «se cierra» desde toda la pantalla sobre el botón.
        val fromR = if (index == 0) hypot(overlay.width.toFloat(), overlay.height.toFloat()) else overlay.radius
        moving?.cancel()
        moving = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 420
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                val t = it.animatedValue as Float
                overlay.setHole(
                    if (index == 0 && target != null) toX else fromX + (toX - fromX) * t,
                    if (index == 0 && target != null) toY else fromY + (toY - fromY) * t,
                    fromR + (toR - fromR) * t,
                )
            }
            start()
        }
        placeCard(toY, toR)
    }

    private fun holeFor(target: View?): Triple<Float, Float, Float> {
        if (target == null) return Triple(overlay.width / 2f, overlay.height / 2f, 0f)
        val where = IntArray(2).also { target.getLocationInWindow(it) }
        val origin = IntArray(2).also { overlay.getLocationInWindow(it) }
        val x = where[0] - origin[0] + target.width / 2f
        val y = where[1] - origin[1] + target.height / 2f
        // Círculo que abarca el botón, sin pasarse en los muy anchos (se centra en el texto).
        val r = min(hypot(target.width.toFloat(), target.height.toFloat()) / 2f + dp(12f), dp(150f))
        return Triple(x, y, r)
    }

    /** Debajo del círculo si cabe; si no, encima; si tampoco, centrada. */
    private fun placeCard(holeY: Float, holeR: Float) {
        val insets = ViewCompat.getRootWindowInsets(overlay)
            ?.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
        val top = (insets?.top ?: 0) + dp(16f)
        val bottom = overlay.height - (insets?.bottom ?: 0) - dp(16f)
        val margin = dp(20f).toInt()
        card.measure(
            View.MeasureSpec.makeMeasureSpec(overlay.width - 2 * margin, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
        )
        val h = card.measuredHeight
        val gap = dp(20f)
        val y = when {
            holeR == 0f -> (overlay.height - h) / 2f
            holeY + holeR + gap + h <= bottom -> holeY + holeR + gap
            holeY - holeR - gap - h >= top -> holeY - holeR - gap - h
            else -> (bottom - h).coerceAtLeast(top)
        }
        (card.layoutParams as FrameLayout.LayoutParams).apply {
            width = overlay.width - 2 * margin
            leftMargin = margin
            topMargin = 0
        }
        card.translationY = y
        card.alpha = 0f
        card.animate().alpha(1f).setDuration(260).setStartDelay(120).start()
    }

    private fun finish() {
        if (overlay.parent == null) return
        moving?.cancel()
        back.remove()
        overlay.animate().alpha(0f).setDuration(200).withEndAction {
            overlay.stopPulse()
            (overlay.parent as? ViewGroup)?.removeView(overlay)
        }.start()
        onFinish()
    }

    private fun dp(value: Float) = value * activity.resources.displayMetrics.density

    /** Capa oscura con un agujero circular y un anillo que late alrededor. */
    @SuppressLint("ViewConstructor")
    private class SpotlightView(activity: AppCompatActivity) : FrameLayout(activity) {
        var cx = 0f; private set
        var cy = 0f; private set
        var radius = 0f; private set
        var onHoleTapped: (() -> Unit)? = null

        private val density = resources.displayMetrics.density
        private val dim = Color.argb(205, 0, 0, 0)
        private val clear = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
        }
        private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 3 * density
            color = ContextCompat.getColor(activity, R.color.primary)
        }
        private var pulse = 0f
        private var pulser: ValueAnimator? = null

        init {
            setWillNotDraw(false)
            isClickable = true
            // Las capas de software/hardware hacen falta para que CLEAR abra un agujero de verdad.
            setLayerType(LAYER_TYPE_HARDWARE, null)
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }

        fun setHole(x: Float, y: Float, r: Float) {
            cx = x; cy = y; radius = r
            invalidate()
        }

        fun startPulse() {
            pulser = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 1400
                repeatCount = ValueAnimator.INFINITE
                addUpdateListener { pulse = it.animatedValue as Float; invalidate() }
                start()
            }
        }

        fun stopPulse() = pulser?.cancel()

        override fun dispatchDraw(canvas: Canvas) {
            canvas.drawColor(dim)
            if (radius > 0f) {
                canvas.drawCircle(cx, cy, radius, clear)
                ring.alpha = (255 * (1f - pulse)).toInt()
                canvas.drawCircle(cx, cy, radius + pulse * 14 * density, ring)
            }
            super.dispatchDraw(canvas)
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (event.action == MotionEvent.ACTION_UP && radius > 0f &&
                hypot(event.x - cx, event.y - cy) <= radius
            ) {
                onHoleTapped?.invoke()
            }
            return true // la pantalla de debajo no recibe toques mientras dura el tutorial
        }
    }
}
