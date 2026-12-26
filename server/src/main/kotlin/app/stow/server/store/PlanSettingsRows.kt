package app.stow.server.store

import app.stow.api.BusyBlockDto
import app.stow.api.DayLimitDto
import app.stow.api.EntityKind
import app.stow.api.PlanSettingsDto
import app.stow.api.StowJson
import app.stow.api.TimeRangeDto
import app.stow.api.TimesOfDayDto
import app.stow.domain.MissedTasks
import app.stow.server.db.PlanSettings
import kotlinx.datetime.DayOfWeek
import kotlinx.serialization.encodeToString
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.statements.UpdateBuilder
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.update
import kotlin.time.Instant

/**
 * The plan settings of one account, one row (AC-15, AC-17). The nested parts
 * are JSON in the shared/api format. Every function must run inside the
 * caller's transaction and is scoped by account id. Every write is logged in
 * [ChangeLogRows] (AC-19) under the id [ENTITY_ID].
 */
internal object PlanSettingsRows {
    /** The change-log id of an account's one settings row. */
    const val ENTITY_ID = "settings"

    fun get(accountId: Long): PlanSettingsDto? =
        PlanSettings
            .selectAll()
            .where { PlanSettings.accountId eq accountId }
            .singleOrNull()
            ?.let { row ->
                val waking = row[PlanSettings.wakingHours]
                PlanSettingsDto(
                    timeZone = row[PlanSettings.timeZone],
                    gracePeriodMinutes = row[PlanSettings.gracePeriodMinutes],
                    wakingHours = StowJson.decodeFromString<Map<DayOfWeek, TimeRangeDto>>(waking),
                    lookAheadDays = row[PlanSettings.lookAheadDays],
                    autoMove = row[PlanSettings.autoMove],
                    cancelNearNextRepeatDays = row[PlanSettings.cancelNearNextRepeatDays],
                    askAfterMoves = row[PlanSettings.askAfterMoves],
                    lateMarkingDays = row[PlanSettings.lateMarkingDays],
                    timesOfDay = StowJson.decodeFromString<TimesOfDayDto>(row[PlanSettings.timesOfDay]),
                    dayLimits = StowJson.decodeFromString<Map<DayOfWeek, DayLimitDto>>(row[PlanSettings.dayLimits]),
                    busy = StowJson.decodeFromString<List<BusyBlockDto>>(row[PlanSettings.busyBlocks]),
                    missedTasks = MissedTasks.valueOf(row[PlanSettings.missedTasks]),
                )
            }

    /** Stores [settings] as the settings of [accountId], replacing any earlier ones. */
    fun put(
        accountId: Long,
        settings: PlanSettingsDto,
        now: Instant,
    ) {
        val updated = PlanSettings.update({ PlanSettings.accountId eq accountId }) { it.setFields(settings, now) }
        if (updated == 0) {
            PlanSettings.insert {
                it[PlanSettings.accountId] = accountId
                it.setFields(settings, now)
            }
        }
        ChangeLogRows.record(accountId, EntityKind.SETTINGS, listOf(ENTITY_ID), deleted = false, now)
    }

    private fun UpdateBuilder<*>.setFields(
        settings: PlanSettingsDto,
        now: Instant,
    ) {
        this[PlanSettings.timeZone] = settings.timeZone
        this[PlanSettings.gracePeriodMinutes] = settings.gracePeriodMinutes
        this[PlanSettings.lookAheadDays] = settings.lookAheadDays
        this[PlanSettings.autoMove] = settings.autoMove
        this[PlanSettings.cancelNearNextRepeatDays] = settings.cancelNearNextRepeatDays
        this[PlanSettings.askAfterMoves] = settings.askAfterMoves
        this[PlanSettings.lateMarkingDays] = settings.lateMarkingDays
        this[PlanSettings.timesOfDay] = StowJson.encodeToString(settings.timesOfDay)
        this[PlanSettings.wakingHours] = StowJson.encodeToString(settings.wakingHours)
        this[PlanSettings.dayLimits] = StowJson.encodeToString(settings.dayLimits)
        this[PlanSettings.busyBlocks] = StowJson.encodeToString(settings.busy)
        this[PlanSettings.missedTasks] = settings.missedTasks.name
        this[PlanSettings.updatedAt] = now
    }
}
