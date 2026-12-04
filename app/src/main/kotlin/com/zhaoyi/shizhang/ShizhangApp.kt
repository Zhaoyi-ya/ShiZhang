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
    val database by lazy { AppDatabase.getInstance(this) }
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun onCreate() {
        super.onCreate()

        appScope.launch(Dispatchers.IO) {
            try {
                database.openHelper.writableDatabase
            } catch (e: Exception) {
                android.util.Log.e("ShizhangApp", "Room pre-init failed", e)
            }
            try {
                cacheDir.resolve("logs/rejected_last.jpg").delete()
            } catch (_: SecurityException) {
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

    override fun onTerminate() {
        // onTerminate is only called on emulators; on real devices the process is
        // killed by the OS. We cancel the scope here for the emulator case and rely
        // on the process death to clean up elsewhere.
        appScope.cancel()
        super.onTerminate()
    }
}
