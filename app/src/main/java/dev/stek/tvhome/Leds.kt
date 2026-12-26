package dev.stek.tvhome

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Handler
import android.os.HandlerThread
import android.os.PowerManager
import android.util.Log
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

/**
 * LEDs behind the TV that follow whatever is on screen, with no box in between: Android mirrors the screen into a
 * 64x36 picture, the colours along its edges go over Wi-Fi (DDP) to a WLED controller found on the network.
 * The strip runs along the top, first LED on the left. If it also climbs the left side first and goes down the right
 * side last, say how many LEDs are on each: am start -S -n dev.stek.tvhome/.MainActivity --ei ledsLeft 33 --ei ledsRight 33
 * No WLED around = never asks for anything. Protected video (Netflix) is black in the mirror, so the LEDs stay off.
 */
class LedService : Service() {
    companion object {
        const val ASK = 77
        private const val W = 64; private const val H = 36
        private const val PERIOD = 33L     // ~30 updates per second
        // How fast a LED reaches its new colour. It moves like a damped spring: sets off gently, speeds up, lands without
        // bouncing, so a cut is soft but not late (90% there in ~350 ms). Taste: lower is slower.
        private const val SPEED = 11f
        private const val DARK = 18        // brightest channel of a letterbox bar (they are rarely pure 0)
        // LEDs are linear, pictures are not: without it dark scenes glow grey
        private val LINEAR = FloatArray(256) { Math.pow(it / 255.0, 2.2).toFloat() }
        // A white sky lights all three colours of every LED and blinds in a dark room. White never goes past this share of
        // full light, pure colours are left alone. Taste, not maths: raise it for a brighter sky.
        private const val WHITE = 0.13f
        private var busy = false           // looking for WLED, waiting for the answer, running, or refused: do not ask again
        private var wled: Pair<String, Int>? = null

        /** From the Home, every time it comes back: starts the LEDs once a WLED answers and the user allows the mirror. */
        fun ensure(a: Activity) {
            val p = a.getSharedPreferences("leds", Context.MODE_PRIVATE)
            for (side in arrayOf("ledsLeft", "ledsRight")) if (a.intent.hasExtra(side)) p.edit().putInt(side, a.intent.getIntExtra(side, 0)).apply()
            if (busy) return
            busy = true
            thread {
                // the strip of last time, without asking: after a power cut the TV, its Wi-Fi and the strip come back in any order,
                // and colours sent too early are simply lost
                val known = Wled.known(p)
                val w = known ?: Wled.find(a.applicationContext)
                a.runOnUiThread {
                    // never pop the system's question over another app: if the Home is gone, next time
                    if (w == null || !a.hasWindowFocus()) { busy = false; return@runOnUiThread }
                    wled = w
                    runCatching { a.startActivityForResult(a.getSystemService(MediaProjectionManager::class.java).createScreenCaptureIntent(), ASK) }
                }
                if (known == null) return@thread
                Thread.sleep(60_000) // by now everything is on: has the strip changed address or length?
                val now = Wled.find(a.applicationContext)
                if (now != null && now != known) a.runOnUiThread { a.stopService(Intent(a, LedService::class.java)); busy = false; if (a.hasWindowFocus()) ensure(a) }
            }
        }

        fun answered(a: Activity, result: Int, data: Intent?) {
            if (result == Activity.RESULT_OK && data != null) a.startForegroundService(Intent(a, LedService::class.java).putExtra("grant", data))
        }
    }

    private val worker = HandlerThread("leds").apply { start() }
    private val h by lazy { Handler(worker.looper) }
    private var projection: MediaProjection? = null
    private var mirror: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var socket = DatagramSocket()
    private lateinit var to: InetAddress
    private lateinit var now: FloatArray
    private lateinit var pace: FloatArray // how fast each colour is changing, per second
    private var left = 0; private var right = 0
    private val px = IntArray(W * H)
    private var readAt = 0L
    private var bar = 0; private var barSeen = 0; private var barTimes = 0
    private var lastTick = 0L
    private var seq = 0; private var off = false
    private var frames = 0; private var ticks = 0

    override fun onBind(i: Intent?) = null

