package com.cloak.agent

import android.app.Application
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import com.cloak.agent.di.AppContainer
import kotlinx.coroutines.launch

/**
 * Owns the single AppContainer. Everything the agent needs is created here once
 * and lives as long as the process.
 */
class AgentApplication : Application() {

    val container: AppContainer by lazy { AppContainer(this) }

    override fun onCreate() {
        super.onCreate()
        instance = this
        // Restore the folder grants and drop any grant Android no longer honors.
        container.applicationScope.launch {
            runCatching { container.folders.restoreOnStart() }
        }
        // Read the phone-control pause switch before any tool can run.
        container.applicationScope.launch {
            runCatching { container.phonePreferences.load() }
        }

        // Battery hygiene: when the app leaves the foreground, stop indexing,
        // stop an active task and free the model. No wake locks are used.
        ProcessLifecycleOwner.get().lifecycle.addObserver(
            object : DefaultLifecycleObserver {
                override fun onStop(owner: LifecycleOwner) {
                    container.applicationScope.launch {
                        runCatching { container.fileIndexer.cancel() }
                        if (container.orchestrator.state.value.status.isActive) {
                            container.orchestrator.cancel()
                        }
                        runCatching { container.llamaEngine.unload() }
                        runCatching { container.screenshotStore.clear() }
                    }
                }
            },
        )
    }

    companion object {
        lateinit var instance: AgentApplication
            private set
    }
}
