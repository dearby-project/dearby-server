package io.wid.dearby.application.recommendation

import io.wid.dearby.application.activity.ActivityService
import io.wid.dearby.application.activity.ActivityView
import io.wid.dearby.application.affiliation.AffiliationService
import io.wid.dearby.application.follow.FollowService
import io.wid.dearby.application.participation.BookmarkService
import io.wid.dearby.application.participation.ParticipationService
import io.wid.dearby.application.participation.ParticipationView
import io.wid.dearby.application.profile.ProfileService
import io.wid.dearby.application.recommendation.required.RecommendationRepository
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.activity.ActivityId
import io.wid.dearby.domain.organization.OrganizationId
import io.wid.dearby.domain.participation.SaveType
import io.wid.dearby.domain.profile.Profile
import io.wid.dearby.domain.program.ProgramId
import io.wid.dearby.domain.recommendation.ActivityFacts
import io.wid.dearby.domain.recommendation.QueueInput
import io.wid.dearby.domain.recommendation.QueueWeights
import io.wid.dearby.domain.recommendation.RecommendationSignal
import io.wid.dearby.domain.recommendation.SignalKind
import io.wid.dearby.domain.tag.Tag
import io.wid.dearby.domain.user.User
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit

// 맞춤 대기열(docs/api/recommendation.md, 계약 02 "맞춤 대기열의 추천"). 따로 묻는 설정 없이 프로필(희망 직무 · 현직업 · 지금 상태 · 소속)과
// 활동 기록(내 활동, 찜, 반응 신호)으로 고른다. 카드 하나는 시리즈(프로그램) 하나다(2026-11-23): 후보 활동을 시리즈로 묶고, 카드에는 대표 활동
// (모집 중 → 모집 예정 → 가장 최근 기수)의 모집 상태 · 날짜를 보인다. 오늘(서울) 고른 묶음(시리즈)은 저장해 하루 동안 같은 순서로 이어 보고
// (예전 dearby-api의 discovery_queue와 같다), "더 받기"는 새 시리즈를 먼저, 모자라면 이미 받은 시리즈를 다시 넣어 뒤에 붙인다.
// 후보는 모든 공개 활동(모집 중 · 모집 예정 · 모집 마감 · 끝남, 2026-11-23)이다. 읽을 때마다 그사이 빠질 것(공개에서 빠짐, 내 활동에 신청함,
// 관심 없어요 · 자격 안 됨 · 시리즈 숨기기)을 다시 거르고 대표를 다시 고른다(후보 활동이 남지 않은 시리즈는 빠진다).
// activity · participation · profile · job · affiliation · follow를 한 방향으로 부르고 그쪽은 이 도메인을 모른다. 후보와 기록의 사실(태그 · 조직 사슬)은
// 이 도메인의 저장소가 표를 읽기만 해서 얻는다. 점수와 이유는 domain/recommendation/QueueRules, 취향 유사도의 임베딩은 EmbeddingIndexService가 둔 것을 읽는다.
// 회원의 기록을 재료 원본(QueueSignals)으로 읽는 일만 여기서 하고, 후보 거르기 · 재료 만들기 · 묶음 고르기는 추천 실험실과 함께 쓰는 QueueMaterials · QueueMaterial이다
@Service
class DiscoverQueueService(
    private val recommendationRepository: RecommendationRepository,
    private val activityService: ActivityService,
    private val participationService: ParticipationService,
    private val profileService: ProfileService,
    private val affiliationService: AffiliationService,
    private val followService: FollowService,
    private val bookmarkService: BookmarkService,
    private val queueMaterials: QueueMaterials,
) {

    /**
     * 오늘의 맞춤 대기열. 오늘 묶음이 없으면 size개(시리즈)를 골라 만든다(지난 날짜의 묶음은 지운다).
     * 후보는 모든 공개 활동(모집 중 · 모집 예정 · 모집 마감 · 끝남)에서 신청한 것 · 자격 안 됨 · 관심 없어요를 남긴 시리즈 · 숨긴 시리즈를 뺀 것이다.
     * @throws InvalidInputException size가 1~30 밖일 때
     */
    @Throws(InvalidInputException::class)
    @Transactional(isolation = Isolation.REPEATABLE_READ)
    fun today(user: User, size: Int): DiscoverQueue {
        if (size !in 1..MAX_SIZE) throw InvalidInputException("요청 값이 올바르지 않습니다: size")
        val context = context(user)
        if (recommendationRepository.findQueue(user.id, context.date).isEmpty()) append(user, context, size)
        return read(user, context)
    }

    /**
     * 더 받기(다음 묶음): size개(시리즈)까지 오늘 묶음 뒤에 붙인다. 새 시리즈를 먼저, 모자라면 남은 시리즈를 다시 넣는다(append · reinsert).
     * 붙일 것이 없으면 그대로다.
     * @throws InvalidInputException size가 1~30 밖일 때
     */
    @Throws(InvalidInputException::class)
    @Transactional(isolation = Isolation.REPEATABLE_READ)
    fun refill(user: User, size: Int): DiscoverQueue {
        if (size !in 1..MAX_SIZE) throw InvalidInputException("요청 값이 올바르지 않습니다: size")
        val context = context(user)
        append(user, context, size)
        return read(user, context)
    }

    // 한 번 부를 때의 재료: 오늘(서울), 내 신호, 찜한 활동과 찜한 때, 고를 재료(거른 후보, 활동마다의 시리즈, 점수의 재료. QueueMaterials가
    // 실험실과 함께 쓰는 한 벌로 만든다)
    private class Context(
        val date: LocalDate,
        val signals: List<RecommendationSignal>,
        val bookmarks: Map<ActivityId, OffsetDateTime>,
        val material: QueueMaterial,
    ) {
        val seoulNow: LocalDateTime get() = material.seoulNow
        val series: Map<ProgramId, List<ActivityFacts>> get() = material.series
        val programOf: Map<ActivityId, ProgramId> get() = material.programOf
        val input: QueueInput get() = material.input

        fun rules() = material.rules()
    }

    // 회원의 프로필 · 기록에서 재료 원본(QueueSignals)을 읽고 고를 재료를 만든다. 가중치는 언제나 기본값이다
    private fun context(user: User): Context {
        val seoulNow = LocalDateTime.now(SEOUL).truncatedTo(ChronoUnit.MINUTES)
        val profile = profileService.findProfile(user.id)
        val participations = participationService.all(user.id)
        val signals = recommendationRepository.findSignals(user.id)
        val bookmarks = bookmarkService.bookmarkedAt(user.id)
        val followed = followService.followed(user.id)
        val source = QueueSignals(
            desiredJobs = profile?.desiredJobs.orEmpty(),
            currentJobs = profile?.currentJobs.orEmpty().mapNotNull { it.jobCategoryId },
            applications = applications(participations),
            bookmarks = bookmarks,
            signals = signals,
            memberOrganizations = memberOrganizations(user, profile),
            followedOrganizations = followed.organizations,
            followedPrograms = followed.programs,
        )
        val material = queueMaterials.assemble(
            source,
            OffsetDateTime.now(ZoneOffset.UTC),
            seoulNow,
            QueueWeights(),
            recommendationRepository.findCandidates(seoulNow),
            recommendationRepository::findFacts,
        )
        return Context(seoulNow.toLocalDate(), signals, bookmarks, material)
    }

    // 오늘 묶음 뒤에 고른 시리즈를 붙인다(docs/api/recommendation.md "다음 묶음", QueueMaterial.nextBatch).
    // 관심 이유는 고를 때 새로 짓고, 대표 활동은 고른 때의 것을 남겨 두기만 한다(읽을 때 다시 고른다)
    private fun append(user: User, context: Context, size: Int) {
        recommendationRepository.deleteQueuesBefore(user.id, context.date)
        val stored = recommendationRepository.findQueue(user.id, context.date)
        val picks = context.material.nextBatch(stored, size)
        val start = (stored.maxOfOrNull { it.position } ?: -1) + 1
        val now = context.material.now
        recommendationRepository.appendQueue(
            user.id,
            context.date,
            picks.mapIndexed { index, pick ->
                QueueEntry(start + index, pick.programId, pick.facts.activityId, pick.reasons, now)
            },
            now,
        )
    }

    // 오늘 묶음을 순서대로 읽고 지금 후보 활동이 남지 않은 시리즈는 뺀다. 같은 시리즈가 여러 자리에 있으면 마지막 자리 하나만 둔다.
    // 대표 활동은 지금 후보에서 다시 고른다(대표에 신청 · 자격 안 됨을 남겼거나 모집 상태가 바뀌면 다음 대표). 모집 상태의 날짜 이유도 그 대표로 짓는다.
    // seen은 항목마다 그 자리에 넣은 뒤 그 시리즈의 어느 활동에든 반응(본 것으로 세는 종류)을 남겼는지다(다시 넣은 카드는 다시 보지 않은 것이 된다)
    private fun read(user: User, context: Context): DiscoverQueue {
        val stored = recommendationRepository.findQueue(user.id, context.date).filter { it.programId in context.series }
        val latest = stored.associateBy { it.programId }
        val entries = stored.filter { latest[it.programId] === it }
        val rules = context.rules()
        val representatives = entries.associate {
            it.programId to rules.representative(context.series.getValue(it.programId))
        }
        val views = activityService.find(representatives.values.map { it.activityId }, context.seoulNow)
        // 찜한 때도 본 것으로 세는 반응이다(예전 관심 있어요)
        val reactedAt = (
            context.signals.filter { it.kind in SEEN_KINDS }.map { it.activityId to it.createdAt } +
                context.bookmarks.toList()
            )
            .mapNotNull { (activityId, at) -> context.programOf[activityId]?.let { it to at } }
            .groupBy({ it.first }, { it.second })
            .mapValues { (_, times) -> times.max() }
        val items = entries.mapNotNull { entry ->
            val representative = representatives.getValue(entry.programId)
            views[representative.activityId]?.takeIf { it.program.viewable }?.let {
                val seen = reactedAt[entry.programId]?.let { at -> !at.isBefore(entry.createdAt) } == true
                DiscoverQueueItem(
                    it,
                    representative.tags,
                    entry.reasons + listOfNotNull(rules.statusReason(representative)),
                    representative.activityId in context.bookmarks,
                    seen,
                    entry.programId in context.input.followedPrograms,
                    context.series.getValue(entry.programId).size,
                )
            }
        }
        return DiscoverQueue(context.date, items, items.count { it.seen }, !context.input.empty)
    }

    // 신청(지원함)으로 담은 활동(본인 기록 포함). 참가자(본인 기록의 "참여했어요" 포함)와 호스트의 확인을 기다리는 참여 확인 요청(지난 활동 추가)은
    // 확정된 신청이다(docs/api/recommendation.md "기록의 가중치"). 시각은 처음 담은 때
    private fun applications(participations: List<ParticipationView>): List<QueueApplication> =
        participations.filter { it.participation.saveType == SaveType.APPLIED }.map { view ->
            QueueApplication(
                view.participation.activityId,
                view.state.participant || view.pendingConfirmation,
                view.participation.savedAt,
            )
        }

    // 소속: 기한이 남은 인증한 소속, 동아리 참가 기록으로 생긴 소속, 현직업의 조직
    private fun memberOrganizations(user: User, profile: Profile?): Set<OrganizationId> {
        val affiliations = affiliationService.mine(user)
        return (
            affiliations.verified.filter { !it.expired }.map { it.affiliation.organizationId } +
                affiliations.clubs.map { it.organization.organization.organization.id } +
                profile?.currentJobs.orEmpty().map { it.organizationId }
            ).toSet()
    }

    private companion object {
        val SEOUL: ZoneId = ZoneId.of("Asia/Seoul")
        const val MAX_SIZE = 30

        // 본 것으로 세는 반응(예전과 같다. 찜은 찜한 때로 따로 센다. 자세히 봄은 넘기지 않고 돌아올 수 있어 세지 않는다)
        val SEEN_KINDS = setOf(
            SignalKind.DISMISS,
            SignalKind.HIDE_PROGRAM,
            SignalKind.INELIGIBLE,
            SignalKind.LESS_FIELD,
            SignalKind.COMPLETE,
            SignalKind.SKIP_EARLY,
        )
    }
}

