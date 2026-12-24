package app.stow.server.helper

/** How many entries one answer of the user's lists of activity and alerts has at most (spec 005 AC-40). */
internal const val PAGE_SIZE = 50

/** The first [PAGE_SIZE] of [found], newest first, which was read with one more to see whether there are any. */
internal class Page<T>(
    found: List<T>,
    idOf: (T) -> Long,
) {
    val items: List<T> = found.take(PAGE_SIZE)

    /** What to send as `before` for the ones after these, or null when these are the last. */
    val next: Long? = if (found.size > PAGE_SIZE) idOf(items.last()) else null
}
