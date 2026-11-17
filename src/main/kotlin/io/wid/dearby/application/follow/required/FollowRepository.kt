package io.wid.dearby.application.follow.required

import io.wid.dearby.domain.AuthenticationFailedException
import io.wid.dearby.domain.NotFoundException
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.activity.ActivityId
import io.wid.dearby.domain.organization.OrganizationId
import io.wid.dearby.domain.program.ProgramId
import java.time.LocalDateTime
import java.time.OffsetDateTime

// 팔로우 저장소(organization_follows · program_follows · follow_recruitment_notices, V78). 구현은 adaptor/persistence
@Suppress("TooManyFunctions") // 조직 · 시리즈 두 갈래에 같은 쿼리가 하나씩이다
interface FollowRepository {

    /**
     * 조직을 팔로우한다. 이미 했으면 그대로 둔다.
     * @throws AuthenticationFailedException 계정이 지워졌을 때
     * @throws NotFoundException 그 사이 조직이 지워졌을 때
     */
    @Throws(AuthenticationFailedException::class, NotFoundException::class)
    fun saveOrganization(userId: UserId, organizationId: OrganizationId, at: OffsetDateTime)

    /**
     * 시리즈(프로그램)를 팔로우한다. 이미 했으면 그대로 둔다.
     * @throws AuthenticationFailedException 계정이 지워졌을 때
     * @throws NotFoundException 그 사이 프로그램이 지워졌을 때
     */
    @Throws(AuthenticationFailedException::class, NotFoundException::class)
    fun saveProgram(userId: UserId, programId: ProgramId, at: OffsetDateTime)

    fun deleteOrganization(userId: UserId, organizationId: OrganizationId)

    fun deleteProgram(userId: UserId, programId: ProgramId)

    // 팔로워 수(탈퇴한 회원은 뺀다)
    fun countOrganization(organizationId: OrganizationId): Int

    fun countProgram(programId: ProgramId): Int

    fun followsOrganization(userId: UserId, organizationId: OrganizationId): Boolean

    fun followsProgram(userId: UserId, programId: ProgramId): Boolean

    // 그 회원이 팔로우한 조직 · 프로그램과 팔로우한 시각, 최근 순
    fun findOrganizations(userId: UserId): List<Pair<OrganizationId, OffsetDateTime>>

    fun findPrograms(userId: UserId): List<Pair<ProgramId, OffsetDateTime>>

    // 새 모집 알림을 보낼 차례인 활동: 지금 모집 중이고, 열리는 프로그램(숨기지 않음 · 여는 쪽이 살아 있음)의 활동이며,
    // 모집이 열린 때(모집 시작과 활동을 만든 때 가운데 늦은 쪽, 서울 벽시계)가 since 이후이고, 아직 보내지 않은 것을 limit개까지.
    // now · since는 서울 벽시계 시각(분까지)
    fun findDueActivities(now: LocalDateTime, since: LocalDateTime, limit: Int): List<ActivityId>

    // 그 활동을 보낸 것으로 적는다. 이번에 적었으면 true(이 값이 true인 쪽만 보낸다: 동시에 돌아도 한 번만 나간다)
    fun markNotified(activityId: ActivityId, at: OffsetDateTime): Boolean

    // 그 활동의 새 모집 알림을 받을 회원: 그 시리즈의 팔로워와, 공개(PUBLIC) 시리즈면 여는 조직 · 등록된 조직의 팔로워.
    // 하위 조직은 넣지 않는다. 탈퇴한 회원과 그 활동에 "열리면 알림"을 건 회원은 뺀다. 회원마다 한 줄이다
    fun findRecipients(activityId: ActivityId): List<FollowRecipient>

    // before 전에 탈퇴한 계정의 팔로우를 지우고 그 수를 돌려준다
    fun deleteOfUsersWithdrawnBefore(before: OffsetDateTime): Int
}

// 새 모집 알림을 받을 회원 하나: 시리즈를 팔로우했는지, 팔로우한 조직(여는 조직을 먼저, 없으면 null)과 그 이름
data class FollowRecipient(
    val userId: UserId,
    val followsProgram: Boolean,
    val organizationId: OrganizationId?,
    val organizationName: String?,
)
