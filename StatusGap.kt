package com.cleanbar.hider.shizuku

import android.app.Activity
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch

private const val TEXT_ID = 0x00C1EA4
private const val OWNER = "com.android.shell"
private const val NAME = "CleanBarNoGap"
private const val OFF = "cmd overlay disable --user current $OWNER:$NAME"

/** Runs via app_process with shell rights (no hidden API limits there). */
object OverlayMain {
    @JvmStatic
    fun main(args: Array<String>) {
        val overlay = Class.forName("android.content.om.FabricatedOverlay")
        val builder = Class.forName("android.content.om.FabricatedOverlay\$Builder")
            .getConstructor(String::class.java, String::class.java, String::class.java)
            .newInstance(OWNER, NAME, "android")
        val built = builder.javaClass.getMethod("build").invoke(builder)

        // Zero dimension (unit 0 = px)
        val set = overlay.getMethod(
            "setResourceValue", String::class.java, Float::class.javaPrimitiveType,
            Int::class.javaPrimitiveType, String::class.java
        )
        listOf("", "_default", "_portrait", "_landscape").forEach {
            set.invoke(built, "android:dimen/status_bar_height$it", 0f, 0, null)
        }

        val txClass = Class.forName("android.content.om.OverlayManagerTransaction")
        val txBuilder = Class.forName("android.content.om.OverlayManagerTransaction\$Builder")
            .getDeclaredConstructor().apply { isAccessible = true }.newInstance()
        txBuilder.javaClass.getMethod("registerFabricatedOverlay", overlay).invoke(txBuilder, built)
        val tx = txBuilder.javaClass.getMethod("build").invoke(txBuilder)

        val binder = Class.forName("android.os.ServiceManager")
            .getMethod("getService", String::class.java).invoke(null, "overlay")
        val om = Class.forName("android.content.om.IOverlayManager\$Stub")
            .getMethod("asInterface", IBinder::class.java).invoke(null, binder)
        Class.forName("android.content.om.IOverlayManager")
            .getMethod("commit", txClass).invoke(om, tx)
    }
}

/** Lives outside the activity, which is recreated when the overlay changes. */
private object Rollback {
    val handler = Handler(Looper.getMainLooper())
    val scope = MainScope()
    var status = ""
    var onChange: () -> Unit = {}
    private val revert = Runnable { run(OFF, "Отступ возвращён") }

    fun run(command: String, ok: String) {
        scope.launch {
            val result = ShizukuManager.executeCommand(command, 20L)
            status = result.fold({ ok }, { "Ошибка: ${it.message}" })
            onChange()
        }
    }

    fun enable(apk: String) {
        handler.removeCallbacks(revert)
        handler.postDelayed(revert, 20_000)
        run(
            "CLASSPATH='$apk' app_process /system/bin ${OverlayMain::class.java.name}" +
                " && cmd overlay enable --user current $OWNER:$NAME",
            "Проверьте жесты и шторку. Без «Оставить» откат через 20 с"
        )
    }

    fun keep() {
        handler.removeCallbacks(revert)
        status = "Оставлено"
        onChange()
    }

    fun disable() {
        handler.removeCallbacks(revert)
        revert.run()
    }
}

class StatusGapActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val text = TextView(this).apply {
            id = TEXT_ID
            textSize = 18f
            gravity = Gravity.CENTER
            text = Rollback.status
        }
        fun button(label: String, action: () -> Unit) = Button(this).apply {
            this.text = label
            setOnClickListener { action() }
        }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(48, 48, 48, 48)
            addView(button("Убрать отступ") {
                if (ShizukuManager.hasPermission()) Rollback.enable(applicationInfo.sourceDir)
                else text.text = "Сначала разрешите Shizuku в CleanBar"
                Unit
            })
            addView(button("Оставить") { Rollback.keep() })
            addView(button("Вернуть отступ") { Rollback.disable() })
            addView(text)
        })
    }

    override fun onResume() {
        super.onResume()
        Rollback.onChange = { findViewById<TextView>(TEXT_ID)?.text = Rollback.status }
    }
}
