package io.wid.dearby.adaptor.persistence

import io.wid.dearby.domain.region.Regions
import org.flywaydb.core.api.MigrationVersion
import org.flywaydb.core.api.migration.Context
import org.flywaydb.core.api.migration.JavaMigration
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import java.sql.Connection
import java.util.UUID

// 활동 장소 시 · 도 코드 채우기(#106, Flyway 버전 49): V48이 더한 activities · activity_tracks의 place_region_code를 기존 행마다
// Regions.codeOfPlace로 채운다. 서버가 활동을 쓸 때 장소의 기본값과 같은 함수다. OrganizationRegionFill(버전 44)과 같은 꼴이다:
// 원본 글 칸으로 계산하고 Place를 만들지 않으며(검증 오류로 기동이 멈추지 않게), 값이 다른 행만 고쳐 다시 돌려도 같은 결과다.
// 생성된 jOOQ 표 대신 SQL 글로 읽고 쓴다. 지우거나 버전 · 설명을 바꾸지 않는다(Flyway 검증). 다음 SQL 마이그레이션은 V50부터다
@Component
class ActivityPlaceRegionFill : JavaMigration {

    private val log = LoggerFactory.getLogger(javaClass)

    override fun getVersion(): MigrationVersion = MigrationVersion.fromVersion("49")

    override fun getDescription() = "activity place region fill"

    override fun getChecksum(): Int? = null

    override fun canExecuteInTransaction() = true

    override fun migrate(context: Context) {
        TABLES.forEach { table -> fill(context.connection, table) }
    }

    private fun fill(connection: Connection, table: String) {
        val changes = mutableListOf<Pair<UUID, String?>>()
        var total = 0
        connection.createStatement().use { statement ->
            statement.executeQuery(
                "select id, place_name, place_address, place_short, place_region_code from $table",
            ).use { rows ->
                while (rows.next()) {
                    total++
                    val code = Regions.codeOfPlace(
                        rows.getString("place_address"),
                        rows.getString("place_short"),
                        rows.getString("place_name"),
                    )
                    if (code != rows.getString("place_region_code")) {
                        changes += rows.getObject("id", UUID::class.java) to code
                    }
                }
            }
        }
        connection.prepareStatement("update $table set place_region_code = ? where id = ?").use { update ->
            changes.forEach { (id, code) ->
                update.setString(CODE_PARAMETER, code)
                update.setObject(ID_PARAMETER, id)
                update.addBatch()
            }
            update.executeBatch()
        }
        log.info("Activity place regions filled in {}: {} changed of {}", table, changes.size, total)
    }

    private companion object {
        val TABLES = listOf("activities", "activity_tracks")
        const val CODE_PARAMETER = 1
        const val ID_PARAMETER = 2
    }
}
