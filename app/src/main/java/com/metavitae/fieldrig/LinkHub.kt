package com.metavitae.fieldrig

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.google.android.gms.nearby.Nearby
import com.google.android.gms.nearby.connection.AdvertisingOptions
import com.google.android.gms.nearby.connection.BandwidthInfo
import com.google.android.gms.nearby.connection.ConnectionInfo
import com.google.android.gms.nearby.connection.ConnectionLifecycleCallback
import com.google.android.gms.nearby.connection.ConnectionResolution
import com.google.android.gms.nearby.connection.ConnectionsClient
import com.google.android.gms.nearby.connection.DiscoveredEndpointInfo
import com.google.android.gms.nearby.connection.DiscoveryOptions
import com.google.android.gms.nearby.connection.EndpointDiscoveryCallback
import com.google.android.gms.nearby.connection.Payload
import com.google.android.gms.nearby.connection.PayloadCallback
import com.google.android.gms.nearby.connection.PayloadTransferUpdate
import com.google.android.gms.nearby.connection.Strategy
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.NetworkInterface
import kotlin.concurrent.thread
import kotlin.random.Random

/**
 * One phone-to-phone link shared by every screen (camera, link test, sound test), no internet.
 * Link types: A = Bluetooth only (Nearby, low power), B = Wi-Fi direct (Nearby, may move up to Wi-Fi),
 * C = hotspot (one phone's hotspot with mobile data off, the other joins it; plain UDP on that little network).
 *
 * Messages (text): M ping, E echo, Q motion question, R motion answer, P play-a-miss request, A played.
 * Each is  KIND|id|sentMs|hops|origin|extra...  ; ids are de-duplicated so a relayed copy counts once.
 */
object LinkHub {
    enum class Type(val code: String, val title: String) { A("A", "Bluetooth only"), B("B", "Wi-Fi direct"), C("C", "Hotspot") }
    enum class Role(val title: String) { HOST("Host"), RECEIVER("Receiver"), RELAY("Relay") }

    private const val SERVICE = "com.metavitae.fieldrig.link"
    private const val PORT = 47474
    private val ui = Handler(Looper.getMainLooper())
    private lateinit var app: Context

    @Volatile var running = false; private set
    var type = Type.B; private set
    var role = Role.HOST; private set
    var place = "Side by side"
    var relayOnly = false
    var myName = ""; private set

    // stats
    var sent = 0; var answered = 0; var lastRtt = -1L; var rttSum = 0L
    var got = 0; var firstSeq = -1; var maxSeq = -1; var lastAt = 0L; var lastHops = -1; var hostRtt = -1L; var ignoredDirect = 0
    var passed = 0
    var batteryStart = -1; var batteryNow = -1; var startedAt = 0L
    val peers = linkedMapOf<String, String>()     // id -> name (Nearby) or ip (UDP)
    val quality = mutableMapOf<String, Int>()
    private val pending = mutableSetOf<String>()
    private val seen = HashSet<String>()
    private var seq = 0
    private var motion: Motion? = null
    private var oldVolume = -1

    /** Screens listen here; called on the main thread. */
    val listeners = mutableListOf<(String) -> Unit>()           // a status line
    val messageListeners = mutableListOf<(kind: String, f: List<String>) -> Unit>()
    private fun say(s: String) { ui.post { listeners.toList().forEach { it(s) } } }

    // ---------------- start / stop ----------------

    fun start(ctx: Context, r: Role, t: Type) {
        if (running) stop()
        app = ctx.applicationContext; role = r; type = t; running = true
        sent = 0; answered = 0; lastRtt = -1; rttSum = 0; got = 0; firstSeq = -1; maxSeq = -1; lastAt = 0; lastHops = -1; hostRtt = -1; ignoredDirect = 0; passed = 0
        seen.clear(); peers.clear(); pending.clear(); quality.clear(); seq = 0
        myName = listOf("H", "R", "M")[r.ordinal] + "-" + Build.MODEL.take(10) + "-" + Random.nextInt(100, 999)
        batteryStart = battery(); batteryNow = batteryStart; startedAt = SystemClock.elapsedRealtime()
        motion = Motion(app).also { it.start() }
        volumeHigh()
        if (t == Type.C) udpStart() else nearbyStart(lowPower = t == Type.A)
        log("start", -1, -1, -1)
        if (r == Role.HOST) ui.post(pinger)
        ui.postDelayed(batteryTick, 60_000)
        say("started as ${r.title} · ${t.title}")
    }

