package android.media
import android.view.Surface
import java.nio.ByteBuffer
class MediaFormat {
    fun setByteBuffer(key: String, value: ByteBuffer) {}
    fun setInteger(key: String, value: Int) {}
    companion object {
        const val MIMETYPE_VIDEO_AVC = "video/avc"
        const val KEY_LOW_LATENCY = "low-latency"
        fun createVideoFormat(mime: String, width: Int, height: Int) = MediaFormat()
    }
}
class MediaCodec {
    class BufferInfo
    fun configure(format: MediaFormat, surface: Surface, crypto: Any?, flags: Int) {}
    fun start() {}
    fun stop() {}
    fun release() {}
    fun dequeueInputBuffer(timeoutUs: Long): Int = 0
    fun getInputBuffer(index: Int): ByteBuffer? = ByteBuffer.allocate(4096)
    fun queueInputBuffer(index: Int, offset: Int, size: Int, presentationTimeUs: Long, flags: Int) {}
    fun dequeueOutputBuffer(info: BufferInfo, timeoutUs: Long): Int = INFO_TRY_AGAIN_LATER
    fun releaseOutputBuffer(index: Int, render: Boolean) {}
    companion object {
        const val BUFFER_FLAG_KEY_FRAME = 1
        const val INFO_OUTPUT_FORMAT_CHANGED = -2
        const val INFO_TRY_AGAIN_LATER = -1
        fun createDecoderByType(mime: String) = MediaCodec()
    }
}
