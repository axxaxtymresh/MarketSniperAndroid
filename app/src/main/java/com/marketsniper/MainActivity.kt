
package com.marketsniper

import android.app.Activity
import android.os.Bundle
import android.graphics.Color
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

class MainActivity : Activity() {

    private var monitoring = false
    private lateinit var status: TextView
    private lateinit var button: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val layout = LinearLayout(this)
        layout.orientation = LinearLayout.VERTICAL
        layout.setPadding(32, 48, 32, 32)
        layout.setBackgroundColor(Color.rgb(20, 20, 28))

        val title = TextView(this)
        title.text = "MARKET SNIPER"
        title.textSize = 26f
        title.setTextColor(Color.WHITE)

        status = TextView(this)
        status.textSize = 18f
        status.setTextColor(Color.GREEN)

        button = Button(this)

        button.setOnClickListener {
            monitoring = !monitoring
            updateStatus()
        }

        layout.addView(title)
        layout.addView(status)
        layout.addView(button)

        setContentView(layout)

        updateStatus()
    }

    private fun updateStatus() {
        if (monitoring) {
            status.text = "Мониторинг включён"
            button.text = "ОСТАНОВИТЬ МОНИТОРИНГ"
        } else {
            status.text = "Мониторинг выключен"
            button.text = "ЗАПУСТИТЬ МОНИТОРИНГ"
        }
    }
}

