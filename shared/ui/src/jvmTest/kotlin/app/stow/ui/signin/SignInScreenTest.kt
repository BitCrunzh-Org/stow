package app.stow.ui.signin

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.saveable.SaveableStateRegistry
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runComposeUiTest
import app.stow.ui.resources.Res
import app.stow.ui.resources.sign_in_check_mail
import app.stow.ui.resources.sign_in_link_expired
import app.stow.ui.shownText
import app.stow.ui.text.plainWords
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * T-19 sign-in screens (AC-5, AC-6) as Compose UI tests on the JVM target
 * (plan 003 "Test strategy": CI only).
 *
 * API (names chosen by these tests), package `app.stow.ui.signin`:
 * - `@Composable fun SignInScreen(state: SignInState, onSendLink: (String) -> Unit, onHaveLink: () -> Unit,
 *    onPaste: (String) -> Unit, onNickname: (String) -> Unit, onNewLink: () -> Unit)`, stateless apart
 *   from what is typed in its fields
 * - `object SignInTags` with `EMAIL_FIELD`, `SEND_LINK`, `HAVE_LINK`, `CHECK_MAIL_TEXT`, `PASTE_FIELD`,
 *   `PASTE_SEND`, `NICKNAME_FIELD`, `NICKNAME_SEND`, `LINK_EXPIRED_TEXT`, `NEW_LINK`, `PROBLEM`
 * - in `app.stow.ui.text`: `fun SignInProblem.plainWords(): StringResource`
 * - Danish strings `sign_in_check_mail` and `sign_in_link_expired` in `values/strings.xml`
 */
@OptIn(ExperimentalTestApi::class)
class SignInScreenTest {
    private val sentLinks = mutableListOf<String>()
    private val pasted = mutableListOf<String>()
    private val nicknames = mutableListOf<String>()
    private var haveLink = 0
    private var newLinks = 0

    private fun text(resource: StringResource): String = runBlocking { getString(resource) }

    private fun ComposeUiTest.show(state: SignInState) =
        setContent {
            SignInScreen(
                state = state,
                onSendLink = { sentLinks += it },
                onHaveLink = { haveLink++ },
                onPaste = { pasted += it },
                onNickname = { nicknames += it },
                onNewLink = { newLinks++ },
            )
        }

    private fun ComposeUiTest.assertLabelled(tag: String) {
        assertTrue(onNodeWithTag(tag).shownText().isNotBlank(), "$tag has no label")
    }

    @Test
    fun `AC-5 every sign-in problem has its own plain sentence`() {
        val words = SignInProblem.entries.associateWith { text(it.plainWords()) }

        words.forEach { (problem, sentence) -> assertTrue(sentence.isNotBlank(), "$problem has no words") }
        assertEquals(words.size, words.values.toSet().size, "two problems share the same words: $words")
    }

    @Test
    fun `AC-5 the email step sends the typed address`() =
        runComposeUiTest {
            show(SignInState())

            onNodeWithTag(SignInTags.EMAIL_FIELD).performTextInput("kim@example.org")
            onNodeWithTag(SignInTags.SEND_LINK).performClick()

            assertEquals(listOf("kim@example.org"), sentLinks)
        }

    @Test
    fun `AC-5 the email step has a labelled send button and a way to paste a link`() =
        runComposeUiTest {
            show(SignInState())

            assertLabelled(SignInTags.SEND_LINK)
            assertLabelled(SignInTags.HAVE_LINK)
            onNodeWithTag(SignInTags.HAVE_LINK).performClick()
            assertEquals(1, haveLink)
        }

    @Test
    fun `AC-5 wrong address, too many tries and try later each show their sentence`() {
        listOf(
            SignInProblem.INVALID_ADDRESS,
            SignInProblem.TOO_MANY_TRIES,
            SignInProblem.TRY_LATER,
        ).forEach { problem ->
            runComposeUiTest {
                show(SignInState(step = SignInStep.EMAIL, problem = problem))

                assertEquals(text(problem.plainWords()), onNodeWithTag(SignInTags.PROBLEM).shownText())
            }
        }
    }

    @Test
    fun `AC-5 the check-mail step shows the one fixed check-mail text`() =
        runComposeUiTest {
            show(SignInState(step = SignInStep.CHECK_MAIL))

            assertEquals(text(Res.string.sign_in_check_mail), onNodeWithTag(SignInTags.CHECK_MAIL_TEXT).shownText())
            onNodeWithText("@", substring = true).assertDoesNotExist()
        }

