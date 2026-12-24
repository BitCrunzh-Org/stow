package app.stow.client.helpers

import app.stow.api.Routes
import app.stow.client.auth.ALEX
import app.stow.client.auth.KIM
import app.stow.client.auth.LINK_TOKEN
import app.stow.client.auth.SessionState
import kotlinx.coroutines.test.runCurrent
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/**
 * Slice 005 T-19, second part (AC-40, with AC-15, AC-16 and AC-45): Activity and Alerts sent in the logic of the
 * user's phone. What is shown is tested in `shared/ui`, and the routes in `HelperActivityRouteTest` and
 * `HelperSentAlertsRouteTest` (`server`).
 *
 * API, added to what [HelpersTest] describes, package `app.stow.client.helpers`:
 * - `val Helpers.activity: PagedList<HelperActivityDto>` and `val Helpers.sentAlerts: PagedList<SentAlertDto>`, which
 *   follow the session through `Helpers.start` too
 * - `class PagedList<T>` with `val state: StateFlow<PagedListState<T>>`, `suspend fun open()` (asks for the newest, for
 *   each time its page is opened, and for "try again") and `suspend fun more()` (adds the next page, if there is one)
 * - `data class PagedListState<T>(val entries: List<T>? = null, val hasMore: Boolean = false, val noContact: Boolean =
 *   false)`: newest first, null before the first answer; `noContact` is that the last request got no usable answer
 * - In `StowApi`, as the other requests there: `helperActivity(before: Long?)` and `sentAlerts(before: Long?)`
 *
 * Readings:
 * - Neither needs a helper, and neither asks first whether there is one.
 * - Opening a list again keeps what was there until the new answer comes, and also when none comes. The answer then
 *   takes the place of all pages.
 * - A page that did not come changes nothing but `noContact`; `more()` asks for the same one again.
 * - They are only in memory: `Helpers` is still not given the store.
 */
class HelpersListsTest {
    /** One of the two lists, and [all] that the server has for it, newest first, in pages of two. */
    private class Case(
        val path: String,
        val all: List<Any>,
        val of: (Helpers) -> PagedList<*>,
    )

    private val activity = listOf<Long>(9, 7, 6, 4, 1).map(::activity)
    private val alerts = listOf<Long>(8, 5, 4, 3, 2).map(::sentAlert)
    private val cases =
        listOf(
            Case(Routes.HELPERS_ACTIVITY, activity) { it.activity },
            Case(Routes.HELPERS_ALERTS, alerts) { it.sentAlerts },
        )
    private val nothing = PagedListState<Any>(entries = null, hasMore = false, noContact = false)

    /** The same for each list. There is no helper on the server unless [test] sets one. */
    private fun forEachList(test: suspend HelpersPhone.(Case, PagedList<*>) -> Unit) =
        helpersTest {
            server.lists.activity = activity
            server.lists.alerts = alerts
            cases.forEach { case ->
                server.lists.asked.clear()
                test(case, case.of(helpers))
            }
        }

    private fun HelpersPhone.askedBefore() = server.lists.asked.map { it.before }

    @Test
    fun `AC-40 a list has the newest first and the older ones a page at a time also without a helper`() =
        forEachList { case, list ->
            assertEquals<Any>(nothing, list.state.value)

            list.open()
            assertEquals<Any>(PagedListState(case.all.take(2), hasMore = true), list.state.value)
            list.more()
            assertEquals<Any>(PagedListState(case.all.take(4), hasMore = true), list.state.value)
            list.more()
            assertEquals<Any>(PagedListState(case.all, hasMore = false), list.state.value)

            list.more()
            assertEquals<Any>(PagedListState(case.all, hasMore = false), list.state.value)
            assertEquals(
                setOf(case.path),
                server.lists.asked
                    .map { it.path }
                    .toSet(),
            )
            assertEquals(3, askedBefore().size, "there is nothing after the last page")
        }

    @Test
    fun `AC-15 AC-40 a list is the same during a pause and empty for someone who never had a helper`() =
        forEachList { case, list ->
            val paused = bo().helper?.copy(pausedUntil = LocalDate(2026, 12, 21))
            open(NOBODY.copy(helper = paused))
            list.open()
            assertEquals<Any>(PagedListState(case.all.take(2), hasMore = true), list.state.value)

            server.lists.activity = emptyList()
            server.lists.alerts = emptyList()
            list.open()
            assertEquals<Any>(PagedListState(emptyList<Any>()), list.state.value)
            server.lists.activity = activity
            server.lists.alerts = alerts
        }

