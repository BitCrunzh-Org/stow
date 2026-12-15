package app.stow.server.actions

import app.stow.api.Action
import app.stow.api.BusyBlockDto
import app.stow.api.PauseDto
import app.stow.api.PlanSettingsDto
import app.stow.api.toBusyBlocks
import app.stow.domain.forHelper
import app.stow.server.testing.ActionTestSupport.actionJson
import app.stow.server.testing.ActionTestSupport.applied
import app.stow.server.testing.ActionTestSupport.batchJson
import app.stow.server.testing.ActionTestSupport.postActions
import app.stow.server.testing.ActionTestSupport.postActionsBody
import app.stow.server.testing.ActionTestSupport.results
import app.stow.server.testing.ChangeFeedTestSupport.changesSince
import app.stow.server.testing.ChangeFeedTestSupport.snapshot
import app.stow.server.testing.PlanServerTest
import app.stow.server.testing.PlanTestSupport.day
import app.stow.server.testing.PlanTestSupport.plans
import app.stow.server.testing.PlanTestSupport.time
import app.stow.server.testing.TestDatabase
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import kotlinx.datetime.DayOfWeek
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test

/**
 * T-37 (spec 003 AC-50; plan 003 "Busy time title and Private"; OQ-12 (b)
 * #81): `UpdatePlanSettings` stores each busy block's title and Private
 * switch in the existing `plan_settings.busy_blocks` JSON (no migration), and
 * the change feed gives them back to the user's own phone.
 *
 * Contract assumed here (for the implementer), the test-writer's choices:
 * - A title is optional (null). A title of at most 60 Unicode code points is
 *   stored exactly as sent. 60 is counted in code points, like the nickname
 *   limit of 40 (`Nicknames.MAX_LENGTH`), so an emoji outside the BMP counts
 *   as one.
 * - A title longer than 60 code points, or an empty or blank one (only
 *   whitespace), makes the whole request `400 {"result":"invalid_actions"}`
 *   like any other refused setting (T-7a): nothing in the request is
 *   applied and the stored settings stay. A blank title is refused like a
 *   blank task title or a blank title changed for one time (AC-48); "no
 *   title" is sent as null.
 * - Busy JSON stored before T-37 (no `title`, no `private`) reads as
 *   untitled and not private.
 * - There is no helper serializer yet; the last test pins that busy time as
 *   the server stores it, passed through `app.stow.domain.forHelper`, has no
 *   private title (AC-50 "a server test now that the helper serializer drops it").
 */
class BusyBlockTitleActionTest : PlanServerTest() {
    private val therapy =
        BusyBlockDto(
            days = listOf(DayOfWeek.TUESDAY, DayOfWeek.THURSDAY),
            start = time(14),
            end = time(15),
            energy = 2,
            restAfterMinutes = 30,
            pauses = listOf(PauseDto(day(6), day(12))),
            title = "Terapi hos Lone",
            private = true,
        )

