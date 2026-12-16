package com.zhaoyi.shizhang

import android.app.Application
import com.zhaoyi.shizhang.data.AppDatabase
import com.zhaoyi.shizhang.island.MiclawSessionStore
import com.zhaoyi.shizhang.island.RustBridge
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class ShizhangApp : Application() {
    internal val photoTask by lazy { com.zhaoyi.shizhang.ui.PhotoRecognition(this) }
    val database by lazy { AppDatabase.getInstance(this) }
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun onCreate() {
        super.onCreate()
        com.zhaoyi.shizhang.data.CustomCategories.init(this)
        com.zhaoyi.shizhang.data.CategoryRules.init(this)

        appScope.launch(Dispatchers.IO) {
            try {
                database.openHelper.writableDatabase
                if (database.transactionDao().hasRules()) com.zhaoyi.shizhang.data.RecurringWorker.schedule(this@ShizhangApp)
            } catch (e: Exception) {
                android.util.Log.e("ShizhangApp", "Room pre-init failed", e)
            }
            try {
                cacheDir.resolve("logs/rejected_last.jpg").delete()
            } catch (_: SecurityException) {
            }
        }

        appScope.launch(Dispatchers.IO) {
            for (file in listOf("miclaw_session", "recognition", "general", "quark")) {
                SecurePrefs.open(this@ShizhangApp, file).all
            }
        }

        appScope.launch(Dispatchers.IO) {
            try {
                MiclawSessionStore.load(this@ShizhangApp)?.let { session ->
                    if (session.serviceToken.isNotBlank()) {
                        RustBridge.warmUpMiclaw(session.serviceToken, session.userId, session.cUserId)
                    }
                }
            } catch (_: Exception) {
            }
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= TRIM_MEMORY_UI_HIDDEN) SecurePrefs.dropCaches()
    }

    override fun onTerminate() {
        // onTerminate is only called on emulators; on real devices the process is
        // killed by the OS. We cancel the scope here for the emulator case and rely
        // on the process death to clean up elsewhere.
        appScope.cancel()
        super.onTerminate()
    }
}