    override fun onStartCommand(i: Intent?, flags: Int, id: Int): Int {
        getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel("leds", "LED", NotificationManager.IMPORTANCE_LOW))
        startForeground(1, Notification.Builder(this, "leds").setSmallIcon(android.R.drawable.ic_menu_view).setContentTitle("LED").build())
        val grant = i?.getParcelableExtra<Intent>("grant"); val w = wled
        if (grant == null || w == null || mirror != null) { if (mirror == null) stopSelf(); return START_NOT_STICKY }
        val p = getSystemService(MediaProjectionManager::class.java).getMediaProjection(Activity.RESULT_OK, grant)
        projection = p
        p.registerCallback(object : MediaProjection.Callback() { override fun onStop() = stopSelf() }, h)
        now = FloatArray(w.second * 3); pace = FloatArray(w.second * 3)
        val prefs = getSharedPreferences("leds", MODE_PRIVATE)
        left = prefs.getInt("ledsLeft", 0).coerceIn(0, w.second); right = prefs.getInt("ledsRight", 0).coerceIn(0, w.second - left)
        val r = ImageReader.newInstance(W, H, PixelFormat.RGBA_8888, 3); reader = r
        // always take the picture at once, even when it is not needed: a full queue would hold up the TV's own drawing
        r.setOnImageAvailableListener({ it.acquireLatestImage()?.use { img ->
            frames++
            val t = System.nanoTime() / 1_000_000
            if (t - readAt < PERIOD - 10) return@use
            readAt = t
            val plane = img.planes[0]; val ints = plane.buffer.asIntBuffer()
            for (y in 0 until H) { ints.position(y * plane.rowStride / 4); ints.get(px, y * W, W) }
            findBars()
        } }, h)
        mirror = p.createVirtualDisplay("leds", W, H, 160, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, r.surface, null, h)
        h.post { to = InetAddress.getByName(w.first); tick() }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        h.removeCallbacksAndMessages(null)
        h.post { // on the LED thread: closing the picture while it is being read crashes the app
            mirror?.release(); reader?.close(); projection?.stop()
            if (::to.isInitialized) { now.fill(0f); send() }
            socket.close(); worker.quitSafely()
        }
        busy = false
    }

    /** Runs on its own clock, not on new pictures: a still image sends none, and WLED goes dark after 2.5 s of silence. */
    private fun tick() {
        val t = System.nanoTime() / 1_000_000
        if (lastTick != 0L && t - lastTick > 2_500) Log.w("TVHome", "leds: held up for ${t - lastTick} ms") // seen once on the Sony, cause unknown
        val dt = if (lastTick == 0L) PERIOD / 1000f else (t - lastTick) / 1000f
        lastTick = t
        val on = getSystemService(PowerManager::class.java).isInteractive
        if (on) { mix(dt); send(); off = false } else if (!off) { now.fill(0f); pace.fill(0f); send(); off = true } // TV in standby
        if (++ticks % 900 == 0) { Log.i("TVHome", "leds: $frames pictures in 900 ticks, bar $bar"); frames = 0 }
        h.postDelayed(::tick, if (on) PERIOD else 1_000L)
    }

    /** Black bars are part of the film: without this the LEDs would stay off for the whole of it. */
    private fun findBars() {
        fun dark(y: Int): Boolean { for (x in 0 until W) { val c = px[y * W + x]
            if ((c and 255) > DARK || (c shr 8 and 255) > DARK || (c shr 16 and 255) > DARK) return false }; return true }
        var n = 0
        while (n < H / 4 && dark(n) && dark(H - 1 - n)) n++
        if (n == H / 4) return // a dark scene says nothing about the bars
        if (n == barSeen) barTimes++ else { barSeen = n; barTimes = 1 }
        if (barTimes == 30) bar = n // same answer for a second
    }

    /** Each LED takes the average of the piece of picture next to it: 4 pixels along the edge, 6 going in. */
    // ponytail: bars at the sides (old 4:3 films) are not looked for, there the side LEDs just stay off
    private fun mix(dt: Float) {
        val fade = Math.exp((-SPEED * dt).toDouble()).toFloat()
        fun ease(j: Int, goal: Float) { // critically damped spring, exact for any dt: a late update does not make it jump
            val gap = now[j] - goal; val k = (pace[j] + SPEED * gap) * dt
            now[j] = goal + (gap + k) * fade; pace[j] = (pace[j] - SPEED * k) * fade
        }
        val n = now.size / 3; val top = n - left - right
        for (i in 0 until n) {
            val x0: Int; val y0: Int; val side = i < left || i >= left + top
            if (side) {
                val down = if (i < left) 1 - (i + 0.5f) / left else (i - left - top + 0.5f) / right // left goes up, right comes down
                x0 = if (i < left) 0 else W - 6
                y0 = (bar + down * (H - 2 * bar) - 2).toInt().coerceIn(bar, H - bar - 4)
            } else { x0 = ((i - left + 0.5f) / top * W - 2).toInt().coerceIn(0, W - 4); y0 = bar }
            var r = 0; var g = 0; var b = 0 // the mirror's pixels are ABGR
            for (y in y0 until y0 + (if (side) 4 else 6)) for (x in x0 until x0 + (if (side) 6 else 4)) {
                val c = px[y * W + x]; r += c and 255; g += c shr 8 and 255; b += c shr 16 and 255
            }
            ease(i * 3, r / 24f); ease(i * 3 + 1, g / 24f); ease(i * 3 + 2, b / 24f)
        }
    }

    private fun send() {
        seq = seq % 15 + 1
        val d = ByteArray(10 + now.size)
        d[0] = 0x41; d[1] = seq.toByte(); d[2] = 0x0B; d[3] = 1 // DDP v1 + push, RGB 8 bit, default output
        d[8] = (now.size shr 8).toByte(); d[9] = now.size.toByte()
        for (i in now.indices step 3) {
            val r = LINEAR[now[i].toInt().coerceIn(0, 255)]; val g = LINEAR[now[i + 1].toInt().coerceIn(0, 255)]; val b = LINEAR[now[i + 2].toInt().coerceIn(0, 255)]
            val white = minOf(r, g, b) / WHITE; val k = 255 / Math.sqrt(1.0 + white * white)
            d[10 + i] = (r * k + 0.5).toInt().toByte(); d[11 + i] = (g * k + 0.5).toInt().toByte(); d[12 + i] = (b * k + 0.5).toInt().toByte()
        }
        // a socket stays tied to the Wi-Fi connection it was born on: after a drop it only fails, make another one
        runCatching { socket.send(DatagramPacket(d, d.size, to, 4048)) }.onFailure { socket.close(); runCatching { socket = DatagramSocket() } }
    }
}

