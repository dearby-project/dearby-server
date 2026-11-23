package io.wid.dearby.application.recommendation

import io.wid.dearby.application.job.JobCategoryNode
import io.wid.dearby.application.job.JobCategoryService
import io.wid.dearby.application.recommendation.required.RecommendationRepository
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.activity.ActivityId
import io.wid.dearby.domain.job.JobCategoryId
import io.wid.dearby.domain.organization.OrganizationId
import io.wid.dearby.domain.program.ProgramId
import io.wid.dearby.domain.recommendation.ActivityFacts
import io.wid.dearby.domain.recommendation.JobSource
import io.wid.dearby.domain.recommendation.JobTerm
import io.wid.dearby.domain.recommendation.OrganizationNode
import io.wid.dearby.domain.recommendation.QueuePick
import io.wid.dearby.domain.recommendation.QueueRules
import io.wid.dearby.domain.recommendation.QueueWeights
import io.wid.dearby.domain.recommendation.RankedSeries
import io.wid.dearby.domain.recommendation.RecommendationSignal
import io.wid.dearby.domain.recommendation.SignalKind
import io.wid.dearby.domain.recommendation.TasteSource
import io.wid.dearby.domain.tag.TagId
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import java.util.UUID

/**
 * 추천 실험실의 시뮬레이션(docs/api/recommendation.md "추천 시뮬레이션", 계약 02 "추천 실험실의 시뮬레이션", 2026-11-24).
 * 요청의 가상 프로필을 재료 원본(QueueSignals)으로 바꾼 뒤로는 실제 대기열과 같은 코드(QueueMaterials.assemble → QueueMaterial.nextBatch →
 * QueueRules)를 지난다. 다른 것은 셋뿐이다: 가중치를 바꿀 수 있고, 임베딩을 끌 수 있고, 기록 · 팔로우 · 소속은 공개 활동과 그 조직 안에서만 받는다.
 * 실제 회원의 정보는 읽지 않고(회원 id가 없다) 아무것도 저장하지 않는다(읽기 전용 트랜잭션). 돌려주는 것은 공개 활동의 공개 정보뿐이다
 */
