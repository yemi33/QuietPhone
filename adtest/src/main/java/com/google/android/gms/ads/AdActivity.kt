package com.google.android.gms.ads
import android.app.Activity
import android.os.Bundle
import android.util.Log
import android.widget.Button
class AdActivity : Activity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        setContentView(Button(this).apply { text = "DOWNLOAD NOW"; setOnClickListener { Log.i("ADTEST", "TAP FULLSCREEN AD") } })
    }
}