// 맞춤 대기열의 한 장(시리즈 하나): 대표 활동(프로그램 요약 · 모집 상태 포함), 그 시리즈의 분야(분야 덜 보기에 보낼 태그), 고른 이유,
// 내가 대표 활동을 찜했는지, 이 자리에 넣은 뒤 그 시리즈에 반응(찜 포함)을 남겼는지, 그 시리즈를 팔로우했는지, 그 시리즈의 후보 활동 수
data class DiscoverQueueItem(
    val activity: ActivityView,
    val fields: List<Tag>,
    val reasons: List<String>,
    val bookmarked: Boolean,
    val seen: Boolean,
    val programFollowed: Boolean = false,
    val activityCount: Int = 1,
)

// 오늘(서울)의 묶음. seen은 남은 항목 가운데 넣은 뒤 반응한 수, personalized는 프로필이나 기록을 썼는지(false면 대표의 모집 상태 순:
// 모집 중 마감 순 → 모집 예정 시작 순 → 모집 마감 · 끝남 최근 순)
data class DiscoverQueue(
    val date: LocalDate,
    val items: List<DiscoverQueueItem>,
    val seen: Int,
    val personalized: Boolean,
)

// 저장한 대기열 항목 하나(시리즈 하나): 자리(0부터, 더 받기는 뒤에 이어 붙는다), 시리즈, 고른 때의 대표 활동(기록용. 그 활동을 지우면 null,
// 읽을 때는 대표를 다시 고른다), 고른 때의 관심 이유(모집 상태의 날짜 이유는 빼고 저장한다), 넣은 때(한 번에 넣은 묶음은 같은 값이다).
// 다음 묶음이 오늘 받은 시리즈를 다시 넣을 수 있어 같은 시리즈가 여러 자리에 있을 수 있다
data class QueueEntry(
    val position: Int,
    val programId: ProgramId,
    val activityId: ActivityId?,
    val reasons: List<String>,
    val createdAt: OffsetDateTime,
)
