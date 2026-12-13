package com.riftlab.app

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.decode.SvgDecoder
import coil.disk.DiskCache
import coil.memory.MemoryCache
import com.riftlab.app.ai.LocalAiCore
import com.riftlab.app.ai.LocalModelManager
import com.riftlab.app.data.ComprehensiveDataCenter
import com.riftlab.app.data.StartingRosterCenter
import com.riftlab.app.data.MatchLifecycleArchive
import com.riftlab.app.data.MatchLifecycleCapture
import com.riftlab.app.data.MatchSessionStore
import com.riftlab.app.data.MatchTimelineCapture
import com.riftlab.app.data.MatchTimelineStore
import com.riftlab.app.data.QualificationCenterStore
import com.riftlab.app.data.RiotPersistedMirror
import com.riftlab.app.data.StorageCacheManager
import com.riftlab.app.data.TournamentEditionArchiveStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * One ImageLoader for the whole app.
 *
 * Esports artwork stays remote (team logos, player portraits and champion icons are not bundled in
 * the APK). Coil decodes to the on-screen target size, keeps hot images in memory and persists the
 * network response in an evictable disk cache for later visits/offline reuse.
 */
class RiftLabApplication : Application(), ImageLoaderFactory {
    companion object {
        lateinit var appContext: android.content.Context
            private set
        private val maintenanceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        @Volatile private var initialized = false

        /** Shared initialization for the legacy application and the embedded Flutter host. */
        @Synchronized
        fun initializeEngine(context: android.content.Context) {
            if (initialized) return
            appContext = context.applicationContext
            RiotPersistedMirror.initialize(appContext)
            MatchTimelineStore.initialize(appContext)
            MatchLifecycleArchive.initialize(appContext)
            TournamentEditionArchiveStore.initialize(appContext)
            MatchTimelineCapture.start()
            MatchLifecycleCapture.start()

            // Local AI remains optional. Profile the device and restore only verified model-file state;
            // no model is downloaded or enabled automatically at startup.
            LocalAiCore.initialize(appContext)
            LocalModelManager.initialize(appContext)

            // Start the schedule target before the roster watcher so the first roster poll does not race
            // an empty target and then sleep for a full minute. The watcher still retries quickly while
            // the asynchronous schedule layer is warming up.
            MatchSessionStore.ensureDataRunning()

            // Global official starter lane. Social crawling/OCR is normalized upstream. Delivery mirrors
            // are schema-checked, stale-for-this-match mirrors fall through to the next endpoint, and a
            // persistent last-known-good payload protects confirmed rosters during temporary outages.
            StartingRosterCenter.initialize(appContext)

            // Cache pressure guard. Only cacheDir/externalCacheDir are eligible. Persistent archives,
            // encrypted provider keys, user settings and downloaded local-AI models are never touched.
            maintenanceScope.launch {
                StorageCacheManager.trimIfNeeded(appContext)
            }

            TournamentEditionArchiveStore.ensureRunning()
            QualificationCenterStore.ensureRunning()
            ComprehensiveDataCenter.ensureRunning()
            initialized = true
        }

    }

    override fun onCreate() {
        super.onCreate()
        initializeEngine(this)
    }

    override fun newImageLoader(): ImageLoader = ImageLoader.Builder(this)
        .components { add(SvgDecoder.Factory()) }
        .memoryCache {
            MemoryCache.Builder(this)
                .maxSizePercent(0.12)
                .build()
        }
        .diskCache {
            DiskCache.Builder()
                .directory(cacheDir.resolve("esports_image_cache"))
                .maxSizeBytes(96L * 1024L * 1024L)
                .build()
        }
        .crossfade(true)
        .build()
}
