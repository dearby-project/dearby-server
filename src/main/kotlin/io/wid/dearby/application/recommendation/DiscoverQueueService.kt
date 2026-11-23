package io.wid.dearby.application.recommendation

import io.wid.dearby.application.activity.ActivityService
import io.wid.dearby.application.activity.ActivityView
import io.wid.dearby.application.affiliation.AffiliationService
import io.wid.dearby.application.follow.FollowService
import io.wid.dearby.application.job.JobCategoryService
import io.wid.dearby.application.participation.BookmarkService
import io.wid.dearby.application.participation.ParticipationService
import io.wid.dearby.application.participation.ParticipationView
import io.wid.dearby.application.profile.ProfileService
import io.wid.dearby.application.recommendation.required.RecommendationRepository
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.activity.ActivityId
import io.wid.dearby.domain.job.JobCategoryId
import io.wid.dearby.domain.job.JobCategoryPath
import io.wid.dearby.domain.organization.OrganizationId
import io.wid.dearby.domain.participation.SaveType
import io.wid.dearby.domain.profile.Profile
import io.wid.dearby.domain.program.ProgramId
import io.wid.dearby.domain.recommendation.ActivityFacts
import io.wid.dearby.domain.recommendation.EmbeddingInput
import io.wid.dearby.domain.recommendation.HistoryEvent
import io.wid.dearby.domain.recommendation.JobSource
import io.wid.dearby.domain.recommendation.JobTerm
import io.wid.dearby.domain.recommendation.JobVector
import io.wid.dearby.domain.recommendation.ProgramRelation
import io.wid.dearby.domain.recommendation.QueueInput
import io.wid.dearby.domain.recommendation.QueuePick
import io.wid.dearby.domain.recommendation.QueueRules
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
// 이 도메인의 저장소가 표를 읽기만 해서 얻는다. 점수와 이유는 domain/recommendation/QueueRules, 취향 유사도의 임베딩은 EmbeddingIndexService가 둔 것을 읽는다
@Service
class DiscoverQueueService(
    private val recommendationRepository: RecommendationRepository,
    private val activityService: ActivityService,
    private val participationService: ParticipationService,
    private val profileService: ProfileService,
    private val jobCategoryService: JobCategoryService,
    private val affiliationService: AffiliationService,
    private val followService: FollowService,
    private val bookmarkService: BookmarkService,
    private val embeddingIndexService: EmbeddingIndexService,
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

    // 한 번 부를 때의 재료: 오늘(서울), 시각, 내 신호, 찜한 활동과 찜한 때, 거른 후보, 활동마다의 시리즈(기록 · 신호 · 찜 · 후보), 점수의 재료
    private class Context(
        val date: LocalDate,
        val now: OffsetDateTime,
        val seoulNow: LocalDateTime,
        val signals: List<RecommendationSignal>,
        val bookmarks: Map<ActivityId, OffsetDateTime>,
        val candidates: List<ActivityFacts>,
        val programOf: Map<ActivityId, ProgramId>,
        val input: QueueInput,
    ) {
        // 후보 활동을 시리즈로 묶은 것
        val series: Map<ProgramId, List<ActivityFacts>> = candidates.groupBy { it.programId }

        fun rules() = QueueRules(input, now, seoulNow, candidates)
    }

    private fun context(user: User): Context {
        val seoulNow = LocalDateTime.now(SEOUL).truncatedTo(ChronoUnit.MINUTES)
        val profile = profileService.findProfile(user.id)
        val participations = participationService.all(user.id)
        val signals = recommendationRepository.findSignals(user.id)
        val bookmarks = bookmarkService.bookmarkedAt(user.id)
        val facts = recommendationRepository.findFacts(
            (participations.map { it.participation.activityId } + signals.map { it.activityId } + bookmarks.keys)
                .distinct(),
        ).associateBy { it.activityId }
        val members = memberOrganizations(user, profile)
        val followed = followService.followed(user.id)
        val removed = removedPrograms(signals, facts)
        val candidates = recommendationRepository.findCandidates(seoulNow)
            .filter { allowed(it, participations, signals, removed) }
        val organizations = recommendationRepository.findOrganizationChains(
            (candidates + facts.values).flatMap { listOfNotNull(it.organizationId, it.registeredOrganizationId) } +
                members,
        )
        val jobPaths = jobPaths(profile)
        val input = QueueInput(
            jobTerms = jobTerms(profile, jobPaths),
            history = history(participations, bookmarks, signals, facts),
            lessFields = signals.filter { it.kind == SignalKind.LESS_FIELD }
                .mapNotNull { signal -> signal.tagId?.let { it to signal.createdAt } },
            memberOrganizations = members,
            organizations = organizations,
            followedOrganizations = followed.organizations,
            followedPrograms = followed.programs,
            embeddings = EmbeddingInput(
                embeddingIndexService.activityVectors(candidates.map { it.activityId } + facts.keys),
                jobVectors(profile, jobPaths),
            ),
        )
        return Context(
            seoulNow.toLocalDate(),
            OffsetDateTime.now(ZoneOffset.UTC),
            seoulNow,
            signals,
            bookmarks,
            candidates,
            (facts.values + candidates).associate { it.activityId to it.programId },
            input,
        )
    }

    // 오늘 묶음 뒤에 고른 시리즈를 붙인다(docs/api/recommendation.md "다음 묶음").
    // 1. 오늘 아직 받지 않은 시리즈를 점수 순으로.
    // 2. 그것으로 size를 못 채우면 남은 시리즈(오늘 이미 받은 시리즈)를 다시 넣는다(reinsert).
    // 후보가 하나도 없으면 아무것도 붙이지 않는다. 관심 이유는 고를 때 새로 짓고, 대표 활동은 고른 때의 것을 남겨 두기만 한다(읽을 때 다시 고른다)
    private fun append(user: User, context: Context, size: Int) {
        recommendationRepository.deleteQueuesBefore(user.id, context.date)
        val stored = recommendationRepository.findQueue(user.id, context.date)
        val received = stored.mapTo(HashSet()) { it.programId }
        val rules = context.rules()
        // MMR은 이번 묶음 바로 앞의 카드(지금 묶음의 마지막 자리)를 이미 고른 카드로 둔다: 묶음 경계에서도 비슷한 시리즈가 연달아 나오지 않게
        val last = listOfNotNull(stored.lastOrNull()?.programId)
        val fresh = rules.pick(context.candidates.filter { it.programId !in received }, size, after = last)
        val picks = if (fresh.size >= size || stored.isEmpty()) fresh else reinsert(context, rules, stored, fresh, size)
        val start = (stored.maxOfOrNull { it.position } ?: -1) + 1
        recommendationRepository.appendQueue(
            user.id,
            context.date,
            picks.mapIndexed { index, pick ->
                QueueEntry(start + index, pick.programId, pick.facts.activityId, pick.reasons, context.now)
            },
            context.now,
        )
    }

    // 다시 넣기: 새 시리즈(fresh) 뒤를 남은 시리즈로 채워 이번 묶음을 돌려준다. 지금 신호로 다시 점수 매기고, 오늘 마지막으로 넣은 때가 이른 시리즈부터
    // 고른다(바로 앞 묶음이 맨 뒤. 같은 때끼리는 점수 순). 그래서 시리즈가 size보다 많으면 묶음마다 돌아가며 나오고, 적으면 남은 시리즈가 모두 든다.
    // 방금 마지막으로 본 카드(지금 목록의 마지막 시리즈)는 첫 자리에 두지 않고 둘째로 미룬다. 그 카드 하나뿐이면 다시 넣지 않는다(같은 카드 한 장이 되풀이되지 않게)
    private fun reinsert(
        context: Context,
        rules: QueueRules,
        stored: List<QueueEntry>,
        fresh: List<QueuePick>,
        size: Int,
    ): List<QueuePick> {
        val picked = fresh.mapTo(HashSet()) { it.programId }
        val shownAt = stored.groupBy { it.programId }.mapValues { (_, entries) -> entries.maxOf { it.createdAt } }
        val batch = fresh + rules.pick(
            context.candidates.filter { it.programId !in picked },
            size - fresh.size,
            shownAt,
            listOfNotNull(stored.lastOrNull()?.programId) + fresh.map { it.programId },
        )
        val lastCard = stored.lastOrNull { it.programId in context.series }?.programId
        return when {
            lastCard == null || batch.firstOrNull()?.programId != lastCard -> batch
            batch.size == 1 -> emptyList()
            else -> listOf(batch[1], batch[0]) + batch.drop(2)
        }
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

    // 관심 없어요(DISMISS)나 시리즈 숨기기(HIDE_PROGRAM)를 남긴 활동의 시리즈. 관심 없어요는 2026-11-23부터 그 시리즈를 다시 보이지 않는다
    // (카드 하나가 시리즈 하나라 시리즈 숨기기와 같은 결과다. 신호는 그대로 활동 id로 받는다)
    private fun removedPrograms(
        signals: List<RecommendationSignal>,
        facts: Map<ActivityId, ActivityFacts>,
    ): Set<ProgramId> = signals.filter { it.kind == SignalKind.DISMISS || it.kind == SignalKind.HIDE_PROGRAM }
        .mapNotNullTo(HashSet()) { facts[it.activityId]?.programId }

    // 이미 신청한 활동(지원함, 본인 기록 포함), 자격 안 됨을 남긴 활동, 관심 없어요 · 시리즈 숨기기를 남긴 시리즈의 활동을 뺀다.
    // 찜 · 캘린더에만으로 담은 활동은 빼지 않는다(계약 "이미 신청한 활동은 빼고")
    private fun allowed(
        candidate: ActivityFacts,
        participations: List<ParticipationView>,
        signals: List<RecommendationSignal>,
        removed: Set<ProgramId>,
    ): Boolean {
        if (candidate.programId in removed) return false
        val applied = participations.any {
            it.participation.activityId == candidate.activityId && it.participation.saveType == SaveType.APPLIED
        }
        if (applied) return false
        return signals.none { it.activityId == candidate.activityId && it.kind == SignalKind.INELIGIBLE }
    }

    // 희망 직무와 현직업에서 고른 직무 분류와 그 조상
    private fun jobPaths(profile: Profile?): Map<JobCategoryId, JobCategoryPath> = if (profile == null) {
        emptyMap()
    } else {
        jobCategoryService.findPaths(profile.desiredJobs + profile.currentJobs.mapNotNull { it.jobCategoryId })
    }

    // 기록이 없을 때의 취향(docs/api/recommendation.md "취향 유사도"): 희망 직무(1.0) · 현직업(0.7)의 직무 분류 임베딩. 임베딩이 없는 분류는 빠진다
    private fun jobVectors(profile: Profile?, paths: Map<JobCategoryId, JobCategoryPath>): List<JobVector> {
        if (profile == null) return emptyList()
        val desired = profile.desiredJobs.map { it to true }
        val current = profile.currentJobs.mapNotNull { it.jobCategoryId }.map { it to false }
        val vectors = embeddingIndexService.jobCategoryVectors((desired + current).map { it.first }.distinct())
        return (desired + current).mapNotNull { (id, isDesired) ->
            val vector = vectors[id] ?: return@mapNotNull null
            val name = paths[id]?.category?.name?.ko ?: return@mapNotNull null
            JobVector(
                JobSource(isDesired, name),
                vector,
                if (isDesired) QueueRules.DESIRED_JOB else QueueRules.CURRENT_JOB,
            )
        }
    }

    // 희망 직무와 현직업의 직무 분류에서 낱말을 뽑는다: 고른 분류의 이름(한국어 · 영어)과 별칭, 그 조상의 이름
    private fun jobTerms(profile: Profile?, paths: Map<JobCategoryId, JobCategoryPath>): List<JobTerm> {
        if (profile == null) return emptyList()
        val current = profile.currentJobs.mapNotNull { it.jobCategoryId }

        // 이유에는 회원이 고른 분류의 한국어 이름을 쓴다(조상 낱말로 맞아도 고른 분류를 보인다)
        fun terms(id: JobCategoryId, desired: Boolean, own: Double, ancestor: Double): List<JobTerm> {
            val path = paths[id] ?: return emptyList()
            val category = path.category
            val source = JobSource(desired, category.name.ko)
            return (listOfNotNull(category.name.ko, category.name.en) + category.aliases)
                .map { JobTerm(it, own, source) } +
                path.ancestors.flatMap { listOfNotNull(it.name.ko, it.name.en) }.map { JobTerm(it, ancestor, source) }
        }
        return profile.desiredJobs.flatMap {
            terms(it, true, QueueRules.DESIRED_JOB, QueueRules.DESIRED_JOB_ANCESTOR)
        } + current.flatMap { terms(it, false, QueueRules.CURRENT_JOB, QueueRules.CURRENT_JOB_ANCESTOR) }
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

    // 활동 기록: 신청한 활동마다 하나(확정된 신청 1.0 · 신청 0.7, 시각은 처음 담은 때), 찜(0.4, 시각은 찜한 때)과 반응 신호(신청 취소 포함)
    private fun history(
        participations: List<ParticipationView>,
        bookmarks: Map<ActivityId, OffsetDateTime>,
        signals: List<RecommendationSignal>,
        facts: Map<ActivityId, ActivityFacts>,
    ): List<HistoryEvent> {
        val records = participations.filter { it.participation.saveType == SaveType.APPLIED }.mapNotNull { view ->
            val activityFacts = facts[view.participation.activityId] ?: return@mapNotNull null
            // 참가자(본인 기록의 "참여했어요" 포함)와 호스트의 확인을 기다리는 참여 확인 요청(지난 활동 추가)은 확정된 신청이다:
            // 회원이 참여했다고 남긴 기록이라 취향의 근거로는 확정과 같다(docs/api/recommendation.md "기록의 가중치")
            val (weight, relation) = if (view.state.participant || view.pendingConfirmation) {
                QueueRules.CONFIRMED to ProgramRelation.CONFIRMED
            } else {
                QueueRules.APPLIED to ProgramRelation.APPLIED
            }
            HistoryEvent(activityFacts, weight, view.participation.savedAt, relation)
        }
        val bookmarked = bookmarks.mapNotNull { (activityId, at) ->
            facts[activityId]?.let { HistoryEvent(it, QueueRules.BOOKMARK, at, ProgramRelation.BOOKMARKED) }
        }
        val reactions = signals.mapNotNull { signal ->
            val weight = SIGNAL_WEIGHTS[signal.kind] ?: return@mapNotNull null
            val activityFacts = facts[signal.activityId] ?: return@mapNotNull null
            HistoryEvent(activityFacts, weight, signal.createdAt, null, taste = signal.kind in TASTE_NEGATIVE_KINDS)
        }
        return records + bookmarked + reactions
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

        // 관심에 더하는 신호. LESS_FIELD는 분야 감점으로 따로, HIDE_PROGRAM · INELIGIBLE은 빼기만 한다
        val SIGNAL_WEIGHTS = mapOf(
            SignalKind.COMPLETE to QueueRules.COMPLETE,
            SignalKind.OPEN_DETAIL to QueueRules.OPEN_DETAIL,
            SignalKind.SKIP_EARLY to QueueRules.SKIP_EARLY,
            SignalKind.DISMISS to QueueRules.DISMISS,
            SignalKind.REMOVE to QueueRules.CANCELLED,
        )

        // 취향 벡터의 부정 기록(계약 02 "취향 유사도": 관심 없어요 · 신청 취소)
        val TASTE_NEGATIVE_KINDS = setOf(SignalKind.DISMISS, SignalKind.REMOVE)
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
