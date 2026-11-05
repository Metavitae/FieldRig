package com.metavitae.fieldrig

import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.CheckBox
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import androidx.activity.ComponentActivity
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
import kotlin.random.Random

/**
 * Experiment 3. Google Nearby Connections: phone to phone over Bluetooth and Wi-Fi, no internet.
 * Host sends a numbered message every 2 seconds. Receiver counts them and answers each one, so the
 * host can time the round trip. Relay passes everything along to every other phone it is linked to.
 *
 * Messages (plain text):  M|seq|hostSentMs|hops|lastRttMs   and   E|seq|hostSentMs|hops
 */
class LinkActivity : ComponentActivity() {
    private val SERVICE = "com.metavitae.fieldrig.link"
    private val roles = listOf("Host (sends)", "Receiver", "Relay (middle phone)")
    private val places = listOf("Side by side", "10 m", "25 m", "50 m", "100 m", "Body between", "Behind a tree", "Via relay", "Other")

    private lateinit var client: ConnectionsClient
    private lateinit var info: TextView
    private lateinit var events: TextView
    private lateinit var relayOnly: CheckBox
    private val ui = Handler(Looper.getMainLooper())

    private var role = 0; private var place = 0
    private var running = false
    private var myName = ""
    private val connected = linkedMapOf<String, String>() // endpoint id -> name
    private val pending = mutableSetOf<String>()
    private val bandwidth = mutableMapOf<String, Int>()
    private val seen = HashSet<String>()

