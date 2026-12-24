package app.stow.ui.checkins

import app.stow.domain.CheckInAnswer

/** Test tags of the check-in cards (spec 004 AC-17 … AC-20). */
object CheckInTags {
    /** Around all the cards at the top of Today, also the helper's proposals (slice 005 AC-13). */
    const val AREA = "checkin-area"
    const val FOLLOW_UP = "checkin-follow-up"
    const val FOLLOW_UP_ADD = "checkin-follow-up-add"
    const val FOLLOW_UP_CLOSE = "checkin-follow-up-close"
    const val LET_GO_QUESTION = "checkin-let-go-question"
    const val LET_GO_YES = "checkin-let-go-yes"
    const val LET_GO_NO = "checkin-let-go-no"

    fun card(card: CheckInCard): String = "checkin-card-${key(card)}"

    fun answer(
        card: CheckInCard,
        answer: CheckInAnswer,
    ): String = "checkin-answer-${key(card)}-$answer"

    fun dismiss(card: CheckInCard): String = "checkin-dismiss-${key(card)}"

    private fun key(card: CheckInCard): String = with(card.question) { "$kind-${taskId.orEmpty()}-$date" }
}
