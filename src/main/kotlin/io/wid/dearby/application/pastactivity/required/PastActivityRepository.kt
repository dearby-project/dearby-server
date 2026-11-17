package io.wid.dearby.application.pastactivity.required

import io.wid.dearby.application.participation.OrganizationRef
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.organization.OrganizationId
import io.wid.dearby.domain.pastactivity.PastActivityRequest
import io.wid.dearby.domain.pastactivity.PastActivityRequestStatus
import java.time.OffsetDateTime
import java.util.UUID

// 지난 활동 등록 요청 저장소(past_activity_requests, V81). 구현은 adaptor/persistence. 참가 기록(내 활동 목록 · 프로필)도 개인 기록을 읽으려고 쓴다
interface PastActivityRepository {

    // 그 회원의 요청 전부(최근에 적은 순)와 고른 조직(지금 이름)
    fun findByUser(userId: UserId): List<Pair<PastActivityRequest, OrganizationRef?>>

    fun find(id: UUID, forUpdate: Boolean): PastActivityRequest?

    // 운영자 목록: status(없으면 모두)인 요청을 적은 순(먼저 적은 것이 위, 대기 순)으로 한 쪽. 탈퇴한 회원의 요청은 빼고, 전체 수를 함께 준다
    fun findPage(status: PastActivityRequestStatus?, offset: Long, size: Int): Pair<List<PastActivityRequest>, Int>

    // 고른 조직의 지금 이름(지워졌으면 빠진다)
    fun organizations(requests: Collection<PastActivityRequest>): Map<OrganizationId, OrganizationRef>

    fun save(request: PastActivityRequest)

    fun delete(id: UUID)

    // before 전에 탈퇴한 계정의 요청을 지운다. 지운 수
    fun deleteOfUsersWithdrawnBefore(before: OffsetDateTime): Int
}
