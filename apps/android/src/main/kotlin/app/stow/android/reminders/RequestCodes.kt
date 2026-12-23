package app.stow.android.reminders

/**
 * The `Int` Android names a reminder's alarm and notification by (spec 004 AC-8, AC-9), worked out from the
 * planned notification's id alone, so it is the same in every process and after a reboot.
 */
object RequestCodes {
    fun of(id: String): Int = id.hashCode()
}
