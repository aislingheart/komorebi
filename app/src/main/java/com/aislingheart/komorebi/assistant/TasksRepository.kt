/*
 * Copyright (c) 2026 sameerasw.com
 * License: MIT License
 *
 * Feature Module: Launcher Assistant
 * File: TasksRepository.kt
 * Description: Persistent task storage and alarm-backed reminders.
 */

package com.aislingheart.komorebi.assistant

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.Build
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.aislingheart.komorebi.data.local.KomorebiDatabase
import com.aislingheart.komorebi.data.local.LocalTaskDao
import com.aislingheart.komorebi.data.local.LocalTaskEntity
import com.aislingheart.komorebi.utils.FuzzySearchUtil
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.UUID

data class AssistantTask(
    val id: String,
    val title: String,
    val dueAt: Long? = null,
    val done: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
)

object TasksRepository {
    const val ACTION_TASK_REMINDER = "com.aislingheart.komorebi.assistant.ACTION_TASK_REMINDER"
    const val EXTRA_TASK_ID = "extra_task_id"
    const val EXTRA_TASK_TITLE = "extra_task_title"
    const val EXTRA_TASK_DUE_AT = "extra_task_due_at"

    private const val PREFS_NAME = "komorebi_assistant_tasks"
    private const val KEY_TASKS = "tasks"

    private val gson = Gson()
    private val tasksType = object : TypeToken<MutableList<AssistantTask>>() {}.type
    private val lock = Any()
    private val dbScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val dbMutex = Mutex()

    @Volatile
    private var cachedTasks: List<AssistantTask>? = null

    @Volatile
    private var ftsSynced = false

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun add(
        context: Context,
        title: String,
        dueAt: Long? = null,
    ): AssistantTask {
        val appContext = context.applicationContext
        val task = AssistantTask(
            id = UUID.randomUUID().toString(),
            title = title.trim(),
            dueAt = dueAt,
            done = false,
            createdAt = System.currentTimeMillis(),
        )
        val snapshot: List<AssistantTask>
        synchronized(lock) {
            val tasks = load(appContext)
            tasks += task
            save(appContext, tasks)
            snapshot = tasks.toList()
        }
        if (task.dueAt != null) scheduleReminder(appContext, task)
        mirrorToRoom(appContext, snapshot) { dao ->
            dao.deleteById(task.id)
            dao.upsert(task.toEntity())
        }
        return task
    }

    fun complete(context: Context, id: String): Boolean {
        val normalized = id.trim()
        if (normalized.isEmpty()) return false
        val appContext = context.applicationContext
        var completed: AssistantTask? = null
        var snapshot: List<AssistantTask>? = null
        synchronized(lock) {
            val tasks = load(appContext)
            val index = tasks.indexOfFirst { it.id == normalized }
            if (index != -1) {
                val updated = tasks[index].copy(done = true)
                tasks[index] = updated
                completed = updated
                save(appContext, tasks)
                snapshot = tasks.toList()
            }
        }
        val task = completed ?: return false
        cancelReminder(appContext, task)
        snapshot?.let { snap ->
            mirrorToRoom(appContext, snap) { dao ->
                dao.setCompleted(task.id, true)
            }
        }
        return true
    }

    fun toggleCompleted(context: Context, id: String): AssistantTask? {
        val normalized = id.trim()
        if (normalized.isEmpty()) return null
        val appContext = context.applicationContext
        var toggled: AssistantTask? = null
        var snapshot: List<AssistantTask>? = null
        synchronized(lock) {
            val tasks = load(appContext)
            val index = tasks.indexOfFirst { it.id == normalized }
            if (index != -1) {
                val existing = tasks[index]
                val updated = existing.copy(done = !existing.done)
                tasks[index] = updated
                toggled = updated
                save(appContext, tasks)
                snapshot = tasks.toList()
            }
        }
        val task = toggled ?: return null
        if (task.done) {
            cancelReminder(appContext, task)
        } else {
            val due = task.dueAt
            if (due != null && due > System.currentTimeMillis()) {
                scheduleReminder(appContext, task)
            }
        }
        snapshot?.let { snap ->
            mirrorToRoom(appContext, snap) { dao ->
                dao.setCompleted(task.id, task.done)
            }
        }
        return task
    }

