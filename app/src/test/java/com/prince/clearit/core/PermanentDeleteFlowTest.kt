package com.prince.clearit.core

import android.content.IntentSender
import com.prince.clearit.core.storage.ApprovalStep
import com.prince.clearit.core.storage.DeleteState
import com.prince.clearit.core.storage.PermanentDeleteFlow
import com.prince.clearit.domain.model.FileItem
import com.prince.clearit.domain.model.FileSource
import com.prince.clearit.domain.repository.EraseOutcome
import com.prince.clearit.domain.repository.FileEraser
import com.prince.clearit.testItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FakeEraser(
    private val batch: Boolean,
    /** ids the app may delete silently */ private val silent: Set<String> = emptySet(),
    /** ids that are really gone once the system dialog is approved */ var goneAfterApproval: Set<String> = emptySet(),
    private val grantWorks: Boolean = true,
) : FileEraser {
    val gone = mutableSetOf<String>()
    var approvals = 0
    private val sender = mockk<IntentSender>()
    override fun supportsBatchApproval() = batch
    override suspend fun deleteDirect(items: List<FileItem>): EraseOutcome {
        val d = items.filter { it.id in silent || it.id in gone }; gone += d.map { it.id }
        val rest = items - d.toSet()
        return if (batch || rest.isEmpty()) EraseOutcome(d, emptyList(), rest) else EraseOutcome(d, emptyList(), rest, sender)
    }
    override fun approvalRequest(items: List<FileItem>): IntentSender { approvals++; gone += items.map { it.id }.filter { it in goneAfterApproval }; return sender }
    override suspend fun exists(item: FileItem) = item.id !in gone
}

class PermanentDeleteFlowTest {
    private fun items(vararg ids: String) = ids.map { testItem(it, 10) }
    private fun <T> run(block: suspend (CoroutineScope) -> T): T = runBlocking {
        val job = Job(); try { block(CoroutineScope(job + Dispatchers.Unconfined)) } finally { job.cancel() }
    }
    private fun trashWith(list: List<FileItem>) = FakeTrash().also { t -> run { t.moveToTrash(list) } }

    @Test fun `silent deletions need no dialog and leave the trash`() = run { scope ->
        val all = items("a", "b").map { it.copy(source = FileSource.SAF) }
        val trash = trashWith(all); val eraser = FakeEraser(true, silent = setOf("a", "b"))
        val flow = PermanentDeleteFlow(eraser, trash, scope)
        flow.start(all)
        val done = flow.state.value as DeleteState.Done
        assertEquals(2, done.deleted.size); assertEquals(20L, done.freedBytes)
        assertTrue(trash.trashedIds().isEmpty()); assertEquals(0, eraser.approvals)
    }

    @Test fun `android 11 asks once, then verifies before forgetting`() = run { scope ->
        val all = items("a", "b", "c"); val trash = trashWith(all)
        val eraser = FakeEraser(true, silent = setOf("a"), goneAfterApproval = setOf("b"))   // c survives the dialog
        val flow = PermanentDeleteFlow(eraser, trash, scope)
        flow.start(all)
        assertEquals(ApprovalStep.BATCH, (flow.state.value as DeleteState.AwaitingSystem).step)
        flow.onSystemResult(true)
        val done = flow.state.value as DeleteState.Done
        assertEquals(setOf("a", "b"), done.deleted.map { it.id }.toSet())
        assertEquals(1, done.failed)
        assertEquals(setOf("c"), trash.trashedIds())   // only the unverified one stays
    }

    @Test fun `declining the dialog deletes nothing and keeps files in the trash`() = run { scope ->
        val all = items("a", "b"); val trash = trashWith(all); val eraser = FakeEraser(true, goneAfterApproval = setOf("a", "b"))
        val flow = PermanentDeleteFlow(eraser, trash, scope)
        flow.start(all); flow.onSystemResult(false)
        val done = flow.state.value as DeleteState.Done
        assertTrue(done.cancelled); assertTrue(done.deleted.isEmpty())
        assertEquals(setOf("a", "b"), trash.trashedIds())
    }

    @Test fun `large batches are split into several dialogs`() = run { scope ->
        val all = (1..1200).map { testItem("f$it", 1) }; val trash = trashWith(all)
        val eraser = FakeEraser(true, goneAfterApproval = all.map { it.id }.toSet())
        val flow = PermanentDeleteFlow(eraser, trash, scope)
        flow.start(all)
        repeat(3) { assertTrue(flow.state.value is DeleteState.AwaitingSystem); flow.onSystemResult(true) }
        assertEquals(1200, (flow.state.value as DeleteState.Done).deleted.size)
        assertEquals(3, eraser.approvals); assertTrue(trash.trashedIds().isEmpty())
    }

    @Test fun `android 10 grant that does not help stops instead of looping`() = run { scope ->
        val all = items("a"); val trash = trashWith(all)
        val flow = PermanentDeleteFlow(FakeEraser(false), trash, scope)
        flow.start(all)
        assertEquals(ApprovalStep.GRANT, (flow.state.value as DeleteState.AwaitingSystem).step)
        flow.onSystemResult(true)
        val done = flow.state.value as DeleteState.Done
        assertEquals(1, done.failed); assertFalse(done.cancelled)
        assertEquals(setOf("a"), trash.trashedIds())
    }
}
