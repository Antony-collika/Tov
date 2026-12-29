package com.example.byokchat.tools

import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import com.example.byokchat.util.awaitingUser
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

class ConfirmRequest(
    val toolName: String,
    val uid: String,
    val risk: Risk,
    val detail: String,
    val turnId: String = "",
    val agentName: String = "Main",
    val scopeId: String = "",
) {
    val scopeKey: String get() = scopeId.ifBlank { turnId }

    val allowAllLabel: String
        get() = if (scopeId.startsWith("sub:")) {
            "Allow Ask-first tools by $agentName in this run"
        } else {
            "Allow Ask-first tools by $agentName in this turn"
        }
    val result = CompletableDeferred<ApprovalOutcome>()
    val id: Int = nextId.incrementAndGet()

    private companion object {
        val nextId = AtomicInteger(0)
    }
}

class ConfirmationBroker {
    private val _pending = MutableStateFlow<List<ConfirmRequest>>(emptyList())
    val pending: StateFlow<List<ConfirmRequest>> = _pending.asStateFlow()

    @Volatile
    var onRequested: ((ConfirmRequest) -> Unit)? = null

    @Volatile
    var onFinished: ((ConfirmRequest) -> Unit)? = null

    private val scopeAllowed: MutableSet<String> = ConcurrentHashMap.newKeySet()

    suspend fun ask(req: ConfirmRequest): ApprovalOutcome {
        if (req.risk != Risk.DELETE && req.scopeKey.isNotEmpty() && req.scopeKey in scopeAllowed) return ApprovalOutcome.Approved
        _pending.update { it + req }
        onRequested?.invoke(req)
        try {
            return awaitingUser { req.result.await() }
        } finally {
            _pending.update { it - req }
            onFinished?.invoke(req)
        }
    }

    fun resolve(req: ConfirmRequest, allowed: Boolean, denialReason: String? = null) {
        req.result.complete(
            if (allowed) ApprovalOutcome.Approved
            else ApprovalOutcome.Denied(denialReason),
        )
    }

    fun allowAllInScope(req: ConfirmRequest) {
        if (req.risk == Risk.DELETE || req.scopeKey.isEmpty()) {
            resolve(req, true)
            return
        }
        scopeAllowed.add(req.scopeKey)
        resolve(req, true)
        _pending.value.filter { it.scopeKey == req.scopeKey && it.risk != Risk.DELETE }.forEach { resolve(it, true) }
    }

    fun endTurn(turnId: String) {
        scopeAllowed.remove(turnId)
        scopeAllowed.remove("main:$turnId")
    }

    fun endRun(scopeId: String) {
        scopeAllowed.remove(scopeId)
    }

    fun resolveById(id: Int, allowed: Boolean) {
        _pending.value.firstOrNull { it.id == id }?.let { resolve(it, allowed) }
    }
}

class PermissionBroker(private val ctx: Context) {
    @Volatile
    var requester: (suspend (Array<String>) -> Unit)? = null

    private fun granted(p: String) =
        ContextCompat.checkSelfPermission(ctx, p) == PackageManager.PERMISSION_GRANTED

    suspend fun ensure(perms: List<String>): Boolean {
        if (perms.all(::granted)) return true
        val r = requester ?: return false
        awaitingUser { r(perms.toTypedArray()) }
        return perms.all(::granted)
    }
}
