package io.wid.dearby.domain.authority

import io.wid.dearby.domain.ConflictException
import io.wid.dearby.domain.ForbiddenException
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.user.User
import io.wid.dearby.domain.user.UserRole
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertDoesNotThrow
import org.junit.jupiter.api.assertThrows
import java.time.OffsetDateTime
import java.util.UUID

// 권한 판정 · 부여 규칙의 자동 테스트(#136 본문 "자동 테스트 목록", 2026-11-11 사용자 합의). 번호는 그 목록의 번호다.
// DB가 필요한 8 · 14 · 17은 AuthorityDatabaseTest에 있다.
// 계층: 조직 삼성 › 삼성전자, 다른 조직 카카오. 삼성전자의 프로그램 SSAFY(활동 17기 · 18기)와 SW 아카데미(활동 1기), 카카오의 부트캠프
class AuthorityTest {

    private val samsung = Scope.organization(UUID.randomUUID())
    private val electronics = Scope.organization(UUID.randomUUID())
    private val kakao = Scope.organization(UUID.randomUUID())
    private val ssafy = Scope.program(UUID.randomUUID())
    private val academy = Scope.program(UUID.randomUUID())
    private val bootcamp = Scope.program(UUID.randomUUID())
    private val ssafy17 = Scope.activity(UUID.randomUUID())
    private val ssafy18 = Scope.activity(UUID.randomUUID())
    private val academy1 = Scope.activity(UUID.randomUUID())

    private val ssafy17Chain = chain(ssafy17, ssafy, electronics, samsung)
    private val ssafy18Chain = chain(ssafy18, ssafy, electronics, samsung)
    private val academy1Chain = chain(academy1, academy, electronics, samsung)
    private val ssafyChain = chain(ssafy, electronics, samsung)
    private val bootcampChain = chain(bootcamp, kakao)

    private val member = User(UUID.randomUUID(), listOf(UserRole.USER))
    private val admin = User(UUID.randomUUID(), listOf(UserRole.USER, UserRole.ADMIN))

    @Test
    fun `1 부여가 없으면 거부`() {
        val authority = Authority(member, emptyList())

        assertFalse(authority.allows(Permission.ACTIVITY_EDIT, ssafy17Chain))
        assertThrows<ForbiddenException> { authority.require(Permission.ACTIVITY_EDIT, ssafy17Chain) }
    }

    @Test
    fun `2 활동 범위의 부여는 그 활동에서만 허용`() {
        val authority = Authority(member, listOf(grant(role(ssafy17, Permission.ACTIVITY_EDIT), ssafy17)))

        assertTrue(authority.allows(Permission.ACTIVITY_EDIT, ssafy17Chain))
        assertFalse(authority.allows(Permission.ACTIVITY_EDIT, ssafy18Chain))
    }

    @Test
    fun `3 프로그램 범위의 부여는 그 프로그램의 모든 활동에서 허용`() {
        val authority = Authority(member, listOf(grant(role(ssafy, Permission.ACTIVITY_EDIT), ssafy)))

        assertTrue(authority.allows(Permission.ACTIVITY_EDIT, ssafyChain))
        assertTrue(authority.allows(Permission.ACTIVITY_EDIT, ssafy17Chain))
        assertTrue(authority.allows(Permission.ACTIVITY_EDIT, ssafy18Chain))
        assertFalse(authority.allows(Permission.ACTIVITY_EDIT, academy1Chain))
    }

    @Test
    fun `4 조직 범위의 부여는 그 조직의 모든 프로그램과 활동에서 허용`() {
        val authority = Authority(member, listOf(grant(role(electronics, Permission.ACTIVITY_EDIT), electronics)))

        assertTrue(authority.allows(Permission.ACTIVITY_EDIT, ssafyChain))
        assertTrue(authority.allows(Permission.ACTIVITY_EDIT, ssafy17Chain))
        assertTrue(authority.allows(Permission.ACTIVITY_EDIT, academy1Chain))
        assertFalse(authority.allows(Permission.ACTIVITY_EDIT, bootcampChain))
    }

    @Test
    fun `5 상위 조직에 부여된 역할은 하위 조직의 프로그램에도 적용`() {
        val authority = Authority(member, listOf(grant(role(samsung, Permission.PROGRAM_EDIT), samsung)))

        assertTrue(authority.allows(Permission.PROGRAM_EDIT, ssafyChain))
        assertFalse(authority.allows(Permission.PROGRAM_EDIT, bootcampChain))
    }

    @Test
    fun `6 역할이 여럿이면 권한의 합`() {
        val authority = Authority(
            member,
            listOf(
                grant(role(ssafy17, Permission.PARTICIPANT_VIEW), ssafy17),
                grant(role(ssafy, Permission.PARTICIPANT_DECIDE), ssafy),
            ),
        )

        assertEquals(
            setOf(Permission.PARTICIPANT_VIEW, Permission.PARTICIPANT_DECIDE),
            authority.permissions(ssafy17Chain),
        )
        assertEquals(setOf(Permission.PARTICIPANT_DECIDE), authority.permissions(ssafy18Chain))
    }

