/*
 * Copyright (c) 2026 sameerasw.com
 * License: MIT License
 *
 * Feature Module: Core Application Entrypoint
 * File: KomorebiApp.kt
 * Description: Main application entrypoint for KomorebiApp.kt.
 */

package com.aislingheart.komorebi

import android.app.Application
import android.content.Context
import com.aislingheart.komorebi.utils.ShizukuUtils
import eu.darken.porter.bridge.PorterShizukuBridge
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.lsposed.hiddenapibypass.HiddenApiBypass

class KomorebiApp : Application() {
    companion object {
        lateinit var context: Context
            private set
    }

    private val initScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        context = applicationContext
        com.aislingheart.komorebi.utils.HapticUtil.initialize(this)

        try {
            resources?.configuration
        } catch (e: Exception) {
        }

        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
            try {
                HiddenApiBypass.setHiddenApiExemptions("")
            } catch (_: Throwable) {
            }
        }

        initScope.launch {
            runCatching {
                PorterShizukuBridge.start(initScope)
            }.onFailure {
                android.util.Log.e("KomorebiApp", "Porter bridge failed to start", it)
            }

            runCatching { ShizukuUtils.initialize() }
                .onFailure { android.util.Log.e("KomorebiApp", "Shizuku init failed", it) }

            runCatching { com.aislingheart.komorebi.utils.LogManager.init(applicationContext) }
                .onFailure { android.util.Log.e("KomorebiApp", "LogManager init failed", it) }

            runCatching { com.aislingheart.komorebi.utils.ServiceUtils.startRequiredServices(applicationContext) }
                .onFailure { android.util.Log.e("KomorebiApp", "Service startup failed", it) }

            runCatching { com.aislingheart.komorebi.launcher.ClipboardHistoryManager.startObserving(applicationContext) }
                .onFailure { android.util.Log.e("KomorebiApp", "Clipboard observer init failed", it) }

            runCatching { com.aislingheart.komorebi.search.SearchIndex.prewarm(applicationContext) }
                .onFailure { android.util.Log.e("KomorebiApp", "SearchIndex prewarm failed", it) }

            runCatching { com.aislingheart.komorebi.search.UniversalLocalSearch.warmUp(applicationContext) }
                .onFailure { android.util.Log.e("KomorebiApp", "UniversalLocalSearch warmUp failed", it) }

            runCatching { com.aislingheart.komorebi.search.semantic.PhotoIndexWorker.schedulePeriodic(applicationContext) }
                .onFailure { android.util.Log.e("KomorebiApp", "PhotoIndexWorker schedule failed", it) }

            runCatching {
                val repo = com.aislingheart.komorebi.data.repository.SettingsRepository(applicationContext)
                if (repo.getBoolean(com.aislingheart.komorebi.data.repository.SettingsRepository.KEY_INDEX_DOC_CONTENT_ENABLED, false)) {
                    com.aislingheart.komorebi.search.DocumentContentIndexWorker.schedulePeriodic(applicationContext)
                }
            }.onFailure { android.util.Log.e("KomorebiApp", "DocumentContentIndexWorker schedule failed", it) }
        }
    }
}
