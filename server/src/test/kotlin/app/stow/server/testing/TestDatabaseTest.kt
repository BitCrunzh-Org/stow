package app.stow.server.testing

import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotBeBlank
import kotlin.test.Test

/**
 * T-1 (AC-1, ADR-0005): server tests run in `./gradlew check` against a real
 * MariaDB, never an in-memory stand-in. The test base either starts MariaDB
 * 11.4 with Testcontainers or uses `STOW_TEST_DB_URL`.
 */
class TestDatabaseTest {
    @Test
    fun `AC-1 server tests reach a real MariaDB server`() {
        val version =
            TestDatabase.connect().use { connection ->
                connection.createStatement().use { statement ->
                    statement.executeQuery("SELECT VERSION()").use { rows ->
                        rows.next() shouldBe true
                        rows.getString(1)
                    }
                }
            }

        version shouldContain "MariaDB"
    }

    @Test
    fun `AC-1 without a test database URL the tests run on a MariaDB 11-4 container`() {
        TestDatabase.target.url.shouldNotBeBlank()
        if (TestDatabase.source == "testcontainers") {
            TestDatabase.connect().use { connection ->
                connection.metaData.databaseProductVersion shouldContain "11.4"
            }
        } else {
            TestDatabase.source shouldBe "environment"
            System.getenv(TestDatabase.URL_VARIABLE).isNullOrBlank() shouldBe false
        }
    }

    @Test
    fun `AC-1 the test database accepts writes and reads them back`() {
        TestDatabase.connect().use { connection ->
            connection.createStatement().use { statement ->
                statement.execute("CREATE TEMPORARY TABLE t1_probe (id INT PRIMARY KEY, label VARCHAR(20))")
                statement.executeUpdate("INSERT INTO t1_probe VALUES (1, 'probe')")
                statement.executeQuery("SELECT label FROM t1_probe WHERE id = 1").use { rows ->
                    rows.next() shouldBe true
                    rows.getString(1) shouldBe "probe"
                }
            }
        }
    }
}
