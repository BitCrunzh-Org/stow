package app.stow.client.views

import app.stow.api.Action
import app.stow.api.PushPreviewResponse
import app.stow.client.net.ApiResult
import app.stow.client.net.StowApi
import app.stow.client.sync.PullOutcome
import app.stow.client.sync.SendOutcome
import app.stow.client.sync.ShownPlan
import app.stow.client.sync.SyncEngine

/**
 * The push flow's real I/O (AC-28, AC-29): [PushFlowPort] over the sync
 * engine and the API. Taking the push back goes through
 * [SyncEngine.takeBack], which never takes back an action on its way to the
 * server and never waits behind a send backoff.
 */
class SyncPushPort(
    private val engine: SyncEngine,
    private val api: StowApi,
) : PushFlowPort {
    override suspend fun sendQueue(): Boolean = engine.sendDue() != SendOutcome.UNAUTHORIZED

    override suspend fun fetchPreview(): ApiResult<PushPreviewResponse> = api.pushPreview()

    override suspend fun enqueue(action: Action): Action = engine.enqueue(action)

    override suspend fun takeBack(clientActionId: String): Boolean = engine.takeBack(clientActionId)

    override suspend fun syncNow(): ShownPlan? = if (engine.syncNow() == PullOutcome.PULLED) engine.plan.value else null
}
