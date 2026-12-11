package app.stow.server.db

import app.stow.server.config.ServerConfig
import app.stow.server.testing.TestDatabase
import app.stow.server.testing.TestEnv
import io.kotest.assertions.assertSoftly
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.collections.shouldNotBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import org.jetbrains.exposed.v1.core.Column
import org.jetbrains.exposed.v1.core.Table
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import java.sql.ResultSet
import java.util.TimeZone
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.time.Instant

/**
 * T-2 (AC-3, ADR-0005, plan 002 module `db`: "Flyway runner, Exposed
 * tables"): the Exposed table objects the server uses describe exactly the
 * schema the Flyway migrations create, and instants written through them are
 * stored as UTC `DATETIME(6)`.
 *
 * Contract assumed here (for the implementer):
 * - `app.stow.server.db.Tables.all: List<org.jetbrains.exposed.v1.core.Table>`
 *   lists one Exposed table object per Stow table (Exposed 1.x packages; a
 *   compile fix to the import package for another Exposed version is fine).
 * - Each object's `tableName` is the SQL table name and each column's `name`
 *   is the SQL column name.
 * - Points in time are `kotlin.time.Instant` columns (exposed-kotlin-datetime,
 *   ADR-0005 "converted with kotlinx-datetime"), e.g. `accounts.created_at`.
 * - `Db.database: org.jetbrains.exposed.v1.jdbc.Database` is the Exposed
 *   database the server uses, on the [Db] pool. The UTC tests go through it
 *   with a non-UTC JVM default time zone, so they hold however UTC is ensured
 *   (pool properties, column type or Exposed configuration).
 *
 * Every test starts from an empty test database, as in [MigrationsTest].
 */
class ExposedTablesTest {
    private companion object {
        /** For each MariaDB `DATA_TYPE`, the Exposed SQL types (first word) that read and write it without loss. */
        val COMPATIBLE_TYPES =
            mapOf(
                "bigint" to setOf("BIGINT"),
                "int" to setOf("INT", "INTEGER"),
                "smallint" to setOf("SMALLINT"),
                "tinyint" to setOf("TINYINT"),
                "varchar" to setOf("VARCHAR"),
                "binary" to setOf("BINARY", "VARBINARY"),
                "text" to setOf("TEXT"),
                "datetime" to setOf("DATETIME", "TIMESTAMP"),
                "date" to setOf("DATE"),
                "time" to setOf("TIME"),
            )

        /** Types whose length must match exactly. */
        val SIZED_TYPES = setOf("varchar", "binary")
    }

    @BeforeTest
    fun emptyTheTestDatabase() {
        TestDatabase.dropAllTables()
    }

    @Test
    fun `AC-3 the Exposed tables cover exactly the ten Stow tables`() {
        Tables.all.map { it.sqlName() } shouldContainExactlyInAnyOrder MigrationsTest.STOW_TABLES
    }

    @Test
    fun `AC-3 every Exposed table exists in the migrated schema`() {
        Migrations.migrate(TestDatabase.dataSource())

        val dbTables = dbColumns().map { it.table }.toSet()
        Tables.all
            .map { it.sqlName() }
            .filterNot { it in dbTables }
            .shouldBeEmpty()
    }

    @Test
    fun `AC-3 every Exposed column exists in the migrated table`() {
        Migrations.migrate(TestDatabase.dataSource())
        val dbColumns = dbColumns().groupBy { it.table }

        val missing =
            Tables.all.flatMap { table ->
                val names = dbColumns[table.sqlName()].orEmpty().map { it.name }.toSet()
                table.columns
                    .map { it.name }
                    .filterNot { it in names }
                    .map { "${table.sqlName()}.$it" }
            }
        missing.shouldBeEmpty()
    }

    @Test
    fun `AC-3 every column of a migrated Stow table is mapped by its Exposed table`() {
        Migrations.migrate(TestDatabase.dataSource())
        val exposedTables = Tables.all.associateBy { it.sqlName() }

        val unmapped =
            dbColumns()
                .filter { it.table in MigrationsTest.STOW_TABLES }
                .filterNot { column -> exposedTables[column.table]?.columns.orEmpty().any { it.name == column.name } }
                .map { "${it.table}.${it.name}" }
        unmapped.shouldBeEmpty()
    }

