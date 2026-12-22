package app.stow.api

import app.stow.domain.Energy
import app.stow.domain.OccurrenceOverrides
import kotlinx.datetime.LocalTime
import kotlinx.serialization.Serializable
import kotlin.time.Duration.Companion.minutes

/**
 * The values changed for one time of a task (spec 003 AC-48), durations in
 * whole minutes. A null field means "same as the series".
 */
@Serializable
data class OccurrenceOverridesDto(
    val title: String? = null,
    val energy: Int? = null,
    val durationMinutes: Int? = null,
    val note: String? = null,
    val ownReminder: LocalTime? = null,
)

fun OccurrenceOverrides.toDto(): OccurrenceOverridesDto =
    OccurrenceOverridesDto(
        title = title,
        energy = energy?.value,
        durationMinutes = duration?.toMinutes(),
        note = note,
        ownReminder = ownReminder,
    )

/** The domain overrides; throws [IllegalArgumentException] for values the domain refuses, such as energy 4. */
fun OccurrenceOverridesDto.toDomain(): OccurrenceOverrides =
    OccurrenceOverrides(
        title = title,
        energy = energy?.let(::Energy),
        duration = durationMinutes?.minutes,
        note = note,
        ownReminder = ownReminder,
    )
