package io.wid.dearby.application.recommendation

import io.wid.dearby.application.job.JobCategoryService
import io.wid.dearby.application.recommendation.required.RecommendationRepository
import io.wid.dearby.domain.activity.ActivityId
import io.wid.dearby.domain.job.JobCategoryId
import io.wid.dearby.domain.job.JobCategoryPath
import io.wid.dearby.domain.organization.OrganizationId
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
import io.wid.dearby.domain.recommendation.QueueWeights
import io.wid.dearby.domain.recommendation.RecommendationSignal
import io.wid.dearby.domain.recommendation.SignalKind
import org.springframework.stereotype.Component
import java.time.LocalDateTime
import java.time.OffsetDateTime

/**
 * 맞춤 대기열의 재료 원본(docs/api/recommendation.md "관심의 재료"): 희망 직무 · 현직업으로 고른 직무 분류, 신청 기록(확정 여부와 처음 담은 때),
 * 찜과 찜한 때, 반응 신호(신청 취소 포함), 소속, 팔로우한 조직 · 시리즈. 실제 대기열은 회원의 기록에서(DiscoverQueueService), 추천 실험실은
 * 요청의 가상 프로필에서(RecommendationLabService) 이것을 만들고 그 뒤는 같은 코드(QueueMaterials · QueueRules)를 지난다.
 * jobTerms는 실험실만 쓴다: 직무 분류 없이 글로 넣은 직무 낱말(분류의 낱말 뒤에 붙는다. 임베딩은 없다)
 */
data class QueueSignals(
    val desiredJobs: List<JobCategoryId> = emptyList(),
    val currentJobs: List<JobCategoryId> = emptyList(),
    val applications: List<QueueApplication> = emptyList(),
    val bookmarks: Map<ActivityId, OffsetDateTime> = emptyMap(),
    val signals: List<RecommendationSignal> = emptyList(),
    val memberOrganizations: Set<OrganizationId> = emptySet(),
    val followedOrganizations: Set<OrganizationId> = emptySet(),
    val followedPrograms: Set<ProgramId> = emptySet(),
    val jobTerms: List<JobTerm> = emptyList(),
)

// 신청(지원함)으로 담은 활동 하나: 확정된 신청인지(참가자 · 본인 기록의 "참여했어요" · 참여 확인 요청), 처음 담은 때
data class QueueApplication(val activityId: ActivityId, val confirmed: Boolean, val at: OffsetDateTime)

// 후보에서 빠진 까닭: 신청한 활동, 자격 안 됨을 남긴 활동, 관심 없어요를 남긴 시리즈, 숨긴 시리즈(앞의 것이 먼저)
enum class QueueExclusion { APPLIED, INELIGIBLE, DISMISSED, HIDDEN_PROGRAM }

/**
 * 한 번 고를 때의 재료: 거른 후보(활동), 빠진 공개 활동과 까닭, 활동마다의 시리즈(기록 · 후보), 점수의 재료(QueueInput)와 가중치.
 * nextBatch가 "오늘 묶음 뒤에 붙일 다음 묶음"을 고른다(실제 대기열의 처음 묶음 · 다음 묶음과 실험실이 같은 함수를 부른다)
 */
