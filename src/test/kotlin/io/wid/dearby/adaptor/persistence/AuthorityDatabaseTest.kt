package io.wid.dearby.adaptor.persistence

import io.wid.dearby.adaptor.persistence.jooq.tables.references.ACTIVITIES
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ORGANIZATIONS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.PROGRAMS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.USERS
import io.wid.dearby.application.authority.AuthorityService
import io.wid.dearby.domain.authority.Grant
import io.wid.dearby.domain.authority.Permission
import io.wid.dearby.domain.authority.Role
import io.wid.dearby.domain.authority.Scope
import io.wid.dearby.domain.user.User
import io.wid.dearby.domain.user.UserRole
import org.jooq.DSLContext
import org.jooq.SQLDialect
import org.jooq.impl.DSL
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.sql.Connection
import java.sql.DriverManager
import java.time.OffsetDateTime
import java.util.UUID

// 권한 판정 자동 테스트 가운데 DB가 필요한 8 · 14 · 17(#136 본문 "자동 테스트 목록"). 빌드가 마이그레이션한 코드 생성용 DB에
// 붙어(접속 정보는 build.gradle.kts가 넘긴다) 한 트랜잭션 안에서 쓰고 테스트마다 되돌린다.
// 계층: 삼성 › 삼성전자(SSAFY: 17기 · 18기, SW 아카데미: 1기), 카카오(부트캠프: 1기)
class AuthorityDatabaseTest {

    private lateinit var connection: Connection
    private lateinit var dsl: DSLContext
    private lateinit var repository: JooqAuthorityRepository
    private lateinit var service: AuthorityService

    private val samsung = UUID.randomUUID()
    private val electronics = UUID.randomUUID()
    private val kakao = UUID.randomUUID()
    private val ssafy = UUID.randomUUID()
    private val academy = UUID.randomUUID()
    private val bootcamp = UUID.randomUUID()
    private val ssafy17 = UUID.randomUUID()
    private val ssafy18 = UUID.randomUUID()
    private val academy1 = UUID.randomUUID()
    private val bootcamp1 = UUID.randomUUID()
    private val study = UUID.randomUUID() // 사용자(other)가 연 프로그램(조직 없음, 수집한 범위가 아님, #117)
    private val study1 = UUID.randomUUID()
    private val programs = listOf(ssafy, academy, bootcamp, study)
    private val activities = listOf(ssafy17, ssafy18, academy1, bootcamp1, study1)

    private val member = User(UUID.randomUUID(), listOf(UserRole.USER))
    private val other = User(UUID.randomUUID(), listOf(UserRole.USER))
    private val admin = User(UUID.randomUUID(), listOf(UserRole.USER, UserRole.ADMIN))

    @BeforeEach
    fun setUp() {
        connection = DriverManager.getConnection(
            System.getProperty("testDbUrl"),
            System.getProperty("testDbUser"),
            System.getProperty("testDbPassword"),
        )
        connection.autoCommit = false
        dsl = DSL.using(connection, SQLDialect.POSTGRES)
        repository = JooqAuthorityRepository(dsl)
        service = AuthorityService(repository)
        val now = OffsetDateTime.now()
        listOf(member, other, admin).forEach {
            dsl.insertInto(USERS).set(USERS.ID, it.id).set(USERS.CREATED_AT, now).execute()
        }
        organization(samsung, null)
        organization(electronics, samsung)
        organization(kakao, null)
        program(ssafy, electronics)
        program(academy, electronics)
        program(bootcamp, kakao)
        activity(ssafy17, ssafy)
        activity(ssafy18, ssafy)
        activity(academy1, academy)
        activity(bootcamp1, bootcamp)
        dsl.insertInto(PROGRAMS)
            .set(PROGRAMS.ID, study)
            .set(PROGRAMS.OPENED_BY, other.id)
            .set(PROGRAMS.NAME, "스터디")
            .set(PROGRAMS.KIND, "STUDY")
            .set(PROGRAMS.CREATED_AT, OffsetDateTime.now())
            .set(PROGRAMS.UPDATED_AT, OffsetDateTime.now())
            .execute()
        activity(study1, study)
    }

    @AfterEach
    fun tearDown() {
        connection.rollback()
        connection.close()
    }

    @Test
    fun `8 역할 조회의 계승`() {
        listOf(
            Scope.activity(ssafy17) to "17기 멘토",
            Scope.program(ssafy) to "SSAFY 강사",
            Scope.organization(electronics) to "삼성전자 담당",
            Scope.organization(samsung) to "삼성 담당",
            Scope.organization(kakao) to "카카오 담당",
            Scope.program(academy) to "아카데미 강사",
            Scope.activity(ssafy18) to "18기 멘토",
        ).forEach { (scope, name) -> service.createRole(admin, scope, name, emptySet()) }

        val visible = service.roles(admin, Scope.activity(ssafy17)).map { it.name }

        assertEquals(listOf("개설자", "삼성 담당", "삼성전자 담당", "SSAFY 강사", "17기 멘토"), visible)
    }

