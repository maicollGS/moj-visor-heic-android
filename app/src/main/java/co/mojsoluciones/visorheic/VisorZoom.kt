package co.mojsoluciones.visorheic

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.RectF
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.widget.ImageView
import kotlin.math.abs
import kotlin.math.min

/**
 * ImageView con zoom de pellizco, doble toque y arrastre.
 * Deslizar a los lados (sin zoom) cambia de foto.
 */
class VisorZoom @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : ImageView(context, attrs) {

    var alDeslizar: ((siguiente: Boolean) -> Unit)? = null

    private val matriz = Matrix()
    private val valores = FloatArray(9)
    private var escalaBase = 1f
    private val zoomMaximo = 8f

    private val detectorEscala = ScaleGestureDetector(context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(d: ScaleGestureDetector): Boolean {
                val actual = escalaRelativa()
                var factor = d.scaleFactor
                val destino = actual * factor
                if (destino < 1f) factor = 1f / actual
                if (destino > zoomMaximo) factor = zoomMaximo / actual
                matriz.postScale(factor, factor, d.focusX, d.focusY)
                limitar()
                return true
            }
        })

    private val detectorGestos = GestureDetector(context,
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent) = true

            override fun onDoubleTap(e: MotionEvent): Boolean {
                if (escalaRelativa() > 1.05f) ajustar()
                else {
                    matriz.postScale(2.5f, 2.5f, e.x, e.y)
                    limitar()
                }
                return true
            }

            override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean {
                if (escalaRelativa() > 1.01f) {
                    matriz.postTranslate(-dx, -dy)
                    limitar()
                }
                return true
            }

            override fun onFling(e1: MotionEvent?, e2: MotionEvent, vx: Float, vy: Float): Boolean {
                if (escalaRelativa() <= 1.01f && e1 != null) {
                    val dx = e2.x - e1.x
                    if (abs(dx) > 120 && abs(vx) > abs(vy)) {
                        alDeslizar?.invoke(dx < 0)
                        return true
                    }
                }
                return false
            }
        })

    init {
        scaleType = ImageView.ScaleType.MATRIX
    }

    override fun setImageBitmap(bm: Bitmap?) {
        super.setImageBitmap(bm)
        post { ajustar() }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        ajustar()
    }

    fun ajustar() {
        val d = drawable ?: return
        if (width == 0 || height == 0) return
        val iw = d.intrinsicWidth.toFloat()
        val ih = d.intrinsicHeight.toFloat()
        escalaBase = min(width / iw, height / ih)
        matriz.reset()
        matriz.postScale(escalaBase, escalaBase)
        matriz.postTranslate((width - iw * escalaBase) / 2f, (height - ih * escalaBase) / 2f)
        imageMatrix = matriz
    }

    private fun escalaRelativa(): Float {
        matriz.getValues(valores)
        return valores[Matrix.MSCALE_X] / escalaBase
    }

    private fun limitar() {
        val d = drawable ?: return
        val r = RectF(0f, 0f, d.intrinsicWidth.toFloat(), d.intrinsicHeight.toFloat())
        matriz.mapRect(r)
        var dx = 0f
        var dy = 0f
        if (r.width() <= width) dx = (width - r.width()) / 2f - r.left
        else if (r.left > 0) dx = -r.left
        else if (r.right < width) dx = width - r.right
        if (r.height() <= height) dy = (height - r.height()) / 2f - r.top
        else if (r.top > 0) dy = -r.top
        else if (r.bottom < height) dy = height - r.bottom
        matriz.postTranslate(dx, dy)
        imageMatrix = matriz
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        detectorEscala.onTouchEvent(event)
        detectorGestos.onTouchEvent(event)
        if (escalaRelativa() > 1.01f) parent?.requestDisallowInterceptTouchEvent(true)
        return true
    }
}
