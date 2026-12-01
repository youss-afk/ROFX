package com.fpsoverlay

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView

class MainActivity : Activity() {

    private lateinit var sp: SharedPreferences

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        sp = getSharedPreferences("p", MODE_PRIVATE)
        if (Build.VERSION.SDK_INT >= 33)
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)

        val d = resources.displayMetrics.density
        val pad = (20 * d).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }

        val swOn = Switch(this).apply {
            text = "تشغيل عداد الفريمات"
            isChecked = sp.getBoolean("on", false)
        }

        val pkgLabel = TextView(this).apply { text = "اللعبة (package name):"; setPadding(0, pad, 0, 0) }
        val etPkg = EditText(this).apply {
            setSingleLine()
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            setText(sp.getString("pkg", "com.dts.freefireth"))
            addTextChangedListener(object : TextWatcher {
                override fun afterTextChanged(s: Editable?) {
                    sp.edit().putString("pkg", s.toString().trim()).apply()
                }
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            })
        }
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val w = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        row.addView(Button(this).apply {
            text = "Free Fire"
            setOnClickListener { etPkg.setText("com.dts.freefireth") }
        }, w)
        row.addView(Button(this).apply {
            text = "Free Fire MAX"
            setOnClickListener { etPkg.setText("com.dts.freefiremax") }
        }, w)

        val sizeLabel = TextView(this).apply { setPadding(0, pad, 0, 0) }
        val seek = SeekBar(this).apply { max = 32; progress = sp.getInt("size", 16) - 8 }
        val swLock = Switch(this).apply {
            text = "تثبيت (قفل السحب)"
            isChecked = sp.getBoolean("locked", false)
            setPadding(0, pad, 0, 0)
        }
        val swRoot = Switch(this).apply {
            text = "استخدام Root (لو موبايلك معمول له root)"
            isChecked = sp.getBoolean("root", false)
            setPadding(0, pad, 0, 0)
        }
        val btnReset = Button(this).apply { text = "رجّع المكان الافتراضي" }
        val help = TextView(this).apply {
            setPadding(0, pad, 0, 0)
            setTextIsSelectable(true)
            text = "خطوة لازمة مرة واحدة (من الكمبيوتر والموبايل متوصل بـ USB debugging):\n\n" +
                    "adb shell pm grant com.fpsoverlay android.permission.DUMP\n\n" +
                    "لو العداد كتب !DUMP يبقى الصلاحية لسه ما اتدّتش."
        }

        fun label() { sizeLabel.text = "الحجم: ${seek.progress + 8}" }
        fun push() {
            if (sp.getBoolean("on", false))
                startForegroundService(Intent(this, OverlayService::class.java)
                    .setAction(OverlayService.ACTION_UPDATE))
        }
        label()

        swOn.setOnCheckedChangeListener { b, on ->
            if (on && !Settings.canDrawOverlays(this)) {
                b.isChecked = false
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName")))
                return@setOnCheckedChangeListener
            }
            sp.edit().putBoolean("on", on).apply()
            val i = Intent(this, OverlayService::class.java)
            if (on) startForegroundService(i) else stopService(i)
        }
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar, p: Int, u: Boolean) {
                sp.edit().putInt("size", p + 8).apply(); label(); push()
            }
            override fun onStartTrackingTouch(s: SeekBar) {}
            override fun onStopTrackingTouch(s: SeekBar) {}
        })
        swLock.setOnCheckedChangeListener { _, v -> sp.edit().putBoolean("locked", v).apply(); push() }
        swRoot.setOnCheckedChangeListener { _, v -> sp.edit().putBoolean("root", v).apply(); push() }
        btnReset.setOnClickListener { sp.edit().putInt("x", 50).putInt("y", 120).apply(); push() }

        listOf(swOn, pkgLabel, etPkg, row, sizeLabel, seek, swLock, swRoot, btnReset, help)
            .forEach { root.addView(it) }
        setContentView(ScrollView(this).apply { addView(root) })
    }
}
