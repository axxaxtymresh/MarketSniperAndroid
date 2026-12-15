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

    private lateinit var currentPriceInput: EditText
    private lateinit var fieldPriceInput: EditText
    private lateinit var result: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 48, 32, 32)
            setBackgroundColor(Color.rgb(20, 20, 28))
        }

        val title = TextView(this).apply {
            text = "MARKET SNIPER"
            textSize = 26f
            setTextColor(Color.WHITE)
        }

        val status = TextView(this).apply {
            text = "Логика цены перенесена с ПК"
            textSize = 16f
            setTextColor(Color.GREEN)
        }

        currentPriceInput = createInput("Текущая цена заявки, например 1.25")
        fieldPriceInput = createInput("Цена из поля ввода, например 1.40")

        val calculateButton = Button(this).apply {
            text = "ПРОВЕРИТЬ РАСЧЁТ"
            setOnClickListener { calculate() }
        }

        result = TextView(this).apply {
            textSize = 17f
            setTextColor(Color.WHITE)
        }

        val note = TextView(this).apply {
            text = "Сейчас проверяется только формула. Захват экрана, OCR и автоматические нажатия будут подключены следующим этапом."
            textSize = 14f
            setTextColor(Color.LTGRAY)
        }

        layout.addView(title)
        layout.addView(status)
        layout.addView(currentPriceInput)
        layout.addView(fieldPriceInput)
        layout.addView(calculateButton)
        layout.addView(result)
        layout.addView(note)

        setContentView(layout)
    }

    private fun createInput(hintText: String): EditText =
        EditText(this).apply {
            hint = hintText
            setHintTextColor(Color.LTGRAY)
            setTextColor(Color.WHITE)
            inputType = android.text.InputType.TYPE_CLASS_NUMBER or
                android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL or
                android.text.InputType.TYPE_NUMBER_FLAG_SIGNED
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

    private fun calculate() {
        val current = MarketSniperEngine.parsePriceCents(
            currentPriceInput.text.toString()
        )
        val field = MarketSniperEngine.parsePriceCents(
            fieldPriceInput.text.toString()
        )

        if (current == null || field == null) {
            result.text = "Введи обе цены в формате 1.25"
            return
        }

        val counter = MarketSniperEngine.calculateCounterPriceCents(current, field)
        result.text = if (counter == null) {
            "Цена из поля должна быть больше 0.03"
        } else {
            "Цена перебивания: ${MarketSniperEngine.formatPrice(counter)}"
        }
    }
}
