package com.example.myapplication

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.LinkedBlockingQueue
import kotlin.concurrent.thread

object LocalSocksCaptureServer {
    private const val DEFAULT_PORT = 10808
    private const val GAME_PORT = 8001

    private val running = AtomicBoolean(false)
    private val acceptedConnections = AtomicLong(0)
    private var serverSocket: ServerSocket? = null

    @JvmStatic
    fun start(port: Int = DEFAULT_PORT): Int {
        if (running.get()) return port
        val socket = ServerSocket(port, 50, InetAddress.getByName("127.0.0.1"))
        serverSocket = socket
        running.set(true)
        PacketLogStore.add("本机 SOCKS5 捕获器已启动：127.0.0.1:$port")
        thread(name = "local-socks-capture", isDaemon = true) {
            acceptLoop(socket)
        }
        return port
    }

    @JvmStatic
    fun stop() {
        running.set(false)
        runCatching { serverSocket?.close() }
        serverSocket = null
        PacketLogStore.add("本机 SOCKS5 捕获器已停止")
    }

    @JvmStatic
    fun isRunning(): Boolean = running.get()

    @JvmStatic
    fun acceptedConnectionCount(): Long = acceptedConnections.get()

    private fun acceptLoop(socket: ServerSocket) {
        while (running.get()) {
            val client = runCatching { socket.accept() }.getOrNull() ?: break
            thread(name = "socks-client", isDaemon = true) {
                handleClient(client)
            }
        }
    }

    private fun handleClient(client: Socket) {
        client.use { c ->
            c.soTimeout = 15_000
            val input = BufferedInputStream(c.getInputStream())
            val output = BufferedOutputStream(c.getOutputStream())

            val version = input.read()
            if (version != 0x05) return
            val methods = input.read()
            if (methods <= 0) return
            repeat(methods) { input.read() }
            output.write(byteArrayOf(0x05, 0x00))
            output.flush()

            val reqVersion = input.read()
            val cmd = input.read()
            input.read() // rsv
            val atyp = input.read()
            if (reqVersion != 0x05 || cmd != 0x01) {
                writeSocksReply(output, 0x07)
                return
            }

            val host = readAddress(input, atyp)
            val port = readPort(input)
            val remote = runCatching { Socket(host, port) }.getOrElse {
                PacketLogStore.add("SOCKS 连接失败：$host:$port ${it.message}")
                writeSocksReply(output, 0x05)
                return
            }

            writeSocksReply(output, 0x00)
            acceptedConnections.incrementAndGet()
            PacketLogStore.add("SOCKS 转发：$host:$port")

            remote.use { r ->
                c.soTimeout = 0
                r.soTimeout = 0
                val upParser = if (port == GAME_PORT) StzbStreamParser("client->$host:$port") else null
                val downParser = if (port == GAME_PORT) StzbStreamParser("$host:$port->client") else null
                val up = pipe(c, r, upParser)
                val down = pipe(r, c, downParser)
                up.join()
                down.join()
            }
        }
    }

    private fun pipe(from: Socket, to: Socket, parser: StzbStreamParser?): Thread {
        return thread(name = "socks-pipe", isDaemon = true) {
            val buf = ByteArray(16 * 1024)
            runCatching {
                val input = from.getInputStream()
                val output = to.getOutputStream()
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    val writeStart = System.nanoTime()
                    output.write(buf, 0, n)
                    output.flush()
                    CaptureCost.recordForward(System.nanoTime() - writeStart)
                    // Decoding is 46.7 ms on average and 249 ms at worst per 16 KB chunk, measured on
                    // 2026-12-08. It stays off this thread: a worker takes a copy and parses it there,
                    // so the pipe can go straight back to reading.
                    if (parser != null) CaptureParseWorker.submit(parser, buf, n)
                }
            }
            runCatching { to.shutdownOutput() }
        }
    }

    private fun readAddress(input: BufferedInputStream, atyp: Int): String {
        return when (atyp) {
            0x01 -> ByteArray(4).also { input.readFully(it) }.joinToString(".") { (it.toInt() and 0xff).toString() }
            0x03 -> {
                val len = input.read()
                val data = ByteArray(len)
                input.readFully(data)
                String(data, Charsets.UTF_8)
            }
            0x04 -> {
                val data = ByteArray(16)
                input.readFully(data)
                InetAddress.getByAddress(data).hostAddress.orEmpty()
            }
            else -> error("unsupported atyp=$atyp")
        }
    }

    private fun readPort(input: BufferedInputStream): Int {
        val hi = input.read()
        val lo = input.read()
        return ((hi and 0xff) shl 8) or (lo and 0xff)
    }

    private fun writeSocksReply(output: BufferedOutputStream, code: Int) {
        output.write(byteArrayOf(0x05, code.toByte(), 0x00, 0x01, 0, 0, 0, 0, 0, 0))
        output.flush()
    }

    private fun BufferedInputStream.readFully(buffer: ByteArray) {
        var off = 0
        while (off < buffer.size) {
            val n = read(buffer, off, buffer.size - off)
            if (n < 0) error("unexpected eof")
            off += n
        }
    }
}

