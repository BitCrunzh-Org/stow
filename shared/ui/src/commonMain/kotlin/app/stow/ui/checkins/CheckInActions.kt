package app.stow.ui.checkins

import app.stow.domain.CheckInAnswer

/** What the check-in cards report (spec 004 AC-17 … AC-20); [CheckInFlow] does the work. */
interface CheckInActions {
    fun answer(
        card: CheckInCard,
        answer: CheckInAnswer,
    )

    fun dismiss(card: CheckInCard)

    fun addFollowUp()

    fun closeFollowUp()

    fun confirmLetGo()

    fun cancelLetGo()
}