class QueueMaterial(
    val now: OffsetDateTime,
    val seoulNow: LocalDateTime,
    val candidates: List<ActivityFacts>,
    val excluded: List<Pair<ActivityFacts, QueueExclusion>>,
    val programOf: Map<ActivityId, ProgramId>,
    val input: QueueInput,
    val weights: QueueWeights,
) {
    // 후보 활동을 시리즈로 묶은 것
    val series: Map<ProgramId, List<ActivityFacts>> = candidates.groupBy { it.programId }

    fun rules() = QueueRules(input, now, seoulNow, candidates, weights)

    /**
     * 지금까지 받은 묶음(stored, 자리 순) 뒤에 붙일 다음 묶음(docs/api/recommendation.md "다음 묶음").
     * 1. 아직 받지 않은 시리즈를 점수 순으로(MMR은 지금 묶음의 마지막 카드를 이미 고른 카드로 둔다: 묶음 경계에서도 비슷한 시리즈가 연달아 나오지 않게).
     * 2. 그것으로 size를 못 채우면 남은 시리즈(이미 받은 시리즈)를 다시 넣는다(reinsert).
     * 후보가 하나도 없으면 빈 목록이다. 처음 묶음은 stored가 빈 것이다
     */
    fun nextBatch(stored: List<QueueEntry>, size: Int, rules: QueueRules = rules()): List<QueuePick> {
        val received = stored.mapTo(HashSet()) { it.programId }
        val last = listOfNotNull(stored.lastOrNull()?.programId)
        val fresh = rules.pick(candidates.filter { it.programId !in received }, size, after = last)
        return if (fresh.size >= size || stored.isEmpty()) fresh else reinsert(rules, stored, fresh, size)
    }

    // 다시 넣기: 새 시리즈(fresh) 뒤를 남은 시리즈로 채워 이번 묶음을 돌려준다. 지금 신호로 다시 점수 매기고, 오늘 마지막으로 넣은 때가 이른 시리즈부터
    // 고른다(바로 앞 묶음이 맨 뒤. 같은 때끼리는 점수 순). 그래서 시리즈가 size보다 많으면 묶음마다 돌아가며 나오고, 적으면 남은 시리즈가 모두 든다.
    // 방금 마지막으로 본 카드(지금 목록의 마지막 시리즈)는 첫 자리에 두지 않고 둘째로 미룬다. 그 카드 하나뿐이면 다시 넣지 않는다(같은 카드 한 장이 되풀이되지 않게)
    private fun reinsert(
        rules: QueueRules,
        stored: List<QueueEntry>,
        fresh: List<QueuePick>,
        size: Int,
    ): List<QueuePick> {
        val picked = fresh.mapTo(HashSet()) { it.programId }
        val shownAt = stored.groupBy { it.programId }.mapValues { (_, entries) -> entries.maxOf { it.createdAt } }
        val batch = fresh + rules.pick(
            candidates.filter { it.programId !in picked },
            size - fresh.size,
            shownAt,
            listOfNotNull(stored.lastOrNull()?.programId) + fresh.map { it.programId },
        )
        val lastCard = stored.lastOrNull { it.programId in series }?.programId
        return when {
            lastCard == null || batch.firstOrNull()?.programId != lastCard -> batch
            batch.size == 1 -> emptyList()
            else -> listOf(batch[1], batch[0]) + batch.drop(2)
        }
    }
}

/**
 * 재료 원본(QueueSignals)에서 한 번 고를 때의 재료(QueueMaterial)를 만든다. 실제 대기열과 추천 실험실이 함께 쓰는 한 벌이다:
 * 후보 거르기, 기록의 가중치, 직무 낱말 · 직무 임베딩, 조직 사슬, 활동 임베딩을 여기서만 정한다.
 * listed는 공개 활동 모두(RecommendationRepository.findCandidates), facts는 기록 · 신호의 활동 사실을 읽는 길이다(실제 대기열은 모든 활동,
 * 실험실은 공개 활동 안에서만). useEmbeddings가 false면 임베딩 없이(취향 유사도는 낱말만, MMR은 순서를 바꾸지 않는다) 고른다(실험실만)
 */
