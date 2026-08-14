package com.proxmoxmobile.data.task

import com.proxmoxmobile.data.model.TaskReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

enum class TaskTrackingStatus {
    Submitted,
    Running,
    Completed,
    Failed
}

data class TaskStatusUpdate(
    val status: TaskTrackingStatus,
    val error: String? = null
)

fun interface TaskStatusProvider {
    suspend fun getTaskStatus(reference: TaskReference): TaskStatusUpdate
}

data class TrackedTask(
    val reference: TaskReference,
    val operation: String,
    val submittedAtMillis: Long,
    val status: TaskTrackingStatus,
    val error: String? = null
)

interface TaskTracker {
    val tasks: StateFlow<List<TrackedTask>>

    fun register(
        reference: TaskReference,
        operation: String,
        submittedAtMillis: Long? = null
    ): TrackedTask

    fun startForegroundPolling()

    fun stopForegroundPolling()

    fun clearForSessionChange()
}

class InMemoryTaskTracker(
    private val statusProvider: TaskStatusProvider,
    private val scope: CoroutineScope,
    private val pollInterval: Duration = 5.seconds,
    private val nowMillis: () -> Long = { System.currentTimeMillis() }
) : TaskTracker {
    private val lock = Any()
    private val trackedTasks = LinkedHashMap<TaskReference, TrackedTask>()
    private val _tasks = MutableStateFlow<List<TrackedTask>>(emptyList())
    private var pollingJob: Job? = null
    private var sessionGeneration = 0L

    override val tasks: StateFlow<List<TrackedTask>> = _tasks.asStateFlow()

    init {
        require(pollInterval > Duration.ZERO) { "Poll interval must be greater than zero" }
    }

    override fun register(
        reference: TaskReference,
        operation: String,
        submittedAtMillis: Long?
    ): TrackedTask {
        require(operation.isNotBlank()) { "Task operation is required" }

        synchronized(lock) {
            trackedTasks[reference]?.let { return it }

            val task = TrackedTask(
                reference = reference,
                operation = operation.trim(),
                submittedAtMillis = submittedAtMillis ?: nowMillis(),
                status = TaskTrackingStatus.Submitted
            )
            trackedTasks[reference] = task
            publishLocked()
            return task
        }
    }

    override fun startForegroundPolling() {
        synchronized(lock) {
            if (pollingJob?.isActive == true) return

            pollingJob = scope.launch {
                try {
                    while (isActive) {
                        pollActiveTasks()
                        delay(pollInterval)
                    }
                } finally {
                    val completedJob = coroutineContext[Job]
                    synchronized(lock) {
                        if (pollingJob === completedJob) {
                            pollingJob = null
                        }
                    }
                }
            }
        }
    }

    override fun stopForegroundPolling() {
        val job = synchronized(lock) {
            pollingJob.also { pollingJob = null }
        }
        job?.cancel()
    }

    override fun clearForSessionChange() {
        val job = synchronized(lock) {
            sessionGeneration += 1
            trackedTasks.clear()
            publishLocked()
            pollingJob.also { pollingJob = null }
        }
        job?.cancel()
    }

    private suspend fun pollActiveTasks() {
        val batch = synchronized(lock) {
            PollBatch(
                generation = sessionGeneration,
                references = trackedTasks.values
                    .filter { it.status.isActive() }
                    .map { it.reference }
            )
        }

        batch.references.forEach { reference ->
            try {
                val update = statusProvider.getTaskStatus(reference)
                applyUpdate(batch.generation, reference, update)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                applyError(batch.generation, reference, e.message ?: "Task status request failed")
            }
        }
    }

    private fun applyUpdate(
        generation: Long,
        reference: TaskReference,
        update: TaskStatusUpdate
    ) {
        synchronized(lock) {
            if (generation != sessionGeneration || !trackedTasks.containsKey(reference)) return

            trackedTasks[reference] = trackedTasks.getValue(reference).copy(
                status = update.status,
                error = update.error?.takeIf { it.isNotBlank() }
            )
            publishLocked()
        }
    }

    private fun applyError(
        generation: Long,
        reference: TaskReference,
        message: String
    ) {
        synchronized(lock) {
            if (generation != sessionGeneration || !trackedTasks.containsKey(reference)) return

            trackedTasks[reference] = trackedTasks.getValue(reference).copy(
                error = message
            )
            publishLocked()
        }
    }

    private fun publishLocked() {
        _tasks.value = trackedTasks.values.toList()
    }

    private fun TaskTrackingStatus.isActive(): Boolean {
        return this == TaskTrackingStatus.Submitted || this == TaskTrackingStatus.Running
    }

    private data class PollBatch(
        val generation: Long,
        val references: List<TaskReference>
    )
}
