package app.sunwidget.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View

/** App 內的大型日出日落進度條。 */
class SunBarView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    private val renderer = SunBarRenderer(resources.displayMetrics.density)
    private val bounds = RectF()
    private var visual: SunBarRenderer.Visual? = null

    fun setVisual(value: SunBarRenderer.Visual) {
        if (value == visual) return
        visual = value
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val v = visual ?: return
        bounds.set(
            paddingLeft.toFloat(),
            paddingTop.toFloat(),
            (width - paddingRight).toFloat(),
            (height - paddingBottom).toFloat(),
        )
        renderer.draw(canvas, bounds, v)
    }
}