    fun delete(context: Context, id: String): Boolean {
        val normalized = id.trim()
        if (normalized.isEmpty()) return false
        val appContext = context.applicationContext
        var removed: AssistantTask? = null
        var snapshot: List<AssistantTask>? = null
        synchronized(lock) {
            val tasks = load(appContext)
            val index = tasks.indexOfFirst { it.id == normalized }
            if (index != -1) {
                removed = tasks.removeAt(index)
                save(appContext, tasks)
                snapshot = tasks.toList()
            }
        }
        val task = removed ?: return false
        cancelReminder(appContext, task)
        snapshot?.let { snap ->
            mirrorToRoom(appContext, snap) { dao ->
                dao.deleteById(task.id)
            }
        }
        return true
    }

    fun list(
        context: Context,
        includeDone: Boolean = false,
    ): List<AssistantTask> {
        val all = cachedTasks ?: synchronized(lock) { load(context.applicationContext).toList() }
        return all
            .filter { includeDone || !it.done }
            .sortedWith(
                compareBy<AssistantTask> { it.dueAt == null }
                    .thenBy { it.dueAt ?: Long.MAX_VALUE }
                    .thenBy { it.createdAt },
            )
    }

    suspend fun ensureFtsSynced(context: Context) {
        if (ftsSynced) return
        val appContext = context.applicationContext
        withContext(Dispatchers.IO) {
            dbMutex.withLock {
                if (ftsSynced) return@withLock
                runCatching {
                    val dao = KomorebiDatabase.getInstance(appContext).taskDao()
                    if (dao.count() == 0) {
                        val existing = synchronized(lock) { load(appContext).toList() }
                        if (existing.isNotEmpty()) {
                            dao.upsertAll(existing.map { it.toEntity() })
                        }
                    }
                    ftsSynced = true
                }
            }
        }
    }

    suspend fun searchFts(
        context: Context,
        query: String,
        limit: Int = 5,
    ): List<AssistantTask> {
        val max = limit.coerceAtLeast(0)
        if (max == 0) return emptyList()
        val appContext = context.applicationContext
        val trimmed = query.trim()
        if (trimmed.isEmpty()) {
            return list(appContext, includeDone = true)
                .sortedWith(taskSearchOrder())
                .take(max)
        }

        return withContext(Dispatchers.IO) {
            ensureFtsSynced(appContext)
            runCatching {
                val dao = KomorebiDatabase.getInstance(appContext).taskDao()
                val ftsQuery = KomorebiDatabase.toFtsPrefixQuery(trimmed)
                val rows = if (ftsQuery.isNotEmpty()) {
                    val ftsRows = dao.searchFts(ftsQuery, max)
                    if (ftsRows.isNotEmpty()) ftsRows else dao.searchLike(trimmed, max)
                } else {
                    dao.searchLike(trimmed, max)
                }
                rows.distinctBy { it.taskId }
                    .map { it.toDomain() }
                    .sortedWith(taskSearchOrder())
                    .take(max)
            }.getOrElse {
                list(appContext, includeDone = true)
                    .mapNotNull { task ->
                        val score = FuzzySearchUtil.scoreFields(query = trimmed, primary = task.title)
                        if (score > 0) task to score else null
                    }
                    .sortedWith(
                        compareBy<Pair<AssistantTask, Int>> { it.first.done }
                            .thenByDescending { it.second }
                            .thenBy { it.first.dueAt == null }
                            .thenBy { it.first.dueAt ?: Long.MAX_VALUE }
                            .thenByDescending { it.first.createdAt },
                    )
                    .take(max)
                    .map { it.first }
            }
        }
    }

