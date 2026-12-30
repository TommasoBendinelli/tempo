package org.tbend.tempo

import android.app.Application
import com.google.android.material.color.DynamicColors

class TempoApp : Application() {
    override fun onCreate() {
        super.onCreate()
        AgentCommands.register()
        DynamicColors.applyToActivitiesIfAvailable(this)
    }
}
