package io.wid.dearby.domain.recommendation

import io.wid.dearby.domain.activity.ActivityId
import io.wid.dearby.domain.activity.RecruitmentStatus
import io.wid.dearby.domain.organization.OrganizationId
import io.wid.dearby.domain.program.ProgramId
import io.wid.dearby.domain.program.ProgramKind
import io.wid.dearby.domain.tag.Tag
import io.wid.dearby.domain.tag.TagId
import java.text.Normalizer
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sign

// 추천에 쓰는 활동 하나의 사실: 그 활동이 딸린 프로그램(이름 · 종류 · 태그 · 여는 조직 · 등록된 조직)과 모집 마감 분 · 시작 분
// (시각을 모르면 23:59 · 00:00), 개설자가 닫았는지, 지난 활동의 기준일(RecruitmentConditions.referenceDate: 활동 기간의 끝 → 시작 → 모집 마감 → 모집 시작)
data class ActivityFacts(
    val activityId: ActivityId,
    val programId: ProgramId,
    val programName: String,
    val kind: ProgramKind,
    val organizationId: OrganizationId?,
    val registeredOrganizationId: OrganizationId?,
    val tags: List<Tag>,
    val recruitEnd: LocalDateTime?,
    val text: ContentText = ContentText(),
    val recruitStart: LocalDateTime? = null,
    val closed: Boolean = false,
    val referenceDate: LocalDate? = null,
) {
    // 지금(서울 벽시계, 분까지)의 모집 상태. RecruitmentStatus.of와 같은 규칙이다(시작 · 마감 분은 이미 모르는 시각을 채운 값)
    fun recruitmentStatus(now: LocalDateTime): RecruitmentStatus = when {
        closed -> RecruitmentStatus.CLOSED
        recruitStart != null && now < recruitStart -> RecruitmentStatus.UPCOMING
        recruitEnd != null && now <= recruitEnd -> RecruitmentStatus.OPEN
        else -> RecruitmentStatus.CLOSED
    }
}

// 내용 관심(ContentMatch)에 쓰는 활동의 글: 활동 이름 · 소개, 프로그램 소개, 여는 조직 · 등록된 조직의 이름.
// 프로그램 이름과 분야(태그) 이름은 ActivityFacts의 것을 쓴다
data class ContentText(
    val activityName: String = "",
    val activityDescription: String? = null,
    val programDescription: String? = null,
    val organizationNames: List<String> = emptyList(),
)

// 조직 사슬을 잇는 마디: 이름, 상위 조직, 바로 아래 조직 수(넓은 상위 조직으로는 관심을 올리지 않는다)
data class OrganizationNode(
    val id: OrganizationId,
    val name: String,
    val parentId: OrganizationId?,
    val childCount: Int,
)

// 같은 시리즈의 이유로 쓰는 관계(강한 순): 확정된 신청, 신청(확정 전 · 탈락 포함), 찜
enum class ProgramRelation { CONFIRMED, APPLIED, BOOKMARKED }

// 활동 기록 하나: 그 활동의 사실, 감쇠 전 가중치(부정 신호는 음수), 시각, 같은 시리즈의 이유로 쓸 관계(없으면 null),
// 취향 벡터에 넣는지(긍정 찜 · 신청 · 확정과 부정 관심 없어요 · 신청 취소만. 끝까지 봄 · 자세히 봄 · 일찍 넘김은 규칙 점수에만 쓴다)
data class HistoryEvent(
    val facts: ActivityFacts,
    val weight: Double,
    val at: OffsetDateTime,
    val relation: ProgramRelation?,
    val taste: Boolean = relation != null,
)

// 직무 낱말이 나온 곳: 희망 직무인지(아니면 현직업), 회원이 고른 직무 분류의 이름(이유 "희망 직무 '데이터'와 맞아요"에 쓴다)
data class JobSource(val desired: Boolean, val name: String)

// 프로필의 직무에서 끌어낸 낱말과 그 무게(희망 직무 > 현직업, 고른 분류 > 그 조상), 나온 곳(모르면 null)
data class JobTerm(val text: String, val weight: Double, val source: JobSource? = null)

// 한 회원의 추천 재료. lessFields는 "분야 덜 보기"의 (분야, 시각), memberOrganizations는 소속(인증한 소속 · 동아리 · 현직업의 조직),
// organizations는 후보 · 기록 · 소속의 조직 사슬을 잇는 마디, followedOrganizations · followedPrograms는 팔로우한 조직 · 시리즈,
// embeddings는 취향 유사도 · MMR의 임베딩(없으면 취향 유사도는 낱말 BM25만으로 보고 MMR은 순서를 바꾸지 않는다)
data class QueueInput(
    val jobTerms: List<JobTerm>,
    val history: List<HistoryEvent>,
    val lessFields: List<Pair<TagId, OffsetDateTime>>,
    val memberOrganizations: Set<OrganizationId>,
    val organizations: Map<OrganizationId, OrganizationNode>,
    val followedOrganizations: Set<OrganizationId> = emptySet(),
    val followedPrograms: Set<ProgramId> = emptySet(),
    val embeddings: EmbeddingInput = EmbeddingInput.NONE,
) {
    // 프로필과 기록이 모두 비었는지(그러면 마감 순이다)
    val empty: Boolean
        get() = jobTerms.isEmpty() && history.isEmpty() && lessFields.isEmpty() && memberOrganizations.isEmpty() &&
            followedOrganizations.isEmpty() && followedPrograms.isEmpty()
}

