package com.fake.cleaner
import android.app.Activity
import android.os.Bundle
import android.util.Log
import android.view.Gravity
import android.widget.*
class Main : Activity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val l = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER }
        fun btn(t: String, h: Int) = Button(this).apply { text = t; setOnClickListener { Log.i("ADTEST", "TAP $t") }; l.addView(this, LinearLayout.LayoutParams(-1, h)) }
        btn("REAL BUTTON", 300)
        btn("WIN A PRIZE BANNER", 300).id = R.id.ad_view
        val card = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setOnClickListener { Log.i("ADTEST", "TAP SPONSORED CARD") } }
        card.addView(TextView(this).apply { text = "Sponsored" })
        card.addView(TextView(this).apply { text = "Your phone has 13 viruses!"; textSize = 24f }, LinearLayout.LayoutParams(-1, 250))
        l.addView(card, LinearLayout.LayoutParams(-1, -2))
        btn("OTHER BUTTON", 300)
        setContentView(l)
    }
}
