package com.example.lantouchpad

import android.content.ContentResolver
import android.net.Uri
import org.json.JSONObject
import java.io.Closeable
import java.io.OutputStream

/** Internal transport contract for LAN/direct providers; not a public plugin API. */
internal interface ConnectionProvider : Closeable {
    fun connect(url: String, token: String)
    fun disconnect()
    fun isConnected(): Boolean
    fun sendJson(json: JSONObject): Boolean
    fun sendScreenControl(quality: String, fps: Int, monitor: Int = 1, bitrateMbps: Int = 8)
    fun requestPcFilePicker()
    fun beginUpload(fileId: Long, name: String, size: Long)
    fun sendDocument(resolver: ContentResolver, uri: Uri, fileId: Long, expectedSize: Long)
    fun attachDownloadSink(fileId: Long, output: OutputStream, expectedSize: Long, expectedHash: String = "")
    fun pauseFile(fileId: Long, paused: Boolean, direction: String)
    fun cancelFile(fileId: Long)
}

/** Current LAN WebSocket adapter. Future internal transports can implement the same contract. */
internal class WebSocketConnectionProvider(
    private val transport: WebSocketManager
) : ConnectionProvider {
    override fun connect(url: String, token: String) = transport.connect(url, token)
    override fun disconnect() = transport.disconnect()
    override fun isConnected(): Boolean = transport.isConnected()
    override fun sendJson(json: JSONObject): Boolean = transport.sendJson(json)
    override fun sendScreenControl(quality: String, fps: Int, monitor: Int, bitrateMbps: Int) =
        transport.sendScreenControl(quality, fps, monitor, bitrateMbps)
    override fun requestPcFilePicker() = transport.requestPcFilePicker()
    override fun beginUpload(fileId: Long, name: String, size: Long) = transport.beginUpload(fileId, name, size)
    override fun sendDocument(resolver: ContentResolver, uri: Uri, fileId: Long, expectedSize: Long) =
        transport.sendDocument(resolver, uri, fileId, expectedSize)
    override fun attachDownloadSink(fileId: Long, output: OutputStream, expectedSize: Long, expectedHash: String) =
        transport.attachDownloadSink(fileId, output, expectedSize, expectedHash)
    override fun pauseFile(fileId: Long, paused: Boolean, direction: String) =
        transport.pauseFile(fileId, paused, direction)
    override fun cancelFile(fileId: Long) = transport.cancelFile(fileId)
    override fun close() = transport.close()
}
