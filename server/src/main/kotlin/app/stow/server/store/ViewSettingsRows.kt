package app.stow.server.store

import app.stow.api.EntityKind
import app.stow.api.StowJson
import app.stow.api.ViewSettingsDto
import app.stow.server.db.ViewSettings
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.update
import kotlin.time.Instant

/**
 * The view settings of one account, one row of `ViewSettingsDto` JSON (spec
 * 003 AC-49). Every function must run inside the caller's transaction and is
 * scoped by account id.
 *
 * A new account has no row: [get] gives the defaults then, so nothing is
 * written at sign-up. Every write is logged in [ChangeLogRows] as kind
 * `SETTINGS` under the id [ENTITY_ID], apart from the plan settings' id
 * [PlanSettingsRows.ENTITY_ID], so the change feed tells the two apart and
 * the wire format needs no new entity kind. View settings are never deleted,
 * so they never get a tombstone, and a `SETTINGS` tombstone is always about
 * the plan settings.
 */
internal object ViewSettingsRows {
    /** The change-log id of an account's one view settings row. */
    const val ENTITY_ID = "view_settings"

    /** The view settings of [accountId]; the defaults when it never changed them. */
    fun get(accountId: Long): ViewSettingsDto =
        ViewSettings
            .selectAll()
            .where { ViewSettings.accountId eq accountId }
            .singleOrNull()
            ?.let { StowJson.decodeFromString(ViewSettingsDto.serializer(), it[ViewSettings.settings]) }
            ?: ViewSettingsDto()

    /** Stores [settings] as the view settings of [accountId], replacing any earlier ones. */
    fun put(
        accountId: Long,
        settings: ViewSettingsDto,
        now: Instant,
    ) {
        val json = StowJson.encodeToString(ViewSettingsDto.serializer(), settings)
        val updated =
            ViewSettings.update({ ViewSettings.accountId eq accountId }) {
                it[ViewSettings.settings] = json
                it[ViewSettings.updatedAt] = now
            }
        if (updated == 0) {
            ViewSettings.insert {
                it[ViewSettings.accountId] = accountId
                it[ViewSettings.settings] = json
                it[ViewSettings.updatedAt] = now
            }
        }
        ChangeLogRows.record(accountId, EntityKind.SETTINGS, listOf(ENTITY_ID), deleted = false, now)
    }
}