// 고른 시리즈 하나(카드 한 장, 2026-11-23 "카드 하나는 시리즈 하나입니다"): 대표 활동의 사실, 관심 이유(그 시리즈에서 점수가 가장 높은
// 후보 활동의 것, 둘까지. 모집 상태의 날짜 이유는 읽을 때 대표로 짓는다: statusReason), 그 시리즈의 후보 활동 수. 점수는 내보내지 않는다
data class QueuePick(val facts: ActivityFacts, val reasons: List<String>, val activityCount: Int = 1) {
    val programId: ProgramId get() = facts.programId
}

/**
 * 맞춤 대기열의 점수와 이유(docs/api/recommendation.md "점수"). 예전 dearby-api의 RecommendationRules · 대기열 점수를 옮겼고
 * 추천 설정(분야 · 종류 · 성격) 대신 프로필의 직무와 활동 기록에서 끌어낸 관심을 쓴다. 취향 유사도는 임베딩(TasteMatch)과 낱말 BM25(ContentMatch)를
 * 합친 값이고(taste), MMR은 TasteMatch의 임베딩 코사인을 쓴다.
 * now는 감쇠의 기준(UTC), seoulNow는 모집 상태 · 마감 임박의 기준(서울 벽시계, 분까지)이다.
 */
class QueueRules(
    private val input: QueueInput,
    private val now: OffsetDateTime,
    private val seoulNow: LocalDateTime,
    // 내용 관심의 말뭉치에 넣을 후보 전체(기록의 활동은 따로 더한다). 비면 pick이 받은 후보를 쓴다
    private val corpus: List<ActivityFacts> = emptyList(),
) {

    private val fieldHistory = HashMap<TagId, Double>()
    private val kindHistory = HashMap<ProgramKind, Double>()
    private val programHistory = HashMap<ProgramId, Double>()

    // 시리즈마다 관계를 남긴 활동과 그 관계(이유는 카드에 보이는 활동이 아닌 다른 활동의 관계만 쓴다: relationReason)
    private val programRelation = HashMap<ProgramId, HashMap<ActivityId, ProgramRelation>>()
    private val organizationHistory = HashMap<OrganizationId, Double>()
    private val lessField = HashMap<TagId, Double>()

    init {
        input.history.forEach { event ->
            val weight = event.weight * decay(event.at)
            val facts = event.facts
            facts.tags.forEach { fieldHistory.merge(it.id, weight, Double::plus) }
            kindHistory.merge(facts.kind, weight, Double::plus)
            programHistory.merge(facts.programId, weight, Double::plus)
            event.relation?.let { relation ->
                programRelation.getOrPut(facts.programId, ::HashMap).merge(facts.activityId, relation, ::minOf)
            }
            listOfNotNull(facts.organizationId, facts.registeredOrganizationId).distinct().forEach { organizationId ->
                organizationHistory.merge(organizationId, ORGANIZATION_SHARE * weight, Double::plus)
                parentOf(organizationId)?.let {
                    organizationHistory.merge(it.id, PARENT_SHARE * weight, Double::plus)
                }
            }
        }
        input.lessFields.forEach { (tagId, at) -> lessField.merge(tagId, decay(at), Double::plus) }
    }

    // 내용 관심의 프로필 낱말: 직무 낱말을 낱말로 나눠 그 무게의 가장 큰 값
    private val profileTerms: Map<String, Double> = HashMap<String, Double>().also { terms ->
        input.jobTerms.forEach { term ->
            ContentTokenizer.tokens(term.text).forEach { terms.merge(it.term, term.weight, ::maxOf) }
        }
    }

    // 이유의 근거가 될 기록: 관계가 있는(찜 · 신청 · 확정된 신청) 양의 기록과 감쇠한 가중치
    private class Evidence(val facts: ActivityFacts, val relation: ProgramRelation, val weight: Double)

    private val evidence: List<Evidence> = input.history.mapNotNull { event ->
        event.relation?.takeIf { event.weight > 0 }?.let { Evidence(event.facts, it, event.weight * decay(event.at)) }
    }

    // 직무마다 그 낱말(내용 관심의 프로필 쪽 근거를 가른다)
    private val jobTokens: Map<JobSource, Set<String>> = input.jobTerms.filter { it.source != null }
        .groupBy({ it.source!! }, { it.text })
        .mapValues { (_, texts) -> texts.flatMap { text -> ContentTokenizer.tokens(text).map { it.term } }.toSet() }

    // 취향 유사도와 카드 사이의 유사도(임베딩). 취향 벡터에 넣는 기록(HistoryEvent.taste)만 감쇠해 넘긴다
    private val tasteMatch = TasteMatch(
        input.embeddings.activities,
        input.history.filter { it.taste }.map { it.facts.activityId to it.weight * decay(it.at) },
        input.embeddings.jobs,
    )

    private var contentMatch: ContentMatch? = null

    // 말뭉치는 후보(생성자가 받은 것, 비면 pick이 받은 것)와 기록에 쓰인 활동(모집이 끝난 것 포함). 사용자 벡터에는 취향 벡터와 같은 기록
    // (HistoryEvent.taste: 찜 · 신청 · 확정과 관심 없어요 · 신청 취소)만 감쇠해 넘긴다. 낱말 쪽도 취향 유사도의 한 몫이라 임베딩 쪽과 같은 기록을 본다
    private fun contentMatch(candidates: List<ActivityFacts>): ContentMatch = contentMatch ?: ContentMatch(
        corpus.ifEmpty { candidates } + input.history.map { it.facts },
        input.history.filter { it.taste }.map { it.facts.activityId to it.weight * decay(it.at) },
        profileTerms,
    ).also { contentMatch = it }

    // 취향 유사도 한 값과 그 두 몫. embedding은 cos(취향, 활동)(그 활동의 벡터나 취향 벡터가 없으면 null), lexical은 낱말 BM25 내용 관심(0~1)
    private class Taste(val value: Double, val embedding: Double?, val lexical: Double)

    // 취향 유사도(2026-11-24 "임베딩과 낱말을 함께"): 임베딩이 있으면 (1 − β) × 임베딩 코사인 + β × 낱말 코사인, 없으면(그 활동이 아직 색인되지 않음,
    // 모델이 없음, 취향 벡터를 만들지 못함) 낱말만. 두 코사인을 정규화 없이 그대로 섞는다(docs/api/recommendation.md "취향 유사도" › "합치기")
    private fun taste(activityId: ActivityId, match: ContentMatch): Taste {
        val embedding = tasteMatch.score(activityId)
        val lexical = match.score(activityId)
        val value = embedding?.let { (1 - LEXICAL_SHARE) * it + LEXICAL_SHARE * lexical } ?: lexical
        return Taste(value, embedding, lexical)
    }

    // 후보 활동을 시리즈(프로그램)로 묶어 점수 순으로 size개(시리즈)까지 고른다(2026-11-23 "카드 하나는 시리즈 하나입니다").
    // 시리즈의 점수는 그 시리즈 후보 활동의 점수 가운데 가장 큰 값이고 관심 이유는 그 활동의 것이다(같은 점수면 대표에 가까운 활동).
    // 대표는 representative. 점수가 같으면 대표의 모집 상태 순(byStatus). 프로필과 기록이 비면 점수 없이 대표의 모집 상태 순이다.
    // shownAt(다음 묶음의 다시 넣기: 시리즈마다 오늘 마지막으로 넣은 때)이 있으면 점수보다 먼저 그때가 이른 순이다(없는 시리즈가 맨 앞, 바로 앞 묶음이 맨 뒤).
    // 그다음 같은 때끼리 MMR로 다시 줄 세운다(mmr). after는 이번 묶음 바로 앞의 카드(시리즈)로, MMR이 이미 고른 카드로 먼저 넣는다
    fun pick(
        candidates: List<ActivityFacts>,
        size: Int,
        shownAt: Map<ProgramId, OffsetDateTime> = emptyMap(),
        after: List<ProgramId> = emptyList(),
    ): List<QueuePick> {
        val match = contentMatch(candidates)
        val byStatus = byStatus()
        val series = candidates.groupBy { it.programId }.values.map { activities ->
            val representative = activities.minWith(byStatus)
            val top = activities.map { score(it, match, representative.activityId) }
                .minWith(compareByDescending<Scored> { it.points }.then(compareBy(byStatus) { it.facts }))
            Series(representative, top.points, top.interests, activities.size, activities)
        }
        val byPoints = compareBy<Series, ActivityFacts>(byStatus) { it.representative }
            .let { if (input.empty) it else compareByDescending<Series> { series -> series.points }.then(it) }
        val shown = { series: Series -> shownAt[series.representative.programId]?.toInstant() }
        val sorted = series.sortedWith(compareBy(nullsFirst(), shown).then(byPoints))
        val ordered = if (input.empty) sorted.take(size) else mmr(sorted.groupBy(shown).values, size, after)
        return ordered.map { QueuePick(it.representative, it.interests, it.activityCount) }
    }

    /**
     * MMR 다시 줄 세우기(포스터 RECOMMENDATION ④, docs/api/recommendation.md "MMR"). 묶음마다 앞에서부터 한 장씩
     * `0.7 × 점수/100 − 0.3 × 최대 유사도`가 가장 큰 시리즈를 고른다. 최대 유사도는 이미 고른 카드(after 포함)의 시리즈 벡터와의 코사인 가운데
     * 가장 큰 값이고 한 장마다 다시 잰다. 벡터가 없는 시리즈나 고른 카드가 없으면 0이라 점수 순 그대로다(같으면 원래 순서).
     * groups는 다시 넣기의 때마다 묶은 것(이른 때 먼저)이고 그 안에서만 고른다
     */
    private fun mmr(groups: Collection<List<Series>>, size: Int, after: List<ProgramId>): List<Series> {
        val bySeries = corpus.groupBy { it.programId }
        val chosen = after.mapNotNull { id -> bySeries[id]?.let(tasteMatch::seriesVector) }.toMutableList()
        val result = ArrayList<Series>()
        groups.forEach { group ->
            val remaining = group.withIndex().toMutableList()
            while (result.size < size && remaining.isNotEmpty()) {
                val best = remaining.maxWith(
                    compareBy<IndexedValue<Series>> { mmrValue(it.value, chosen) }.thenByDescending { it.index },
                )
                remaining.remove(best)
                result += best.value
                best.value.vector?.let(chosen::add)
            }
        }
        return result
    }

    private fun mmrValue(series: Series, chosen: List<FloatArray>): Double {
        val redundancy = series.vector?.let { vector -> chosen.maxOfOrNull { Vectors.cosine(vector, it) } } ?: 0.0
        return MMR_LAMBDA * series.points / SCORE_SCALE - (1 - MMR_LAMBDA) * redundancy
    }

    /**
     * 시리즈의 대표 활동(카드에 보이는 모집 상태 · 날짜, 찜 · 열리면 알림의 대상): 모집 중(마감이 가까운 것) → 모집 예정(시작이 가까운 것) →
     * 가장 최근 기수(기준일이 늦은 것, 모르면 끝), 같으면 활동 id. activities는 한 시리즈의 후보 활동이고 비어 있으면 안 된다
     */
    fun representative(activities: List<ActivityFacts>): ActivityFacts = activities.minWith(byStatus())

    // vector는 MMR의 시리즈 벡터(그 시리즈 후보 활동 임베딩의 평균)
    private inner class Series(
        val representative: ActivityFacts,
        val points: Double,
        val interests: List<String>,
        val activityCount: Int,
        activities: List<ActivityFacts>,
    ) {
        val vector: FloatArray? by lazy { tasteMatch.seriesVector(activities) }
    }

    private class Scored(val facts: ActivityFacts, val points: Double, val interests: List<String>)

    // 모집 상태 순(계약 "프로필과 기록이 비어 있으면"): 모집 중(마감이 가까운 순) → 모집 예정(시작이 가까운 순) → 모집 마감 · 끝남(기준일이
    // 늦은 순, 공개 목록의 지난 활동 묶음과 같다. 모르면 끝), 같으면 활동 id. 대표 고르기와 시리즈의 같은 점수 순서에 쓴다
    private fun byStatus(): Comparator<ActivityFacts> {
        fun status(facts: ActivityFacts) = facts.recruitmentStatus(seoulNow)
        return compareBy<ActivityFacts> { STATUS_ORDER.getValue(status(it)) }
            .thenBy(nullsLast<LocalDateTime>()) { it.recruitEnd.takeIf { _ -> status(it) == RecruitmentStatus.OPEN } }
            .thenBy(nullsLast<LocalDateTime>()) {
                it.recruitStart.takeIf { _ -> status(it) == RecruitmentStatus.UPCOMING }
            }
            .thenByDescending(nullsFirst<LocalDate>()) {
                it.referenceDate.takeIf { _ -> status(it) == RecruitmentStatus.CLOSED }
            }
            .thenBy { it.activityId }
    }

    /**
     * 모집 상태의 날짜 이유(계약 "고른 이유의 날짜는 상태에 맞춥니다"). 카드의 대표 활동으로 읽을 때마다 짓는다: 모집 중은 마감이 14일 안일 때만
     * "11월 7일 마감", 모집 예정은 "12월 1일 모집 시작", 모집 마감 · 끝남은 "지난 기수 · 다음 기수는 팔로우로 알림"(그 시리즈를 이미 팔로우했으면
     * "지난 기수 · 다음 기수가 열리면 알림")
     */
    fun statusReason(facts: ActivityFacts): String? {
        val status = facts.recruitmentStatus(seoulNow)
        return when (status) {
            RecruitmentStatus.OPEN -> deadline(facts, status)?.let { "${it.monthValue}월 ${it.dayOfMonth}일 마감" }

            RecruitmentStatus.UPCOMING -> facts.recruitStart?.let { "${it.monthValue}월 ${it.dayOfMonth}일 모집 시작" }

            RecruitmentStatus.CLOSED ->
                if (facts.programId in input.followedPrograms) CLOSED_FOLLOWED_REASON else CLOSED_REASON
        }
    }

    // 마감 임박: 모집 중이고 모집 마감 분이 지금부터 14일 안이면 그 마감
    private fun deadline(facts: ActivityFacts, status: RecruitmentStatus): LocalDateTime? = facts.recruitEnd?.takeIf {
        status == RecruitmentStatus.OPEN && !it.isAfter(seoulNow.plus(DEADLINE_WINDOW))
    }

    // 관심 이유는 둘(조직 · 시리즈 → 분야 → 내용 → 종류 차례, 같은 글은 하나)까지. 모집 상태의 날짜 이유는 따로(statusReason). 덜 보기로 한 분야는 이유에 쓰지 않는다.
    // 취향 유사도 · 내용 관심은 프로필과 기록이 비면 쓰지 않는다. 이유는 근거(직무 · 기록한 활동)를 보이고, 근거를 정하지 못하면 분야 · 낱말 · 종류 이름이다
    // shown은 그 시리즈 카드에 보이는 대표 활동이다(시리즈 관계 이유에서 그 활동 자신의 기록을 뺀다)
    private fun score(facts: ActivityFacts, match: ContentMatch, shown: ActivityId): Scored {
        val fields = facts.tags.map(::fieldInterest).sortedByDescending { it.value }
        val field = fields.firstOrNull()?.value ?: 0.0
        val kind = squash(kindHistory[facts.kind] ?: 0.0)
        val organization = organization(facts, shown)
        // 취향 유사도(임베딩 + 낱말, taste). 프로필과 기록이 비면 쓰지 않는다
        val taste = if (input.empty) null else taste(facts.activityId, match)
        val shownFields = fields.filter { it.value >= REASON_THRESHOLD && it.tag.id !in lessField }
        // 취향의 근거(합친 취향 유사도가 문턱 이상일 때): 임베딩의 근거가 있으면 그것, 아니면 낱말의 근거(낱말이 문턱 이상일 때)
        val similar = taste?.takeIf { it.value >= TASTE_REASON_THRESHOLD }?.let {
            (if (it.embedding != null) tasteReason(facts) else null)
                ?: contentReason(facts, match, it.lexical, shownFields.map { field -> field.tag.name })
        }
        val interests = (
            listOfNotNull(organization.reason) + shownFields.map { fieldReason(facts, it) } + listOfNotNull(similar) +
                listOfNotNull(kindReason(facts).takeIf { kind >= REASON_THRESHOLD })
            ).distinct()
        val status = facts.recruitmentStatus(seoulNow)
        val end = deadline(facts, status)
        val less = facts.tags.sumOf { lessField[it.id] ?: 0.0 }.coerceAtMost(1.0)
        val points = FIELD_POINTS * field + KIND_POINTS * kind + ORGANIZATION_POINTS * organization.score +
            TASTE_POINTS * (taste?.value ?: 0.0) +
            (if (end != null) DEADLINE_POINTS else 0.0) - LESS_FIELD_POINTS * less + STATUS_POINTS.getValue(status)
        return Scored(facts, points, interests.take(MAX_INTEREST_REASONS))
    }

    // 취향 유사도의 임베딩 근거: 기록으로 만든 취향이면 기록한 활동(찜 · 신청 · 확정) 가운데 감쇠한 가중치 × cos(그 활동, 후보)가 가장 큰 것
    // ("찜한 ○○와 비슷해요", 그 코사인이 문턱 이상일 때만). 직무로 만든 취향이면 cos(직무, 후보)가 가장 큰 직무(문턱 이상)("희망 직무 '데이터'와 맞아요")
    private fun tasteReason(facts: ActivityFacts): String? {
        if (!tasteMatch.historyBased) {
            return tasteMatch.jobShares(facts.activityId).filter { it.second >= JOB_REASON_THRESHOLD }
                .maxByOrNull { it.second }?.first?.let(::jobReason)
        }
        return evidence.filter { other(facts, it.facts) }
            .mapNotNull { past ->
                tasteMatch.similarity(past.facts.activityId, facts.activityId)
                    ?.takeIf { it >= SIMILAR_REASON_THRESHOLD }
                    ?.let { past to past.weight * it }
            }
            .maxWithOrNull(compareBy<Pair<Evidence, Double>> { it.second }.thenBy { it.first.facts.activityId })
            ?.first?.let(::similarReason)
    }

    // 내용 관심이 문턱 이상이면 가장 크게 보탠 근거: 기록한 활동 하나("찜한 ○○와 비슷해요")나 직무 하나("희망 직무 '데이터'와 맞아요").
    // 근거를 정하지 못하면 u_t · d_t가 가장 큰 원래 낱말 둘("백엔드·Spring", 분야 이유의 분야와 같은 낱말은 뺀다)
    private fun contentReason(
        facts: ActivityFacts,
        match: ContentMatch,
        content: Double,
        fieldNames: List<String>,
    ): String? {
        if (content < CONTENT_REASON_THRESHOLD) return null
        val shares = match.historyShares(facts.activityId)
        val past = evidence.filter { other(facts, it.facts) && (shares[it.facts.activityId] ?: 0.0) > 0 }
            .groupBy { it.facts.activityId }
            .map { (id, records) -> records.minBy { it.relation } to shares.getValue(id) }
            .maxWithOrNull(compareBy<Pair<Evidence, Double>> { it.second }.thenBy { it.first.facts.activityId })
        val job = jobTokens.map { (source, terms) -> source to match.profileShare(facts.activityId, terms) }
            .filter { it.second > 0 }
            .maxByOrNull { it.second }
        if (past != null && (job == null || past.second >= job.second)) return similarReason(past.first)
        if (job != null) return jobReason(job.first)
        val shown = fieldNames.map(::normalized).toSet()
        return match.topWords(facts.activityId).filter { normalized(it) !in shown }.take(CONTENT_REASON_WORDS)
            .takeIf { it.isNotEmpty() }?.joinToString("·")
    }

    private class FieldInterest(
        val tag: Tag,
        val value: Double,
        val profile: Double,
        val job: JobSource?,
        val history: Double,
    )

    // 분야 하나의 관심(-1~1): 프로필의 직무가 맞는 정도와 기록의 관심을 합친다. 맞은 직무 낱말 가운데 가장 무거운 것의 나온 곳을 둔다
    private fun fieldInterest(tag: Tag): FieldInterest {
        val matched = input.jobTerms.filter { matches(tag.name, it.text) }.maxByOrNull { it.weight }
        val profile = matched?.weight ?: 0.0
        val history = squash(fieldHistory[tag.id] ?: 0.0)
        val value = if (history >= 0) 1 - (1 - profile) * (1 - history) else (profile + history).coerceAtLeast(-1.0)
        return FieldInterest(tag, value, profile, matched?.source, history)
    }

    // 분야 이유: 프로필 쪽이 크면 맞은 직무, 기록 쪽이 크면 그 분야의 기록한 활동 가운데 가장 무거운 것. 근거가 없으면 분야 이름
    private fun fieldReason(facts: ActivityFacts, field: FieldInterest): String {
        if (field.job != null && field.profile >= field.history) return jobReason(field.job)
        return strongest(facts) { past -> past.tags.any { it.id == field.tag.id } }?.let(::similarReason)
            ?: field.job?.let(::jobReason)
            ?: field.tag.name
    }

    // 종류 이유: 같은 종류의 기록한 활동 가운데 가장 무거운 것. 없으면 종류 이름
    private fun kindReason(facts: ActivityFacts): String =
        strongest(facts) { it.kind == facts.kind }?.let(::similarReason) ?: KIND_NAMES.getValue(facts.kind)

    // 근거가 될 기록 가운데 조건에 맞는 가장 무거운 것. 이 후보 자신과 같은 시리즈의 기록은 뺀다(시리즈는 1번 이유가 말한다)
    private fun strongest(facts: ActivityFacts, condition: (ActivityFacts) -> Boolean): Evidence? = evidence
        .filter { other(facts, it.facts) && condition(it.facts) }
        .maxWithOrNull(compareBy<Evidence> { it.weight }.thenBy { it.facts.activityId })

    private fun other(candidate: ActivityFacts, past: ActivityFacts) =
        past.activityId != candidate.activityId && past.programId != candidate.programId

    private class OrganizationScore(val score: Double, val reason: String?)

    // 같은 조직 · 시리즈에 관심(-1~1)과 그 이유 하나. 팔로우한 시리즈는 시리즈 관심 1, 팔로우한 조직(여는 조직이나 등록된 조직이 그 조직.
    // 하위 조직은 넣지 않는다)은 소속과 같은 1이다
    private fun organization(facts: ActivityFacts, shown: ActivityId): OrganizationScore {
        val own = listOfNotNull(facts.organizationId, facts.registeredOrganizationId).distinct()
        val member = membership(own)
        val follow = follow(facts, own)
        val atOrganization = own.maxOfOrNull { organizationHistory[it] ?: 0.0 }?.let(::squash) ?: 0.0
        val parent = facts.organizationId?.let(::parentOf)
        val atParent = parent?.let { squash(organizationHistory[it.id] ?: 0.0) } ?: 0.0
        val program = if (follow.program) FOLLOWED_PROGRAM else squash(programHistory[facts.programId] ?: 0.0)
        val history = maxOf(atOrganization, atParent)
        val positive = maxOf(member?.second ?: 0.0, follow.organizationScore, history.coerceAtLeast(0.0)) +
            program.coerceAtLeast(0.0)
        val score = (positive + history.coerceAtMost(0.0) + program.coerceAtMost(0.0)).coerceIn(-1.0, 1.0)
        val reason = follow.programReason
            ?: relationReason(facts.programId, shown).takeIf { program > 0 }
            ?: follow.organizationReason
            ?: member?.let { "내 소속 ${it.first}" }
            ?: organizationReason(own, atOrganization, parent, atParent)
        return OrganizationScore(score, reason)
    }

    // 시리즈 관계 이유("지난 기수에 참여했어요" · "찜한 시리즈"): 같은 시리즈의 다른 활동에 남긴 관계 가운데 가장 센 것.
    // 카드에 보이는 대표 활동(shown) 자신의 기록은 세지 않는다: 찜한 활동의 카드에 "찜한 시리즈"가 붙지 않게(찜 표시가 이미 말한다)
    private fun relationReason(programId: ProgramId, shown: ActivityId): String? =
        programRelation[programId]?.filterKeys { it != shown }?.values?.minOrNull()?.let(RELATION_REASONS::getValue)

    private class Follow(val program: Boolean, val programReason: String?, val organization: OrganizationNode?) {
        val organizationScore: Double get() = if (organization != null) FOLLOWED_ORGANIZATION else 0.0
        val organizationReason: String? get() = organization?.let { "팔로우한 ${it.name}" }
    }

    // 팔로우: 그 시리즈를 팔로우했는지, 여는 조직 · 등록된 조직 가운데 팔로우한 조직(여는 조직 먼저, 하위 조직은 보지 않는다)
    private fun follow(facts: ActivityFacts, own: List<OrganizationId>): Follow {
        val program = facts.programId in input.followedPrograms
        val organization = own.firstOrNull { it in input.followedOrganizations }?.let { input.organizations[it] }
        return Follow(program, "팔로우한 ${facts.programName}".takeIf { program }, organization)
    }

    // 기록으로 생긴 조직 관심의 이유: 그 조직, 아니면 같은 상위 조직
    private fun organizationReason(
        own: List<OrganizationId>,
        atOrganization: Double,
        parent: OrganizationNode?,
        atParent: Double,
    ): String? = when {
        atOrganization >= REASON_THRESHOLD ->
            input.organizations[own.maxBy { organizationHistory[it] ?: 0.0 }]?.let { "${it.name}에 관심을 보였어요" }

        atParent >= REASON_THRESHOLD && parent != null -> "같은 ${parent.name} 그룹"

        else -> null
    }

    // 소속과 이 활동의 조직이 맞는 정도와 이유에 쓸 조직 이름. 같은 조직이면 1, 한쪽이 다른 쪽의 상위 조직이면 0.6(넓은 상위 조직은 뺀다).
    // 이 활동의 조직이 소속의 아래(소속 삼성, 여는 곳 삼성전자)면 소속의 이름, 위(소속 컴퓨터공학과, 여는 곳 테스트대학교)면 여는 곳의 이름
    private fun membership(own: List<OrganizationId>): Pair<String, Double>? {
        val members = input.memberOrganizations
        val self = own.firstOrNull { it in members }?.let { input.organizations[it] }
        if (self != null) return self.name to MEMBER_SELF
        val below = own.asSequence().flatMap { chain(it).drop(1) }.firstOrNull { it.id in members && !it.broad }
        val above = members.asSequence().flatMap { chain(it).drop(1) }.firstOrNull { it.id in own && !it.broad }
        return (below ?: above)?.let { it.name to MEMBER_RELATED }
    }

    // 그 조직부터 맨 위까지
    private fun chain(id: OrganizationId): List<OrganizationNode> = generateSequence(input.organizations[id]) { node ->
        node.parentId?.let { input.organizations[it] }
    }.take(MAX_DEPTH).toList()

    // 관심을 올려 받을 상위 조직. 바로 아래 조직이 많은 넓은 상위 조직(예: 연합동아리)은 없는 것으로 본다
    private fun parentOf(id: OrganizationId): OrganizationNode? =
        input.organizations[id]?.parentId?.let { input.organizations[it] }?.takeUnless { it.broad }

    private val OrganizationNode.broad: Boolean get() = childCount > BROAD_CHILDREN

    // 반감기 90일
    private fun decay(at: OffsetDateTime): Double {
        val days = Duration.between(at, now).toHours().coerceAtLeast(0) / HOURS_PER_DAY
        return HALF.pow(days / HALF_LIFE_DAYS)
    }

    companion object {
        // 점수(규칙 합이 100 근처). 예전의 분야 40 · 종류 30 · 마감 5에 조직 · 시리즈 20(예전 대기열의 조직 친화도 0.15 대신)과
        // 취향 유사도 25(예전 대기열의 0.25, 2026-11-23 포스터 기준으로 되살림)를 더했다
        const val FIELD_POINTS = 40.0
        const val KIND_POINTS = 30.0
        const val ORGANIZATION_POINTS = 20.0
        const val DEADLINE_POINTS = 5.0

        // 취향 유사도(포스터 RECOMMENDATION ③의 0.25 × 규칙 100점). 임베딩 코사인과 낱말 BM25 코사인을 합친 한 값이다(taste)
        const val TASTE_POINTS = 25.0

        // 취향 유사도에서 낱말(BM25 내용 관심)의 몫 β. 나머지 1 − β가 임베딩 코사인이다. 운영 공개 활동 복사본으로 0.2 · 0.35 · 0.5를 견주어 정한
        // 시작값이다(임베딩을 주로 두되 낱말이 이름 · 기술 이름 일치로 순서를 바꿀 수 있는 크기, 한글 두 글자 조각의 우연한 일치는 1점 안팎)
        const val LEXICAL_SHARE = 0.3

        // MMR(포스터 RECOMMENDATION ④): λ × 점수/100 − (1 − λ) × 이미 고른 카드와의 최대 유사도
        const val MMR_LAMBDA = 0.7
        private const val SCORE_SCALE = 100.0

        // 취향 유사도가 이 값 이상이면 근거형 이유를 찾는다. 근거는 기록한 활동과 후보의 코사인이 0.75(예전 dearby-api와 같다), 직무와 후보의
        // 코사인이 0.55 이상일 때만 쓴다. KURE-v1로 운영 공개 활동을 재어 정한 시작값이다(시리즈 사이 코사인 0.44~0.78, 같은 분야 0.7대,
        // 직무 글은 짧아 가장 맞는 활동도 0.55~0.57)
        private const val TASTE_REASON_THRESHOLD = 0.1
        private const val SIMILAR_REASON_THRESHOLD = 0.75
        private const val JOB_REASON_THRESHOLD = 0.55

        // 모집 상태(2026-11-23 계약: 모든 공개 활동이 후보, 점수가 비슷하면 모집 중 → 모집 예정 → 모집 마감 · 끝남). 지원할 수 있는 것을 앞에 둔다
        const val OPEN_POINTS = 15.0
        const val UPCOMING_POINTS = 8.0
        const val CLOSED_POINTS = 0.0
        val STATUS_POINTS = mapOf(
            RecruitmentStatus.OPEN to OPEN_POINTS,
            RecruitmentStatus.UPCOMING to UPCOMING_POINTS,
            RecruitmentStatus.CLOSED to CLOSED_POINTS,
        )
        private val STATUS_ORDER = mapOf(
            RecruitmentStatus.OPEN to 0,
            RecruitmentStatus.UPCOMING to 1,
            RecruitmentStatus.CLOSED to 2,
        )
        const val CLOSED_REASON = "지난 기수 · 다음 기수는 팔로우로 알림"
        const val CLOSED_FOLLOWED_REASON = "지난 기수 · 다음 기수가 열리면 알림"

        // 낱말 쪽(내용 관심)이 이 값 이상이면 낱말의 근거(기록한 활동 · 직무, 못 정하면 낱말 둘)를 쓴다(임베딩의 근거가 없을 때)
        private const val CONTENT_REASON_THRESHOLD = 0.3
        private const val CONTENT_REASON_WORDS = 2
        const val LESS_FIELD_POINTS = 50.0

        // 기록의 가중치(계약 02 "맞춤 대기열의 추천"의 재료만). 캘린더에만은 쓰지 않는다
        const val CONFIRMED = 1.0 // 확정된 신청
        const val APPLIED = 0.7 // 신청(대기 · 선발 중 · 탈락, 본인 기록 포함)
        const val BOOKMARK = 0.4 // 찜(2026-11-17 결정: 예전 관심 있어요와 하나)
        const val COMPLETE = 0.1
        const val OPEN_DETAIL = 0.1
        const val SKIP_EARLY = -0.05
        const val DISMISS = -0.3
        const val CANCELLED = -0.2 // 신청 취소(REMOVE 신호)

        // 직무 낱말의 무게
        const val DESIRED_JOB = 1.0
        const val DESIRED_JOB_ANCESTOR = 0.6
        const val CURRENT_JOB = 0.7
        const val CURRENT_JOB_ANCESTOR = 0.4

        private const val MEMBER_SELF = 1.0

        // 팔로우(docs/api/follow.md "추천"): 시리즈는 시리즈 관심 1, 조직은 소속(같은 조직)과 같은 1
        private const val FOLLOWED_PROGRAM = 1.0
        private const val FOLLOWED_ORGANIZATION = MEMBER_SELF
        private const val MEMBER_RELATED = 0.6
        private const val ORGANIZATION_SHARE = 0.6
        private const val PARENT_SHARE = 0.3
        private const val BROAD_CHILDREN = 10
        private const val MAX_DEPTH = 20
        private const val REASON_THRESHOLD = 0.3
        private const val MAX_INTEREST_REASONS = 2
        private const val HALF = 0.5
        private const val HALF_LIFE_DAYS = 90.0
        private const val HOURS_PER_DAY = 24.0
        private const val MIN_CONTAINED_LENGTH = 2
        private val DEADLINE_WINDOW: Duration = Duration.ofDays(14)

        // 이유에 쓰는 종류 이름(docs/api/program.md "종류"의 화면 이름)
        val KIND_NAMES = mapOf(
            ProgramKind.BOOTCAMP to "부트캠프",
            ProgramKind.CLUB to "동아리",
            ProgramKind.CONTEST to "공모전",
            ProgramKind.HACKATHON to "해커톤",
            ProgramKind.STUDY to "스터디",
            ProgramKind.OTHER to "기타",
            ProgramKind.CONFERENCE to "컨퍼런스",
            ProgramKind.MEETUP to "밋업",
            ProgramKind.LECTURE to "강연",
            ProgramKind.WORKSHOP to "워크숍",
        )

        // 근거형 이유의 글(docs/api/recommendation.md "이유")
        // 직무: "희망 직무 '데이터'와 맞아요", "현직업 '백엔드 개발자'와 맞아요"
        fun jobReason(source: JobSource): String {
            val name = shortened(source.name, MAX_JOB_NAME)
            return "${if (source.desired) "희망 직무" else "현직업"} '$name'${withParticle(name)} 맞아요"
        }

        // 기록한 활동: "찜한 ○○와 비슷해요", 신청 · 확정된 신청이면 "신청한 ○○와 비슷해요"
        private fun similarReason(evidence: Evidence): String {
            val facts = evidence.facts
            val name = shortened(facts.text.activityName.ifBlank { facts.programName }, MAX_ACTIVITY_NAME)
            val verb = if (evidence.relation == ProgramRelation.BOOKMARKED) "찜한" else "신청한"
            return "$verb $name${withParticle(name)} 비슷해요"
        }

        private const val MAX_JOB_NAME = 10
        private const val MAX_ACTIVITY_NAME = 12
        private const val ELLIPSIS = "…"

        // 칩에 들어가게 글자 수(코드 포인트)를 줄인다. 넘으면 앞부분과 "…"
        fun shortened(name: String, max: Int): String {
            val trimmed = name.trim()
            val count = trimmed.codePointCount(0, trimmed.length)
            if (count <= max) return trimmed
            return trimmed.substring(0, trimmed.offsetByCodePoints(0, max - 1)).trimEnd() + ELLIPSIS
        }

        // 받침이 있으면 "과", 없으면 "와". 한글은 마지막 글자, 숫자는 읽는 소리, 영문은 l · m · n · ng로 끝나면 받침으로 본다
        fun withParticle(name: String): String {
            val last = name.lastOrNull { it.isLetterOrDigit() } ?: return "와"
            val final = when (last) {
                in '가'..'힣' -> (last - '가') % JONGSEONG_COUNT != 0

                in '0'..'9' -> last in "013678"

                else -> name.lowercase().trimEnd { !it.isLetterOrDigit() }.let {
                    it.endsWith("l") || it.endsWith("m") || it.endsWith("n") || it.endsWith("ng")
                }
            }
            return if (final) "과" else "와"
        }

        private const val JONGSEONG_COUNT = 28

        val RELATION_REASONS = mapOf(
            ProgramRelation.CONFIRMED to "지난 기수에 참여했어요",
            ProgramRelation.APPLIED to "지난 기수에 신청했어요",
            ProgramRelation.BOOKMARKED to "찜한 시리즈",
        )

        // 합을 -1~1로: 부호를 두고 1 - e^(-|합|)
        fun squash(sum: Double): Double = sum.sign * (1 - exp(-abs(sum)))

        // 태그 이름과 직무 낱말이 맞는지: 공백 · 가운뎃점 · 문장 부호를 빼고 소문자로 맞춘 뒤 같거나, 두 글자 이상이면 한쪽이 다른 쪽에 든다
        fun matches(tagName: String, term: String): Boolean {
            val tag = normalized(tagName)
            val job = normalized(term)
            if (tag.isEmpty() || job.isEmpty()) return false
            if (tag == job) return true
            return minOf(tag.length, job.length) >= MIN_CONTAINED_LENGTH && (tag.contains(job) || job.contains(tag))
        }

        private val IGNORED = Regex("[\\s·ㆍ・.,/&+()\\-_]")

        private fun normalized(text: String) =
            Normalizer.normalize(text, Normalizer.Form.NFC).lowercase().replace(IGNORED, "")
    }
}
