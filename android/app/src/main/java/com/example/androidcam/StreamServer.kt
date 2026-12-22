package com.example.androidcam

import java.io.IOException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** TCP-сервер, один клиент. USB работает через `adb forward tcp:5005 tcp:5005`. */
class StreamServer {
    private class Item(val data: ByteArray, val video: Boolean)

    private class Conn(val sock: Socket) {
        val q = LinkedBlockingQueue<Item>()
        var pendingVideo = 0
        var waitingKey = true
    }

    private var ss: ServerSocket? = null
    @Volatile private var conn: Conn? = null
    @Volatile var hasClient = false
        private set
    private var hello = ByteArray(0)

    var onClient: ((Boolean) -> Unit)? = null
    var onRequestKeyframe: (() -> Unit)? = null

    fun start(port: Int, hello: ByteArray) {
        this.hello = hello
        val s = ServerSocket()
        s.reuseAddress = true
        s.bind(InetSocketAddress(port))
        ss = s
        Thread { acceptLoop(s) }.also { it.isDaemon = true }.start()
    }

    private fun acceptLoop(s: ServerSocket) {
        while (!s.isClosed) {
            val c = try { s.accept() } catch (e: IOException) { break }
            try { c.tcpNoDelay = true } catch (_: Exception) {}
            attach(c)
        }
    }

    private fun attach(sock: Socket) {
        val c = Conn(sock)
        conn?.let { try { it.sock.close() } catch (_: Exception) {} }
        conn = c
        hasClient = true
        onClient?.invoke(true)
        onRequestKeyframe?.invoke()
        Thread { writer(c) }.also { it.isDaemon = true }.start()
    }

    private fun writer(c: Conn) {
        try {
            val os = c.sock.getOutputStream()
            os.write(Packet.make(Packet.CONFIG, 0, 0, hello))
            while (!c.sock.isClosed) {
                val item = c.q.poll(1, TimeUnit.SECONDS) ?: continue
                os.write(item.data)
                if (item.video) synchronized(c) { c.pendingVideo-- }
            }
        } catch (_: Exception) {
        } finally {
            try { c.sock.close() } catch (_: Exception) {}
            if (conn === c) {
                conn = null
                hasClient = false
                onClient?.invoke(false)
            }
        }
    }

    fun send(data: ByteArray, video: Boolean, key: Boolean) {
        val c = conn ?: return
        if (video) {
            synchronized(c) {
                if (c.waitingKey) {
                    if (!key) return
                    c.waitingKey = false
                } else if (!key && c.pendingVideo >= 4) {
                    // Канал не успевает: роняем дельта-кадры и просим новый кейфрейм (минимум задержки)
                    c.waitingKey = true
                    onRequestKeyframe?.invoke()
                    return
                }
                c.pendingVideo++
            }
        } else if (c.q.size > 500) {
            return
        }
        c.q.add(Item(data, video))
    }

    fun stop() {
        try { conn?.sock?.close() } catch (_: Exception) {}
        conn = null
        hasClient = false
        try { ss?.close() } catch (_: Exception) {}
        ss = null
    }
}
