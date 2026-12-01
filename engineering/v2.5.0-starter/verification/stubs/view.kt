package android.view
class MotionEvent {
    val actionMasked: Int = 0
    val actionIndex: Int = 0
    val pointerCount: Int = 0
    val eventTime: Long = 0
    fun getPointerId(index: Int): Int = 0
    fun getX(index: Int): Float = 0f
    fun getY(index: Int): Float = 0f
    fun getPressure(index: Int): Float = 0f
    fun getOrientation(index: Int): Float = 0f
    companion object {
        const val ACTION_CANCEL = 3
        const val ACTION_DOWN = 0
        const val ACTION_POINTER_DOWN = 5
        const val ACTION_MOVE = 2
        const val ACTION_POINTER_UP = 6
        const val ACTION_UP = 1
    }
}
class Surface
