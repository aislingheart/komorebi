/*
 * Copyright (c) 2026 sameerasw.com
 * License: MIT License
 *
 * Feature Module: Background Services & Receivers
 * File: KomorebiRecognitionService.kt
 * Description: Speech recognition service stub required for system assistant integration.
 */

package com.aislingheart.komorebi.services

import android.content.Intent
import android.speech.RecognitionService
import android.speech.SpeechRecognizer

class KomorebiRecognitionService : RecognitionService() {
    override fun onStartListening(
        recognizerIntent: Intent?,
        listener: Callback?,
    ) {
        runCatching { listener?.error(SpeechRecognizer.ERROR_CLIENT) }
    }

    override fun onStopListening(listener: Callback?) {
        runCatching { listener?.error(SpeechRecognizer.ERROR_CLIENT) }
    }

    override fun onCancel(listener: Callback?) {
    }
}
