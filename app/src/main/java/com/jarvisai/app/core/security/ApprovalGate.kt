package com.jarvisai.app.core.security

import kotlinx.coroutines.CompletableDeferred
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Suspends an autonomous task until the user makes a decision.
 *
 * The gate owns no UI. The overlay service registers itself as the presenter
 * and calls [approve], [approveEdited], [cancel], [privacyResume], or
 * [privacyStop] from its buttons. If no presenter is available, every request
 * fails closed instead of letting the action run.
 *
 * Deliberately has no timeout: docs/MOBILE_CONTROL.md forbids auto-approval.
 */
@Singleton
class ApprovalGate @Inject constructor() {

    interface Presenter {
        fun showApproval(request: ActionApproval)
        fun showPrivacyPause(reason: String)
        fun dismissIntervention()
    }

    sealed interface Decision {
        data object Approved : Decision
        data class Edited(val text: String) : Decision
        data object Cancelled : Decision
        data object Unavailable : Decision
    }

    private sealed interface Outcome {
        data class Approval(val decision: Decision) : Outcome
        data class Privacy(val resume: Boolean) : Outcome
    }

    private enum class Kind { APPROVAL, PRIVACY }

    private class Pending(val kind: Kind, val deferred: CompletableDeferred<Outcome>)

    private val lock = Any()
    private var presenter: Presenter? = null
    private var pending: Pending? = null

    fun registerPresenter(presenter: Presenter) {
        synchronized(lock) {
            this.presenter = presenter
        }
    }

    fun unregisterPresenter(presenter: Presenter) {
        synchronized(lock) {
            if (this.presenter !== presenter) return
            this.presenter = null

            val active = pending ?: return
            pending = null
            when (active.kind) {
                Kind.APPROVAL ->
                    active.deferred.complete(Outcome.Approval(Decision.Unavailable))
                Kind.PRIVACY ->
                    active.deferred.complete(Outcome.Privacy(false))
            }
        }
    }

    suspend fun requestApproval(request: ActionApproval): Decision {
        val outcome = await(Kind.APPROVAL) { it.showApproval(request) }
            ?: return Decision.Unavailable
        return (outcome as? Outcome.Approval)?.decision ?: Decision.Unavailable
    }

    /**
     * Returns true when the user finished the sensitive step and wants Jarvis
     * to continue. False means stop the task.
     */
    suspend fun requestPrivacyResume(reason: String): Boolean {
        val outcome = await(Kind.PRIVACY) { it.showPrivacyPause(reason) } ?: return false
        return (outcome as? Outcome.Privacy)?.resume ?: false
    }

    fun approve() = resolveApproval(Decision.Approved)

    fun approveEdited(text: String) = resolveApproval(Decision.Edited(text))

    fun cancel() = resolveApproval(Decision.Cancelled)

    fun privacyResume() = resolvePrivacy(true)

    fun privacyStop() = resolvePrivacy(false)

    /**
     * Fails the current request closed. Used when the overlay card cannot be
     * displayed or the service is being destroyed.
     */
    fun cancelPending() {
        val active = synchronized(lock) {
            val current = pending ?: return
            pending = null
            current
        }
        when (active.kind) {
            Kind.APPROVAL ->
                active.deferred.complete(Outcome.Approval(Decision.Unavailable))
            Kind.PRIVACY ->
                active.deferred.complete(Outcome.Privacy(false))
        }
        presenter?.dismissIntervention()
    }

    fun hasPresenter(): Boolean = synchronized(lock) { presenter != null }

    fun hasPendingRequest(): Boolean = synchronized(lock) { pending != null }

    private suspend fun await(kind: Kind, show: (Presenter) -> Unit): Outcome? {
        val deferred = CompletableDeferred<Outcome>()
        val activePresenter: Presenter

        synchronized(lock) {
            if (pending != null) return null
            activePresenter = presenter ?: return null
            pending = Pending(kind, deferred)
        }

        try {
            show(activePresenter)
            return deferred.await()
        } finally {
            val dismiss = synchronized(lock) {
                if (pending?.deferred === deferred) {
                    pending = null
                    true
                } else {
                    false
                }
            }
            if (dismiss) activePresenter.dismissIntervention()
        }
    }

    private fun resolveApproval(decision: Decision) {
        val activePresenter = synchronized(lock) {
            val current = pending ?: return
            if (current.kind != Kind.APPROVAL) return
            pending = null
            current.deferred.complete(Outcome.Approval(decision))
            presenter
        }
        activePresenter?.dismissIntervention()
    }

    private fun resolvePrivacy(resume: Boolean) {
        val activePresenter = synchronized(lock) {
            val current = pending ?: return
            if (current.kind != Kind.PRIVACY) return
            pending = null
            current.deferred.complete(Outcome.Privacy(resume))
            presenter
        }
        activePresenter?.dismissIntervention()
    }
}