    fun stop() {
        if (!running) return
        running = false
        ui.removeCallbacks(pinger); ui.removeCallbacks(batteryTick); ui.removeCallbacks(rediscover)
        if (type == Type.C) udpStop() else { client?.stopAllEndpoints(); client?.stopAdvertising(); client?.stopDiscovery() }
        motion?.stop(); motion = null
        volumeRestore()
        batteryNow = battery()
        log("stop", -1, -1, -1)
        peers.clear(); pending.clear()
        say("stopped")
    }

    fun motionNow(): MotionReport? = motion?.report()
    fun motionTurn(): Float = motion?.turnNow() ?: 0f

    // ---------------- volume: high while linked (founder: "the volumes are set high at all times"), put back after ----------------

    private fun volumeHigh() {
        try {
            val am = app.getSystemService(AudioManager::class.java)
            oldVolume = am.getStreamVolume(AudioManager.STREAM_MUSIC)
            am.setStreamVolume(AudioManager.STREAM_MUSIC, am.getStreamMaxVolume(AudioManager.STREAM_MUSIC), 0)
            log("volume-high:was-$oldVolume", -1, -1, -1)
        } catch (_: Exception) {}
    }
    private fun volumeRestore() {
        try { if (oldVolume >= 0) app.getSystemService(AudioManager::class.java).setStreamVolume(AudioManager.STREAM_MUSIC, oldVolume, 0); log("volume-restored:$oldVolume", -1, -1, -1); oldVolume = -1 } catch (_: Exception) {}
    }

    // ---------------- battery ----------------

    fun battery(c: Context? = null): Int = try {
        val ctx = c ?: if (::app.isInitialized) app else throw IllegalStateException("no context")
        val i = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val l = i?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1; val s = i?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        if (l < 0) -1 else l * 100 / s
    } catch (_: Exception) { -1 }

    private val batteryTick = object : Runnable { override fun run() {
        if (!running) return
        batteryNow = battery(); log("battery:$batteryNow", -1, -1, -1); ui.postDelayed(this, 60_000)
    } }

    // ---------------- sending ----------------

    private val pinger = object : Runnable { override fun run() {
        if (!running) return
        seq++; sent++
        sendAll("M|$seq|${SystemClock.elapsedRealtime()}|0|$myName|$lastRtt", null)
        say("tick")
        ui.postDelayed(this, 2_000)
    } }

    /** Ask every linked phone how its holder is moving (sent at SHOOT). Returns the question id. */
    fun askMotion(): String { val id = Random.nextLong(1, Long.MAX_VALUE).toString(36); sendAll("Q|$id|${SystemClock.elapsedRealtime()}|0|$myName", null); return id }
    /** Solo mode: the pocket phone tells the base phone what to do. X = command, Y = result. Returns the command id. */
    fun command(cmd: String, vararg args: Any): String { val id = Random.nextLong(1, Long.MAX_VALUE).toString(36); sendAll((listOf("X", id, SystemClock.elapsedRealtime(), 0, myName, cmd) + args.toList()).joinToString("|"), null); return id }
    fun result(forId: String, vararg fields: Any) { sendAll((listOf("Y", forId, SystemClock.elapsedRealtime(), 0, myName) + fields.toList()).joinToString("|"), null) }
    /** Restart on another link type, same role (used by the solo run's Bluetooth-only walk). */
    fun switchType(ctx: Context, t: Type) { val r = role; stop(); start(ctx, r, t) }

    /** Ask the other phone to play a miss sound now. */
    fun askPlay(): String { val id = Random.nextLong(1, Long.MAX_VALUE).toString(36); sendAll("P|$id|${SystemClock.elapsedRealtime()}|0|$myName", null); return id }

    private fun sendAll(msg: String, except: String?) {
        if (type == Type.C) { udpSend(msg, null); return }
        val ids = peers.keys.filter { it != except && it !in pending }
        if (ids.isNotEmpty()) client?.sendPayload(ids, Payload.fromBytes(msg.toByteArray()))
    }
    private fun reply(to: String, msg: String) {
        if (type == Type.C) udpSend(msg, to) else client?.sendPayload(to, Payload.fromBytes(msg.toByteArray()))
    }

    // ---------------- receiving (both transports) ----------------