    @Test
    fun `AC-3 every Exposed column has the nullability of its database column`() {
        Migrations.migrate(TestDatabase.dataSource())
        val dbColumns = dbColumns().associateBy { it.table to it.name }

        assertSoftly {
            Tables.all.forEach { table ->
                table.columns.forEach { column ->
                    val dbColumn = dbColumns[table.sqlName() to column.name]
                    withClue("${table.sqlName()}.${column.name}") {
                        dbColumn shouldNotBe null
                        column.columnType.nullable shouldBe dbColumn?.nullable
                    }
                }
            }
        }
    }

    @Test
    fun `AC-3 every Exposed column has a type compatible with its database column`() {
        Migrations.migrate(TestDatabase.dataSource())
        val dbColumns = dbColumns().associateBy { it.table to it.name }

        val mapped =
            Tables.all.flatMap { table ->
                table.columns.mapNotNull { column ->
                    val dbColumn = dbColumns[table.sqlName() to column.name]
                    dbColumn?.let { "${table.sqlName()}.${column.name}" to (column to it) }
                }
            }

        val mismatches =
            transaction(exposedDatabase()) {
                mapped.mapNotNull { (name, columns) ->
                    val exposedType = columns.first.columnType.sqlType()
                    "$name: Exposed $exposedType, database ${columns.second.columnType}"
                        .takeUnless { isCompatible(exposedType, columns.second) }
                }
            }
        mismatches.shouldBeEmpty()
    }

    @Test
    fun `AC-3 every Exposed table has the primary key of its database table`() {
        Migrations.migrate(TestDatabase.dataSource())
        val dbPrimaryKeys =
            dbColumns().filter { it.primaryKey }.groupBy({ it.table }, { it.name }).mapValues { it.value.toSet() }

        assertSoftly {
            Tables.all.forEach { table ->
                withClue("primary key of ${table.sqlName()}") {
                    val exposedKey =
                        table.primaryKey
                            ?.columns
                            .orEmpty()
                            .map { it.name }
                            .toSet()
                    exposedKey shouldBe dbPrimaryKeys[table.sqlName()].orEmpty()
                }
            }
        }
    }

    @Test
    fun `AC-3 an instant written through Exposed is stored as its UTC wall time`() {
        Migrations.migrate(TestDatabase.dataSource())
        val instant = Instant.parse("2026-12-15T08:30:45.123456Z")

        withDefaultTimeZone("Pacific/Auckland") {
            Db(ServerConfig.fromEnv(TestEnv.forTestDatabase())).use { db ->
                insertAccount(db.database, instant)
            }
        }

        val stored =
            query("SELECT DATE_FORMAT(created_at, '%Y-%m-%d %H:%i:%s.%f') FROM accounts") { it.getString(1) }
        stored shouldBe listOf("2026-12-15 08:30:45.123456")
    }

    @Test
    fun `AC-3 an instant read back through Exposed is the instant that was written`() {
        Migrations.migrate(TestDatabase.dataSource())
        val instant = Instant.parse("2026-12-15T08:30:45.123456Z")

        val readBack =
            withDefaultTimeZone("Pacific/Auckland") {
                Db(ServerConfig.fromEnv(TestEnv.forTestDatabase())).use { db ->
                    val database = db.database
                    insertAccount(database, instant)
                    val accounts = accountsTable()
                    val createdAt = accounts.column<Instant>("created_at")
                    transaction(database) { accounts.selectAll().map { it[createdAt] } }
                }
            }

        readBack shouldBe listOf(instant)
    }

