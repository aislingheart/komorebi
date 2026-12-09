/*
 * Copyright (c) 2026 sameerasw.com
 * License: MIT License
 *
 * Feature Module: Background Services & Receivers
 * File: AppBootReceiver.kt
 * Description: Background service component for AppBootReceiver.kt.
 */

package com.aislingheart.komorebi.services.receivers

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.aislingheart.komorebi.assistant.TasksRepository
import com.aislingheart.komorebi.utils.ServiceUtils

class AppBootReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED ||
            intent.action == "android.intent.action.QUICKBOOT_POWERON"
        ) {
            Log.d("AppBootReceiver", "Device rebooted, starting Komorebi services")
            ServiceUtils.startRequiredServices(context)
            runCatching { TasksRepository.rescheduleAll(context) }
            runCatching { com.aislingheart.komorebi.search.BackgroundIndexScheduler.syncScheduleFromSettings(context) }
        }
    }
}
