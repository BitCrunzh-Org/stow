package app.stow.server.testing

import app.stow.domain.helper.Permission
import app.stow.server.testing.ActionTestSupport.accountIdOf
import app.stow.server.testing.HelperWebTestSupport.send
import app.stow.server.testing.SessionTestSupport.json
import app.stow.server.testing.SessionTestSupport.signIn
import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.ApplicationTestBuilder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Base for the tests of the connection routes (spec 005 T-7): inviting,
 * answering, asking and changing permissions, setup rights, pausing and ending.
 *
 * Contract assumed here (for the implementer), as the plan names the routes
 * but not their bodies. Every list of permissions is in enum order, and a body
 * may give them in any order.
 *
 * The user's routes:
 *
 *     GET /api/helpers -> 200
 *         {"invitation": null | {"permissions": [...], "expiresAt": "<instant>"},
 *          "helper": null | {"nickname": "Bo", "waiting": false, "permissions": [...],
 *                            "request": null | {"id": 7, "permissions": [...]}}}
 *         While waiting, "permissions" is what was offered; it gives no access yet.
 *     POST /api/helpers/invitation {"permissions": [...]} -> 200
 *         {"link": "<STOW_PUBLIC_BASE_URL>/helper#invitation=<token>", "code": "012345", "expiresAt": "<instant>"}
 *         Without "permissions" it offers Support.
 *     DELETE /api/helpers/invitation -> 204, also when there is none
 *     PATCH /api/helpers/connection {"permissions": [...]} -> 200 as GET /api/helpers
 *         409 not_connected when there is no settled connection
 *     POST /api/helpers/requests/{id} {"approve": true, "permissions": [...]} or {"approve": false}
 *         -> 200 as GET /api/helpers; 404 not_found for any id that is not the user's open request
 *
 * The helper's routes; the first three are outside `helperGate`, the last two inside it:
 *
 *     POST /api/helper/invitation {"token": "...", "code": "..."} -> 200
 *         {"invitationId": 3, "nickname": "Alma", "permissions": [...]}
 *         400 wrong_code; 404 invalid_invitation
 *     POST /api/helper/answer {"invitationId": 3} accepts; with "permissions": [...] it asks for those
 *         -> 200 as GET /api/helper/connection; 404 invalid_invitation
 *     GET /api/helper/connection -> 200, Cache-Control: no-store
 *         {"state": "NONE" | "WAITING" | "CONNECTED", "nickname": null | "Alma", "permissions": [...],
 *          "asked": null | [...], "changed": null | {"added": [...], "removed": [...]}}
 *         "permissions" is empty unless CONNECTED.
 *     POST /api/helper/requests {"permissions": [...]} -> 200 as GET /api/helper/connection
 *     POST /api/helper/connection/seen {"permissions": [...]} -> 204; the helper has been shown these, so
 *         "changed" is from then on the difference to them
 *
 * Setup rights, pausing and ending (second half; AC-14 to AC-16):
 *
 *     POST /api/helpers/setup {"active": true} gives setup rights for 24 hours, {"active": false} is "Setup done"
 *         -> 200 as GET /api/helpers. Giving them while they hold does not make them last longer.
 *     POST /api/helpers/pause {"until": "2026-12-22"} pauses until that day starts in the user's time zone,
 *         {"until": null} resumes -> 200 as GET /api/helpers. A new day replaces the old one. The day must be
 *         named, later than the user's today and possible to store; otherwise 400 invalid_request.
 *         Both give 409 not_connected when there is no settled connection.
 *     DELETE /api/helpers/connection (user) and DELETE /api/helper/connection (helper, outside `helperGate`)
 *         -> 204; ends the caller's connection, also a waiting or paused one, and also 204 when there is none.
 *         Any body is ignored.
 *     The same two with ?ended=<id> -> 204; the caller's page has shown that end note, so it is deleted.
 *         This never ends a connection. An id that is not the caller's changes nothing and gives 204 too;
 *         one that is not a number gives 400 invalid_request.
 *
 * Fields that are left out when there is nothing to say, so the answers above stay as they are:
 *
 *     GET /api/helpers: "helper" gets "setupUntil": "<instant>" and "pausedUntil": "<day>" while they hold
 *     GET /api/helper/connection: "setupUntil": "<instant>" while they hold. "permissions" are the chosen ones.
 *     Both, at the top: "ended": [{"id": 4, "nickname": "Bo"}], oldest first: connections the other side ended,
 *         told until confirmed with ?ended=<id>. The side that ended it gets no note.
 *
 * During a pause every `/api/helper` route but DELETE /api/helper/connection, also those outside the gate, gives
 * 403 {"result": "paused", "until": "<day>"} and nothing else, whatever the body is.
 *
 * Migration V14 adds the two ends to `helper_connections` and the table `helper_end_notes`, whose rows go with
 * the account they are for.
 *
 * All refusals are `{"result": "<name>"}`. A connection that cannot be made
 * gives 409 `own_helper`, `user_has_helper` or `helper_has_user`. A body that
 * is not as above gives 400 `invalid_request` and changes nothing: an unknown
 * permission is never skipped, and a set without `SEE_PLAN` is refused, as it
 * cannot be switched off on its own (OQ-5 no. 1).
 */