    @Test
    fun `AC-40 without contact that is said and the same page can be asked for again`() =
        forEachList { case, list ->
            server.offline = true
            list.open()
            assertEquals<Any>(PagedListState<Any>(noContact = true), list.state.value)
            server.offline = false
            list.open()

            server.lists.readsFail = true
            list.more()
            val first = PagedListState(case.all.take(2), hasMore = true)
            assertEquals<Any>(first.copy(noContact = true), list.state.value)
            server.lists.readsFail = false
            list.more()

            assertEquals<Any>(PagedListState(case.all.take(4), hasMore = true), list.state.value)
            assertEquals(1, askedBefore().toSet().minus(null).size, "${askedBefore()}")
        }

    @Test
    fun `AC-40 opening a list again gives the newest and keeps what was there when that fails`() =
        forEachList { case, list ->
            list.open()
            list.more()
            val shown = PagedListState(case.all.take(4), hasMore = true)
            server.lists.readsFail = true
            list.open()
            assertEquals<Any>(shown.copy(noContact = true), list.state.value)

            server.lists.readsFail = false
            server.lists.activity = listOf(activity(12)) + activity
            server.lists.alerts = listOf(sentAlert(12)) + alerts
            list.open()
            val newest = if (case.path == Routes.HELPERS_ACTIVITY) server.lists.activity else server.lists.alerts
            assertEquals<Any>(PagedListState(newest.take(2), hasMore = true), list.state.value)
            server.lists.activity = activity
            server.lists.alerts = alerts
        }

    @Test
    fun `AC-40 a double tap gets one page and nothing is left out or twice when requests meet`() =
        forEachList { case, list ->
            list.open()
            server.lists.asked.clear()
            whileSlow({ list.more() }, { list.more() })
            assertEquals<Any>(PagedListState(case.all.take(4), hasMore = true), list.state.value)
            assertEquals(1, askedBefore().size, "${askedBefore()}")

            val orders =
                listOf<Pair<suspend () -> Unit, suspend () -> Unit>>(
                    suspend { list.open() } to suspend { list.more() },
                    suspend { list.more() } to suspend { list.open() },
                )
            orders.forEach { (first, second) ->
                list.open()
                whileSlow(first, second)
                val entries =
                    list.state.value.entries
                        .orEmpty()
                assertEquals(case.all.take(entries.size), entries)
                assertEquals(entries.size < case.all.size, list.state.value.hasMore)
            }
        }

    @Test
    fun `AC-40 AC-45 a list goes with the session and what comes too late is not shown to the next one`() =
        forEachList { case, list ->
            list.open()
            session.signOut()
            test.runCurrent()
            assertEquals<Any>(nothing, list.state.value)

            server.account = KIM
            session.redeem(LINK_TOKEN)
            whileSlow({ list.open() }, { session.signOut() })
            assertEquals<Any>(nothing, list.state.value)

            session.redeem(LINK_TOKEN)
            list.open()
            assertEquals<Any>(PagedListState(case.all.take(2), hasMore = true), list.state.value)
            server.unauthorized = true
            list.more()
            test.runCurrent()
            assertEquals<Any>(nothing, list.state.value)

            server.unauthorized = false
            session.redeem(LINK_TOKEN)
            test.runCurrent()
        }

    @Test
    fun `AC-45 no list is asked for in the name of another account that signs in at that moment`() =
        forEachList { case, list ->
            listOf<Pair<Boolean, suspend () -> Unit>>(false to { list.open() }, true to { list.more() })
                .forEach { (isOpened, ask) ->
                    server.account = KIM
                    session.redeem(LINK_TOKEN)
                    test.runCurrent()
                    if (isOpened) list.open()
                    server.lists.asked.clear()
                    signInBeforeTokenIsRead(ALEX)

                    ask()
                    test.runCurrent()

                    assertEquals(SessionState.SIGNED_IN, session.state.value)
                    val tokens = server.lists.asked.map { it.token }
                    assertFalse(tokenOf(ALEX) in tokens, "${case.path}: $tokens")
                    assertEquals<Any>(nothing, list.state.value)
                }
        }
}
