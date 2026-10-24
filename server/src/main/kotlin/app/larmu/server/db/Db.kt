package app.larmu.server.db

import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import app.larmu.server.ServerConfig
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.withContext
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.toJavaInstant
import kotlinx.datetime.toJavaLocalDate
import kotlinx.datetime.toKotlinInstant
import kotlinx.datetime.toKotlinLocalDate
import org.flywaydb.core.Flyway
import org.jetbrains.exposed.sql.Column
import org.jetbrains.exposed.sql.ColumnType
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.DatabaseConfig
import org.jetbrains.exposed.sql.Table
import org.jetbrains.exposed.sql.Transaction
import org.jetbrains.exposed.sql.transactions.transaction
import java.sql.Connection
import java.sql.ResultSet
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

/** TIMESTAMPTZ ↔ kotlinx Instant, independent of the JVM default zone. */
class InstantColumnType : ColumnType<Instant>() {
    override fun sqlType() = "TIMESTAMPTZ"
    override fun valueFromDB(value: Any): Instant = when (value) {
        is Instant -> value
        is OffsetDateTime -> value.toInstant().toKotlinInstant()
        is java.sql.Timestamp -> value.toInstant().toKotlinInstant()
        is java.time.Instant -> value.toKotlinInstant()
        else -> error("unexpected timestamp ${value::class}")
    }
    override fun notNullValueToDB(value: Instant): Any = OffsetDateTime.ofInstant(value.toJavaInstant(), ZoneOffset.UTC)
    override fun nonNullValueToString(value: Instant) = "'${notNullValueToDB(value)}'"
    override fun readObject(rs: ResultSet, index: Int): Any? = rs.getObject(index, OffsetDateTime::class.java)
}

class LocalDateColumnType : ColumnType<LocalDate>() {
    override fun sqlType() = "DATE"
    override fun valueFromDB(value: Any): LocalDate = when (value) {
        is LocalDate -> value
        is java.time.LocalDate -> value.toKotlinLocalDate()
        is java.sql.Date -> value.toLocalDate().toKotlinLocalDate()
        else -> error("unexpected date ${value::class}")
    }
    override fun notNullValueToDB(value: LocalDate): Any = value.toJavaLocalDate()
    override fun nonNullValueToString(value: LocalDate) = "'$value'"
    override fun readObject(rs: ResultSet, index: Int): Any? = rs.getObject(index, java.time.LocalDate::class.java)
}

fun Table.instant(name: String): Column<Instant> = registerColumn(name, InstantColumnType())
fun Table.localDate(name: String): Column<LocalDate> = registerColumn(name, LocalDateColumnType())

/** Raw parameterized SQL on the transaction's connection (SKIP LOCKED claims, RETURNING, aggregates). */
fun Transaction.jdbc(): java.sql.Connection = connection.connection as java.sql.Connection

private fun bind(st: java.sql.PreparedStatement, args: Array<out Any?>) {
    args.forEachIndexed { i, v ->
        val value: Any? = when (v) {
            is Instant -> OffsetDateTime.ofInstant(v.toJavaInstant(), ZoneOffset.UTC)
            is LocalDate -> v.toJavaLocalDate()
            is Enum<*> -> v.name
            else -> v
        }
        st.setObject(i + 1, value)
    }
}

fun <T> Transaction.sqlQuery(sql: String, vararg args: Any?, map: (ResultSet) -> T): List<T> =
    jdbc().prepareStatement(sql).use { st ->
        bind(st, args)
        st.executeQuery().use { rs -> buildList { while (rs.next()) add(map(rs)) } }
    }

fun Transaction.sqlUpdate(sql: String, vararg args: Any?): Int =
    jdbc().prepareStatement(sql).use { st -> bind(st, args); st.executeUpdate() }

fun ResultSet.instant(column: String): Instant? = getObject(column, OffsetDateTime::class.java)?.toInstant()?.toKotlinInstant()
fun ResultSet.uuid(column: String): UUID? = getObject(column, UUID::class.java)
fun ResultSet.longOrNull(column: String): Long? = getLong(column).let { if (wasNull()) null else it }
fun ResultSet.intOrNull(column: String): Int? = getInt(column).let { if (wasNull()) null else it }

/**
 * The single DB entry point: blocking JDBC on a dispatcher no wider than the pool (PRD 6.2: 풀 16·blocking dispatcher),
 * READ COMMITTED with explicit row locks, retried on serialization/deadlock failures only.
 */
class Db(val dataSource: HikariDataSource, val database: Database, poolSize: Int) : AutoCloseable {
    @OptIn(ExperimentalCoroutinesApi::class)
    val dispatcher: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(poolSize)

    suspend fun <T> tx(readOnly: Boolean = false, isolation: Int = Connection.TRANSACTION_READ_COMMITTED, block: Transaction.() -> T): T =
        withContext(dispatcher) { blockingTx(readOnly, isolation, block) }

    fun <T> blockingTx(readOnly: Boolean = false, isolation: Int = Connection.TRANSACTION_READ_COMMITTED, block: Transaction.() -> T): T {
        var attempt = 0
        while (true) {
            try {
                return transaction(isolation, readOnly, database) { block() }
            } catch (e: java.sql.SQLException) {
                // Exposed statements throw ExposedSQLException, raw sqlQuery/sqlUpdate the driver's own SQLException: both retry.
                val state = e.sqlState
                if ((state == "40001" || state == "40P01") && ++attempt < 3) continue
                throw e
            }
        }
    }

    override fun close() = dataSource.close()

    companion object {
        /** [migrate] false: the database as it is, for a rollback tool that must not move the schema forward (`unseal-receipts`). */
        fun open(config: ServerConfig, migrate: Boolean = true): Db =
            open(config.jdbcUrl, config.dbUser, config.dbPassword, config.dbPoolSize, migrate)

        fun open(jdbcUrl: String, user: String, password: String, poolSize: Int = 16, migrate: Boolean = true): Db {
            val pool = HikariDataSource(HikariConfig().apply {
                this.jdbcUrl = jdbcUrl; username = user; this.password = password
                maximumPoolSize = poolSize; minimumIdle = 1
                transactionIsolation = "TRANSACTION_READ_COMMITTED"
            })
            try {
                if (migrate) Flyway.configure().dataSource(pool).load().migrate()
                val database = Database.connect(pool, databaseConfig = DatabaseConfig { defaultMaxAttempts = 1 })
                return Db(pool, database, poolSize)
            } catch (failure: Exception) {
                pool.close(); throw failure
            }
        }
    }
}