@Service
class RecommendationLabService(
    private val recommendationRepository: RecommendationRepository,
    private val queueMaterials: QueueMaterials,
    private val embeddingIndexService: EmbeddingIndexService,
    private val jobCategoryService: JobCategoryService,
) {

    // 기본 가중치와 계산의 바탕(규칙 판, 임베딩 모델과 채워진 정도)
    @Transactional(readOnly = true)
    fun defaults(): LabDefaults {
        val listed = recommendationRepository.findCandidates(seoulNow())
        return LabDefaults(QueueRules.VERSION, QueueWeights(), embedding(listed, true))
    }

    // 가상 프로필에 넣을 선택지: 공개 활동(후보 전체)과 그 조직 사슬
    @Transactional(readOnly = true)
    fun catalog(): LabCatalog {
        val seoulNow = seoulNow()
        val listed = recommendationRepository.findCandidates(seoulNow)
        return LabCatalog(seoulNow, listed, publicOrganizations(listed))
    }

    /**
     * 가상 프로필 · 가중치로 다음 묶음을 고른다. received는 앞에서 받은 묶음(차례대로, 시리즈 id)이고 비면 처음 묶음이다.
     * @throws InvalidInputException 가중치가 범위 밖, size가 1~30 밖, 며칠 전 · 낱말 무게가 범위 밖, 한 활동에 신청 · 찜이 겹치거나 같은 기록이 두 번일 때
     */
    @Throws(InvalidInputException::class)
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun simulate(request: LabRequest): LabSimulation {
        validate(request)
        val now = OffsetDateTime.now(ZoneOffset.UTC)
        val seoulNow = seoulNow()
        val listed = recommendationRepository.findCandidates(seoulNow)
        val byActivity = listed.associateBy { it.activityId }
        val programs = listed.mapTo(HashSet()) { it.programId }
        val organizations = publicOrganizations(listed)
        val profile = request.profile
        val jobs = jobCategoryService.findPaths(profile.desiredJobs + profile.currentJobs).keys
        val tags = listed.flatMap { it.tags }.mapTo(HashSet()) { it.id }
        val ignored = LabIgnored(
            activityIds = profile.history.map { it.activityId }.filter { it !in byActivity }.distinct(),
            programIds = (profile.followedPrograms + request.received.flatten()).filter { it !in programs }.distinct(),
            organizationIds = (profile.memberOrganizations + profile.followedOrganizations)
                .filter { it !in organizations }.distinct(),
            jobCategoryIds = (profile.desiredJobs + profile.currentJobs).filter { it !in jobs }.distinct(),
            tagIds = profile.lessFields.map { it.tagId }.filter { it !in tags }.distinct(),
        )
        val signals = signals(profile, now, ignored)
        val material = queueMaterials.assemble(
            signals,
            now,
            seoulNow,
            request.weights,
            listed,
            { ids -> ids.mapNotNull(byActivity::get) },
            request.useEmbeddings,
        )
        val rules = material.rules()
        val received = request.received.map { batch -> batch.filter { it in programs } }
        val batch = material.nextBatch(stored(received, now), request.size, rules)
        val receivedPrograms = received.flatten().toSet()
        return LabSimulation(
            seoulNow = seoulNow,
            version = QueueRules.VERSION,
            weights = request.weights,
            embedding = embedding(listed, request.useEmbeddings),
            tasteSource = rules.tasteSource,
            personalized = !material.input.empty,
            listedActivities = listed.size,
            candidates = material.candidates.size,
            ranked = rules.rank(material.candidates),
            batch = batch.map { pick ->
                LabPick(
                    pick,
                    pick.reasons + listOfNotNull(rules.statusReason(pick.facts)),
                    pick.programId in receivedPrograms,
                )
            },
            received = receivedPrograms,
            excluded = material.excluded,
            ignored = ignored,
            programNames = listed.associate { it.programId to it.programName },
        )
    }

    private fun validate(request: LabRequest) {
        val problems = request.weights.problems().map { "weights.$it" }.toMutableList()
        val profile = request.profile
        if (request.size !in 1..MAX_SIZE) problems += "size"
        if (profile.history.any { it.daysAgo !in 0..MAX_DAYS_AGO }) problems += "profile.history.daysAgo"
        if (profile.lessFields.any { it.daysAgo !in 0..MAX_DAYS_AGO }) problems += "profile.lessFields.daysAgo"
        if (profile.jobTerms.any { it.weight !in 0.0..1.0 || it.text.isBlank() }) problems += "profile.jobTerms"
        if (problems.isNotEmpty()) throw InvalidInputException("요청 값이 올바르지 않습니다: ${problems.joinToString()}")
        // 실제 기록과 같은 제약: 활동마다 참가 기록(신청 · 확정 · 찜)은 하나, (활동, 신호 종류)마다 신호 하나
        val participation = profile.history.filter { it.kind.participation }.groupBy { it.activityId }
        val reaction = profile.history.filter { !it.kind.participation }.groupBy { it.activityId to it.kind }
        if (participation.values.any { it.size > 1 } || reaction.values.any { it.size > 1 }) {
            throw InvalidInputException("한 활동에 신청 · 찜은 하나만, 같은 반응은 한 번만 둘 수 있습니다")
        }
    }

    // 가상 프로필을 재료 원본으로: 며칠 전은 지금에서 뺀 시각, 분야 덜 보기는 활동 없이 분야만(실제 대기열도 분야와 시각만 읽는다).
    // 공개 활동 · 조직 · 직무 분류 · 분야가 아닌 것은 뺀다(ignored)
    private fun signals(profile: LabProfile, now: OffsetDateTime, ignored: LabIgnored): QueueSignals {
        fun at(daysAgo: Int) = now.minusDays(daysAgo.toLong())
        val history = profile.history.filter { it.activityId !in ignored.activityIds }
        val reactions = history.mapNotNull { record ->
            record.kind.signal?.let { RecommendationSignal(LAB_USER, record.activityId, it, null, at(record.daysAgo)) }
        } + profile.lessFields.filter { it.tagId !in ignored.tagIds }.map {
            RecommendationSignal(LAB_USER, NO_ACTIVITY, SignalKind.LESS_FIELD, it.tagId, at(it.daysAgo))
        }
        return QueueSignals(
            desiredJobs = profile.desiredJobs.filter { it !in ignored.jobCategoryIds }.distinct(),
            currentJobs = profile.currentJobs.filter { it !in ignored.jobCategoryIds }.distinct(),
            applications = history.filter { it.kind == LabRecordKind.CONFIRMED || it.kind == LabRecordKind.APPLIED }
                .map { QueueApplication(it.activityId, it.kind == LabRecordKind.CONFIRMED, at(it.daysAgo)) },
            bookmarks = history.filter { it.kind == LabRecordKind.BOOKMARKED }.associate {
                it.activityId to
                    at(it.daysAgo)
            },
            signals = reactions,
            memberOrganizations = profile.memberOrganizations.filterNot { it in ignored.organizationIds }.toSet(),
            followedOrganizations = profile.followedOrganizations.filterNot { it in ignored.organizationIds }.toSet(),
            followedPrograms = profile.followedPrograms.filterNot { it in ignored.programIds }.toSet(),
            jobTerms = profile.jobTerms.map {
                JobTerm(
                    it.text.trim(),
                    it.weight,
                    JobSource(
                        it.desired,
                        it.name ?: it.text.trim(),
                    ),
                )
            },
        )
    }

    // 앞에서 받은 묶음을 저장한 대기열 항목처럼: 자리는 이어 붙이고, 넣은 때는 묶음마다 1초씩 앞선 같은 값(다시 넣기는 이 때로 차례를 정한다)
    private fun stored(received: List<List<ProgramId>>, now: OffsetDateTime): List<QueueEntry> {
        var position = 0
        return received.flatMapIndexed { index, batch ->
            val at = now.minusSeconds((received.size - index).toLong())
            batch.map { QueueEntry(position++, it, null, emptyList(), at) }
        }
    }

    // 공개 활동이 딸린 조직(여는 조직 · 등록된 조직)과 그 상위 조직
    private fun publicOrganizations(listed: List<ActivityFacts>): Map<OrganizationId, OrganizationNode> =
        recommendationRepository.findOrganizationChains(
            listed.flatMap { listOfNotNull(it.organizationId, it.registeredOrganizationId) }.distinct(),
        )

    // 임베딩 모델과 채워진 정도: 공개 활동 가운데 지금 모델의 벡터가 있는 수, 직무 분류 가운데 벡터가 있는 수
    private fun embedding(listed: List<ActivityFacts>, used: Boolean): LabEmbedding {
        val jobs = jobIds(jobCategoryService.tree())
        return LabEmbedding(
            model = embeddingIndexService.modelId,
            used = used,
            activities = listed.size,
            activitiesWithEmbedding = embeddingIndexService.activityVectors(listed.map { it.activityId }).size,
            jobCategories = jobs.size,
            jobCategoriesWithEmbedding = embeddingIndexService.jobCategoryVectors(jobs).size,
        )
    }

    private fun jobIds(nodes: List<JobCategoryNode>): List<JobCategoryId> =
        nodes.flatMap { listOf(it.category.id) + jobIds(it.children) }

    private fun seoulNow() = LocalDateTime.now(SEOUL).truncatedTo(ChronoUnit.MINUTES)

    companion object {
        const val MAX_SIZE = 30
        const val MAX_DAYS_AGO = 3650
        private val SEOUL: ZoneId = ZoneId.of("Asia/Seoul")

        // 가상 프로필의 신호에 넣는 자리 값(저장하지 않는다. 실제 회원 id와 겹치지 않는 nil UUID)
        private val LAB_USER: UUID = UUID(0, 0)
        private val NO_ACTIVITY: ActivityId = UUID(0, 0)
    }
}

