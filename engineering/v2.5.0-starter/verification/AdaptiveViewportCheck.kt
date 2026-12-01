import com.example.lantouchpad.AdaptiveViewport
import com.example.lantouchpad.RemoteFitMode
import com.example.lantouchpad.WindowWidthClass

fun main() {
    check(AdaptiveViewport.widthClass(599) == WindowWidthClass.COMPACT)
    check(AdaptiveViewport.widthClass(600) == WindowWidthClass.MEDIUM)
    check(AdaptiveViewport.widthClass(840) == WindowWidthClass.EXPANDED)

    val fit = AdaptiveViewport.contentRect(1000f, 600f, 1920f, 1080f, RemoteFitMode.FIT)!!
    check(kotlin.math.abs(fit.left - 0f) < 0.01f)
    check(kotlin.math.abs(fit.top - 18.75f) < 0.01f)
    check(AdaptiveViewport.mapToNormalized(500f, 5f, fit, RemoteFitMode.FIT) == null)
    val center = AdaptiveViewport.mapToNormalized(500f, 300f, fit, RemoteFitMode.FIT)!!
    check(kotlin.math.abs(center.x - 0.5f) < 0.001f)
    check(kotlin.math.abs(center.y - 0.5f) < 0.001f)

    val fill = AdaptiveViewport.contentRect(1000f, 600f, 1920f, 1080f, RemoteFitMode.FILL)!!
    val fillPoint = AdaptiveViewport.mapToNormalized(0f, 300f, fill, RemoteFitMode.FILL)!!
    check(fillPoint.x > 0f && fillPoint.x < 0.5f)
    println("AdaptiveViewport checks passed")
}
