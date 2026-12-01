package com.example.lantouchpad

import android.content.Context
import android.net.wifi.WifiManager
import android.os.SystemClock
import org.json.JSONObject
import java.io.Closeable
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.net.SocketException
import java.net.SocketTimeoutException
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicBoolean

/** Receives Windows LAN Touchpad UDP discovery announcements. */
class LanDiscoveryClient(
    context: Context,
    private val onDeviceFound: (Device) -> Unit
) : Closeable {
    data class Device(
        val name: String,
        val address: String,
        val port: Int,
        val lastSeenMillis: Long
    )

    private val appContext = context.applicationContext
    private val running = AtomicBoolean(false)
    @Volatile private var socket: DatagramSocket? = null
    private var worker: Thread? = null
    private var multicastLock: WifiManager.MulticastLock? = null

    fun start() {
        if (!running.compareAndSet(false, true)) return
        try {
            val wifi = appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            multicastLock = wifi?.createMulticastLock("lan-touchpad-discovery")?.apply {
                setReferenceCounted(false)
                acquire()
            }
        } catch (_: Exception) {
            // Discovery can still work on devices that do not expose a Wi-Fi multicast lock.
        }
        worker = Thread(::receiveLoop, "lan-touchpad-discovery").apply {
            isDaemon = true
            start()
        }
    }

    private fun receiveLoop() {
        val buffer = ByteArray(2048)
        while (running.get()) {
            var current: DatagramSocket? = null
            try {
                current = DatagramSocket(null).apply {
                    reuseAddress = true
                    broadcast = true
                    soTimeout = 1800
                    bind(InetSocketAddress(DISCOVERY_PORT))
                }
                socket = current
                while (running.get() && !current.isClosed) {
                    val packet = DatagramPacket(buffer, buffer.size)
                    try {
                        current.receive(packet)
                    } catch (_: SocketTimeoutException) {
                        continue
                    }
                    val address = packet.address?.hostAddress ?: continue
                    if (packet.address?.isSiteLocalAddress != true) continue
                    try {
                        val json = JSONObject(String(packet.data, packet.offset, packet.length, StandardCharsets.UTF_8))
                        if (json.optString("type") != "lan_touchpad_discovery") continue
                        val port = json.optInt("port", 8765).takeIf { it in 1..65535 } ?: continue
                        val name = json.optString("name", "Windows 电脑").take(80)
                        onDeviceFound(Device(name, address, port, SystemClock.elapsedRealtime()))
                    } catch (_: Exception) {
                        // Ignore unrelated or malformed LAN broadcasts.
                    }
                }
            } catch (_: SocketException) {
                if (running.get()) Thread.sleep(250)
            } catch (_: Exception) {
                if (running.get()) Thread.sleep(500)
            } finally {
                current?.close()
                if (socket === current) socket = null
            }
        }
    }

    override fun close() {
        if (!running.compareAndSet(true, false)) return
        socket?.close()
        worker?.interrupt()
        try {
            multicastLock?.takeIf { it.isHeld }?.release()
        } catch (_: Exception) {
        }
        multicastLock = null
    }

    companion object {
        private const val DISCOVERY_PORT = 8766
    }
}
