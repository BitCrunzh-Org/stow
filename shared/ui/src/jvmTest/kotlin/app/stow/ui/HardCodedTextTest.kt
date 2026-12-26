package app.stow.ui

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * T-16 text in resources (AC-42, AC-43): user-facing text lives in Compose
 * resources, Danish first, so `values/strings.xml` (the default language) is
 * the Danish file, and no screen in `shared/ui`'s main source sets passes a
 * string literal as shown text or as a screen reader label.
 *
 * A static check like slice 001's purity test: it reads every `.kt` file under
 * `shared/ui/src/<set>Main/`, drops comments, and looks for `Text("…")`,
 * `BasicText("…")`, `text = "…"` and `contentDescription = "…"`. The scanner
 * is tested on samples too, so a broken scanner cannot pass silently.
 *
 * T-29 (AC-42) widens the check to every screen: the Android shell's main sources too (`apps/android/src/main`,
 * read by path, so it runs without an Android SDK), and more places a shown string can hide: `title`,
 * `placeholder`, `stateDescription`, `onClickLabel`/`onLongClickLabel`, a screen reader custom action's label
 * (`CustomAccessibilityAction("…")`), `AnnotatedString("…")` and `append("…")` in `buildAnnotatedString`. The
 * Android manifest's labels point to string resources.
 */
class HardCodedTextTest {
    private val rules =
        listOf(
            Regex("""\b(Text|BasicText)\s*\(\s*"[^"]"""),
            Regex("""\b(text|contentDescription|label)\s*=\s*"[^"]"""),
            Regex("""\b(title|placeholder|stateDescription|onClickLabel|onLongClickLabel)\s*=\s*"[^"]"""),
            Regex("""\b(CustomAccessibilityAction|AnnotatedString)\s*\(\s*"[^"]"""),
            Regex("""\bappend\s*\(\s*"[^"\s]{2,}"""),
        )

    private fun repoRoot(): File {
        val start = File(System.getProperty("user.dir")).absoluteFile
        return generateSequence(start) { it.parentFile }
            .firstOrNull { File(it, "settings.gradle.kts").isFile && File(it, "shared/ui").isDirectory }
            ?: error("No repository root with settings.gradle.kts above $start")
    }

    private fun moduleDir(): File = File(repoRoot(), "shared/ui")

    private val androidApp by lazy { File(repoRoot(), "apps/android") }

    private fun withoutComments(source: String): String =
        source
            .replace(Regex("""/\*.*?\*/""", RegexOption.DOT_MATCHES_ALL), "")
            .replace(Regex("""//[^\n]*"""), "")

    private fun findings(source: String): List<String> {
        val code = withoutComments(source)
        return rules.flatMap { rule -> rule.findAll(code).map { it.value }.toList() }
    }

    private fun mainSources(): List<File> =
        File(moduleDir(), "src")
            .listFiles { dir -> dir.isDirectory && dir.name.endsWith("Main") }
            .orEmpty()
            .flatMap { set -> set.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList() }

    @Test
    fun `AC-42 the scanner finds hard-coded text in samples`() {
        assertEquals(1, findings("""Text("Næste")""").size)
        assertEquals(1, findings("""BasicText( "I dag" )""").size)
        assertEquals(1, findings("""Text(text = "Uge")""").size)
        assertEquals(1, findings("""Icon(icon, contentDescription = "Tilføj")""").size)
        assertEquals(0, findings("""Text(stringResource(Res.string.next))""").size)
        assertEquals(0, findings("""Modifier.testTag("bottom-bar")""").size)
        assertEquals(0, findings("""// Text("in a comment")""").size)
    }

    @Test
    fun `AC-42 the Danish strings are the default resources of the ui module`() {
        val strings = File(moduleDir(), "src/commonMain/composeResources/values/strings.xml")
        assertTrue(strings.isFile, "missing $strings")
        assertTrue("<string " in strings.readText(), "$strings holds no strings")
    }

    @Test
    fun `AC-42 no screen holds a hard-coded user-facing string`() {
        val sources = mainSources()
        assertTrue(sources.isNotEmpty(), "shared/ui has no main sources to check")
        val found =
            sources.flatMap { file -> findings(file.readText()).map { "${file.relativeTo(moduleDir())}: $it" } }
        assertTrue(found.isEmpty(), "hard-coded user-facing text, move it to strings.xml:\n" + found.joinToString("\n"))
    }