    @Test
    fun `7 권한이 없는 역할(이름표)은 아무것도 허용하지 않음`() {
        val authority = Authority(member, listOf(grant(role(ssafy17), ssafy17)))

        assertEquals(emptySet<Permission>(), authority.permissions(ssafy17Chain))
        Permission.entries.forEach { assertFalse(authority.allows(it, ssafy17Chain)) }
    }

    @Test
    fun `9 다른 계층의 역할은 부여할 수 없음`() {
        val granter = Authority(member, listOf(grant(founder(), samsung)))
        val ssafyMentor = role(ssafy)

        assertThrows<InvalidInputException> { granter.requireCanAssign(ssafyMentor, academy1Chain) }
        assertDoesNotThrow { granter.requireCanAssign(ssafyMentor, ssafy17Chain) }
    }

    @Test
    fun `10 role assign이 없으면 부여 거부`() {
        val granter =
            Authority(member, listOf(grant(role(ssafy, Permission.ROLE_MANAGE, Permission.PROGRAM_EDIT), ssafy)))

        assertThrows<ForbiddenException> { granter.requireCanAssign(role(ssafy), ssafy17Chain) }
    }

    @Test
    fun `11 자기 권한을 넘는 역할은 부여 거부`() {
        val granter = Authority(
            member,
            listOf(grant(role(ssafy, Permission.ROLE_ASSIGN, Permission.PARTICIPANT_VIEW), ssafy)),
        )

        assertThrows<ForbiddenException> {
            granter.requireCanAssign(role(ssafy, Permission.PARTICIPANT_DECIDE), ssafy17Chain)
        }
        assertThrows<ForbiddenException> { granter.requireCanAssign(founder(), ssafy17Chain) }
        assertDoesNotThrow { granter.requireCanAssign(role(ssafy, Permission.PARTICIPANT_VIEW), ssafy17Chain) }
    }

    @Test
    fun `12 마지막 개설자의 회수 거부, 개설자가 둘이면 허용`() {
        val own = grant(founder(), ssafy)
        val authority = Authority(member, listOf(own))

        val last = assertThrows<ConflictException> { authority.requireCanRevoke(own, ssafyChain, otherFounders = 0) }
        assertEquals("LAST_FOUNDER", last.code)
        assertThrows<ConflictException> {
            Authority(admin, emptyList()).requireCanRevoke(own, ssafyChain, otherFounders = 0)
        }
        assertDoesNotThrow { authority.requireCanRevoke(own, ssafyChain, otherFounders = 1) }
    }

    @Test
    fun `13 부여된 사람이 있는 역할 지우기 거부, 내려온 역할과 같은 이름 만들기 거부`() {
        val mentor = Role.create(UUID.randomUUID(), electronics, "멘토", emptySet())

        val inUse = assertThrows<ConflictException> { Authority.requireDeletable(mentor, assignments = 1) }
        assertEquals("ROLE_IN_USE", inUse.code)
        assertDoesNotThrow { Authority.requireDeletable(mentor, assignments = 0) }

        val taken = assertThrows<ConflictException> { Authority.requireNameFree(" 멘토 ", listOf(founder(), mentor)) }
        assertEquals("ROLE_NAME_TAKEN", taken.code)
        assertThrows<ConflictException> { Authority.requireNameFree("개설자", listOf(founder())) }
        assertDoesNotThrow { Authority.requireNameFree("수강생", listOf(founder(), mentor)) }
    }

    @Test
    fun `15 운영자는 부여 없이 전부 허용`() {
        val authority = Authority(admin, emptyList())
        val collected = ssafy17Chain.copy(collected = true)

        Permission.entries.forEach { assertTrue(authority.allows(it, bootcampChain)) }
        assertTrue(authority.founderIn(ssafy17Chain))
        assertDoesNotThrow { authority.requireCanAssign(founder(), collected) }
        assertDoesNotThrow { authority.requireCanManageRoles(Permission.entries.toSet(), collected) }
    }

    @Test
    fun `16 비로그인과 탈퇴한 사용자는 거부`() {
        val grants = listOf(grant(founder(), ssafy))
        val withdrawn = member.withdraw(OffsetDateTime.now())

        assertFalse(Authority(null, grants).allows(Permission.ACTIVITY_EDIT, ssafy17Chain))
        assertFalse(Authority(withdrawn, grants).allows(Permission.ACTIVITY_EDIT, ssafy17Chain))
        assertFalse(Authority(withdrawn, grants).founderIn(ssafy17Chain))
        assertTrue(Authority(member, grants).allows(Permission.ACTIVITY_EDIT, ssafy17Chain))
    }

    private fun chain(vararg path: Scope) = ScopeChain(path.toList(), collected = false)

    private fun role(scope: Scope, vararg permissions: Permission) =
        Role.create(UUID.randomUUID(), scope, "역할 ${UUID.randomUUID()}".take(Role.NAME_MAX_LENGTH), permissions.toSet())

    private fun founder() = Role(Role.FOUNDER_ID, null, "개설자", true, emptySet())

    private fun grant(role: Role, scope: Scope) = Grant(UUID.randomUUID(), member.id, role, scope)
}
