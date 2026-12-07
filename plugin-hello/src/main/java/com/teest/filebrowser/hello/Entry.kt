package com.teest.filebrowser.hello

import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import com.teest.filebrowser.pluginapi.HostApi
import com.teest.filebrowser.pluginapi.PluginEntry

/** The smallest useful plugin: a screen made of normal Android views. */
class Entry : PluginEntry {
    private lateinit var host: HostApi
    private var clicks = 0

    override fun attach(app: Context, host: HostApi) { this.host = host }

    override fun createView(context: Context): View {
        val c = host.colors()                       // theme colours of the app (background, onBackground, ..., primary, onPrimary)
        val top = host.insets()[0]; val bottom = host.insets()[1]
        val title = TextView(context).apply {
            text = "Hallo aus dem Plugin!"
            textSize = 24f
            setTextColor(c[1])
            gravity = Gravity.CENTER
        }
        val button = Button(context).apply {
            this.text = "Tippen"
            setTextColor(c[7]); setBackgroundColor(c[6])
            setOnClickListener { clicks++; host.toast("Getippt: $clicks") }
        }
        val back = Button(context).apply { this.text = "Schließen"; setOnClickListener { host.close() } }
        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(c.getOrElse(0) { Color.BLACK })
            setPadding(48, top + 48, 48, bottom + 48)
            addView(title); addView(button); addView(back)
        }
    }

    override fun disposeView(view: View) {}
    override fun onBack(): Boolean = false          // false: the app closes the screen
    override fun onRequest(extras: Bundle) {}
    override fun nowPlaying(): Bundle? = null       // no floating media bar for this plugin
    override fun control(command: String) {}
    override fun onServiceCommand(service: Service, intent: Intent?): Int { service.stopSelf(); return Service.START_NOT_STICKY }
    override fun onServiceDestroy(service: Service) {}
}
