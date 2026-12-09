/*
 * License: MIT License
 *
 * Feature Module: Search Engine
 * File: IndexProgressBus.kt
 * Description: Live per-domain indexing progress bus powering real-time progress bars across
 *              Files, Document Content, and Photo Semantic indexing.
 */

package com.aislingheart.komorebi.search

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class DomainIndexProgress(
    val domainId: String,
    val active: Boolean = false,
    val processed: Int = 0,
    val total: Int = 0,
    val statusText: String = "",
    val updatedAtMs: Long = System.currentTimeMillis(),
) {
    val fraction: Float?
        get() = if (total > 0) (processed.toFloat() / total.toFloat()).coerceIn(0f, 1f) else null

    val percent: Int
        get() = ((fraction ?: 0f) * 100f).toInt().coerceIn(0, 100)
}

object IndexProgressBus {
    const val DOMAIN_FILES = "files"
    const val DOMAIN_DOCUMENTS = "documents"
    const val DOMAIN_PHOTOS = "photos"

    private val _progress = MutableStateFlow<Map<String, DomainIndexProgress>>(emptyMap())
    val progress: StateFlow<Map<String, DomainIndexProgress>> = _progress.asStateFlow()

    fun start(domainId: String, total: Int = 0, statusText: String = "Preparing…") {
        _progress.update { current ->
            current + (
                domainId to DomainIndexProgress(
                    domainId = domainId,
                    active = true,
                    processed = 0,
                    total = total.coerceAtLeast(0),
                    statusText = statusText,
                    updatedAtMs = System.currentTimeMillis(),
                )
            )
        }
    }

    fun update(domainId: String, processed: Int, total: Int, statusText: String = "") {
        _progress.update { current ->
            current + (
                domainId to DomainIndexProgress(
                    domainId = domainId,
                    active = true,
                    processed = processed.coerceAtLeast(0),
                    total = total.coerceAtLeast(0),
                    statusText = statusText,
                    updatedAtMs = System.currentTimeMillis(),
                )
            )
        }
    }

    fun finish(domainId: String, processed: Int = 0, total: Int = processed, statusText: String = "") {
        _progress.update { current ->
            current + (
                domainId to DomainIndexProgress(
                    domainId = domainId,
                    active = false,
                    processed = processed.coerceAtLeast(0),
                    total = total.coerceAtLeast(0),
                    statusText = statusText,
                    updatedAtMs = System.currentTimeMillis(),
                )
            )
        }
    }

    fun clear(domainId: String) {
        _progress.update { it - domainId }
    }
}
