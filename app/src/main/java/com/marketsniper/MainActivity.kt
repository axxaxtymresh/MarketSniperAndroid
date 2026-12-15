
package com.marketsniper

import android.app.Activity
import android.os.Bundle
import android.graphics.Color
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView

class MainActivity : Activity() {

    private var monitoring = false
    private lateinit var status: TextView
    private lateinit var result: TextView
    private lateinit var button: Button

    private val engine = MarketSniperEngine()

    private lateinit var requestId: EditText
    private lateinit var itemName: EditText
    private lateinit var requestPrice: EditText
    private lateinit var lowestPrice: EditText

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
            if (monitoring) engine.reset()
            updateStatus()
        }

        requestId = createInput("ID заявки")
        itemName = createInput("Название предмета")
        requestPrice = createInput("Цена заявки")
        lowestPrice = createInput("Минимальная цена обычного лота")

        val checkButton = Button(this)
        checkButton.text = "ПРОВЕРИТЬ ЗАЯВКУ"
        checkButton.setOnClickListener {
            checkRequest()
        }

        result = TextView(this)
        result.textSize = 17f
        result.setTextColor(Color.WHITE)

        layout.addView(title)
        layout.addView(status)
        layout.addView(button)
        layout.addView(requestId)
        layout.addView(itemName)
        layout.addView(requestPrice)
        layout.addView(lowestPrice)
        layout.addView(checkButton)
        layout.addView(result)

        setContentView(layout)
        updateStatus()
    }

    private fun createInput(hintText: String): EditText {
        return EditText(this).apply {
            hint = hintText
            setHintTextColor(Color.LTGRAY)
            setTextColor(Color.WHITE)
            inputType = android.text.InputType.TYPE_CLASS_TEXT
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
    }

    private fun checkRequest() {
        if (!monitoring) {
            result.text = "Сначала запусти мониторинг"
            return
        }

        val id = requestId.text.toString().trim()
        val item = itemName.text.toString().trim()
        val offered = requestPrice.text.toString().toLongOrNull()
        val floor = lowestPrice.text.toString().toLongOrNull()

        if (id.isEmpty() || item.isEmpty() ||
            offered == null || floor == null
        ) {
            result.text = "Заполни все поля корректно"
            return
        }

        val now = System.currentTimeMillis()

        val decision = engine.evaluate(
            MarketRequest(
                id = id,
                itemName = item,
                price = offered,
                observedAtMillis = now
            ),
            lowestListingPrice = floor,
            now = now
        )

        result.text = if (decision.suggestedPrice != null) {
            "Новая заявка: ${decision.request.itemName}\n" +
            "Цена игрока: ${decision.request.price}\n" +
            "Предлагаемая цена: ${decision.suggestedPrice}\n" +
            decision.reason
        } else {
            decision.reason
        }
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