@Component
class QueueMaterials(
    private val recommendationRepository: RecommendationRepository,
    private val jobCategoryService: JobCategoryService,
    private val embeddingIndexService: EmbeddingIndexService,
) {

    @Suppress("LongParameterList") // 고를 때의 재료(원본 · 시각 · 가중치 · 후보 · 사실 읽기 · 임베딩 여부)가 저마다 한 자리다
    fun assemble(
        signals: QueueSignals,
        now: OffsetDateTime,
        seoulNow: LocalDateTime,
        weights: QueueWeights,
        listed: List<ActivityFacts>,
        facts: (Collection<ActivityId>) -> List<ActivityFacts>,
        useEmbeddings: Boolean = true,
    ): QueueMaterial {
        val history = facts(
            (
                signals.applications.map {
                    it.activityId
                } + signals.signals.map { it.activityId } + signals.bookmarks.keys
                )
                .distinct(),
        ).associateBy { it.activityId }
        val removed = removedPrograms(signals.signals, history)
        val judged = listed.map { it to exclusion(it, signals, removed) }
        val candidates = judged.filter { it.second == null }.map { it.first }
        val organizations = recommendationRepository.findOrganizationChains(
            (candidates + history.values).flatMap { listOfNotNull(it.organizationId, it.registeredOrganizationId) } +
                signals.memberOrganizations,
        )
        val jobPaths = jobCategoryService.findPaths(signals.desiredJobs + signals.currentJobs)
        val input = QueueInput(
            jobTerms = jobTerms(signals, jobPaths, weights.affinity) + signals.jobTerms,
            history = history(signals, history, weights.history),
            lessFields = signals.signals.filter { it.kind == SignalKind.LESS_FIELD }
                .mapNotNull { signal -> signal.tagId?.let { it to signal.createdAt } },
            memberOrganizations = signals.memberOrganizations,
            organizations = organizations,
            followedOrganizations = signals.followedOrganizations,
            followedPrograms = signals.followedPrograms,
            embeddings = if (useEmbeddings) {
                EmbeddingInput(
                    embeddingIndexService.activityVectors(candidates.map { it.activityId } + history.keys),
                    jobVectors(signals, jobPaths, weights.affinity),
                )
            } else {
                EmbeddingInput.NONE
            },
        )
        return QueueMaterial(
            now,
            seoulNow,
            candidates,
            judged.mapNotNull { (facts, reason) -> reason?.let { facts to it } },
            (history.values + candidates).associate { it.activityId to it.programId },
            input,
            weights,
        )
    }

    // 관심 없어요(DISMISS)나 시리즈 숨기기(HIDE_PROGRAM)를 남긴 활동의 시리즈와 그 까닭(둘 다면 관심 없어요). 관심 없어요는 2026-11-23부터 그 시리즈를
    // 다시 보이지 않는다(카드 하나가 시리즈 하나라 시리즈 숨기기와 같은 결과다. 신호는 그대로 활동 id로 받는다)
    private fun removedPrograms(
        signals: List<RecommendationSignal>,
        facts: Map<ActivityId, ActivityFacts>,
    ): Map<ProgramId, QueueExclusion> {
        val removed = HashMap<ProgramId, QueueExclusion>()
        signals.forEach { signal ->
            val reason = when (signal.kind) {
                SignalKind.DISMISS -> QueueExclusion.DISMISSED
                SignalKind.HIDE_PROGRAM -> QueueExclusion.HIDDEN_PROGRAM
                else -> return@forEach
            }
            facts[signal.activityId]?.programId?.let { removed.merge(it, reason, ::minOf) }
        }
        return removed
    }

    // 이미 신청한 활동(지원함, 본인 기록 포함), 자격 안 됨을 남긴 활동, 관심 없어요 · 시리즈 숨기기를 남긴 시리즈의 활동을 뺀다(빼는 까닭, 남으면 null).
    // 찜 · 캘린더에만으로 담은 활동은 빼지 않는다(계약 "이미 신청한 활동은 빼고")
    private fun exclusion(
        candidate: ActivityFacts,
        signals: QueueSignals,
        removed: Map<ProgramId, QueueExclusion>,
    ): QueueExclusion? = when {
        signals.applications.any { it.activityId == candidate.activityId } -> QueueExclusion.APPLIED

        signals.signals.any { it.activityId == candidate.activityId && it.kind == SignalKind.INELIGIBLE } ->
            QueueExclusion.INELIGIBLE

        else -> removed[candidate.programId]
    }

    // 기록이 없을 때의 취향(docs/api/recommendation.md "취향 유사도"): 희망 직무(1.0) · 현직업(0.7)의 직무 분류 임베딩. 임베딩이 없는 분류는 빠진다
    private fun jobVectors(
        signals: QueueSignals,
        paths: Map<JobCategoryId, JobCategoryPath>,
        weights: QueueWeights.Affinity,
    ): List<JobVector> {
        val desired = signals.desiredJobs.map { it to true }
        val current = signals.currentJobs.map { it to false }
        if (desired.isEmpty() && current.isEmpty()) return emptyList()
        val vectors = embeddingIndexService.jobCategoryVectors((desired + current).map { it.first }.distinct())
        return (desired + current).mapNotNull { (id, isDesired) ->
            val vector = vectors[id] ?: return@mapNotNull null
            val name = paths[id]?.category?.name?.ko ?: return@mapNotNull null
            JobVector(JobSource(isDesired, name), vector, if (isDesired) weights.desiredJob else weights.currentJob)
        }
    }

    // 희망 직무와 현직업의 직무 분류에서 낱말을 뽑는다: 고른 분류의 이름(한국어 · 영어)과 별칭, 그 조상의 이름
    private fun jobTerms(
        signals: QueueSignals,
        paths: Map<JobCategoryId, JobCategoryPath>,
        weights: QueueWeights.Affinity,
    ): List<JobTerm> {
        // 이유에는 회원이 고른 분류의 한국어 이름을 쓴다(조상 낱말로 맞아도 고른 분류를 보인다)
        fun terms(id: JobCategoryId, desired: Boolean, own: Double, ancestor: Double): List<JobTerm> {
            val path = paths[id] ?: return emptyList()
            val category = path.category
            val source = JobSource(desired, category.name.ko)
            return (listOfNotNull(category.name.ko, category.name.en) + category.aliases)
                .map { JobTerm(it, own, source) } +
                path.ancestors.flatMap { listOfNotNull(it.name.ko, it.name.en) }.map { JobTerm(it, ancestor, source) }
        }
        return signals.desiredJobs.flatMap { terms(it, true, weights.desiredJob, weights.desiredJobAncestor) } +
            signals.currentJobs.flatMap { terms(it, false, weights.currentJob, weights.currentJobAncestor) }
    }

    // 활동 기록: 신청한 활동마다 하나(확정된 신청 1.0 · 신청 0.7, 시각은 처음 담은 때), 찜(0.4, 시각은 찜한 때)과 반응 신호(신청 취소 포함)
    private fun history(
        signals: QueueSignals,
        facts: Map<ActivityId, ActivityFacts>,
        weights: QueueWeights.History,
    ): List<HistoryEvent> {
        // 참가자(본인 기록의 "참여했어요" 포함)와 호스트의 확인을 기다리는 참여 확인 요청(지난 활동 추가)은 확정된 신청이다:
        // 회원이 참여했다고 남긴 기록이라 취향의 근거로는 확정과 같다(docs/api/recommendation.md "기록의 가중치")
        val records = signals.applications.mapNotNull { application ->
            val activityFacts = facts[application.activityId] ?: return@mapNotNull null
            val (weight, relation) = if (application.confirmed) {
                weights.confirmed to ProgramRelation.CONFIRMED
            } else {
                weights.applied to ProgramRelation.APPLIED
            }
            HistoryEvent(activityFacts, weight, application.at, relation)
        }
        val bookmarked = signals.bookmarks.mapNotNull { (activityId, at) ->
            facts[activityId]?.let { HistoryEvent(it, weights.bookmark, at, ProgramRelation.BOOKMARKED) }
        }
        val reactions = signals.signals.mapNotNull { signal ->
            val weight = signalWeight(signal.kind, weights) ?: return@mapNotNull null
            val activityFacts = facts[signal.activityId] ?: return@mapNotNull null
            HistoryEvent(activityFacts, weight, signal.createdAt, null, taste = signal.kind in TASTE_NEGATIVE_KINDS)
        }
        return records + bookmarked + reactions
    }

    // 관심에 더하는 신호의 가중치. LESS_FIELD는 분야 감점으로 따로, HIDE_PROGRAM · INELIGIBLE은 빼기만 한다(null)
    private fun signalWeight(kind: SignalKind, weights: QueueWeights.History): Double? = when (kind) {
        SignalKind.COMPLETE -> weights.complete
        SignalKind.OPEN_DETAIL -> weights.openDetail
        SignalKind.SKIP_EARLY -> weights.skipEarly
        SignalKind.DISMISS -> weights.dismiss
        SignalKind.REMOVE -> weights.cancelled
        SignalKind.LESS_FIELD, SignalKind.HIDE_PROGRAM, SignalKind.INELIGIBLE -> null
    }

    private companion object {
        // 취향 벡터의 부정 기록(계약 02 "취향 유사도": 관심 없어요 · 신청 취소)
        val TASTE_NEGATIVE_KINDS = setOf(SignalKind.DISMISS, SignalKind.REMOVE)
    }
}
