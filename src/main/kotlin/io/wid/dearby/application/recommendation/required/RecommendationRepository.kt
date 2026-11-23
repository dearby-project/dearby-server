package io.wid.dearby.application.recommendation.required

import io.wid.dearby.application.recommendation.QueueEntry
import io.wid.dearby.domain.AuthenticationFailedException
import io.wid.dearby.domain.NotFoundException
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.activity.ActivityId
import io.wid.dearby.domain.organization.OrganizationId
import io.wid.dearby.domain.recommendation.ActivityFacts
import io.wid.dearby.domain.recommendation.OrganizationNode
import io.wid.dearby.domain.recommendation.RecommendationSignal
import io.wid.dearby.domain.recommendation.SignalKind
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime

// 맞춤 대기열의 저장소: 반응 신호(recommendation_signals)를 쓰고, 후보와 기록의 사실(활동 · 프로그램 · 태그 · 조직)을 읽기만 한다.
// 구현은 adaptor/persistence
interface RecommendationRepository {

    /**
     * 신호를 남긴다. 같은 (회원, 활동, 종류)가 있으면 시각과 분야만 새로 한다.
     * @throws AuthenticationFailedException 계정이 지워졌을 때
     * @throws NotFoundException 그 사이 활동이 지워졌을 때
     */
    @Throws(AuthenticationFailedException::class, NotFoundException::class)
    fun save(signal: RecommendationSignal)

    // 신호를 지운다. 지운 행이 있으면 true
    fun delete(userId: UserId, activityId: ActivityId, kind: SignalKind): Boolean

    // 그 회원의 신호 전부
    fun findSignals(userId: UserId): List<RecommendationSignal>

    // before 전에 탈퇴한 계정의 신호와 대기열을 지우고 지운 신호의 수를 돌려준다
    fun deleteOfUsersWithdrawnBefore(before: OffsetDateTime): Int

    // 그 날짜(서울)의 대기열 항목(시리즈마다, position 순)
    fun findQueue(userId: UserId, date: LocalDate): List<QueueEntry>

    // 그 날짜의 대기열 뒤에 항목을 붙인다. 같은 자리가 이미 있으면(동시에 만듦) 그 항목은 넣지 않는다
    fun appendQueue(userId: UserId, date: LocalDate, entries: List<QueueEntry>, at: OffsetDateTime)

    // 그 날짜 전의 대기열을 지운다
    fun deleteQueuesBefore(userId: UserId, date: LocalDate)

    // 공개 활동(발견에 나오는 프로그램의 활동) 모두의 사실: 모집 중 · 모집 예정 · 모집 마감 · 끝남(공개 목록의 지난 활동 묶음과 같이 기준일이
    // 3년 안이거나 날짜가 없는 것). now는 서울 벽시계 시각(분까지)
    fun findCandidates(now: LocalDateTime): List<ActivityFacts>

    // ids 가운데 있는 활동의 사실(기록 · 신호의 활동). 없는 id는 빠진다
    fun findFacts(ids: Collection<ActivityId>): List<ActivityFacts>

    // ids의 조직과 그 상위 조직 모두(맨 위까지)의 마디
    fun findOrganizationChains(ids: Collection<OrganizationId>): Map<OrganizationId, OrganizationNode>
}
