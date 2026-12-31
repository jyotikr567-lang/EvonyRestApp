package com.evony.restapp

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity

class MainActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(50, 80, 50, 50)
        }

        val title = TextView(this).apply {
            text = "⚔️ Evony Rally Automation\n\n1. पहले Overlay परमिशन दें\n2. फिर Accessibility सर्विस ON करें"
            textSize = 18f
            setPadding(0, 0, 0, 40)
        }

        val overlayBtn = Button(this).apply {
            text = "1. Display Over Other Apps ऑन करें"
            setOnClickListener {
                val intent = Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName")
                )
                startActivity(intent)
            }
        }

        val accessBtn = Button(this).apply {
            text = "2. Accessibility Service ऑन करें"
            setOnClickListener {
                val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                startActivity(intent)
            }
        }

        layout.addView(title)
        layout.addView(overlayBtn)
        layout.addView(accessBtn)

        setContentView(layout)
    }
}