    @Test
    fun `AC-42 the scanner finds text in titles placeholders and screen reader actions`() {
        assertEquals(1, findings("""TopAppBar(title = "Indstillinger")""").size)
        assertEquals(1, findings("""OutlinedTextField(value, onChange, placeholder = "Fx opvask")""").size)
        assertEquals(1, findings("""Modifier.semantics { stateDescription = "Valgt" }""").size)
        assertEquals(1, findings("""Modifier.clickable(onClickLabel = "Åbn") { }""").size)
        assertEquals(1, findings("""CustomAccessibilityAction("Udsæt") { true }""").size)
        assertEquals(1, findings("""CustomAccessibilityAction(label = "Flyt") { true }""").size)
        assertEquals(1, findings("""AnnotatedString("Færdig")""").size)
        assertEquals(1, findings("""buildAnnotatedString { append("Næste: ") }""").size)
        assertEquals(0, findings("""buildAnnotatedString { append(" ") }""").size)
        assertEquals(0, findings("""CustomAccessibilityAction(postponeLabel) { true }""").size)
        assertEquals(0, findings("""TopAppBar(title = { Text(stringResource(Res.string.settings)) })""").size)
    }

    @Test
    fun `AC-42 no screen in the Android shell holds a hard-coded user-facing string`() {
        val main = File(androidApp, "src/main")
        assertTrue(main.isDirectory, "missing $main")
        val sources = main.walkTopDown().filter { it.isFile && it.extension in setOf("kt", "java") }.toList()
        assertTrue(sources.isNotEmpty(), "apps/android has no main sources to check")

        val found = sources.flatMap { file -> findings(file.readText()).map { "${file.relativeTo(repoRoot())}: $it" } }

        assertTrue(found.isEmpty(), "hard-coded user-facing text in the Android shell:\n" + found.joinToString("\n"))
    }

