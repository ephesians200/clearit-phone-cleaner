package com.prince.clearit.core.storage

import android.content.IntentSender
import com.prince.clearit.domain.model.FileItem
import com.prince.clearit.domain.repository.FileEraser
import com.prince.clearit.domain.repository.TrashRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

enum class ApprovalStep { BATCH, GRANT }

sealed interface DeleteState {
    data object Idle : DeleteState
    data object Working : DeleteState
    /** The UI must launch [intentSender] and report the result through [PermanentDeleteFlow.onSystemResult]. */
    data class AwaitingSystem(val intentSender: IntentSender, val step: ApprovalStep) : DeleteState
    /**
     * [deleted] files are gone from the phone (and from the trash). [failed] could not be deleted and stay in the
     * trash. [cancelled] means the user declined a system dialog; those files also stay in the trash.
     */
    data class Done(val deleted: List<FileItem>, val failed: Int, val cancelled: Boolean) : DeleteState {
        val freedBytes get() = deleted.sumOf { it.size }
    }
}

/**
 * Really deletes files that are in Clearit's trash. Order of operations:
 * 1. Delete everything the app may delete silently (SAF folders, files Clearit created).
 * 2. For the rest, ask the system once for the user's approval (Android 11+: one dialog per [CHUNK] files).
 * 3. Verify each file is really gone before it is reported as deleted or forgotten by the trash.
 * Nothing is ever reported as deleted unless it was confirmed, and a file stays in the trash unless it was deleted.
 */
class PermanentDeleteFlow(
    private val eraser: FileEraser,
    private val trash: TrashRepository,
    private val scope: CoroutineScope,
) {
    private val _state = MutableStateFlow<DeleteState>(DeleteState.Idle)
    val state: StateFlow<DeleteState> = _state.asStateFlow()

    private val deleted = mutableListOf<FileItem>()
    private var failed = 0
    private var cancelled = false
    private var queue = emptyList<FileItem>()   // blocked files still waiting for approval
    private var batch = emptyList<FileItem>()   // files in the dialog currently on screen
    private var grant: IntentSender? = null

    fun start(items: List<FileItem>) {
        val s = _state.value
        if (s == DeleteState.Working || s is DeleteState.AwaitingSystem || items.isEmpty()) return
        deleted.clear(); failed = 0; cancelled = false; queue = emptyList(); batch = emptyList(); grant = null
        _state.value = DeleteState.Working
        scope.launch {
            guarded(items.size) {
                absorb(eraser.deleteDirect(items.distinctBy { it.id }))
                next()
            }
        }
    }

    fun onSystemResult(ok: Boolean) {
        val s = _state.value as? DeleteState.AwaitingSystem ?: return
        _state.value = DeleteState.Working
        scope.launch {
            guarded(batch.size + queue.size) {
                if (!ok) {
                    // Declined: the remaining files stay in the trash untouched.
                    cancelled = true; queue = emptyList(); batch = emptyList()
                    finish()
                    return@guarded
                }
                when (s.step) {
                    ApprovalStep.BATCH -> {
                        for (item in batch) if (!eraser.exists(item)) deleted += item else failed++
                        batch = emptyList()
                    }
                    ApprovalStep.GRANT -> {
                        val before = batch.size
                        val retry = batch
                        batch = emptyList()
                        absorb(eraser.deleteDirect(retry))
                        // The approval did not unblock anything: stop instead of asking forever.
                        if (queue.size >= before) { failed += queue.size; queue = emptyList(); grant = null }
                    }
                }
                next()
            }
        }
    }

    fun dismiss() { if (_state.value is DeleteState.Done) _state.value = DeleteState.Idle }

    private fun absorb(o: com.prince.clearit.domain.repository.EraseOutcome) {
        deleted += o.deleted
        failed += o.failed.size
        queue = o.blocked
        grant = o.grant
    }

    private suspend fun next() {
        if (queue.isEmpty()) { finish(); return }
        if (eraser.supportsBatchApproval()) {
            batch = queue.take(CHUNK)
            queue = queue.drop(CHUNK)
            _state.value = DeleteState.AwaitingSystem(eraser.approvalRequest(batch), ApprovalStep.BATCH)
        } else {
            val g = grant
            if (g == null) { failed += queue.size; queue = emptyList(); finish(); return }
            batch = queue
            queue = emptyList()
            _state.value = DeleteState.AwaitingSystem(g, ApprovalStep.GRANT)
        }
    }

    private suspend fun finish() {
        // Only confirmed deletions leave the trash.
        trash.forget(deleted.map { it.id })
        _state.value = DeleteState.Done(deleted.toList(), failed, cancelled)
    }

    private suspend fun guarded(total: Int, block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Whatever was confirmed deleted before the error is still removed from the trash.
            runCatching { trash.forget(deleted.map { it.id }) }
            failed = (total - deleted.size).coerceAtLeast(1)
            _state.value = DeleteState.Done(deleted.toList(), failed, cancelled)
        }
    }

    private companion object { const val CHUNK = 500 }
}
