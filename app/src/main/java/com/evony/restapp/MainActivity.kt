package com.evony.restapp

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import android.view.Gravity
import androidx.appcompat.app.AppCompatActivity

class MainActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(48, 48, 48, 48)
        }

        val title = TextView(this).apply {
            text = "Evony Rest Co-Pilot Setup"
            textSize = 22f
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 48)
        }

        val btnOverlay = Button(this).apply {
            text = "1. FLOATING BUTTON PERMISSION DEIN"
            setOnClickListener {
                val intent = Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName")
                )
                startActivity(intent)
            }
        }

        val btnAccessibility = Button(this).apply {
            text = "2. AUTO-CLICK SERVICE CHALU KAREIN"
            setOnClickListener {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
        }

        val btnWakePanel = Button(this).apply {
            text = "3. PANEL WAPAS LAYEIN (BINA OFF/ON KIYE)"
            setOnClickListener {
                val service = RestAccessibilityService.instance
                if (service != null) {
                    service.ensureOverlayVisible()
                    Toast.makeText(this@MainActivity, "Panel screen par aa gaya hai!", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(this@MainActivity, "Ek baar Button 2 se service ON karein", Toast.LENGTH_SHORT).show()
                    startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                }
            }
        }

        layout.addView(title)
        layout.addView(btnOverlay)
        layout.addView(btnAccessibility)
        layout.addView(btnWakePanel)
        setContentView(layout)
    }

    override fun onResume() {
        super.onResume()
        RestAccessibilityService.instance?.ensureOverlayVisible()
    }
}