    @Test
    fun `14 역할의 권한을 고치면 다음 판정에 바로 반영`() {
        val coach = service.createRole(admin, Scope.program(ssafy), "코치", setOf(Permission.PARTICIPANT_VIEW))
        service.assign(admin, Scope.program(ssafy), member.id, coach.id)

        assertFalse(service.allows(member, Permission.PARTICIPANT_DECIDE, Scope.activity(ssafy17)))
        service.updateRole(admin, coach.id, "코치", setOf(Permission.PARTICIPANT_DECIDE))
        assertTrue(service.allows(member, Permission.PARTICIPANT_DECIDE, Scope.activity(ssafy17)))
        assertFalse(service.allows(member, Permission.PARTICIPANT_VIEW, Scope.activity(ssafy17)))
    }

    @Test
    fun `17 목록 조회의 판정(SQL)과 단건 판정의 결과가 같음`() {
        val editor = service.createRole(admin, Scope.organization(samsung), "편집", setOf(Permission.PROGRAM_EDIT))
        val coach = service.createRole(admin, Scope.program(academy), "코치", setOf(Permission.PARTICIPANT_VIEW))
        val tag = service.createRole(admin, Scope.organization(kakao), "수강생", emptySet())
        service.assign(admin, Scope.organization(electronics), member.id, editor.id)
        service.assign(admin, Scope.program(academy), member.id, coach.id)
        service.assign(admin, Scope.organization(kakao), member.id, tag.id)
        repository.createAssignment(
            Grant(UUID.randomUUID(), member.id, repository.findRole(Role.FOUNDER_ID)!!, Scope.activity(bootcamp1)),
            OffsetDateTime.now(),
        )
        service.assign(admin, Scope.program(bootcamp), other.id, repository.findRole(Role.FOUNDER_ID)!!.id)
        // 사용자가 연 프로그램: 개설자(other)가 수집한 범위가 아닌 곳에서 직접 역할을 만들고 member에게 준다
        repository.createAssignment(
            Grant(UUID.randomUUID(), other.id, repository.findRole(Role.FOUNDER_ID)!!, Scope.program(study)),
            OffsetDateTime.now(),
        )
        val helper = service.createRole(other, Scope.program(study), "도우미", setOf(Permission.PARTICIPANT_VIEW))
        service.assign(other, Scope.activity(study1), member.id, helper.id)

        Permission.entries.forEach { permission ->
            listOf(member, other).forEach { user ->
                assertEquals(
                    programs.filter { service.allows(user, permission, Scope.program(it)) }.toSet(),
                    repository.findProgramIdsAllowing(user.id, permission).filter { it in programs }.toSet(),
                    "프로그램 ${permission.key}",
                )
                assertEquals(
                    activities.filter { service.allows(user, permission, Scope.activity(it)) }.toSet(),
                    repository.findActivityIdsAllowing(user.id, permission).filter { it in activities }.toSet(),
                    "활동 ${permission.key}",
                )
            }
        }
        // 고정 데이터가 판정을 실제로 가르는지(모두 허용이나 모두 거부면 같아도 뜻이 없다)
        assertEquals(
            setOf(ssafy, academy),
            repository.findProgramIdsAllowing(member.id, Permission.PROGRAM_EDIT).toSet(),
        )
        assertEquals(
            setOf(academy1, bootcamp1, study1),
            repository.findActivityIdsAllowing(member.id, Permission.PARTICIPANT_VIEW).toSet(),
        )

        dsl.update(USERS).set(USERS.DELETED_AT, OffsetDateTime.now()).where(USERS.ID.eq(member.id)).execute()
        assertEquals(emptyList<UUID>(), repository.findActivityIdsAllowing(member.id, Permission.PARTICIPANT_VIEW))
        assertFalse(service.allows(member, Permission.PARTICIPANT_VIEW, Scope.activity(academy1)))
    }

    private fun organization(id: UUID, parentId: UUID?) {
        dsl.insertInto(ORGANIZATIONS)
            .set(ORGANIZATIONS.ID, id)
            .set(ORGANIZATIONS.NAME, "조직 $id")
            .set(ORGANIZATIONS.PARENT_ID, parentId)
            .set(ORGANIZATIONS.INITIAL, "조")
            .set(ORGANIZATIONS.CREATED_AT, OffsetDateTime.now())
            .execute()
    }

    private fun program(id: UUID, organizationId: UUID) {
        dsl.insertInto(PROGRAMS)
            .set(PROGRAMS.ID, id)
            .set(PROGRAMS.ORGANIZATION_ID, organizationId)
            .set(PROGRAMS.NAME, "프로그램 $id")
            .set(PROGRAMS.KIND, "BOOTCAMP")
            .set(PROGRAMS.CREATED_AT, OffsetDateTime.now())
            .set(PROGRAMS.UPDATED_AT, OffsetDateTime.now())
            .execute()
    }

    private fun activity(id: UUID, programId: UUID) {
        dsl.insertInto(ACTIVITIES)
            .set(ACTIVITIES.ID, id)
            .set(ACTIVITIES.PROGRAM_ID, programId)
            .set(ACTIVITIES.NAME, "활동 $id")
            .set(ACTIVITIES.ELIGIBILITY, emptyArray())
            .set(ACTIVITIES.BENEFITS, emptyArray())
            .set(ACTIVITIES.CREATED_AT, OffsetDateTime.now())
            .set(ACTIVITIES.UPDATED_AT, OffsetDateTime.now())
            .execute()
    }
}