    @Test
    fun `AC-6 the check-mail step sends the pasted link`() =
        runComposeUiTest {
            show(SignInState(step = SignInStep.CHECK_MAIL))

            assertLabelled(SignInTags.PASTE_SEND)
            onNodeWithTag(SignInTags.PASTE_FIELD).performTextInput("https://stow.example.org/sign-in?token=abc")
            onNodeWithTag(SignInTags.PASTE_SEND).performClick()

            assertEquals(listOf("https://stow.example.org/sign-in?token=abc"), pasted)
        }

    @Test
    fun `AC-6 pasted text that is not a link shows the not-a-link sentence`() =
        runComposeUiTest {
            show(SignInState(step = SignInStep.CHECK_MAIL, problem = SignInProblem.NOT_A_LINK))

            assertEquals(text(SignInProblem.NOT_A_LINK.plainWords()), onNodeWithTag(SignInTags.PROBLEM).shownText())
        }

    @Test
    fun `AC-6 the nickname step sends the typed nickname`() =
        runComposeUiTest {
            show(SignInState(step = SignInStep.NICKNAME))

            assertLabelled(SignInTags.NICKNAME_SEND)
            onNodeWithTag(SignInTags.NICKNAME_FIELD).performTextInput("Kim")
            onNodeWithTag(SignInTags.NICKNAME_SEND).performClick()

            assertEquals(listOf("Kim"), nicknames)
        }

    @Test
    fun `AC-6 an invalid nickname shows its sentence on the nickname step`() =
        runComposeUiTest {
            show(SignInState(step = SignInStep.NICKNAME, problem = SignInProblem.INVALID_NICKNAME))

            assertEquals(
                text(SignInProblem.INVALID_NICKNAME.plainWords()),
                onNodeWithTag(SignInTags.PROBLEM).shownText(),
            )
            onNodeWithTag(SignInTags.NICKNAME_FIELD).assertExists()
        }

    @Test
    fun `AC-6 an expired link says so and offers a new one`() =
        runComposeUiTest {
            show(SignInState(step = SignInStep.LINK_EXPIRED))

            assertEquals(text(Res.string.sign_in_link_expired), onNodeWithTag(SignInTags.LINK_EXPIRED_TEXT).shownText())
            assertLabelled(SignInTags.NEW_LINK)
            onNodeWithTag(SignInTags.NEW_LINK).performClick()

            assertEquals(1, newLinks)
        }

    // Carry-over from the PR 111 review: the pasted text holds a sign-in token, so it must not land in the
    // phone's saved instance state (AC-6; kept out of backups like the session token, AC-8 and AC-44).

    /**
     * Saves the screen's saveable state, takes the screen away and brings it back from that state, as
     * Android does after the app was stopped in the background (`StateRestorationTester` is not available
     * on the JVM target).
     */
    private fun ComposeUiTest.restoreAfterTyping(
        content: @Composable () -> Unit,
        typing: ComposeUiTest.() -> Unit,
    ) {
        var registry by mutableStateOf(SaveableStateRegistry(null) { true })
        var shown by mutableStateOf(true)
        setContent { if (shown) CompositionLocalProvider(LocalSaveableStateRegistry provides registry, content) }
        typing()
        val saved = registry.performSave()
        shown = false
        waitForIdle()
        registry = SaveableStateRegistry(saved) { true }
        shown = true
        waitForIdle()
    }

    private fun ComposeUiTest.typedIn(tag: String): String =
        onNodeWithTag(tag)
            .fetchSemanticsNode()
            .config
            .getOrNull(SemanticsProperties.EditableText)
            ?.text
            .orEmpty()

    @Test
    fun `AC-6 a pasted sign-in link is not kept in saved state when the screen is restored`() =
        runComposeUiTest {
            val link = "https://stow.example/sign-in?token=AbCdEf123"
            restoreAfterTyping({ SignInScreen(SignInState(step = SignInStep.CHECK_MAIL), {}, {}, {}, {}, {}) }) {
                onNodeWithTag(SignInTags.PASTE_FIELD).performTextInput(link)
                assertEquals(link, typedIn(SignInTags.PASTE_FIELD))
            }

            assertEquals("", typedIn(SignInTags.PASTE_FIELD))
        }

    @Test
    fun `AC-5 a typed email address comes back when the screen is restored`() =
        runComposeUiTest {
            restoreAfterTyping({ SignInScreen(SignInState(), {}, {}, {}, {}, {}) }) {
                onNodeWithTag(SignInTags.EMAIL_FIELD).performTextInput("kim@example.org")
            }

            assertEquals("kim@example.org", typedIn(SignInTags.EMAIL_FIELD))
        }
}
