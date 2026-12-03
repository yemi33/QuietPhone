package com.fake.cleaner
import android.app.Activity
import android.os.Bundle
import android.widget.*
class Pay : Activity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val l = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        listOf("Card number", "Expiry date", "CVV").forEach { h -> l.addView(EditText(this).apply { hint = h }) }
        setContentView(l)
    }
}