    // Host numbers.
    private var seq = 0; private var echoes = 0; private var lastRtt = -1L; private var rttSum = 0L
    // Receiver numbers.
    private var got = 0; private var firstSeq = -1; private var maxSeq = -1; private var ignoredDirect = 0
    private var lastAt = 0L; private var lastHops = -1; private var hostRtt = -1L
    // Relay numbers.
    private var passed = 0
    private val eventLines = ArrayDeque<String>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        client = Nearby.getConnectionsClient(this)
        val col = Ui.column(this)
        col.addView(Ui.title(this, "Phone-to-phone link"))
        col.addView(Ui.text(this, "Turn Bluetooth and Location on. Internet and mobile data can stay off. " +
                "Pick a role on each phone, then press Start on all of them."))
        col.addView(spinner(roles) { role = it; relayOnly.visibility = if (it == 1) View.VISIBLE else View.GONE })
        col.addView(spinner(places) { place = it; if (running) note("place → ${places[it]}") })
        relayOnly = CheckBox(this).apply {
            text = "Count only messages that came through the relay"; setTextColor(Color.WHITE); visibility = View.GONE
        }
        col.addView(relayOnly)
        col.addView(Ui.button(this, "Start") { start() })
        col.addView(Ui.button(this, "Stop") { stop() })
        info = TextView(this).apply { textSize = 16f; setTextColor(Color.WHITE); typeface = android.graphics.Typeface.MONOSPACE; setPadding(0, 16, 0, 16) }
        col.addView(info)
        col.addView(Ui.text(this, "Signal strength: Nearby Connections does not report it, so it is not logged. " +
                "The log shows instead whether the link is Bluetooth (slow) or upgraded to Wi-Fi (fast)."))
        events = Ui.text(this, "")
        col.addView(events)
        setContentView(ScrollView(this).apply { setBackgroundColor(Ui.BG); addView(col) })
        refresh()
    }

    // ---------- start / stop ----------

    private fun start() {
        if (running) return
        running = true
        seq = 0; echoes = 0; lastRtt = -1; rttSum = 0; got = 0; firstSeq = -1; maxSeq = -1; ignoredDirect = 0; passed = 0; seen.clear()
        myName = listOf("H", "R", "M")[role] + "-" + Build.MODEL.take(10) + "-" + Random.nextInt(100, 999)
        val strategy = Strategy.P2P_CLUSTER
        client.startAdvertising(myName, SERVICE, linkCallbacks, AdvertisingOptions.Builder().setStrategy(strategy).build())
            .addOnFailureListener { note("advertise failed: ${it.message}") }
        discover()
        note("started as ${roles[role]}")
        log("start", -1, -1, -1L)
        if (role == 0) ui.post(sender)
        ui.post(rediscover)
    }

    private fun discover() {
        client.startDiscovery(SERVICE, discovery, DiscoveryOptions.Builder().setStrategy(Strategy.P2P_CLUSTER).build())
            .addOnFailureListener { note("discovery: ${it.message}") }
    }

    /** Looking again every 30 seconds helps phones that walked out of range find each other again. */
    private val rediscover = object : Runnable {
        override fun run() {
            if (!running) return
            client.stopDiscovery(); discover()
            ui.postDelayed(this, 30_000)
        }
    }

    private fun stop() {
        if (!running) return
        running = false
        ui.removeCallbacks(sender); ui.removeCallbacks(rediscover)
        client.stopAllEndpoints(); client.stopAdvertising(); client.stopDiscovery()
        connected.clear(); pending.clear()
        log("stop", -1, -1, -1L)
        note("stopped")
        refresh()
    }

    override fun onDestroy() { stop(); super.onDestroy() }

    // ---------- finding and linking ----------

    private val discovery = object : EndpointDiscoveryCallback() {
        override fun onEndpointFound(id: String, i: DiscoveredEndpointInfo) {
            if (!running || id in connected || id in pending) return
            // Only one side asks, to avoid both asking at once; the other side asks after 5 s if still not linked.
            val delay = if (myName < i.endpointName) 0L else 5_000L
            ui.postDelayed({
                if (running && id !in connected && id !in pending) {
                    pending += id
                    client.requestConnection(myName, id, linkCallbacks).addOnFailureListener { pending -= id }
                }
            }, delay)
        }
        override fun onEndpointLost(id: String) {}
    }

    private val linkCallbacks = object : ConnectionLifecycleCallback() {
        override fun onConnectionInitiated(id: String, ci: ConnectionInfo) {
            pending += id
            client.acceptConnection(id, payloads)
            connected[id] = ci.endpointName
        }
        override fun onConnectionResult(id: String, r: ConnectionResolution) {
            pending -= id
            if (r.status.isSuccess) { note("linked to ${connected[id]}"); log("linked:${connected[id]}", -1, -1, -1L) }
            else { connected.remove(id); note("link failed (${r.status.statusCode})") }
            refresh()
        }
        override fun onDisconnected(id: String) {
            note("lost ${connected[id]}"); log("lost:${connected[id]}", -1, -1, -1L)
            connected.remove(id); bandwidth.remove(id); refresh()
        }
        override fun onBandwidthChanged(id: String, b: BandwidthInfo) {
            bandwidth[id] = b.quality
            note("${connected[id]}: ${quality(b.quality)}")
        }
    }

    private fun quality(q: Int) = when (q) { 1 -> "Bluetooth (low)"; 2 -> "Wi-Fi (medium)"; 3 -> "Wi-Fi (high)"; else -> "unknown" }

    // ---------- messages ----------

    private val sender = object : Runnable {
        override fun run() {
            if (!running) return
            seq++
            sendAll("M|$seq|${SystemClock.elapsedRealtime()}|0|$lastRtt", except = null)
            refresh()
            ui.postDelayed(this, 2_000)
        }
    }

    private fun sendAll(msg: String, except: String?) {
        val ids = connected.keys.filter { it != except && it !in pending }
        if (ids.isNotEmpty()) client.sendPayload(ids, Payload.fromBytes(msg.toByteArray()))
    }

    private val payloads = object : PayloadCallback() {
        override fun onPayloadReceived(from: String, p: Payload) {
            val msg = p.asBytes()?.let { String(it) } ?: return
            ui.post { handle(from, msg) }
        }
        override fun onPayloadTransferUpdate(from: String, u: PayloadTransferUpdate) {}
    }

    private fun handle(from: String, msg: String) {
        val f = msg.split("|")
        if (f.size < 4) return
        val kind = f[0]; val s = f[1].toIntOrNull() ?: return; val sent = f[2].toLongOrNull() ?: return; val hops = f[3].toIntOrNull() ?: 0
        // In relay-only mode a direct copy is ignored without being remembered, so the relayed copy still counts.
        if (role == 1 && kind == "M" && relayOnly.isChecked && hops == 0) { ignoredDirect++; refresh(); return }
        if (!seen.add("$kind$s")) return // already had this one (it can arrive twice through a relay)
        when (role) {
            2 -> { // relay: pass it on, one hop more
                passed++
                val fwd = (listOf(kind, f[1], f[2], (hops + 1).toString()) + f.drop(4)).joinToString("|")
                sendAll(fwd, except = from)
            }
            1 -> if (kind == "M") {
                val now = SystemClock.elapsedRealtime()
                val gap = if (lastAt > 0) now - lastAt else -1L
                lastAt = now; got++; lastHops = hops
                if (firstSeq < 0) firstSeq = s
                if (s > maxSeq) maxSeq = s
                hostRtt = f.getOrNull(4)?.toLongOrNull() ?: -1L
                client.sendPayload(from, Payload.fromBytes("E|$s|$sent|0".toByteArray()))
                log("message", s, hops, hostRtt, gap)
            }
            0 -> if (kind == "E") {
                lastRtt = SystemClock.elapsedRealtime() - sent
                echoes++; rttSum += lastRtt
                log("answer", s, hops, lastRtt)
            }
        }
        refresh()
    }

    // ---------- screen and log ----------

    private val ticker = object : Runnable { override fun run() { refresh(); ui.postDelayed(this, 1_000) } }
    override fun onResume() { super.onResume(); ui.post(ticker) }
    override fun onPause() { super.onPause(); ui.removeCallbacks(ticker) }

    private fun refresh() {
        val links = if (connected.isEmpty()) "none" else connected.entries.joinToString { "${it.value} · ${quality(bandwidth[it.key] ?: 0)}" }
        val s = StringBuilder()
        s.append(if (running) "RUNNING as ${roles[role]}\n" else "stopped\n")
        s.append("place: ${places[place]}\nlinked to: $links\n\n")
        when (role) {
            0 -> {
                s.append("sent: $seq\nanswered: $echoes")
                if (seq > 0) s.append("  (${echoes * 100 / seq}%)")
                s.append("\nround trip: last ${ms(lastRtt)}, average ${ms(if (echoes > 0) rttSum / echoes else -1)}\n")
            }
            1 -> {
                val expected = if (firstSeq < 0) 0 else maxSeq - firstSeq + 1
                s.append("received: $got of $expected")
                if (expected > 0) s.append("  (${got * 100 / expected}%)")
                s.append("\nmissed: ${expected - got}\n")
                s.append("delay (half the round trip): ${ms(if (hostRtt >= 0) hostRtt / 2 else -1)}\n")
                s.append("last came through: ${if (lastHops < 0) "–" else if (lastHops == 0) "direct" else "relay ($lastHops hop)"}\n")
                s.append("since last message: ${if (lastAt == 0L) "–" else "%.1f s".format((SystemClock.elapsedRealtime() - lastAt) / 1000f)}\n")
                if (relayOnly.isChecked) s.append("direct messages ignored: $ignoredDirect\n")
            }
            2 -> s.append("passed along: $passed\n")
        }
        info.text = s
        events.text = eventLines.joinToString("\n")
    }

    private fun ms(v: Long) = if (v < 0) "–" else "$v ms"

    private fun note(t: String) {
        eventLines.addFirst("${Logbook.now().substring(11, 19)}  $t")
        while (eventLines.size > 12) eventLines.removeLast()
        refresh()
    }

    private fun log(event: String, s: Int, hops: Int, rtt: Long, gap: Long = -1L) {
        Logbook.append(this, "link",
            "time,phone,role,place,event,seq,hops,rtt_ms,gap_ms,linked_count,link_type,relay_only",
            listOf(Logbook.now(), Build.MODEL, roles[role].substringBefore(" ("), places[place], event,
                if (s < 0) "" else s, if (hops < 0) "" else hops, if (rtt < 0) "" else rtt, if (gap < 0) "" else gap,
                connected.size, connected.keys.joinToString("+") { quality(bandwidth[it] ?: 0) }, relayOnly.isChecked))
    }

    private fun spinner(items: List<String>, onPick: (Int) -> Unit) = Spinner(this).apply {
        adapter = object : ArrayAdapter<String>(this@LinkActivity, android.R.layout.simple_spinner_item, items) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View =
                (super.getView(position, convertView, parent) as TextView).apply { setTextColor(Color.WHITE); textSize = 15f }
        }.also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
        onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) = onPick(pos)
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }
    }
}
