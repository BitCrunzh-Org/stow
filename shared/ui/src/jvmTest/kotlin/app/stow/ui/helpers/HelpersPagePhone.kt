package app.stow.ui.helpers

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.saveable.SaveableStateRegistry
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipboardManager
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.stow.api.ResultResponse
import app.stow.api.Routes
import app.stow.api.StowJson
import app.stow.api.helper.AskFirstRequest
import app.stow.api.helper.ConnectedHelperDto
import app.stow.api.helper.HelpersResponse
import app.stow.api.helper.InvitationResponse
import app.stow.api.helper.InviteHelperRequest
import app.stow.api.helper.OpenInvitationDto
import app.stow.api.helper.PauseRequest
import app.stow.api.helper.PermissionRequestDto
import app.stow.api.helper.PermissionsRequest
import app.stow.api.helper.SettleRequest
import app.stow.api.helper.SetupRequest
import app.stow.client.auth.TokenStore
import app.stow.client.store.DriverFactory
import app.stow.client.sync.SyncEngine
import app.stow.domain.helper.Permission
import app.stow.domain.helper.PermissionPreset
import app.stow.ui.SettingsRoot
import app.stow.ui.StowApp
import app.stow.ui.di.stowModules
import app.stow.ui.helper.choose
import app.stow.ui.helper.isShown
import app.stow.ui.helper.says
import app.stow.ui.settings.SettingsPage
import app.stow.ui.settings.SettingsTags
import app.stow.ui.settings.page
import app.stow.ui.theme.StowTheme
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import org.koin.compose.KoinIsolatedContext
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.time.Clock
import kotlin.time.Instant

internal val SUPPORT = PermissionPreset.SUPPORT.permissions
internal val CO_PLANNER = PermissionPreset.CO_PLANNER.permissions
internal val NOBODY = HelpersResponse(invitation = null, helper = null)

/** Bo helps Kim, or waits for an answer; [asks] is what an open request, number 5, would like. */
internal fun bo(
    permissions: Set<Permission> = SUPPORT,
    waiting: Boolean = false,
    asks: Set<Permission>? = null,
): HelpersResponse {
    val request = asks?.let { PermissionRequestDto(5, it.sorted()) }
    return NOBODY.copy(helper = ConnectedHelperDto("Bo", waiting, permissions.sorted(), request))
}

internal fun HelpersPageServer.offered() = overview.invitation?.permissions?.toSet()

/** Whether the part tagged [tag] shows, also when it is read as one with what is around it. */
@OptIn(ExperimentalTestApi::class)
internal fun ComposeUiTest.hasPart(tag: String): Boolean {
    val parts = onAllNodesWithTag(tag, useUnmergedTree = true)
    return parts.fetchSemanticsNodes().isNotEmpty()
}

/** What the part tagged [tag] says, also when it is read as one with what is around it. */
@OptIn(ExperimentalTestApi::class)
internal fun ComposeUiTest.partSays(tag: String): String {
    val part = onNodeWithTag(tag, useUnmergedTree = true)
    return part.fetchSemanticsNode().says().trim()
}

/** Kim's server. It keeps what it is told, as the real one does; `HelpersTest` tests the harder cases. */
internal class HelpersPageServer {
    @Volatile var overview = NOBODY

    /** Nothing under `/api/helpers` gets a useful answer or is carried out. */
    @Volatile var failing = false

    /** How many requests under `/api/helpers` have come. */
    @Volatile var asked = 0

    /** `GET /api/me` gets no useful answer. */
    @Volatile var accountFails = false

    /** Every request, as `GET /api/helpers`. */
    val requests = CopyOnWriteArrayList<String>()

    @Volatile private var invitations = 0

    val proposals = PageProposals()
    val lists = PageLists()
    val preview = PagePreview()

    val engine =
        MockEngine { request ->
            val path = request.url.encodedPath
            requests += "${request.method.value} $path"
            if (path.startsWith(Routes.HELPERS)) asked++
            val (status, json) =
                when {
                    path == Routes.CHANGES -> proposals.changes()
                    path == Routes.ME && accountFails -> HttpStatusCode.ServiceUnavailable to ""
                    !path.startsWith(Routes.HELPERS) -> HttpStatusCode.OK to ME
                    failing -> HttpStatusCode.ServiceUnavailable to ""
                    request.url.parameters.contains("ended") -> confirm(request.url.parameters["ended"])
                    path == Routes.HELPERS_ACTIVITY || path == Routes.HELPERS_ALERTS -> lists.answer(request)
                    path.startsWith(Routes.HELPERS_PROPOSALS) -> proposals.answer(path, request.body.toByteArray())
                    else -> answer(request.method, path, request.body.toByteArray().decodeToString())
                }
            respond(json, status, headersOf(HttpHeaders.ContentType, "application/json"))
        }

