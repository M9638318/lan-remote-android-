package com.example.lantouchpad

import android.media.MediaCodec
import android.media.MediaFormat
import android.os.Build
import android.view.Surface
import java.nio.ByteBuffer

/**
 * Hardware-first AVC decoder for protocol-v3 Annex-B access units.
 * The caller owns the Surface and must recreate this decoder when resolution changes.
 * JPEG remains the fallback path; this class is not wired into the current ScreenView yet.
 */
class H264SurfaceDecoder(
    private val surface: Surface,
    private val onError: (String) -> Unit
) : AutoCloseable {
    private var codec: MediaCodec? = null
    private var width = 0
    private var height = 0

    @Synchronized
    fun start(width: Int, height: Int, sps: ByteArray, pps: ByteArray) {
        require(width in 16..8192 && height in 16..8192)
        require(sps.isNotEmpty() && pps.isNotEmpty())
        stopCodec()
        try {
            val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
                setByteBuffer("csd-0", ByteBuffer.wrap(withStartCode(sps)))
                setByteBuffer("csd-1", ByteBuffer.wrap(withStartCode(pps)))
                if (Build.VERSION.SDK_INT >= 30) setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
            }
            val decoder = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            decoder.configure(format, surface, null, 0)
            decoder.start()
            codec = decoder
            this.width = width
            this.height = height
        } catch (error: Exception) {
            stopCodec()
            onError("H.264 解码器初始化失败：${error.message ?: error.javaClass.simpleName}")
            throw error
        }
    }

    @Synchronized
    fun queueAccessUnit(data: ByteArray, presentationTimeUs: Long, keyFrame: Boolean) {
        val active = codec ?: return
        if (data.isEmpty()) return
        try {
            val inputIndex = active.dequeueInputBuffer(0)
            if (inputIndex < 0) return // Drop stale input; do not build a latency queue.
            val input = active.getInputBuffer(inputIndex)
            if (input == null) {
                active.queueInputBuffer(inputIndex, 0, 0, presentationTimeUs, 0)
                return
            }
            if (data.size > input.capacity()) {
                active.queueInputBuffer(inputIndex, 0, 0, presentationTimeUs, 0)
                onError("H.264 帧超过解码缓冲区容量")
                return
            }
            input.clear()
            input.put(data)
            val flags = if (keyFrame) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
            active.queueInputBuffer(inputIndex, 0, data.size, presentationTimeUs, flags)
            drainOutput(active)
        } catch (error: Exception) {
            onError("H.264 解码数据错误：${error.message ?: error.javaClass.simpleName}")
        }
    }

    private fun drainOutput(active: MediaCodec) {
        val info = MediaCodec.BufferInfo()
        while (true) {
            val index = active.dequeueOutputBuffer(info, 0)
            when {
                index >= 0 -> active.releaseOutputBuffer(index, true)
                index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> Unit
                index == MediaCodec.INFO_TRY_AGAIN_LATER -> return
                else -> return
            }
        }
    }

    @Synchronized
    fun stopCodec() {
        val old = codec ?: return
        codec = null
        runCatching { old.stop() }
        runCatching { old.release() }
        width = 0
        height = 0
    }

    override fun close() = stopCodec()

    private fun withStartCode(data: ByteArray): ByteArray {
        if (data.size >= 4 && data[0] == 0.toByte() && data[1] == 0.toByte() && data[2] == 0.toByte() && data[3] == 1.toByte()) return data
        if (data.size >= 3 && data[0] == 0.toByte() && data[1] == 0.toByte() && data[2] == 1.toByte()) return data
        return byteArrayOf(0, 0, 0, 1) + data
    }
}
