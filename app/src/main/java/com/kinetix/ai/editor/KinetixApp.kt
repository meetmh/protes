package com.kinetix.ai.editor

import android.app.Application
import com.kinetix.ai.editor.data.SecurePreferences
import com.kinetix.ai.editor.data.db.KinetixDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class KinetixApp : Application() {
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    lateinit var database: KinetixDatabase
        private set
    lateinit var securePrefs: SecurePreferences
        private set

    override fun onCreate() {
        super.onCreate()
        database = KinetixDatabase.getInstance(this)
        securePrefs = SecurePreferences(this)
        appScope.launch {
            KinetixDatabase.seedStarterTemplatesIfNeeded(this@KinetixApp, database)
        }
    }
}