// 가상 프로필의 기록 종류: 참가 기록(확정된 신청 · 신청 · 찜)과 반응 신호(신청 취소 · 관심 없어요 · 시리즈 숨기기 · 자격 안 됨 · 끝까지 봄 ·
// 자세히 봄 · 일찍 넘김). 실제 대기열이 회원에게서 읽는 기록과 같다
enum class LabRecordKind(val signal: SignalKind?, val participation: Boolean = false) {
    CONFIRMED(null, true),
    APPLIED(null, true),
    BOOKMARKED(null, true),
    CANCELLED(SignalKind.REMOVE),
    DISMISS(SignalKind.DISMISS),
    HIDE_PROGRAM(SignalKind.HIDE_PROGRAM),
    INELIGIBLE(SignalKind.INELIGIBLE),
    COMPLETE(SignalKind.COMPLETE),
    OPEN_DETAIL(SignalKind.OPEN_DETAIL),
    SKIP_EARLY(SignalKind.SKIP_EARLY),
}

data class LabRecord(val activityId: ActivityId, val kind: LabRecordKind, val daysAgo: Int)

data class LabLessField(val tagId: TagId, val daysAgo: Int)

// 직무 분류 없이 글로 넣는 직무 낱말(실험실만): 낱말, 무게(희망 1.0 · 조상 0.6, 현직업 0.7 · 조상 0.4가 실제 값), 희망 직무인지, 이유에 쓸 이름
data class LabJobTerm(val text: String, val weight: Double, val desired: Boolean, val name: String?)