/**
 * The parse/forward split, as numbers instead of an opinion.
 *
 * Measured 2026-12-08 (build 10051, decode still on the forwarding thread): 46.7 ms of decode per
 * 16 KB chunk on average, 249 ms worst. That is the game's own loading time, because the pipe could
 * not read the next chunk while it was decoding. Since build 10052 the decode runs on
 * [CaptureParseWorker], so `forward` should now be the only thing on the game's path.
 */
object CaptureCost {
    private const val REPORT_EVERY = 200

    private val windowForward = AtomicLong()
    private val windowParse = AtomicLong()
    private val windowChunks = AtomicLong()
    private val windowMaxParse = AtomicLong()
    private val totalChunks = AtomicLong()
    private val totalParse = AtomicLong()

    fun recordForward(nanos: Long) {
        windowForward.addAndGet(nanos)
    }

    @Synchronized
    fun recordParse(nanos: Long) {
        windowParse.addAndGet(nanos)
        windowChunks.incrementAndGet()
        totalChunks.incrementAndGet()
        totalParse.addAndGet(nanos)
        if (nanos > windowMaxParse.get()) windowMaxParse.set(nanos)
        if (windowChunks.get() % REPORT_EVERY != 0L) return

        val chunks = windowChunks.getAndSet(0)
        val forwardMs = windowForward.getAndSet(0) / 1_000_000
        val parseMs = windowParse.getAndSet(0) / 1_000_000
        val maxMs = windowMaxParse.getAndSet(0) / 1_000_000
        // Integer arithmetic on purpose: String.format follows the device locale, and a decimal
        // comma would make this line harder to read back than it is worth.
        val averageTenths = if (chunks > 0) parseMs * 10 / chunks else 0
        PacketLogStore.add(
            "抓包开销：$chunks 块，转发 $forwardMs ms / 解析 $parseMs ms" +
                "（均 ${averageTenths / 10}.${averageTenths % 10} ms，最长 $maxMs ms）" +
                "；积压 ${CaptureParseWorker.pendingCount()} 丢弃 ${CaptureParseWorker.droppedCount()}" +
                "；累计 ${totalChunks.get()} 块 / 解析 ${totalParse.get() / 1_000_000_000} s",
        )
    }

    @Synchronized
    fun summary(): String =
        "抓包累计：${totalChunks.get()} 块，解析 ${totalParse.get() / 1_000_000_000} s"
}

/**
 * Decode/parse worker, one thread for the whole capture session.
 *
 * The queue is bounded on purpose: if the game ever produces bytes faster than this worker can parse
 * them, the right thing to do is lose some analysis, not to stall the network. Drops are counted and
 * reported in the cost line above.
 */
internal object CaptureParseWorker {
    private const val MAX_PENDING = 256

    private val pending = LinkedBlockingQueue<Job>(MAX_PENDING)
    private val dropped = AtomicLong()
    private var worker: Thread? = null
    private val workerLock = Any()

    private class Job(val parser: StzbStreamParser, val bytes: ByteArray)

    fun submit(parser: StzbStreamParser, buffer: ByteArray, length: Int) {
        if (length <= 0) return
        if (!pending.offer(Job(parser, buffer.copyOf(length)))) {
            dropped.incrementAndGet()
            return
        }
        ensureWorker()
    }

    fun pendingCount(): Int = pending.size

    fun droppedCount(): Long = dropped.get()

    private fun ensureWorker() {
        synchronized(workerLock) {
            if (worker?.isAlive == true) return
            worker = thread(name = "capture-parse", isDaemon = true) {
                while (true) {
                    val job = pending.take()
                    val start = System.nanoTime()
                    runCatching { job.parser.append(job.bytes, job.bytes.size) }
                    CaptureCost.recordParse(System.nanoTime() - start)
                }
            }
        }
    }
}
