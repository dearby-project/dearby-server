package io.wid.dearby.adaptor.persistence

import io.wid.dearby.domain.organization.Regions
import org.flywaydb.core.api.MigrationVersion
import org.flywaydb.core.api.migration.Context
import org.flywaydb.core.api.migration.JavaMigration
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import java.util.UUID

// 조직 검색 지역 채우기(#228, Flyway 버전 44): V43이 더한 region_province · region_city를 기존 행마다 Regions.forSearch로 채운다.
// 서버가 조직을 쓸 때와 같은 함수라 규칙이 갈라지지 않는다. jOOQ 코드 생성은 SQL 마이그레이션만 돌리므로 칸은 SQL(V43)이 더하고
// 채우기만 여기서 한다. Spring Boot가 JavaMigration 빈을 Flyway에 넘긴다(그래서 클래스 이름이 버전 규칙을 따르지 않아도 된다).
// 원본 값(이름 · 종류 · 도로명 · 지번)으로 계산하고 도메인 객체를 만들지 않아 검증 오류로 멈추지 않으며, 값이 다른 행만 고쳐 다시 돌려도 같은 결과다.
// 생성된 jOOQ 표 대신 SQL 글로 읽고 쓴다(뒤의 스키마가 바뀌어도 이 버전이 그대로 돌게).
// SQL 마이그레이션 파일처럼 지우지 않고 버전 · 설명도 바꾸지 않는다: 적용된 버전 44를 찾지 못하거나 설명이 다르면 Flyway 검증이
// 기동을 막는다. 버전 44를 이 클래스가 쓰므로 다음 SQL 마이그레이션은 V45부터다
@Component
class OrganizationRegionFill : JavaMigration {

    private val log = LoggerFactory.getLogger(javaClass)

    override fun getVersion(): MigrationVersion = MigrationVersion.fromVersion("44")

    override fun getDescription() = "organization region fill"

    override fun getChecksum(): Int? = null

    override fun canExecuteInTransaction() = true

    override fun migrate(context: Context) {
        val changes = mutableListOf<Triple<UUID, String?, String?>>()
        var total = 0
        context.connection.createStatement().use { statement ->
            statement.executeQuery(
                "select id, name, kind, road_address, lot_address, region_province, region_city from organizations",
            ).use { rows ->
                while (rows.next()) {
                    total++
                    val region = Regions.forSearch(
                        rows.getString("name"),
                        rows.getString("kind") == "GOVERNMENT",
                        rows.getString("road_address"),
                        rows.getString("lot_address"),
                    )
                    if (region?.province != rows.getString("region_province") ||
                        region?.city != rows.getString("region_city")
                    ) {
                        changes += Triple(rows.getObject("id", UUID::class.java), region?.province, region?.city)
                    }
                }
            }
        }
        context.connection.prepareStatement(
            "update organizations set region_province = ?, region_city = ? where id = ?",
        ).use { update ->
            changes.forEach { (id, province, city) ->
                update.setString(PROVINCE_PARAMETER, province)
                update.setString(CITY_PARAMETER, city)
                update.setObject(ID_PARAMETER, id)
                update.addBatch()
            }
            update.executeBatch()
        }
        log.info("Organization regions filled: {} changed of {}", changes.size, total)
    }

    private companion object {
        const val PROVINCE_PARAMETER = 1
        const val CITY_PARAMETER = 2
        const val ID_PARAMETER = 3
    }
}
