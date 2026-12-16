package app.stow.ui.settings

/** What the account page reports (AC-9, AC-10). */
interface AccountActions {
    /** Save [nickname] as the new nickname. */
    fun changeNickname(nickname: String)

    /** Sign out of this phone. */
    fun signOut()
}
