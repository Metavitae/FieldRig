package com.metavitae.fieldrig

import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView

/**
 * The "?" on every Field Rig screen: what each part is, one plain line each, read aloud.
 * (Player tutorials belong to Lurcher itself, founder Nov 5; this is only the test tool's help.)
 */
object Help {
    data class Item(val name: String, val en: String, val es: String)

    val START = listOf(
        Item("Two phones", "One phone STAYS on a stand and watches. The other GOES WITH YOU. Tap the matching big button on each.", "Un teléfono SE QUEDA en un soporte y mira. El otro VA CONTIGO. Toca el botón grande que corresponde en cada uno."),
        Item("Solo run", "On the phone with you press START once. It talks you through everything; you only tap the one big button.", "En el teléfono que llevas presiona START una vez. Te guía hablando; solo tocas el botón grande."),
        Item("Results", "Numbers only, no pictures. At the end both phones save by themselves.", "Solo números, sin fotos. Al final los dos teléfonos guardan solos."),
        Item("Other screens", "Camera, Phone link and Still & sound are the separate tests, for when a helper is there.", "Cámara, Enlace y Quieto y sonido son pruebas sueltas, para cuando hay ayudante."),
    )
    val SOLO = listOf(
        Item("Big amber button", "The only button you need. It says what to do: START, I'M THERE, READY, HEARD IT.", "El único botón que necesitas. Dice qué hacer: START, YA LLEGUÉ, LISTO, LO OÍ."),
        Item("Top line", "Green means the base phone is linked. Amber means it is still looking.", "Verde: el teléfono base está enlazado. Ámbar: todavía lo busca."),
        Item("Ring", "Counts down while something is being measured. Stand still until it empties.", "Cuenta hacia atrás mientras mide. Quédate quieto hasta que se vacíe."),
        Item("Repeat", "Says the step again.", "Repite el paso."),
        Item("Skip step", "Jumps over a step you can't do here (for example 100 metres).", "Salta un paso que no puedes hacer aquí (por ejemplo 100 metros)."),
        Item("Results", "Each finished step, with ✓ when it worked.", "Cada paso terminado, con ✓ cuando funcionó."),
    )
    val CAMERA = listOf(
        Item("Strip at the top", "Compass. The amber arrow is where the phone points.", "Brújula. La flecha ámbar es hacia dónde apunta el teléfono."),
        Item("SAT · NET · battery", "Satellites seen and used, the phone link, battery, tilt and pictures per second.", "Satélites, enlace, batería, inclinación y cuadros por segundo."),
        Item("LIVE · AT SHOOT · MARKER", "LIVE looks all the time. AT SHOOT looks only when you shoot (saves battery). MARKER looks for the coloured armband.", "LIVE mira siempre. AT SHOOT solo al disparar (ahorra batería). MARKER busca el brazalete de color."),
        Item("✓ / ✗ chips", "Which body parts the camera found right now: green found, red not.", "Qué partes del cuerpo encontró: verde sí, rojo no."),
        Item("Left panel", "Distance to the person, how often all four parts are seen, which zone the sight is on, head and heart size.", "Distancia, qué tan seguido ve las cuatro partes, en qué zona está la mira, tamaño de cabeza y corazón."),
        Item("Right rail", "Zoom: + and −, MAX for the furthest, 1× to go back.", "Zoom: + y −, MAX para el máximo, 1× para regresar."),
        Item("Big round button", "LOG writes one row of numbers. In AT SHOOT it becomes SHOOT.", "LOG guarda una fila de números. En AT SHOOT se vuelve SHOOT."),
        Item("TEST · SET", "TEST picks a guided test. SET: marker colour, helper height, pose model.", "TEST elige una prueba guiada. SET: color del marcador, estatura, modelo."),
    )
    val LINK = listOf(
        Item("This phone is", "Host stays put and sends. Receiver is the one that walks. Relay is a third phone in the middle.", "Anfitrión se queda y envía. Receptor es el que camina. Relevo es un tercer teléfono en medio."),
        Item("Link type", "A Bluetooth only, B Wi-Fi direct, C one phone's hotspot. Pick the same on both phones.", "A solo Bluetooth, B Wi-Fi directo, C hotspot de un teléfono. El mismo en los dos."),
        Item("Big numbers", "Messages sent, answered and how long they took.", "Mensajes enviados, contestados y cuánto tardaron."),
    )

    fun show(a: Activity, items: List<Item>) {
        val d = Dialog(a)
        val col = Hud.panel(a, pad = 16).apply { background = Hud.Glass(a, Hud.LINE, 0xF705090D.toInt(), 12f) }
        col.addView(Hud.header(a, TestPlan.t("What you are looking at", "Qué estás viendo"), TestPlan.t("HELP", "AYUDA")))
        items.forEach { it ->
            col.addView(Hud.text(a, it.name, 17f, Hud.ACT, true), Hud.lp(c = a, top = 12))
            col.addView(Hud.text(a, TestPlan.t(it.en, it.es), 15f, Hud.INK), Hud.lp(c = a, top = 2))
        }
        val voice = Voice(a)
        col.addView(Hud.row(a, Hud.ghost(a, TestPlan.t("Read it to me", "Léemelo")) { voice.say(items.joinToString(". ") { i -> i.name + ": " + TestPlan.t(i.en, i.es) }) },
            Hud.act(a, TestPlan.t("Got it", "Entendido")) { d.dismiss() }, gap = 8), Hud.lp(c = a, top = 16))
        d.setOnDismissListener { voice.close() }
        d.setContentView(ScrollView(a).apply { addView(col) })
        d.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT)); d.window?.setDimAmount(0.85f)
        d.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        d.show()
    }

    /** First open after install: the start-screen help shows once by itself. */
    fun firstRun(a: Activity) {
        val p = a.getSharedPreferences("help", Activity.MODE_PRIVATE)
        if (!p.getBoolean("seen", false)) { p.edit().putBoolean("seen", true).apply(); show(a, START) }
    }
}
