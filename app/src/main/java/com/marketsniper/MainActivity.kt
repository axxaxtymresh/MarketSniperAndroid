package com.marketsniper

import android.app.Activity
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.graphics.Color

class MainActivity : Activity() {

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

        val status = TextView(this)
        status.text = "Мониторинг рынка не запущен"
        status.textSize = 16f
        status.setTextColor(Color.GREEN)

        val button = Button(this)
        button.text = "ЗАПУСТИТЬ МОНИТОРИНГ"
        button.setOnClickListener {
            status.text = "Прототип запущен"
        }

        layout.addView(title)
        layout.addView(status)
        layout.addView(button)

        setContentView(layout)
    }
}