/** Address and number of LEDs of the WLED controller in the house. Blocking: call it from a thread. */
private object Wled {
    fun known(p: SharedPreferences) = p.getString("ip", null)?.let { ip -> p.getInt("count", 0).takeIf { it > 0 }?.let { ip to it } }

    fun find(ctx: Context): Pair<String, Int>? {
        val prefs = ctx.getSharedPreferences("leds", Context.MODE_PRIVATE)
        // the address that worked last time first: mDNS is flaky on these Wi-Fi networks
        val ip = prefs.getString("ip", null)?.takeIf { count(it) != null } ?: search(ctx) ?: return null
        val n = count(ip) ?: return null
        prefs.edit().putString("ip", ip).putInt("count", n).apply()
        Log.i("TVHome", "leds: $n on $ip")
        return ip to n
    }

    private fun count(ip: String): Int? = runCatching {
        // plain socket: the app forbids clear-text HTTP and this is one line of it, on the home network
        Socket().use { s ->
            s.connect(InetSocketAddress(ip, 80), 2_000); s.soTimeout = 3_000
            s.getOutputStream().write("GET /json/info HTTP/1.0\r\nHost: $ip\r\n\r\n".toByteArray())
            // WLED answers at once but never closes the connection: stop at the number, not at the end of the stream
            val got = StringBuilder(); val buf = ByteArray(2048); var n: Int? = null
            while (n == null && got.length < 20_000) {
                val k = s.getInputStream().read(buf); if (k < 0) break
                got.append(String(buf, 0, k, Charsets.ISO_8859_1))
                n = Regex("\"leds\":\\{\"count\":(\\d+),").find(got)?.groupValues?.get(1)?.toInt()
            }
            n?.takeIf { it in 1..480 } // more do not fit in one DDP packet
        }
    }.getOrNull()

    private fun search(ctx: Context): String? {
        val nsd = ctx.getSystemService(NsdManager::class.java); val found = AtomicReference<String>(); val done = CountDownLatch(1)
        val l = object : NsdManager.DiscoveryListener {
            override fun onServiceFound(s: NsdServiceInfo) = nsd.resolveService(s, object : NsdManager.ResolveListener {
                override fun onServiceResolved(r: NsdServiceInfo) { r.host?.hostAddress?.let { found.set(it); done.countDown() } }
                override fun onResolveFailed(s: NsdServiceInfo, e: Int) {}
            })
            override fun onServiceLost(s: NsdServiceInfo) {}
            override fun onDiscoveryStarted(t: String) {}
            override fun onDiscoveryStopped(t: String) {}
            override fun onStartDiscoveryFailed(t: String, e: Int) { done.countDown() }
            override fun onStopDiscoveryFailed(t: String, e: Int) {}
        }
        runCatching { nsd.discoverServices("_wled._tcp", NsdManager.PROTOCOL_DNS_SD, l); done.await(10, TimeUnit.SECONDS) }
        runCatching { nsd.stopServiceDiscovery(l) }
        return found.get()
    }
}