    private val school =
        BusyBlockDto(
            days = listOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY),
            start = time(8),
            end = time(14),
            energy = 3,
            restAfterMinutes = 0,
            pauses = emptyList(),
            title = "Skole",
        )

    private val untitled = school.copy(days = listOf(DayOfWeek.SATURDAY), title = null)

    private fun withBusy(vararg blocks: BusyBlockDto): PlanSettingsDto = plan.copy(busy = blocks.toList())

    private val invalidActions = buildJsonObject { put("result", "invalid_actions") }

    // ---- stored as sent ----

    @Test
    fun `AC-50 UpdatePlanSettings stores busy time with its title and Private switch`() =
        withServer {
            val alice = signedIn(plan)
            val sent = withBusy(therapy, school, untitled)

            postActions(alice.token, Action.UpdatePlanSettings("c1", sent)).results() shouldContainExactly
                listOf(applied("c1"))

            plans.settings(alice.id) shouldBe sent
        }

    @Test
    fun `AC-50 busy time sent without title or private is stored untitled and not private`() =
        withServer {
            val alice = signedIn(plan)
            val older =
                actionJson(Action.UpdatePlanSettings("c1", withBusy(therapy))).let { action ->
                    val settings = action.getValue("settings").jsonObject
                    val block =
                        settings
                            .getValue("busy")
                            .jsonArray
                            .single()
                            .jsonObject
                    val olderBlock = JsonObject(block - "title" - "private")
                    val olderSettings = JsonObject(settings + ("busy" to JsonArray(listOf(olderBlock))))
                    JsonObject(action + ("settings" to olderSettings))
                }

            postActionsBody(alice.token, batchJson(listOf(older))).results() shouldContainExactly listOf(applied("c1"))

            val stored =
                plans
                    .settings(alice.id)
                    .shouldNotBeNull()
                    .busy
                    .single()
            stored.title.shouldBeNull()
            stored.private shouldBe false
            stored shouldBe therapy.copy(title = null, private = false)
        }

    @Test
    fun `AC-50 a later UpdatePlanSettings can change a busy title and turn Private off`() =
        withServer {
            val alice = signedIn(withBusy(therapy))
            val renamed = withBusy(therapy.copy(title = "Psykolog", private = false))

            postActions(alice.token, Action.UpdatePlanSettings("c1", renamed)).results() shouldContainExactly
                listOf(applied("c1"))

            plans.settings(alice.id) shouldBe renamed
        }

    @Test
    fun `AC-50 a later UpdatePlanSettings can remove a busy title`() =
        withServer {
            val alice = signedIn(withBusy(therapy))
            val noTitle = withBusy(therapy.copy(title = null))

            postActions(alice.token, Action.UpdatePlanSettings("c1", noTitle)).results() shouldContainExactly
                listOf(applied("c1"))

            plans.settings(alice.id) shouldBe noTitle
        }

    @Test
    fun `AC-50 busy time stored before titles existed reads as untitled and not private`() =
        withServer {
            val alice = signedIn(withBusy(therapy))
            val olderJson =
                """[{"days":["TUESDAY","THURSDAY"],"start":"14:00","end":"15:00","energy":2,""" +
                    """"restAfterMinutes":30,"pauses":[]}]"""
            TestDatabase.connect().use { connection ->
                connection.prepareStatement("UPDATE plan_settings SET busy_blocks = ? WHERE account_id = ?").use {
                    it.setString(1, olderJson)
                    it.setLong(2, alice.id)
                    it.executeUpdate() shouldBe 1
                }
            }

            val stored =
                plans
                    .settings(alice.id)
                    .shouldNotBeNull()
                    .busy
                    .single()

            stored shouldBe therapy.copy(pauses = emptyList(), title = null, private = false)
        }

    // ---- 60 characters ----

    @Test
    fun `AC-50 a busy title of exactly 60 characters is stored`() =
        withServer {
            val alice = signedIn(plan)
            val sent = withBusy(school.copy(title = "a".repeat(60)))

            postActions(alice.token, Action.UpdatePlanSettings("c1", sent)).results() shouldContainExactly
                listOf(applied("c1"))

            plans.settings(alice.id) shouldBe sent
        }

    @Test
    fun `AC-50 a busy title of 60 emoji or Danish letters counts each as one character`() =
        withServer {
            val alice = signedIn(plan)
            val titles = listOf("🧠".repeat(60), "æøå".repeat(20), "Æ".repeat(59) + "🙂")

            titles.forEachIndexed { i, title ->
                withClue("title of ${title.length} UTF-16 units") {
                    val sent = withBusy(school.copy(title = title))
                    postActions(alice.token, Action.UpdatePlanSettings("c$i", sent)).results() shouldContainExactly
                        listOf(applied("c$i"))
                    plans.settings(alice.id) shouldBe sent
                }
            }
        }

    @Test
    fun `AC-50 a busy title over 60 characters gets 400 invalid_actions and the settings stay`() =
        withServer {
            val alice = signedIn(withBusy(school))
            val tooLong = listOf("a".repeat(61), "🧠".repeat(61), "ø".repeat(200))

            tooLong.forEachIndexed { i, title ->
                withClue("title of ${title.length} UTF-16 units") {
                    val bad = withBusy(school, therapy.copy(title = title))
                    val response = postActions(alice.token, Action.UpdatePlanSettings("c$i", bad))
                    response.status shouldBe HttpStatusCode.BadRequest
                    Json.parseToJsonElement(response.bodyAsText()) shouldBe invalidActions
                }
            }
            plans.settings(alice.id) shouldBe withBusy(school)
        }

    @Test
    fun `AC-50 an empty or blank busy title gets 400 invalid_actions and the settings stay`() =
        withServer {
            val alice = signedIn(withBusy(school))
            val blank = listOf("", " ", "   ", "\t", "\n")

            blank.forEachIndexed { i, title ->
                withClue("title '${title.replace("\n", "\\n").replace("\t", "\\t")}'") {
                    val bad = withBusy(school.copy(title = title))
                    val response = postActions(alice.token, Action.UpdatePlanSettings("c$i", bad))
                    response.status shouldBe HttpStatusCode.BadRequest
                    Json.parseToJsonElement(response.bodyAsText()) shouldBe invalidActions
                }
            }
            plans.settings(alice.id) shouldBe withBusy(school)
        }

    @Test
    fun `AC-50 a refused busy title applies nothing else in the request and uses up no action id`() =
        withServer {
            val alice = signedIn(plan)
            val good = withBusy(therapy)

            val refused =
                postActions(
                    alice.token,
                    Action.UpdatePlanSettings("c1", good),
                    Action.UpdatePlanSettings("c2", withBusy(school.copy(title = "x".repeat(61)))),
                )
            refused.status shouldBe HttpStatusCode.BadRequest
            plans.settings(alice.id) shouldBe plan

            postActions(alice.token, Action.UpdatePlanSettings("c2", good)).results() shouldContainExactly
                listOf(applied("c2"))
            plans.settings(alice.id) shouldBe good
        }

    @Test
    fun `AC-50 a private busy block without a title is stored`() =
        withServer {
            val alice = signedIn(plan)
            val sent = withBusy(therapy.copy(title = null))

            postActions(alice.token, Action.UpdatePlanSettings("c1", sent)).results() shouldContainExactly
                listOf(applied("c1"))

            plans.settings(alice.id) shouldBe sent
        }

    // ---- the user's own phone gets them back ----

    @Test
    fun `AC-50 the change feed gives the user's phone the busy titles and Private switches`() =
        withServer {
            val alice = signedIn(plan)
            val before = snapshot(alice.token)
            val sent = withBusy(therapy, school, untitled)

            postActions(alice.token, Action.UpdatePlanSettings("c1", sent)).results() shouldContainExactly
                listOf(applied("c1"))

            changesSince(alice.token, before.cursor).feed.settings shouldBe sent
            snapshot(alice.token).feed.settings shouldBe sent
        }

    // ---- helper view (pinned before phase 6's helper serializer) ----

    @Test
    fun `AC-50 busy time as the server stores it has no private title once made fit for a helper`() =
        withServer {
            val alice = signedIn(withBusy(therapy, school, untitled))

            val forHelpers =
                plans
                    .settings(alice.id)
                    .shouldNotBeNull()
                    .toBusyBlocks()
                    .map(::forHelper)

            forHelpers.map { it.title } shouldContainExactly listOf(null, "Skole", null)
            forHelpers.map { it.private } shouldContainExactly listOf(true, false, false)
            withClue("the helper still sees when the private block is busy") {
                forHelpers.first().days shouldBe setOf(DayOfWeek.TUESDAY, DayOfWeek.THURSDAY)
                forHelpers.first().start shouldBe time(14)
                forHelpers.first().end shouldBe time(15)
            }
        }
}
