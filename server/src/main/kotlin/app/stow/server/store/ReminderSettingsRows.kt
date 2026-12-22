package app.stow.server.store

import app.stow.api.EntityKind
import app.stow.api.ReminderSettingsDto
import app.stow.api.StowJson
import app.stow.server.db.ReminderSettings
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.update
import kotlin.time.Instant

/**
 * The reminder settings and follow-up level of one account, one row of
 * `ReminderSettingsDto` JSON (spec 004 AC-3), kept like [ViewSettingsRows].
 * Every function must run inside the caller's transaction and is scoped by
 * account id.
 *
 * An account without a row (new, or from before V7) has the defaults: [get]
 * fills them in, so nothing is written at sign-up. Every write is logged in
 * [ChangeLogRows] as kind `SETTINGS` under the id [ENTITY_ID], apart from the
 * plan and view settings' ids, so the change feed tells them apart. They are
 * never deleted, so they never get a tombstone.
 */
internal object ReminderSettingsRows {
    /** The change-log id of an account's one reminder settings row. */
    const val ENTITY_ID = "reminder_settings"

    /** The reminder settings of [accountId]; the defaults when it never changed them. */
    fun get(accountId: Long): ReminderSettingsDto =
        ReminderSettings
            .selectAll()
            .where { ReminderSettings.accountId eq accountId }
            .singleOrNull()
            ?.let { StowJson.decodeFromString(ReminderSettingsDto.serializer(), it[ReminderSettings.settings]) }
            ?: ReminderSettingsDto()

    /** Stores [settings] as the reminder settings of [accountId], replacing any earlier ones. */
    fun put(
        accountId: Long,
        settings: ReminderSettingsDto,
        now: Instant,
    ) {
        val json = StowJson.encodeToString(ReminderSettingsDto.serializer(), settings)
        val updated =
            ReminderSettings.update({ ReminderSettings.accountId eq accountId }) {
                it[ReminderSettings.settings] = json
                it[ReminderSettings.updatedAt] = now
            }
        if (updated == 0) {
            ReminderSettings.insert {
                it[ReminderSettings.accountId] = accountId
                it[ReminderSettings.settings] = json
                it[ReminderSettings.updatedAt] = now
            }
        }
        ChangeLogRows.record(accountId, EntityKind.SETTINGS, listOf(ENTITY_ID), deleted = false, now)
    }
}
