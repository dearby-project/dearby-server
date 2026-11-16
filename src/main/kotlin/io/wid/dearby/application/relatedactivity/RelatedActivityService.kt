package io.wid.dearby.application.relatedactivity

import io.wid.dearby.application.activity.ActivityService
import io.wid.dearby.application.activity.ActivitySummaryView
import io.wid.dearby.application.activity.ActivityView
import io.wid.dearby.application.authority.AuthorityService
import io.wid.dearby.application.program.ProgramService
import io.wid.dearby.application.program.ProgramView
import io.wid.dearby.application.relatedactivity.required.RelatedLinkRepository
import io.wid.dearby.domain.ForbiddenException
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.NotFoundException
import io.wid.dearby.domain.activity.ActivityId
import io.wid.dearby.domain.authority.Permission
import io.wid.dearby.domain.authority.Scope
import io.wid.dearby.domain.program.ProgramId
import io.wid.dearby.domain.relatedactivity.RelatedEligibility
import io.wid.dearby.domain.relatedactivity.RelatedLink
import io.wid.dearby.domain.relatedactivity.RelatedTarget
import io.wid.dearby.domain.user.User
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit

// 관련 활동(docs/api/activity.md "관련 활동"): 활동이 고른 다른 활동이나 시리즈, 그리고 거꾸로 이 활동 · 시리즈를 고른 활동들.
// activity · program · authority를 한 방향으로 부르고 그쪽은 relatedactivity를 모른다(활동 응답의 related는 컨트롤러가 붙인다)
@Service
class RelatedActivityService(
    private val relatedLinkRepository: RelatedLinkRepository,
    private val activityService: ActivityService,
    private val programService: ProgramService,
    private val authorityService: AuthorityService,
) {

    /**
     * 그 활동이 고른 관련 활동. 고르지 않았거나 대상이 viewer에게 열리지 않으면 null.
     * @throws NotFoundException 없는 활동이거나 viewer에게 열리지 않을 때
     */
    @Throws(NotFoundException::class)
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun of(activityId: ActivityId, viewer: User?): RelatedView? = of(activityService.get(activityId, viewer), viewer)

    // 이미 읽은 활동(source)이 고른 관련 활동. 고르지 않았거나 대상이 viewer에게 열리지 않으면 null
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun of(source: ActivityView, viewer: User?): RelatedView? {
        val link = relatedLinkRepository.find(source.activity.id) ?: return null
        return when (val target = link.target) {
            is RelatedTarget.OfActivity ->
                activityService.findOpenTo(listOf(target.activityId), viewer)[target.activityId]?.let {
                    RelatedView(link, it.program, ActivityRef.Full(it), sameHost(source.program, it.program))
                }

            is RelatedTarget.OfSeries ->
                programService.find(listOf(target.programId), seoulNow())[target.programId]
                    ?.takeIf { programService.opensTo(it, viewer) }
                    ?.let { RelatedView(link, it, current(it, viewer), sameHost(source.program, it)) }
        }
    }

    /**
     * 관련 활동을 고르거나 바꾼다. 운영자이거나 그 활동에서 activity.edit이 있어야 한다. 대상은 부르는 사람에게 열리는 활동이나 시리즈다.
     * @throws NotFoundException 없는 활동, 없거나 열리지 않는 대상
     * @throws InvalidInputException 대상이 둘이거나 없을 때, 자기 자신이나 자기 시리즈, 지금 받지 않는 자격
     */
    @Throws(NotFoundException::class, ForbiddenException::class, InvalidInputException::class)
    @Transactional
    fun set(user: User, activityId: ActivityId, target: RelatedTarget, eligibility: RelatedEligibility): RelatedView {
        authorityService.require(user, Permission.ACTIVITY_EDIT, Scope.activity(activityId))
        val source = activityService.lockForRecord(activityId)
        when (target) {
            is RelatedTarget.OfActivity -> if (activityService.findOpenTo(listOf(target.activityId), user).isEmpty()) {
                throw NotFoundException("활동을 찾을 수 없습니다", "Related activity not found: ${target.activityId}")
            }

            is RelatedTarget.OfSeries -> programService.get(target.programId, user)
        }
        val link = RelatedLink.link(source, target, eligibility, user.id, now())
        relatedLinkRepository.save(link)
        return checkNotNull(of(activityService.get(activityId, user), user))
    }

    /**
     * 연결을 끊는다. 고른 활동의 activity.edit, 또는 가리킨 쪽의 운영(활동이면 activity.edit, 시리즈면 program.edit)이면 된다
     * (계약 "고른 활동의 호스트는 원치 않는 활동을 자기 페이지에서 내릴 수 있습니다"). 활동은 그대로 남는다. 연결이 없으면 그대로다.
     * @throws ForbiddenException 어느 쪽도 운영하지 않을 때
     */
    @Throws(ForbiddenException::class)
    @Transactional
    fun remove(user: User, activityId: ActivityId) {
        val link = relatedLinkRepository.find(activityId)
        val targetScope = when (val target = link?.target) {
            is RelatedTarget.OfActivity -> Scope.activity(target.activityId) to Permission.ACTIVITY_EDIT
            is RelatedTarget.OfSeries -> Scope.program(target.programId) to Permission.PROGRAM_EDIT
            null -> null
        }
        val permitted =
            targetScope?.let { (scope, permission) -> authorityService.allows(user, permission, scope) } == true
        if (!permitted) authorityService.require(user, Permission.ACTIVITY_EDIT, Scope.activity(activityId))
        relatedLinkRepository.delete(activityId)
    }

    /**
     * 이 활동이나 이 활동의 시리즈를 관련 활동으로 고른 활동들(그 활동의 페이지에 보인다). viewer에게 열리는 것만, 만든 순이다.
     * @throws NotFoundException 없는 활동이거나 viewer에게 열리지 않을 때
     */
    @Throws(NotFoundException::class)
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun pointingToActivity(activityId: ActivityId, viewer: User?): List<PointingView> {
        val target = activityService.get(activityId, viewer)
        return pointing(
            target.program,
            relatedLinkRepository.findPointingTo(activityId, target.program.program.id),
            viewer,
        )
    }

    /**
     * 이 시리즈를 관련 활동으로 고른 활동들(시리즈 페이지에 보인다).
     * @throws NotFoundException 없는 시리즈이거나 viewer에게 열리지 않을 때
     */
    @Throws(NotFoundException::class)
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun pointingToSeries(programId: ProgramId, viewer: User?): List<PointingView> {
        val series = programService.get(programId, viewer)
        return pointing(series, relatedLinkRepository.findPointingTo(null, programId), viewer)
    }

    private fun pointing(target: ProgramView, links: List<RelatedLink>, viewer: User?): List<PointingView> {
        val sources = activityService.findOpenTo(links.map { it.activityId }, viewer)
        return links.sortedBy { it.createdAt }.mapNotNull { link ->
            sources[link.activityId]?.let { PointingView(link, it, sameHost(it.program, target)) }
        }
    }

    // 시리즈의 지금 회차: 모집 중(마감이 가까운 순) → 모집 예정(시작이 가까운 순) → 지난 회차(최근 순, 지난 3년 안). 공개 목록의 프로그램 화면과 같은 순서의 첫째
    private fun current(series: ProgramView, viewer: User?): ActivityRef? = activityService.browse(
        null,
        series.program.id,
        0,
        1,
        viewer,
    ).activities.firstOrNull()?.let(ActivityRef::Summary)

    // 같은 호스트(계약 "같은 호스트가 연 활동이면 이 표시 없이 그 활동의 일부로"): 같은 프로그램이거나, 같은 조직이 열었거나, 같은 사람이 열었다
    private fun sameHost(a: ProgramView, b: ProgramView): Boolean {
        val x = a.program
        val y = b.program
        return x.id == y.id ||
            (x.organizationId != null && x.organizationId == y.organizationId) ||
            (x.openedBy != null && x.openedBy == y.openedBy)
    }

    private fun now() = OffsetDateTime.now(ZoneOffset.UTC)

    private fun seoulNow() = LocalDateTime.now(SEOUL).truncatedTo(ChronoUnit.MINUTES)

    private companion object {
        val SEOUL: ZoneId = ZoneId.of("Asia/Seoul")
    }
}

// 고른 관련 활동: 연결, 대상의 시리즈(활동을 가리키면 그 활동의 프로그램), 대상 활동(시리즈면 지금 회차, 없으면 null), 같은 호스트인지
data class RelatedView(
    val link: RelatedLink,
    val series: ProgramView,
    val activity: ActivityRef?,
    val sameHost: Boolean,
)

// 이 활동 · 시리즈를 고른 활동 하나: 연결, 고른 활동, 같은 호스트인지
data class PointingView(val link: RelatedLink, val activity: ActivityView, val sameHost: Boolean)

// 응답에 싣는 활동: 한 건으로 읽은 것(가리킨 활동) 또는 목록 행으로 읽은 것(시리즈의 지금 회차). 둘 다 목록 행 모양으로 내보낸다
sealed interface ActivityRef {
    data class Full(val view: ActivityView) : ActivityRef

    data class Summary(val view: ActivitySummaryView) : ActivityRef
}
