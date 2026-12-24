package app.stow.client.helper

/**
 * Finds out when the browser is to tell the helper that something may need them (slice 005 AC-37, AC-38). The server
 * says which alerts may be told of now, and this remembers, in memory only, which were told while the page is open.
 */
class HelperNews(
    private val session: HelperSession,
    private val plan: HelperPlanHolder,
) {
    /**
     * Calls [tell] with the nickname of the user once for each plan with alerts to tell of that are new, until it is
     * cancelled. The alerts in the first plan after a sign-in are in Attention, where the page opens, so none of them
     * is new. What was told is remembered for as long as the helper is signed in, also while there is no plan.
     */
    suspend fun follow(tell: suspend (nickname: String) -> Unit) {
        var signIn: PlanSignIn? = null
        val known = mutableSetOf<Long>()
        plan.state.collect { state ->
            val now = plan.signIn
            // The plan of the one before is still there for a moment when another helper signs in.
            val isCurrent = now != null && session.state.value == HelperState.SignedIn(now.account)
            if (state !is HelperPlanState.Shown || !isCurrent) return@collect
            if (now !== signIn) {
                signIn = now
                known.clear()
                known +=
                    state.plan.alerts
                        .orEmpty()
                        .map { it.id }
            }
            val isNews = known.addAll(state.plan.toTell)
            if (isNews) state.connection.nickname?.let { tell(it) }
        }
    }
}