    @Test
    fun `AC-42 the Android manifest takes its labels from string resources`() {
        val manifests =
            File(androidApp, "src")
                .listFiles()
                .orEmpty()
                .map { File(it, "AndroidManifest.xml") }
                .filter { it.isFile }
        assertTrue(manifests.isNotEmpty(), "apps/android has no manifest")
        val label = Regex("""android:(label|description)\s*=\s*"([^"]*)"""")

        val found =
            manifests.flatMap { manifest ->
                label
                    .findAll(manifest.readText())
                    .filterNot { it.groupValues[2].startsWith("@string/") }
                    .map { "${manifest.relativeTo(repoRoot())}: ${it.value}" }
                    .toList()
            }

        assertTrue(found.isEmpty(), "manifest labels written in the manifest:\n" + found.joinToString("\n"))
    }

    // ---- Slice 004 (spec 004 AC-23) -------------------------------------------
    //
    // T-16: the scans above already read every main source of shared/ui (the Reminders and Follow-up pages,
    // the check-in cards, the task form's reminder fields, NotificationText) and of apps/android (the
    // reminders package), and every manifest. New here: the places Android itself shows words (notification
    // channels, notification buttons, the permission dialog) are checked for literals too, every Android string
    // resource the code names exists in the Android strings file, and the slice 004 words hold no blame.

    private val androidMain by lazy { File(androidApp, "src/main") }

    private fun androidSources(): List<File> =
        androidMain.walkTopDown().filter { it.isFile && it.extension in setOf("kt", "java") }.toList()

    /** Android APIs that put a string on screen outside Compose: notifications, channels, dialogs, toasts. */
    private val androidRules =
        listOf(
            Regex("""\b(setContentTitle|setContentText|setSubText|setTicker|setTitle|setMessage)\s*\(\s*"[^"]"""),
            Regex("""\b(setPositiveButton|setNegativeButton|setNeutralButton|setDescription|setName)\s*\(\s*"[^"]"""),
            Regex("""\b(addAction|Action\.Builder|NotificationChannel(Group)?)\s*\([^"\n]*,\s*"[^"]"""),
            Regex("""\bToast\s*\.\s*makeText\s*\([^,\n]*,\s*"[^"]"""),
            Regex("""\b(BigTextStyle|InboxStyle)\s*\([^)]*\)\s*\.\s*\w+\s*\(\s*"[^"]"""),
        )

    private fun androidFindings(source: String): List<String> {
        val code = withoutComments(source)
        return androidRules.flatMap { rule -> rule.findAll(code).map { it.value }.toList() }
    }

    @Test
    fun `AC-23 the text scans read the Android reminders package`() {
        val reminders = File(androidMain, "kotlin/app/stow/android/reminders")
        assertTrue(reminders.isDirectory, "missing $reminders")

        val read = androidSources()

        assertTrue(read.any { it.parentFile == reminders }, "the Android text scan reads nothing in $reminders")
    }

    @Test
    fun `AC-23 the Android scanner finds hard-coded notification channel button and dialog text in samples`() {
        listOf(
            """Notification.Builder(context, id).setContentTitle("Tid til en opgave")""",
            """builder.setContentText("Husk medicin")""",
            """NotificationChannel(spec.id, "Påmindelser", importance)""",
            """builder.addAction(Notification.Action.Builder(null as Icon?, "Udsæt", intent).build())""",
            """AlertDialog.Builder(activity).setTitle("Påmindelser")""",
            """.setMessage("Stow kan minde dig om dine opgaver")""",
            """.setPositiveButton("Fortsæt") { _, _ -> }""",
            """channel.setDescription("Fast daglig omsorg")""",
            """Toast.makeText(context, "Gemt", Toast.LENGTH_SHORT)""",
        ).forEach { sample -> assertEquals(1, androidFindings(sample).size, "should find one in: $sample") }

        listOf(
            """.setContentTitle(reminder.text)""",
            """NotificationChannel(spec.id, name, importance)""",
            """builder.addAction(Notification.Action.Builder(null as Icon?, label, intent).build())""",
            """.setPositiveButton(R.string.permission_continue) { _, _ -> request(ask) }""",
            """.setTitle(title)""",
            """Notification.Builder(context, reminder.channelId)""",
            """// setContentTitle("in a comment")""",
        ).forEach { sample -> assertEquals(emptyList(), androidFindings(sample), "should find nothing in: $sample") }
    }

    @Test
    fun `AC-23 the Android shell writes no notification channel button or dialog text in code`() {
        val sources = androidSources()
        assertTrue(sources.isNotEmpty(), "apps/android has no main sources to check")

        val found =
            sources.flatMap { file -> androidFindings(file.readText()).map { "${file.relativeTo(repoRoot())}: $it" } }

        assertTrue(
            found.isEmpty(),
            "words Android shows written in code; move them to apps/android/src/main/res/values/strings.xml:\n" +
                found.joinToString("\n"),
        )
    }

    private val androidStrings by lazy { File(androidMain, "res/values/strings.xml") }

    private fun stringsIn(file: File): Map<String, String> =
        Regex("""<string\s+name="([^"]+)"[^>]*>([\s\S]*?)</string>""")
            .findAll(file.readText())
            .associate { it.groupValues[1] to it.groupValues[2].trim() }

    @Test
    fun `AC-23 every Android string resource the code names is in the Danish Android strings file`() {
        assertTrue(androidStrings.isFile, "missing $androidStrings")
        val defined = stringsIn(androidStrings)
        val reference = Regex("""(?<![\w.])R\s*\.\s*string\s*\.\s*(\w+)""")

        val used =
            androidSources().flatMap { file ->
                reference.findAll(withoutComments(file.readText())).map { file.name to it.groupValues[1] }.toList()
            }
        assertTrue(used.isNotEmpty(), "the Android shell names no string resource, so the check proves nothing")
        val missing = used.filter { (_, name) -> defined[name].isNullOrBlank() }

        assertTrue(
            missing.isEmpty(),
            "string resources named in code but missing or empty in $androidStrings: $missing",
        )
    }

    @Test
    fun `AC-23 the Android strings file holds the channel names button labels and permission explanations`() {
        val names = stringsIn(androidStrings).filterValues { it.isNotBlank() }.keys
        val reminderCode =
            File(androidMain, "kotlin/app/stow/android/reminders")
                .walkTopDown()
                .filter { it.isFile && it.extension == "kt" }
                .joinToString("\n") { withoutComments(it.readText()) }

        listOf("NotificationChannel(", "Action.Builder(", "AlertDialog").forEach { api ->
            assertTrue(api in reminderCode, "the reminders package should use $api")
        }
        val resourceUse = Regex("""R\.string\.(\w+)""").findAll(reminderCode).map { it.groupValues[1] }.toSet()
        assertTrue(resourceUse.size >= 3, "the reminders package names too few string resources: $resourceUse")
        assertTrue(resourceUse.all { it in names }, "missing from $androidStrings: ${resourceUse - names}")
    }

    // ---- Blame-free words --------------------------------------------------------

    /**
     * Words that blame or scold, in Danish (lower case). Plain help text such as "Prøv igen" or "lidt for sent"
     * about the phone is fine; what is caught is telling the user they forgot, failed, should have, or are
     * behind, and exclamation marks.
     */
    private val blameWords =
        listOf(
            "glemt",
            "glemte",
            "glemmer",
            "forsømt",
            "burde",
            "skulle have",
            "mislykke",
            "fejlede",
            "dårlig",
            "doven",
            "skuffe",
            "nåede ikke",
            "du har ikke",
            "du mangler",
            "bagud",
            "overskredet",
            "!",
        )

    private fun blameFindings(text: String): List<String> {
        val lower = text.lowercase()
        return blameWords.filter { it in lower }
    }

    /** The shared/ui keys slice 004 added: reminders, check-ins, notifications and their notices. */
    private val slice004Keys =
        Regex(
            "^(task_form_remind\\w*|task_form_own_reminder\\w*|settings_page_reminders|settings_page_follow_up|" +
                "settings_bundle\\w*|settings_gentle\\w*|settings_show_titles|settings_sound\\w*|" +
                "settings_anchored_focus|settings_open_task_reminders|settings_follow_up\\w*|settings_inexact\\w*|" +
                "notification_\\w+|checkin_\\w+|notice_postpone_reminder|notice_update_reminder_settings|" +
                "notice_answer_check_in\\w*)$",
        )

    @Test
    fun `AC-23 the blame scanner finds scolding words and leaves plain help alone`() {
        listOf(
            "Du har glemt din medicin",
            "Du burde have gjort det i går",
            "Du nåede ikke dine opgaver",
            "Tid til en opgave!",
        ).forEach { assertTrue(blameFindings(it).isNotEmpty(), "should be found: $it") }

        listOf(
            "Stow: tid til en opgave",
            "Prøv igen om lidt.",
            "Uden det kan de komme lidt for sent.",
            "Den her bliver ved med at glide. Behold, gør mindre eller lad gå?",
        ).forEach { assertEquals(emptyList(), blameFindings(it), "wrongly flagged: $it") }
    }

    @Test
    fun `AC-23 the slice 004 words in shared ui are blame-free`() {
        val strings = File(moduleDir(), "src/commonMain/composeResources/values/strings.xml")
        val text = strings.readText()
        val singles = stringsIn(strings).filterKeys { slice004Keys.matches(it) }
        val plurals =
            Regex("""<plurals\s+name="([^"]+)"[^>]*>([\s\S]*?)</plurals>""")
                .findAll(text)
                .filter { slice004Keys.matches(it.groupValues[1]) }
                .associate { it.groupValues[1] to it.groupValues[2] }
        val words = singles + plurals
        listOf("task_form_remind", "settings_page_reminders", "checkin_day_question").forEach {
            assertTrue(it in words, "the blame scan should read $it; read ${words.keys}")
        }

        val found = words.flatMap { (key, value) -> blameFindings(value).map { "$key: $it" } }

        assertTrue(found.isEmpty(), "words that blame the user, say it plainly instead:\n" + found.joinToString("\n"))
    }

    @Test
    fun `AC-41a the words about missed tasks are blame-free`() {
        val words =
            stringsIn(File(moduleDir(), "src/commonMain/composeResources/values/strings.xml"))
                .filterKeys { it.startsWith("settings_missed") || it.startsWith("settings_grace") }
        assertTrue(words.keys.any { it.startsWith("settings_missed") }, "no settings_missed words, only ${words.keys}")

        val found = words.flatMap { (key, value) -> blameFindings(value).map { "$key: $it" } }

        assertTrue(found.isEmpty(), "words that blame the user, say it plainly instead:\n" + found.joinToString("\n"))
    }

    @Test
    fun `AC-23 the Android words are blame-free`() {
        val words = stringsIn(androidStrings)
        assertTrue(words.isNotEmpty(), "$androidStrings holds no strings")

        val found = words.flatMap { (key, value) -> blameFindings(value).map { "$key: $it" } }

        assertTrue(found.isEmpty(), "words that blame the user, say it plainly instead:\n" + found.joinToString("\n"))
    }

    // ---- Slice 005 (spec 005 AC-43) -------------------------------------------
    //
    // T-26: the scans above already read the helper pages in shared/ui. New here: the web app's own sources, any
    // words in the helper code wherever they stand, all words of shared/ui and the web app for blame, and that no
    // helper text is left over.

    private val helperCode =
        listOf(
            "shared/ui/src/commonMain/kotlin/app/stow/ui/helper",
            "shared/ui/src/commonMain/kotlin/app/stow/ui/helpers",
            "shared/client/src/commonMain/kotlin/app/stow/client/helper",
            "shared/client/src/commonMain/kotlin/app/stow/client/helpers",
            "apps/helper-web/src/wasmJsMain/kotlin",
        )

    /** What the helper code holds that is never shown: JavaScript, names of lint rules and messages of `require`. */
    private val neverShown =
        listOf(
            Regex("""\bjs\(\s*(\"\"\"[\s\S]*?\"\"\"|"[^"\n]*")"""),
            Regex("""@(file:)?Suppress\([^)]*\)"""),
            Regex("""\b(require|check|requireNotNull|checkNotNull)\s*\([^\n]*\)\s*\{\s*"[^"\n]*""""),
        )

    /** Literals that read as words: two in a row, one with a capital letter first, or a Danish letter. */
    private fun wordsInCode(source: String): List<String> {
        val code = neverShown.fold(withoutComments(source)) { rest, rule -> rule.replace(rest, "") }
        val isWords = Regex("""\p{L}{2,} +\p{L}{2,}|^\p{Lu}\p{Ll}+\b|[æøåÆØÅ]""")
        val variable = Regex("""\$\{[^}]*\}|\$\w+""")
        return Regex(""""([^"\n]*)"""")
            .findAll(code)
            .map { it.groupValues[1] }
            .filter { isWords.containsMatchIn(variable.replace(it, "")) }
            .toList()
    }

    @Test
    fun `slice 005 AC-43 the scan for words in code finds them in samples`() {
        listOf(
            """val problem = "Prøv igen"""",
            """Label("Gem")""",
            """say("${'$'}title er ikke markeret")""",
        ).forEach { assertEquals(1, wordsInCode(it).size, "should find one in: $it") }
        listOf(
            """const val PAGE = "helper-page"""",
            """val key = "${'$'}{row.taskId} ${'$'}{row.repeatDate}"""",
            """private fun name(): String = js("Notification.permission")""",
            """require(actions.isNotEmpty()) { "Nothing to send" }""",
        ).forEach { assertEquals(emptyList(), wordsInCode(it), "should find nothing in: $it") }
    }

    @Test
    fun `slice 005 AC-43 the helper code and the web app hold no words of their own`() {
        val found =
            helperCode.flatMap { folder ->
                val files = File(repoRoot(), folder).walkTopDown().filter { it.extension == "kt" }.toList()
                assertTrue(files.isNotEmpty(), "no sources in $folder")
                files.flatMap { file ->
                    val code = file.readText()
                    (findings(code) + wordsInCode(code)).map { "${file.name}: $it" }
                }
            }

        assertEquals(emptyList(), found, "user-facing text in code, move it to strings.xml")
    }

    /** Every text in the strings file [path], also each form of a plural, by name. */
    private fun allTextsIn(path: String): Map<String, String> {
        val text = Regex("""<(string|plurals)\s+name="([^"]+)"[^>]*>([\s\S]*?)</\1>""")
        return text.findAll(File(repoRoot(), path).readText()).associate { it.groupValues[2] to it.groupValues[3] }
    }

    private val sharedTexts by lazy { allTextsIn("shared/ui/src/commonMain/composeResources/values/strings.xml") }

    @Test
    fun `slice 005 AC-43 no text of the app the web app or an email blames anyone`() {
        val page = File(repoRoot(), "apps/helper-web/src/wasmJsMain/resources/index.html").readText()
        val mails = File(repoRoot(), "server/src/main/resources/mail").listFiles().orEmpty()
        val texts =
            sharedTexts + allTextsIn("apps/helper-web/src/wasmJsMain/composeResources/values/strings.xml") +
                mails.associate { it.name to it.readText() } +
                ("index.html" to page.substringAfter("<body>").replace(Regex("""<!--[\s\S]*?-->|<[^>]*>"""), " "))
        listOf("helper_alert_not_done", "helpers_ask_first", "role_button", "helper-alert-body.txt").forEach {
            assertTrue(it in texts, "$it is not read")
        }

        // Says what the helper may see, and not what someone has left undone.
        val access = "du har ikke adgang"
        val found =
            texts.flatMap { (key, text) ->
                blameFindings(text.lowercase().replace(access, "")).map { "$key: $it" }
            }

        assertEquals(emptyList(), found, "words that blame someone, say what happened instead")
    }

    @Test
    fun `slice 005 AC-43 every text of the helper pages and the task form is used`() {
        val code = mainSources().flatMap { it.readLines() }.filterNot { "import " in it }.joinToString("\n")
        val used = Regex("""\b(?:string|plurals)\.(\w+)""").findAll(code).map { it.groupValues[1] }.toSet()
        val keys = sharedTexts.keys.filter { Regex("^(helpers?|task_form)_").containsMatchIn(it) }
        assertTrue(keys.size > 100, "only $keys")

        assertEquals(emptyList(), keys - used, "texts that no page shows")
    }
}