abstract class HelperConnectingServerTest : HelperServerTest() {
    companion object {
        const val HELPERS = "/api/helpers"
        const val INVITATION = "/api/helpers/invitation"
        const val CONNECTION = "/api/helpers/connection"
        const val REDEEM = "/api/helper/invitation"
        const val ANSWER = "/api/helper/answer"
        const val STATE = "/api/helper/connection"
        const val ASK = "/api/helper/requests"
        const val SEEN = "/api/helper/connection/seen"
        const val SETUP = "/api/helpers/setup"
        const val PAUSE = "/api/helpers/pause"
        const val LINK_START = "https://stow.example.test/helper#invitation="

        /** Permission lists the server must refuse whole, on every route that takes one. */
        val BAD_LISTS =
            listOf("""["SEE_PLAN", "RULE_THE_WORLD"]""", """["SEE_HISTORY"]""", "[]", """"SEE_PLAN"""", "[1]")

        fun names(permissions: Set<Permission>): String = permissions.joinToString(",", "[", "]") { "\"${it.name}\"" }

        fun ordered(permissions: Set<Permission>): String = names(permissions.sorted().toSet())

        fun permissionsBody(permissions: Set<Permission>): String = """{"permissions": ${names(permissions)}}"""
    }

    protected data class Invitation(
        val token: String,
        val code: String,
    ) {
        fun body(code: String = this.code) = """{"token": "$token", "code": "$code"}"""
    }

    protected suspend fun ApplicationTestBuilder.signUp(nickname: String): User {
        val email = "${nickname.lowercase()}@example.test"
        return User(signIn(email, clock, nickname), accountIdOf(email))
    }

    protected suspend fun ApplicationTestBuilder.read(
        path: String,
        by: User,
    ): HttpResponse = client.get(path) { header(HttpHeaders.Authorization, "Bearer ${by.token}") }

    protected suspend fun ApplicationTestBuilder.post(
        path: String,
        by: User,
        json: String,
    ): HttpResponse = send(HttpMethod.Post, path, json, bearer = by.token)

    protected suspend fun ApplicationTestBuilder.change(
        by: User,
        permissions: Set<Permission>,
    ): HttpResponse = send(HttpMethod.Patch, CONNECTION, permissionsBody(permissions), bearer = by.token)

    protected suspend fun HttpResponse.shouldBeJson(
        json: String,
        status: HttpStatusCode = HttpStatusCode.OK,
    ) = withClue("${call.request.method.value} ${call.request.url.encodedPath}: ${bodyAsText()}") {
        this.status shouldBe status
        withoutLastActive(Json.parseToJsonElement(bodyAsText())) shouldBe Json.parseToJsonElement(json)
    }

    /** The day the helper was last active depends on what they did before; `HelperLastActiveRouteTest` is about it. */
    private fun withoutLastActive(answer: JsonElement): JsonElement {
        val helper = (answer as? JsonObject)?.get("helper") as? JsonObject ?: return answer
        return JsonObject(answer + ("helper" to JsonObject(helper - "lastActive")))
    }

    protected suspend fun HttpResponse.shouldRefuse(
        status: HttpStatusCode,
        result: String,
    ) = shouldBeJson("""{"result": "$result"}""", status)

    protected suspend fun HttpResponse.ok(): JsonObject {
        withClue("${call.request.url.encodedPath}: ${bodyAsText()}") { status shouldBe HttpStatusCode.OK }
        return json()
    }

    /** [user] invites with [permissions], or with what the server offers when null. */
    protected suspend fun ApplicationTestBuilder.invite(
        user: User,
        permissions: Set<Permission>? = null,
    ): Invitation {
        val made = post(INVITATION, user, permissions?.let(::permissionsBody) ?: "{}").ok()
        return Invitation(
            made
                .getValue("link")
                .jsonPrimitive.content
                .removePrefix(LINK_START),
            made.getValue("code").jsonPrimitive.content,
        )
    }

    /** [helper] types the right code; the id to answer with. */
    protected suspend fun ApplicationTestBuilder.open(
        invitation: Invitation,
        helper: User,
    ): String =
        post(REDEEM, helper, invitation.body())
            .ok()
            .getValue("invitationId")
            .jsonPrimitive.content

    /** [user] offers [offered] and [helper] accepts, or asks for [asked]. */
    protected suspend fun ApplicationTestBuilder.join(
        user: User,
        helper: User,
        offered: Set<Permission> = SEE_ONLY,
        asked: Set<Permission>? = null,
    ) {
        val id = open(invite(user, offered), helper)
        val wish = asked?.let { """, "permissions": ${names(it)}""" }.orEmpty()
        post(ANSWER, helper, """{"invitationId": $id$wish}""").ok()
    }

    /** The id of the request [user] sees now. */
    protected suspend fun ApplicationTestBuilder.requestId(user: User): String =
        read(HELPERS, user)
            .ok()
            .getValue("helper")
            .jsonObject
            .getValue("request")
            .jsonObject
            .getValue("id")
            .jsonPrimitive.content

    protected fun helperJson(
        permissions: Set<Permission>,
        waiting: Boolean = false,
        request: String = "null",
        more: String = "",
    ) = """{"invitation": null, "helper": {"nickname": "Bo", "waiting": $waiting,
        "permissions": ${ordered(permissions)}, "request": $request$more}}"""

    @Suppress("LongParameterList") // One answer; every caller names the fields it is about.
    protected fun stateJson(
        state: String,
        permissions: Set<Permission> = emptySet(),
        asked: Set<Permission>? = null,
        changed: String = "null",
        nickname: String = "\"Alma\"",
        more: String = "",
    ) = """{"state": "$state", "nickname": $nickname, "permissions": ${ordered(permissions)},
        "asked": ${asked?.let(::ordered)}, "changed": $changed$more}"""
}
