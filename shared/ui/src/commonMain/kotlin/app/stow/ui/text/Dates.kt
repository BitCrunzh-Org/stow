package app.stow.ui.text

import kotlinx.datetime.LocalDate
import kotlinx.datetime.format.Padding
import kotlinx.datetime.format.char

/** A date as day/month without padding, such as 6/12. */
internal val dayMonth =
    LocalDate.Format {
        day(Padding.NONE)
        char('/')
        monthNumber(Padding.NONE)
    }