    private fun answer(
        method: HttpMethod,
        path: String,
        body: String,
    ): Pair<HttpStatusCode, String> =
        when (method to path) {
            HttpMethod.Get to Routes.HELPERS -> now()
            HttpMethod.Get to Routes.HELPERS_PREVIEW -> preview.answer(overview.helper)
            HttpMethod.Post to Routes.HELPERS_INVITATION -> invite(StowJson.decodeFromString(body))
            HttpMethod.Delete to Routes.HELPERS_INVITATION -> cancel()
            HttpMethod.Patch to Routes.HELPERS_CONNECTION -> change(StowJson.decodeFromString(body))
            HttpMethod.Delete to Routes.HELPERS_CONNECTION -> remove()
            HttpMethod.Post to Routes.HELPERS_SETUP -> setup(StowJson.decodeFromString(body))
            HttpMethod.Post to Routes.HELPERS_PAUSE -> pause(StowJson.decodeFromString(body))
            HttpMethod.Post to Routes.HELPERS_ASK_FIRST -> askFirst(StowJson.decodeFromString(body))
            else -> settle(path, StowJson.decodeFromString(body))
        }

    private fun now() = HttpStatusCode.OK to StowJson.encodeToString(overview)

    private fun invite(request: InviteHelperRequest): Pair<HttpStatusCode, String> {
        val offered = checkNotNull(request.permissions).sorted()
        overview = overview.copy(invitation = OpenInvitationDto(offered, END))
        val made = InvitationResponse(linkOf(++invitations), codeOf(invitations), END)
        return HttpStatusCode.OK to StowJson.encodeToString(made)
    }

    private fun cancel(): Pair<HttpStatusCode, String> {
        overview = overview.copy(invitation = null)
        return HttpStatusCode.NoContent to ""
    }

    private fun change(request: PermissionsRequest): Pair<HttpStatusCode, String> {
        overview = overview.copy(helper = overview.helper?.copy(permissions = request.permissions.sorted()))
        return now()
    }

    private fun setup(request: SetupRequest): Pair<HttpStatusCode, String> {
        overview = overview.copy(helper = overview.helper?.copy(setupUntil = END.takeIf { request.active }))
        return now()
    }

    private fun pause(request: PauseRequest): Pair<HttpStatusCode, String> {
        overview = overview.copy(helper = overview.helper?.copy(pausedUntil = request.until))
        return now()
    }

    private fun askFirst(request: AskFirstRequest): Pair<HttpStatusCode, String> {
        overview = overview.copy(helper = overview.helper?.copy(askFirst = request.active))
        return now()
    }

    private fun remove(): Pair<HttpStatusCode, String> {
        overview = overview.copy(helper = null)
        return HttpStatusCode.NoContent to ""
    }

    private fun confirm(noteId: String?): Pair<HttpStatusCode, String> {
        overview = overview.copy(ended = overview.ended.filter { "${it.id}" != noteId })
        return HttpStatusCode.NoContent to ""
    }

    private fun settle(
        path: String,
        request: SettleRequest,
    ): Pair<HttpStatusCode, String> {
        val helper = overview.helper?.takeIf { path == "${Routes.HELPERS}/requests/${it.request?.id}" }
        if (helper == null) return HttpStatusCode.NotFound to """{"result":"${ResultResponse.NOT_FOUND}"}"""
        val permissions = request.permissions?.sorted() ?: helper.permissions
        overview = overview.copy(helper = helper.copy(waiting = false, permissions = permissions, request = null))
        return now()
    }

    companion object {
        private const val ME = """{"email":"kim@example.org","nickname":"Kim"}"""

        /** 14:05 in Copenhagen. */
        val END: Instant = Instant.parse("2026-12-16T13:05:00Z")

        fun linkOf(number: Int) = "https://stow.example.org/helper#invitation=ToKeN-$number"

        fun codeOf(number: Int) = "04821$number"
    }
}

