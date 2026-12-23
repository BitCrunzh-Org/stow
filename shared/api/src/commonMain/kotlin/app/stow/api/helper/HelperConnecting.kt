package app.stow.api.helper

import app.stow.domain.helper.Permission
import kotlinx.serialization.Serializable
import kotlin.time.Instant

/*
 * The bodies of the connection routes (spec 005 AC-6 to AC-9, AC-11). The
 * server sends every list of permissions in enum order and takes them in any
 * order. A list it takes must hold SEE_PLAN, which cannot be switched off on
 * its own (OQ-5 no. 1).
 */

// ------------------------------------------------------------ the user's side

/** The body of `POST /api/helpers/invitation`: what to offer, or null for the Support preset. */
@Serializable
data class InviteHelperRequest(
    val permissions: List<Permission>? = null,
)

/**
 * The answer to `POST /api/helpers/invitation`, and the only time the [link]
 * and [code] are sent. Not a data class, so neither shows when it is printed
 * (AC-45).
 */
@Serializable
class InvitationResponse(
    val link: String,
    val code: String,
    val expiresAt: Instant,
)

/** The answer to `GET /api/helpers`: the user's open invitation and their helper, if any. */
@Serializable
data class HelpersResponse(
    val invitation: OpenInvitationDto?,
    val helper: ConnectedHelperDto?,
)

@Serializable
data class OpenInvitationDto(
    val permissions: List<Permission>,
    val expiresAt: Instant,
)

@Serializable
data class ConnectedHelperDto(
    val nickname: String,
    /** The user has not settled what the helper asked for; the helper has no access yet. */
    val waiting: Boolean,
    /** What the helper may do; while [waiting], what the user offered. */
    val permissions: List<Permission>,
    val request: PermissionRequestDto?,
)

/** What the helper has asked for: the whole set they would like to have. */
@Serializable
data class PermissionRequestDto(
    val id: Long,
    val permissions: List<Permission>,
)

/**
 * The body of `POST /api/helpers/requests/{id}`. Approving names the
 * [permissions] the helper gets, as asked for or adjusted; declining names none.
 */
@Serializable
data class SettleRequest(
    val approve: Boolean,
    val permissions: List<Permission>? = null,
)

// ---------------------------------------------------------- the helper's side

/** The body of `POST /api/helper/invitation`. Not a data class, as [InvitationResponse]. */
@Serializable
class OpenInvitationRequest(
    val token: String,
    val code: String,
)

/** The answer to the right code: who invites, and what they offer. */
@Serializable
data class OfferResponse(
    val invitationId: Long,
    val nickname: String,
    val permissions: List<Permission>,
)

/** The body of `POST /api/helper/answer`: null [permissions] accepts the offer, otherwise it asks for those. */
@Serializable
data class AnswerOfferRequest(
    val invitationId: Long,
    val permissions: List<Permission>? = null,
)

/** A set of permissions: what the user gives, what the helper asks for, or what the helper has been shown. */
@Serializable
data class PermissionsRequest(
    val permissions: List<Permission>,
)

/** The answer to `GET /api/helper/connection`: how it is between the helper and the user they help. */
@Serializable
data class HelperConnectionResponse(
    val state: ConnectionState,
    /** The user's nickname; null without a connection. */
    val nickname: String?,
    /** What the helper may do; empty unless [ConnectionState.CONNECTED]. */
    val permissions: List<Permission>,
    /** What the helper has asked for and the user has not answered. */
    val asked: List<Permission>?,
    /** What the user has changed since the helper was last shown their permissions. */
    val changed: PermissionsChanged?,
)

@Serializable
enum class ConnectionState {
    NONE,

    /** The user has not settled what the helper asked for. */
    WAITING,
    CONNECTED,
}

@Serializable
data class PermissionsChanged(
    val added: List<Permission>,
    val removed: List<Permission>,
)
