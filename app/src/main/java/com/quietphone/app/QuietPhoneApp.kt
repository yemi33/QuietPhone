package com.quietphone.app

import android.app.Application

class QuietPhoneApp : Application() {
    override fun onCreate() {
        super.onCreate()
        ProcessTelemetry.initialize(TelemetryConsentStore.open(this), createTelemetryBackend(this))
    }
}
