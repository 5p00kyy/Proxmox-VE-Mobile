package com.proxmoxmobile.data.task

import java.util.concurrent.atomic.AtomicInteger
import com.proxmoxmobile.data.model.TaskReference
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.time.Duration.Companion.seconds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class TaskTrackerTest {
    @Test
    fun register_tracksSubmissionAndDeduplicatesByReference() = runTest {
        val provider = FakeTaskStatusProvider()
        val tracker = tracker(provider, backgroundScope)
        val reference = TaskReference(node = "pve", upid = "UPID:fixture:start")

        val first = tracker.register(reference, operation = "start", submittedAtMillis = 1234L)
        val duplicate = tracker.register(reference, operation = "stop", submittedAtMillis = 5678L)

        assertSame(first, duplicate)
        assertEquals(
            TrackedTask(
                reference = reference,
                operation = "start",
                submittedAtMillis = 1234L,
                status = TaskTrackingStatus.Submitted
            ),
            tracker.tasks.value.single()
        )
        assertEquals(1, tracker.tasks.value.size)
    }

    @Test
    fun foregroundPolling_updatesActiveTasksAndStopsAtTerminalStatus() = runTest {
        val provider = FakeTaskStatusProvider(
            results = mutableListOf(
                Result.success(TaskStatusUpdate(TaskTrackingStatus.Running)),
                Result.success(TaskStatusUpdate(TaskTrackingStatus.Completed))
            )
        )
        val tracker = tracker(provider, backgroundScope)
        val reference = TaskReference("pve", "UPID:fixture:start")
        tracker.register(reference, operation = "start")

        tracker.startForegroundPolling()
        runCurrent()
        assertEquals(TaskTrackingStatus.Running, tracker.tasks.value.single().status)
        assertEquals(listOf(reference), provider.references)

        advanceTimeBy(1_000L)
        runCurrent()
        assertEquals(TaskTrackingStatus.Completed, tracker.tasks.value.single().status)

        advanceTimeBy(1_000L)
        runCurrent()
        assertEquals(2, provider.references.size)
        tracker.stopForegroundPolling()
    }

    @Test
    fun polling_recordsProviderErrorsAndRetriesOnTheNextInterval() = runTest {
        val provider = FakeTaskStatusProvider(
            results = mutableListOf(
                Result.failure(IllegalStateException("temporary failure")),
                Result.success(TaskStatusUpdate(TaskTrackingStatus.Completed))
            )
        )
        val tracker = tracker(provider, backgroundScope)
        tracker.register(TaskReference("pve", "UPID:fixture:start"), operation = "start")

        tracker.startForegroundPolling()
        runCurrent()
        assertEquals("temporary failure", tracker.tasks.value.single().error)
        assertEquals(TaskTrackingStatus.Submitted, tracker.tasks.value.single().status)

        advanceTimeBy(1_000L)
        runCurrent()
        assertEquals(TaskTrackingStatus.Completed, tracker.tasks.value.single().status)
        assertEquals(null, tracker.tasks.value.single().error)
        assertEquals(2, provider.references.size)
        tracker.stopForegroundPolling()
    }

    @Test
    fun clearForSessionChange_removesTasksAndIgnoresLateStatusResults() = runTest {
        val provider = BlockingTaskStatusProvider()
        val tracker = tracker(provider, backgroundScope)
        val reference = TaskReference("pve", "UPID:fixture:start")
        tracker.register(reference, operation = "start")

        tracker.startForegroundPolling()
        runCurrent()
        assertEquals(1, provider.requestCount.get())

        tracker.clearForSessionChange()
        assertTrue(tracker.tasks.value.isEmpty())

        provider.result.complete(TaskStatusUpdate(TaskTrackingStatus.Completed))
        runCurrent()
        assertTrue(tracker.tasks.value.isEmpty())
    }

    private fun tracker(provider: TaskStatusProvider, scope: CoroutineScope): InMemoryTaskTracker {
        return InMemoryTaskTracker(
            statusProvider = provider,
            scope = scope,
            pollInterval = 1.seconds,
            nowMillis = { 999L }
        )
    }

    private class FakeTaskStatusProvider(
        private val results: MutableList<Result<TaskStatusUpdate>> = mutableListOf(
            Result.success(TaskStatusUpdate(TaskTrackingStatus.Completed))
        )
    ) : TaskStatusProvider {
        val references = mutableListOf<TaskReference>()

        override suspend fun getTaskStatus(reference: TaskReference): TaskStatusUpdate {
            references += reference
            return results.removeAt(0).getOrThrow()
        }
    }

    private class BlockingTaskStatusProvider : TaskStatusProvider {
        val result = CompletableDeferred<TaskStatusUpdate>()
        val requestCount = AtomicInteger(0)

        override suspend fun getTaskStatus(reference: TaskReference): TaskStatusUpdate {
            requestCount.incrementAndGet()
            return withContext(NonCancellable) { result.await() }
        }
    }
}