/** Kim's phone as an app shell puts it together, with the settings open on Helpers. A new one is a restart. */
@OptIn(ExperimentalTestApi::class)
internal class HelpersPagePhone(
    val ui: ComposeUiTest,
    val server: HelpersPageServer,
) {
    /** What the share sheet was given. */
    val shared = mutableListOf<String>()
    val copied = mutableListOf<String>()

    private val tokens =
        object : TokenStore {
            override suspend fun get() = "session"

            override suspend fun set(token: String) = Unit

            override suspend fun clear() = Unit
        }

    private val platform =
        module {
            single { DriverFactory() }
            single<TokenStore> { tokens }
            single<HttpClientEngine> { server.engine }
            single<Clock> { AFTER_MIDNIGHT }
            single<TextSharer> { TextSharer { shared += it } }
        }
    private val koin = koinApplication { modules(stowModules("https://stow.example.org", platform)) }
    private val saved = SaveableStateRegistry(emptyMap()) { true }

    private val screen =
        object : LifecycleOwner {
            override val lifecycle = LifecycleRegistry.createUnsafe(this)
        }

    @Suppress("DEPRECATION")
    private val clipboard =
        object : ClipboardManager {
            override fun getText(): AnnotatedString? = null

            override fun setText(annotatedString: AnnotatedString) {
                copied += annotatedString.text
            }
        }

    /** On a small phone when it [isSmall], else in a window as wide as a tablet. */
    fun open(isSmall: Boolean = false) {
        val size = if (isSmall) Modifier.requiredSize(WIDTH.dp, HEIGHT.dp) else Modifier
        show { Box(size) { SettingsRoot(koin.koin.get<SyncEngine>(), onClose = {}) } }
        ui.choose(SettingsTags.page(SettingsPage.HELPERS))
    }

    /** The whole app instead, signed in, on a small phone. */
    fun openApp() = show { Box(Modifier.requiredSize(WIDTH.dp, HEIGHT.dp)) { StowApp() } }

    /** The app comes to the front again, or its time to sync has come. */
    fun sync() = koin.koin.get<SyncEngine>().onForeground()

    @Suppress("DEPRECATION")
    private fun show(content: @Composable () -> Unit) {
        screen.lifecycle.currentState = Lifecycle.State.RESUMED
        ui.setContent {
            CompositionLocalProvider(
                LocalLifecycleOwner provides screen,
                LocalSaveableStateRegistry provides saved,
                LocalClipboardManager provides clipboard,
            ) {
                KoinIsolatedContext(koin) {
                    StowTheme { content() }
                }
            }
        }
    }

    /** The user leaves the app and comes back to it, by when the server has [overview]. */
    fun comeBackTo(overview: HelpersResponse = server.overview) {
        ui.runOnIdle { screen.lifecycle.currentState = Lifecycle.State.CREATED }
        server.overview = overview
        ui.runOnIdle { screen.lifecycle.currentState = Lifecycle.State.RESUMED }
    }

    /** All that Android would keep of the page when it closes the app, and all test tags. */
    fun savedAndTags(): String {
        val tagged = SemanticsMatcher.keyIsDefined(SemanticsProperties.TestTag)
        val nodes = ui.onAllNodes(tagged, useUnmergedTree = true).fetchSemanticsNodes()
        // A copy, as the map itself does not print what it holds.
        val kept = ui.runOnIdle { saved.performSave() }.toMap()
        check(kept.isNotEmpty()) { "the settings keep at least their page" }
        return "$kept ${nodes.map { it.config[SemanticsProperties.TestTag] }}"
    }

    fun await(tag: String) = awaitThat(tag) { ui.isShown(tag) }

    fun awaitGone(tag: String) = awaitThat("no $tag") { !ui.isShown(tag) }

    fun awaitThat(
        what: String,
        isSo: () -> Boolean,
    ) = ui.waitUntil(what, TIMEOUT) { isSo() }

    fun close() = koin.close()

    private companion object {
        const val TIMEOUT = 10_000L
        const val WIDTH = 360
        const val HEIGHT = 720

        /** Monday 14 December, 00:30 in Copenhagen; still the 13th in UTC. */
        val AFTER_MIDNIGHT =
            object : Clock {
                override fun now() = Instant.parse("2026-12-13T23:30:00Z")
            }
    }
}