    @Test
    fun `AC-3 an instant stored as UTC wall time is read through Exposed as that instant`() {
        Migrations.migrate(TestDatabase.dataSource())
        TestDatabase.connect().use { connection ->
            connection.createStatement().use {
                it.executeUpdate(
                    "INSERT INTO accounts (email, nickname, created_at) " +
                        "VALUES ('utc@example.com', 'Utc', '2026-12-15 08:30:45.123456')",
                )
            }
        }

        val readBack =
            withDefaultTimeZone("Pacific/Auckland") {
                Db(ServerConfig.fromEnv(TestEnv.forTestDatabase())).use { db ->
                    val accounts = accountsTable()
                    val createdAt = accounts.column<Instant>("created_at")
                    transaction(db.database) { accounts.selectAll().map { it[createdAt] } }
                }
            }

        readBack shouldBe listOf(Instant.parse("2026-12-15T08:30:45.123456Z"))
    }

    // --- Exposed side ---------------------------------------------------------------------------

    private fun Table.sqlName(): String = tableName.trim('`', '"').lowercase()

    private fun exposedDatabase(): Database = Database.connect(TestDatabase.dataSource())

    private fun accountsTable(): Table = Tables.all.single { it.sqlName() == "accounts" }

    @Suppress("UNCHECKED_CAST")
    private fun <T> Table.column(name: String): Column<T> = columns.single { it.name == name } as Column<T>

    private fun insertAccount(
        database: Database,
        createdAt: Instant,
    ) {
        val accounts = accountsTable()
        val email = accounts.column<String>("email")
        val nickname = accounts.column<String>("nickname")
        val created = accounts.column<Instant>("created_at")
        transaction(database) {
            accounts.insert {
                it[email] = "utc@example.com"
                it[nickname] = "Utc"
                it[created] = createdAt
            }
        }
    }

    private fun <T> withDefaultTimeZone(
        zone: String,
        block: () -> T,
    ): T {
        val original = TimeZone.getDefault()
        TimeZone.setDefault(TimeZone.getTimeZone(zone))
        return try {
            block()
        } finally {
            TimeZone.setDefault(original)
        }
    }

    /**
     * Whether Exposed's SQL type for a column ([exposedType], e.g.
     * `VARCHAR(254) COLLATE utf8mb4_bin`) reads and writes [db] without loss:
     * same type family, and the same length for fixed-size text and bytes.
     */
    private fun isCompatible(
        exposedType: String,
        db: DbColumn,
    ): Boolean {
        val type = exposedType.trim().uppercase()
        val base = type.substringBefore('(').substringBefore(' ').trim()
        val length =
            type
                .substringAfter('(', "")
                .substringBefore(')')
                .trim()
                .toIntOrNull()
        val accepted =
            if (db.columnType == "tinyint(1)") setOf("BOOLEAN", "BOOL") else COMPATIBLE_TYPES[db.dataType].orEmpty()
        val lengthMatches = db.dataType !in SIZED_TYPES || length == db.maxLength
        return base in accepted && lengthMatches
    }

    // --- Database side --------------------------------------------------------------------------

    private data class DbColumn(
        val table: String,
        val name: String,
        val dataType: String,
        val columnType: String,
        val maxLength: Int?,
        val nullable: Boolean,
        val primaryKey: Boolean,
    )

    private fun <T> query(
        sql: String,
        read: (ResultSet) -> T,
    ): List<T> =
        TestDatabase.connect().use { connection ->
            connection.prepareStatement(sql).use { statement ->
                statement.executeQuery().use { rows ->
                    buildList { while (rows.next()) add(read(rows)) }
                }
            }
        }

    /** Every column of every table in the schema except Flyway's own history table. */
    private fun dbColumns(): List<DbColumn> =
        query(
            "SELECT TABLE_NAME, COLUMN_NAME, DATA_TYPE, COLUMN_TYPE, CHARACTER_MAXIMUM_LENGTH, IS_NULLABLE, " +
                "COLUMN_KEY FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE()",
        ) {
            DbColumn(
                table = it.getString(1).lowercase(),
                name = it.getString(2),
                dataType = it.getString(3).lowercase(),
                columnType = it.getString(4).lowercase(),
                maxLength = it.getObject(5)?.let { length -> (length as Number).toInt() },
                nullable = it.getString(6) == "YES",
                primaryKey = it.getString(7) == "PRI",
            )
        }.filter { it.table != MigrationsTest.FLYWAY_HISTORY_TABLE }
            .also { it.shouldNotBeEmpty() }
}