    private fun handle(from: String, msg: String) {
        val f = msg.split("|")
        if (f.size < 5) return
        val kind = f[0]; val id = f[1]; val sentMs = f[2].toLongOrNull() ?: return; val hops = f[3].toIntOrNull() ?: 0; val origin = f[4]
        if (origin == myName) return
        if (role == Role.RECEIVER && kind == "M" && relayOnly && hops == 0) { ignoredDirect++; say("tick"); return }
        if (!seen.add("$kind$origin$id")) return
        if (role == Role.RELAY) { passed++; sendAll((listOf(kind, id, f[2], (hops + 1).toString()) + f.drop(4)).joinToString("|"), from) }
        when (kind) {
            "M" -> if (role == Role.RECEIVER) {
                val s = id.toIntOrNull() ?: return
                val now = SystemClock.elapsedRealtime(); val gap = if (lastAt > 0) now - lastAt else -1L
                lastAt = now; got++; lastHops = hops; if (firstSeq < 0) firstSeq = s; if (s > maxSeq) maxSeq = s
                hostRtt = f.getOrNull(5)?.toLongOrNull() ?: -1L
                reply(from, "E|$id|${f[2]}|0|$myName")
                log("message", s, hops, hostRtt, gap)
            }
            "E" -> if (role == Role.HOST) {
                lastRtt = SystemClock.elapsedRealtime() - sentMs; answered++; rttSum += lastRtt
                log("answer", id.toIntOrNull() ?: -1, hops, lastRtt)
            }
            "Q" -> { val r = motionNow() ?: return; reply(from, "R|$id|${f[2]}|0|$myName|${r.encode()}"); log("motion-asked:${r.state}", -1, hops, -1) }
            "P" -> { SoundFx.miss(); reply(from, "A|$id|${f[2]}|0|$myName"); log("played-miss", -1, hops, -1) }
        }
        ui.post { messageListeners.toList().forEach { it(kind, f) } }
        say("tick")
    }

    // ---------------- Nearby (A and B) ----------------

    private var client: ConnectionsClient? = null
    private var lowPowerMode = false

    private fun nearbyStart(lowPower: Boolean) {
        lowPowerMode = lowPower
        val c = Nearby.getConnectionsClient(app); client = c
        c.startAdvertising(myName, SERVICE, lifecycle, AdvertisingOptions.Builder().setStrategy(Strategy.P2P_CLUSTER).setLowPower(lowPower).build())
            .addOnFailureListener { say("advertise failed: ${it.message}") }
        discover()
        ui.postDelayed(rediscover, 30_000)
    }
    private fun discover() {
        client?.startDiscovery(SERVICE, discovery, DiscoveryOptions.Builder().setStrategy(Strategy.P2P_CLUSTER).setLowPower(lowPowerMode).build())
            ?.addOnFailureListener { say("discovery: ${it.message}") }
    }
    private val rediscover = object : Runnable { override fun run() { if (!running || type == Type.C) return; client?.stopDiscovery(); discover(); ui.postDelayed(this, 30_000) } }

    private val discovery = object : EndpointDiscoveryCallback() {
        override fun onEndpointFound(id: String, i: DiscoveredEndpointInfo) {
            if (!running || id in peers || id in pending) return
            val delay = if (myName < i.endpointName) 0L else 5_000L
            ui.postDelayed({
                if (running && id !in peers && id !in pending) { pending += id; client?.requestConnection(myName, id, lifecycle)?.addOnFailureListener { pending -= id } }
            }, delay)
        }
        override fun onEndpointLost(id: String) {}
    }
    private val lifecycle = object : ConnectionLifecycleCallback() {
        override fun onConnectionInitiated(id: String, ci: ConnectionInfo) { pending += id; client?.acceptConnection(id, payloads); peers[id] = ci.endpointName }
        override fun onConnectionResult(id: String, r: ConnectionResolution) {
            pending -= id
            if (r.status.isSuccess) { log("linked:${peers[id]}", -1, -1, -1); say("linked to ${peers[id]}") } else { peers.remove(id); say("link failed (${r.status.statusCode})") }
        }
        override fun onDisconnected(id: String) { log("lost:${peers[id]}", -1, -1, -1); say("lost ${peers[id]}"); peers.remove(id); quality.remove(id) }
        override fun onBandwidthChanged(id: String, b: BandwidthInfo) { quality[id] = b.quality; say("${peers[id]}: ${qualityName(b.quality)}") }
    }
    private val payloads = object : PayloadCallback() {
        override fun onPayloadReceived(from: String, p: Payload) { val m = p.asBytes()?.let { String(it) } ?: return; ui.post { handle(from, m) } }
        override fun onPayloadTransferUpdate(from: String, u: PayloadTransferUpdate) {}
    }
    fun qualityName(q: Int) = when (q) { 1 -> "Bluetooth"; 2 -> "Wi-Fi (medium)"; 3 -> "Wi-Fi (high)"; else -> if (type == Type.C) "hotspot" else "linking" }
    fun linkKind(): String = if (type == Type.C) "hotspot" else peers.keys.joinToString("+") { qualityName(quality[it] ?: 0) }

