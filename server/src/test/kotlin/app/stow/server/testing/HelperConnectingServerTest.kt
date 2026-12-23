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
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Base for the tests of the connection routes (spec 005 T-7, first half:
 * inviting, answering, asking and changing permissions).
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
        Json.parseToJsonElement(bodyAsText()) shouldBe Json.parseToJsonElement(json)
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
    ) = """{"invitation": null, "helper": {"nickname": "Bo", "waiting": $waiting,
        "permissions": ${ordered(permissions)}, "request": $request}}"""

    protected fun stateJson(
        state: String,
        permissions: Set<Permission> = emptySet(),
        asked: Set<Permission>? = null,
        changed: String = "null",
        nickname: String = "\"Alma\"",
    ) = """{"state": "$state", "nickname": $nickname, "permissions": ${ordered(permissions)},
        "asked": ${asked?.let(::ordered)}, "changed": $changed}"""
}
