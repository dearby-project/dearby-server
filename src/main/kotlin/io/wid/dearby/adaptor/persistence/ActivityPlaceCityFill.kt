package io.wid.dearby.adaptor.persistence

import io.wid.dearby.domain.region.Regions
import org.flywaydb.core.api.MigrationVersion
import org.flywaydb.core.api.migration.Context
import org.flywaydb.core.api.migration.JavaMigration
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import java.sql.Connection
import java.util.UUID

// 지역 색인 채우기(Flyway 버전 89, docs/api/region-field.md "지역 색인"): V88이 더한 시 · 군 · 구(place_region_city)를 활동 · 구분 항목 ·
// 일정의 기존 행마다 Regions.regionOfPlace(서버가 장소를 쓸 때의 기본값과 같은 함수)로 채운다. 일정은 시 · 도(place_region_code)도 처음 저장하므로
// 함께 채운다. ActivityPlaceRegionFill(버전 49)과 같은 꼴이다: 원본 글 칸으로 계산하고 Place를 만들지 않으며, 값이 다른 행만 고쳐 다시 돌려도 같다.
// 이미 저장한 시 · 도(정규화가 바깥 API로 찾은 값일 수 있다)는 바꾸지 않고, 글자에서 읽은 시 · 도가 그것과 같을 때만 시 · 군 · 구를 넣는다.
// 글자로 못 읽은 행은 운영자의 기존 장소 채우기(POST /v1/places/normalization)가 주소로 찾는다.
// 생성된 jOOQ 표 대신 SQL 글로 읽고 쓴다. 지우거나 버전 · 설명을 바꾸지 않는다(Flyway 검증). 다음 SQL 마이그레이션은 V90부터다
@Component
class ActivityPlaceCityFill : JavaMigration {

    private val log = LoggerFactory.getLogger(javaClass)

    override fun getVersion(): MigrationVersion = MigrationVersion.fromVersion("89")

    override fun getDescription() = "activity place city fill"

    override fun getChecksum(): Int? = null

    override fun canExecuteInTransaction() = true

    override fun migrate(context: Context) {
        TABLES.forEach { table -> fill(context.connection, table) }
    }

    private fun fill(connection: Connection, table: String) {
        val changes = mutableListOf<Triple<UUID, String?, String?>>()
        var total = 0
        connection.createStatement().use { statement ->
            statement.executeQuery(
                "select id, place_name, place_address, place_short, place_region_code, place_region_city from $table",
            ).use { rows ->
                while (rows.next()) {
                    total++
                    val read = Regions.regionOfPlace(
                        rows.getString("place_address"),
                        rows.getString("place_short"),
                        rows.getString("place_name"),
                    )
                    val storedCode = rows.getString("place_region_code")
                    val code = storedCode ?: read?.province
                    val city = read?.city?.takeIf { read.province == code } ?: rows.getString("place_region_city")
                    if (code != storedCode || city != rows.getString("place_region_city")) {
                        changes += Triple(rows.getObject("id", UUID::class.java), code, city)
                    }
                }
            }
        }
        connection.prepareStatement("update $table set place_region_code = ?, place_region_city = ? where id = ?")
            .use { update ->
                changes.forEach { (id, code, city) ->
                    update.setString(CODE_PARAMETER, code)
                    update.setString(CITY_PARAMETER, city)
                    update.setObject(ID_PARAMETER, id)
                    update.addBatch()
                }
                update.executeBatch()
            }
        log.info("Activity place cities filled in {}: {} changed of {}", table, changes.size, total)
    }

    private companion object {
        val TABLES = listOf("activities", "activity_tracks", "activity_schedules")
        const val CODE_PARAMETER = 1
        const val CITY_PARAMETER = 2
        const val ID_PARAMETER = 3
    }
}