    // ---------------- hotspot (C): UDP on the hotspot's own little network ----------------

    private var sock: DatagramSocket? = null
    private var lock: WifiManager.MulticastLock? = null
    private val lastHeard = mutableMapOf<String, Long>()

    private fun udpStart() {
        try {
            lock = app.getSystemService(WifiManager::class.java)?.createMulticastLock("fieldrig")?.apply { setReferenceCounted(false); acquire() }
            val s = DatagramSocket(null).apply { reuseAddress = true; broadcast = true; bind(java.net.InetSocketAddress(PORT)) }
            sock = s
            thread(name = "rig-udp") {
                val buf = ByteArray(1024)
                while (running && !s.isClosed) {
                    try {
                        val p = DatagramPacket(buf, buf.size); s.receive(p)
                        val ip = p.address.hostAddress ?: continue
                        if (isMine(p.address)) continue
                        val m = String(p.data, 0, p.length)
                        ui.post {
                            val fresh = ip !in peers
                            peers[ip] = ip; lastHeard[ip] = SystemClock.elapsedRealtime()
                            if (fresh) { log("linked:$ip", -1, -1, -1); say("linked to $ip") }
                            handle(ip, m)
                        }
                    } catch (_: Exception) {}
                }
            }
            ui.postDelayed(udpWatch, 3000)
            if (role != Role.HOST) ui.post(hello)
        } catch (e: Exception) { say("hotspot link failed: ${e.message}") }
    }
    /** Receivers say hello so the host learns their address even before the first ping. */
    private val hello = object : Runnable { override fun run() { if (!running || type != Type.C) return; udpSend("H|0|0|0|$myName", null); ui.postDelayed(this, 4000) } }
    private val udpWatch = object : Runnable { override fun run() {
        if (!running || type != Type.C) return
        val now = SystemClock.elapsedRealtime()
        lastHeard.filter { now - it.value > 8000 }.keys.forEach { ip -> lastHeard.remove(ip); peers.remove(ip); log("lost:$ip", -1, -1, -1); say("lost $ip") }
        ui.postDelayed(this, 3000)
    } }
    private fun isMine(a: InetAddress) = try { NetworkInterface.getByInetAddress(a) != null } catch (_: Exception) { false }
    private fun broadcastTargets(): List<InetAddress> {
        val out = mutableListOf<InetAddress>()
        try { NetworkInterface.getNetworkInterfaces()?.toList()?.forEach { n -> if (n.isUp && !n.isLoopback) n.interfaceAddresses.forEach { ia -> ia.broadcast?.let { out += it } } } } catch (_: Exception) {}
        try { out += InetAddress.getByName("255.255.255.255") } catch (_: Exception) {}
        return out.distinct()
    }
    private fun udpSend(msg: String, toIp: String?) {
        val s = sock ?: return
        thread {
            try {
                val b = msg.toByteArray()
                if (toIp != null) s.send(DatagramPacket(b, b.size, InetAddress.getByName(toIp), PORT))
                else {
                    // unicast to known peers (works on every hotspot) + broadcast to find new ones
                    peers.keys.toList().forEach { ip -> try { s.send(DatagramPacket(b, b.size, InetAddress.getByName(ip), PORT)) } catch (_: Exception) {} }
                    broadcastTargets().forEach { a -> try { s.send(DatagramPacket(b, b.size, a, PORT)) } catch (_: Exception) {} }
                }
            } catch (_: Exception) {}
        }
    }
    private fun udpStop() { ui.removeCallbacks(udpWatch); ui.removeCallbacks(hello); try { sock?.close() } catch (_: Exception) {}; sock = null; try { lock?.release() } catch (_: Exception) {}; lastHeard.clear() }

    // ---------------- log ----------------

    fun log(event: String, s: Int, hops: Int, rtt: Long, gap: Long = -1L) {
        if (!::app.isInitialized) return
        Logbook.append(app, "link",
            "time,phone,link_type,role,place,event,seq,hops,rtt_ms,gap_ms,linked_count,link_kind,relay_only,battery_pc",
            listOf(Logbook.now(), Build.MODEL, type.code, role.title, place, event, if (s < 0) "" else s, if (hops < 0) "" else hops,
                if (rtt < 0) "" else rtt, if (gap < 0) "" else gap, peers.size, linkKind(), relayOnly, batteryNow))
    }
}