    private fun taskSearchOrder(): Comparator<AssistantTask> =
        compareBy<AssistantTask> { it.done }
            .thenBy { it.dueAt == null }
            .thenBy { it.dueAt ?: Long.MAX_VALUE }
            .thenByDescending { it.createdAt }

    private fun load(context: Context): MutableList<AssistantTask> {
        cachedTasks?.let { return it.toMutableList() }
        val raw = prefs(context).getString(KEY_TASKS, null)
        val loaded = if (raw == null) {
            emptyList()
        } else {
            runCatching {
                gson.fromJson<MutableList<AssistantTask>>(raw, tasksType)?.toList() ?: emptyList()
            }.getOrDefault(emptyList())
        }
        cachedTasks = loaded
        return loaded.toMutableList()
    }

    private fun save(
        context: Context,
        tasks: List<AssistantTask>,
    ) {
        val immutable = tasks.toList()
        cachedTasks = immutable
        prefs(context).edit().putString(KEY_TASKS, gson.toJson(immutable, tasksType)).apply()
    }

    private fun mirrorToRoom(
        appContext: Context,
        snapshot: List<AssistantTask>,
        mutation: suspend (LocalTaskDao) -> Unit,
    ) {
        dbScope.launch {
            dbMutex.withLock {
                runCatching {
                    val dao = KomorebiDatabase.getInstance(appContext).taskDao()
                    if (!ftsSynced && dao.count() == 0) {
                        if (snapshot.isNotEmpty()) {
                            dao.upsertAll(snapshot.map { it.toEntity() })
                        }
                        ftsSynced = true
                    } else {
                        ftsSynced = true
                        mutation(dao)
                    }
                }
            }
        }
    }

    private fun AssistantTask.toEntity(): LocalTaskEntity = LocalTaskEntity(
        taskId = id,
        title = title,
        notes = "",
        completed = done,
        dueAtMs = dueAt,
        createdAtMs = createdAt,
    )

    private fun LocalTaskEntity.toDomain(): AssistantTask = AssistantTask(
        id = taskId,
        title = title,
        dueAt = dueAtMs,
        done = completed,
        createdAt = createdAtMs,
    )

    fun rescheduleAll(context: Context) {
        val now = System.currentTimeMillis()
        val tasks = synchronized(lock) { load(context).toList() }
        tasks.forEach { task ->
            val due = task.dueAt
            if (!task.done && due != null && due > now) {
                scheduleReminder(context, task)
            }
        }
    }

    private fun scheduleReminder(
        context: Context,
        task: AssistantTask,
    ) {
        val triggerAt = task.dueAt ?: return
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val pendingIntent = reminderPendingIntent(context, task)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !alarmManager.canScheduleExactAlarms()) {
                alarmManager.set(AlarmManager.RTC_WAKEUP, triggerAt, pendingIntent)
            } else {
                alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pendingIntent)
            }
        } catch (_: SecurityException) {
            runCatching { alarmManager.set(AlarmManager.RTC_WAKEUP, triggerAt, pendingIntent) }
        }
    }

    private fun cancelReminder(
        context: Context,
        task: AssistantTask,
    ) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val pendingIntent = reminderPendingIntent(context, task)
        alarmManager.cancel(pendingIntent)
        pendingIntent.cancel()
    }

    private fun reminderPendingIntent(
        context: Context,
        task: AssistantTask,
    ): PendingIntent {
        val intent = Intent(context, TaskReminderReceiver::class.java).apply {
            action = ACTION_TASK_REMINDER
            putExtra(EXTRA_TASK_ID, task.id)
            putExtra(EXTRA_TASK_TITLE, task.title)
            putExtra(EXTRA_TASK_DUE_AT, task.dueAt ?: 0L)
        }
        return PendingIntent.getBroadcast(
            context,
            task.id.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
}
