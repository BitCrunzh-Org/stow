package app.stow.ui.text

import app.stow.ui.resources.Res
import app.stow.ui.resources.day_friday
import app.stow.ui.resources.day_monday
import app.stow.ui.resources.day_saturday
import app.stow.ui.resources.day_sunday
import app.stow.ui.resources.day_thursday
import app.stow.ui.resources.day_tuesday
import app.stow.ui.resources.day_wednesday
import app.stow.ui.resources.setup_problem_end_not_after_start
import app.stow.ui.resources.setup_problem_no_days
import app.stow.ui.resources.sign_in_problem_invalid_address
import app.stow.ui.resources.sign_in_problem_invalid_nickname
import app.stow.ui.resources.sign_in_problem_not_a_link
import app.stow.ui.resources.sign_in_problem_too_many_tries
import app.stow.ui.resources.sign_in_problem_try_later
import app.stow.ui.setup.SetupProblem
import app.stow.ui.signin.SignInProblem
import kotlinx.datetime.DayOfWeek
import org.jetbrains.compose.resources.StringResource

/** A sign-in problem in one plain, blame-free sentence (AC-5, AC-6); none tells whether an account exists. */
fun SignInProblem.plainWords(): StringResource =
    when (this) {
        SignInProblem.INVALID_ADDRESS -> Res.string.sign_in_problem_invalid_address
        SignInProblem.TOO_MANY_TRIES -> Res.string.sign_in_problem_too_many_tries
        SignInProblem.TRY_LATER -> Res.string.sign_in_problem_try_later
        SignInProblem.NOT_A_LINK -> Res.string.sign_in_problem_not_a_link
        SignInProblem.INVALID_NICKNAME -> Res.string.sign_in_problem_invalid_nickname
    }

/** Why the school-or-work answer was not saved (AC-11). */
fun SetupProblem.plainWords(): StringResource =
    when (this) {
        SetupProblem.NO_DAYS -> Res.string.setup_problem_no_days
        SetupProblem.END_NOT_AFTER_START -> Res.string.setup_problem_end_not_after_start
    }

/** The weekday's full Danish name. */
fun DayOfWeek.dayName(): StringResource =
    when (this) {
        DayOfWeek.MONDAY -> Res.string.day_monday
        DayOfWeek.TUESDAY -> Res.string.day_tuesday
        DayOfWeek.WEDNESDAY -> Res.string.day_wednesday
        DayOfWeek.THURSDAY -> Res.string.day_thursday
        DayOfWeek.FRIDAY -> Res.string.day_friday
        DayOfWeek.SATURDAY -> Res.string.day_saturday
        DayOfWeek.SUNDAY -> Res.string.day_sunday
    }