data class LabProfile(
    val desiredJobs: List<JobCategoryId> = emptyList(),
    val currentJobs: List<JobCategoryId> = emptyList(),
    val jobTerms: List<LabJobTerm> = emptyList(),
    val memberOrganizations: List<OrganizationId> = emptyList(),
    val followedOrganizations: List<OrganizationId> = emptyList(),
    val followedPrograms: List<ProgramId> = emptyList(),
    val history: List<LabRecord> = emptyList(),
    val lessFields: List<LabLessField> = emptyList(),
)

data class LabRequest(
    val profile: LabProfile,
    val weights: QueueWeights,
    val size: Int,
    val useEmbeddings: Boolean,
    val received: List<List<ProgramId>>,
)

// 요청에서 공개 활동 · 시리즈 · 조직, 있는 직무 분류 · 분야가 아니라 뺀 id
data class LabIgnored(
    val activityIds: List<ActivityId>,
    val programIds: List<ProgramId>,
    val organizationIds: List<OrganizationId>,
    val jobCategoryIds: List<JobCategoryId>,
    val tagIds: List<TagId>,
)

data class LabEmbedding(
    val model: String,
    val used: Boolean,
    val activities: Int,
    val activitiesWithEmbedding: Int,
    val jobCategories: Int,
    val jobCategoriesWithEmbedding: Int,
)

data class LabDefaults(val version: String, val weights: QueueWeights, val embedding: LabEmbedding)

data class LabCatalog(
    val seoulNow: LocalDateTime,
    val activities: List<ActivityFacts>,
    val organizations: Map<OrganizationId, OrganizationNode>,
)

// 고른 한 장: 고른 결과(점수 내역 · MMR 계산 포함), 카드에 보일 이유(관심 이유 + 모집 상태의 날짜 이유), 앞 묶음에서 받은 시리즈를 다시 넣었는지
data class LabPick(val pick: QueuePick, val reasons: List<String>, val reinserted: Boolean)

data class LabSimulation(
    val seoulNow: LocalDateTime,
    val version: String,
    val weights: QueueWeights,
    val embedding: LabEmbedding,
    val tasteSource: TasteSource,
    val personalized: Boolean,
    val listedActivities: Int,
    val candidates: Int,
    val ranked: List<RankedSeries>,
    val batch: List<LabPick>,
    val received: Set<ProgramId>,
    val excluded: List<Pair<ActivityFacts, QueueExclusion>>,
    val ignored: LabIgnored,
    val programNames: Map<ProgramId, String>,
)
