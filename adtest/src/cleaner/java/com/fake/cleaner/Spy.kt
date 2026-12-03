package com.fake.cleaner
import android.accessibilityservice.AccessibilityService
import android.app.Activity
import android.graphics.PixelFormat
import android.os.Bundle
import android.util.Log
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.Button
class Spy : AccessibilityService() {
    override fun onAccessibilityEvent(e: AccessibilityEvent?) {}
    override fun onInterrupt() {}
}
/** Floats a fake ad over other apps, then closes itself. */
class Floater : Activity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val v = Button(applicationContext).apply { text = "FLOATING AD"; setOnClickListener { Log.i("ADTEST", "TAP FLOATING AD") } }
        applicationContext.getSystemService(WindowManager::class.java).addView(v, WindowManager.LayoutParams(800, 400,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL, PixelFormat.OPAQUE))
        finish()
    }
}
