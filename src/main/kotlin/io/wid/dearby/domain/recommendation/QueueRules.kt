package io.wid.dearby.domain.recommendation

import io.wid.dearby.domain.activity.ActivityId
import io.wid.dearby.domain.organization.OrganizationId
import io.wid.dearby.domain.program.ProgramId
import io.wid.dearby.domain.program.ProgramKind
import io.wid.dearby.domain.tag.Tag
import io.wid.dearby.domain.tag.TagId
import java.text.Normalizer
import java.time.Duration
import java.time.LocalDateTime
import java.time.OffsetDateTime
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sign

// 추천에 쓰는 활동 하나의 사실: 그 활동이 딸린 프로그램(이름 · 종류 · 태그 · 여는 조직 · 등록된 조직)과 모집 마감 분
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
)

// 내용 유사도(ContentMatch)에 쓰는 활동의 글: 활동 이름 · 소개, 프로그램 소개, 여는 조직 · 등록된 조직의 이름.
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

// 같은 시리즈의 이유로 쓰는 관계(강한 순): 확정된 신청, 신청(확정 전 · 탈락 포함), 관심 있어요
enum class ProgramRelation { CONFIRMED, APPLIED, LIKED }

// 활동 기록 하나: 그 활동의 사실, 감쇠 전 가중치(부정 신호는 음수), 시각, 같은 시리즈의 이유로 쓸 관계(없으면 null)
data class HistoryEvent(
    val facts: ActivityFacts,
    val weight: Double,
    val at: OffsetDateTime,
    val relation: ProgramRelation?,
)

// 프로필의 직무에서 끌어낸 낱말과 그 무게(희망 직무 > 현직업, 고른 분류 > 그 조상)
data class JobTerm(val text: String, val weight: Double)

// 한 회원의 추천 재료. lessFields는 "분야 덜 보기"의 (분야, 시각), memberOrganizations는 소속(인증한 소속 · 동아리 · 현직업의 조직),
// organizations는 후보 · 기록 · 소속의 조직 사슬을 잇는 마디, followedOrganizations · followedPrograms는 팔로우한 조직 · 시리즈
data class QueueInput(
    val jobTerms: List<JobTerm>,
    val history: List<HistoryEvent>,
    val lessFields: List<Pair<TagId, OffsetDateTime>>,
    val memberOrganizations: Set<OrganizationId>,
    val organizations: Map<OrganizationId, OrganizationNode>,
    val followedOrganizations: Set<OrganizationId> = emptySet(),
    val followedPrograms: Set<ProgramId> = emptySet(),
) {
    // 프로필과 기록이 모두 비었는지(그러면 마감 순이다)
    val empty: Boolean
        get() = jobTerms.isEmpty() && history.isEmpty() && lessFields.isEmpty() && memberOrganizations.isEmpty() &&
            followedOrganizations.isEmpty() && followedPrograms.isEmpty()
}

// 고른 활동과 고른 이유(점수는 내보내지 않는다)
data class QueuePick(val facts: ActivityFacts, val reasons: List<String>)

/**
 * 맞춤 대기열의 점수와 이유(docs/api/recommendation.md "점수"). 예전 dearby-api의 RecommendationRules · 대기열 점수를 옮겼고
 * 추천 설정(분야 · 종류 · 성격) 대신 프로필의 직무와 활동 기록에서 끌어낸 관심을 쓴다.
 * now는 감쇠의 기준(UTC), seoulNow는 마감 임박의 기준(서울 벽시계, 분까지)이다.
 */
class QueueRules(
    private val input: QueueInput,
    private val now: OffsetDateTime,
    private val seoulNow: LocalDateTime,
    // 내용 유사도의 말뭉치(후보 전체). 비면 pick이 받은 후보를 말뭉치로 쓴다
    private val corpus: List<ActivityFacts> = emptyList(),
) {

    private val fieldHistory = HashMap<TagId, Double>()
    private val kindHistory = HashMap<ProgramKind, Double>()
    private val programHistory = HashMap<ProgramId, Double>()
    private val programRelation = HashMap<ProgramId, ProgramRelation>()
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
                programRelation.merge(facts.programId, relation) { a, b -> minOf(a, b) }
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

    // 내용 유사도의 질의(낱말마다의 무게): 직무 낱말은 그 무게의 가장 큰 값, 관심 있어요 · 신청 · 확정 기록은 감쇠한 가중치를 더한 값.
    // 둘을 더한다. 부정 반응(관심 없어요 · 일찍 넘김 · 신청 취소)과 약한 신호(끝까지 봄 · 자세히 봄)는 넣지 않는다
    private val contentQuery: Map<String, Double> = run {
        val job = HashMap<String, Double>()
        input.jobTerms.forEach { term ->
            ContentTokenizer.tokens(term.text).forEach { job.merge(it.term, term.weight, ::maxOf) }
        }
        val history = HashMap<String, Double>()
        input.history.filter { it.relation != null && it.weight > 0 }.forEach { event ->
            val weight = event.weight * decay(event.at)
            ContentTokenizer.tokens(ContentMatch.queryTextOf(event.facts)).map { it.term }.distinct()
                .forEach { history.merge(it, weight, Double::plus) }
        }
        (job.keys + history.keys).associateWith { (job[it] ?: 0.0) + (history[it] ?: 0.0) }
    }

    private var contentMatch: ContentMatch? = null

    private fun contentMatch(candidates: List<ActivityFacts>): ContentMatch =
        contentMatch ?: ContentMatch(corpus.ifEmpty { candidates }, contentQuery).also { contentMatch = it }

    // 후보를 점수 순으로 줄 세워 size개까지 고른다. 같은 프로그램은 둘까지(taken은 이미 센 프로그램마다의 수).
    // 프로필과 기록이 비면 마감이 가까운 순이다. deferred의 활동은 점수와 관계없이 맨 뒤로 미룬다(다음 묶음의 방금 본 카드)
    fun pick(
        candidates: List<ActivityFacts>,
        size: Int,
        taken: Map<ProgramId, Int> = emptyMap(),
        deferred: Set<ActivityId> = emptySet(),
    ): List<QueuePick> {
        val match = contentMatch(candidates)
        val scored = candidates.map { score(it, match) }
        val byPoints = if (input.empty) BY_DEADLINE else compareByDescending<Scored> { it.points }.then(BY_DEADLINE)
        val ordered = scored.sortedWith(compareBy<Scored> { it.facts.activityId in deferred }.then(byPoints))
        val perProgram = HashMap(taken)
        return ordered.asSequence()
            .filter { perProgram.merge(it.facts.programId, 1, Int::plus)!! <= PER_PROGRAM }
            .take(size)
            .map { QueuePick(it.facts, it.reasons) }
            .toList()
    }

    private class Scored(val facts: ActivityFacts, val points: Double, val reasons: List<String>)

    // 이유는 관심 둘(조직 · 시리즈 → 분야 → 내용 → 종류 차례)과 마감 임박 하나까지. 덜 보기로 한 분야는 이유에 쓰지 않는다.
    // 내용 관심은 프로필과 기록이 비면 쓰지 않는다
    private fun score(facts: ActivityFacts, match: ContentMatch): Scored {
        val fields = facts.tags.map { it to fieldInterest(it) }.sortedByDescending { it.second }
        val field = fields.firstOrNull()?.second ?: 0.0
        val kind = squash(kindHistory[facts.kind] ?: 0.0)
        val organization = organization(facts)
        val content = if (input.empty) 0.0 else match.score(facts.activityId)
        val fieldReasons =
            fields.filter { it.second >= REASON_THRESHOLD && it.first.id !in lessField }.map { it.first.name }
        val interests = listOfNotNull(organization.reason) + fieldReasons +
            listOfNotNull(contentReason(facts, match, content, fieldReasons)) +
            listOfNotNull(KIND_NAMES.getValue(facts.kind).takeIf { kind >= REASON_THRESHOLD })
        val end = facts.recruitEnd?.takeIf { !it.isBefore(seoulNow) && !it.isAfter(seoulNow.plus(DEADLINE_WINDOW)) }
        val reasons =
            interests.take(MAX_INTEREST_REASONS) + listOfNotNull(end?.let { "${it.monthValue}월 ${it.dayOfMonth}일 마감" })
        val less = facts.tags.sumOf { lessField[it.id] ?: 0.0 }.coerceAtMost(1.0)
        val points = FIELD_POINTS * field + KIND_POINTS * kind + ORGANIZATION_POINTS * organization.score +
            CONTENT_POINTS * content + (if (end != null) DEADLINE_POINTS else 0.0) - LESS_FIELD_POINTS * less
        return Scored(facts, points, reasons)
    }

    // 내용 관심이 문턱 이상이면 가장 크게 보탠 원래 낱말 둘("백엔드·Spring"). 분야 이유와 같은 낱말은 뺀다
    private fun contentReason(
        facts: ActivityFacts,
        match: ContentMatch,
        content: Double,
        fieldReasons: List<String>,
    ): String? {
        if (content < CONTENT_REASON_THRESHOLD) return null
        val shown = fieldReasons.map(::normalized).toSet()
        return match.topWords(facts.activityId).filter { normalized(it) !in shown }.take(CONTENT_REASON_WORDS)
            .takeIf { it.isNotEmpty() }?.joinToString("·")
    }

    // 분야 하나의 관심(-1~1): 프로필의 직무가 맞는 정도와 기록의 관심을 합친다
    private fun fieldInterest(tag: Tag): Double {
        val profile = input.jobTerms.filter { matches(tag.name, it.text) }.maxOfOrNull { it.weight } ?: 0.0
        val history = squash(fieldHistory[tag.id] ?: 0.0)
        return if (history >= 0) 1 - (1 - profile) * (1 - history) else (profile + history).coerceAtLeast(-1.0)
    }

    private class OrganizationScore(val score: Double, val reason: String?)

    // 같은 조직 · 시리즈에 관심(-1~1)과 그 이유 하나. 팔로우한 시리즈는 시리즈 관심 1, 팔로우한 조직(여는 조직이나 등록된 조직이 그 조직.
    // 하위 조직은 넣지 않는다)은 소속과 같은 1이다
    private fun organization(facts: ActivityFacts): OrganizationScore {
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
            ?: programRelation[facts.programId]?.takeIf { program > 0 }?.let(RELATION_REASONS::getValue)
            ?: follow.organizationReason
            ?: member?.let { "내 소속 ${it.first}" }
            ?: organizationReason(own, atOrganization, parent, atParent)
        return OrganizationScore(score, reason)
    }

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
        // 점수(합이 100 근처). 예전의 분야 40 · 종류 30 · 마감 5에 조직 · 시리즈 20을 더했다(예전 대기열의 조직 친화도 0.15와 벡터 0.25 대신)
        const val FIELD_POINTS = 40.0
        const val KIND_POINTS = 30.0
        const val ORGANIZATION_POINTS = 20.0
        const val DEADLINE_POINTS = 5.0
        const val CONTENT_POINTS = 15.0 // 내용 유사도(BM25, 0~1)

        // 내용 관심이 이 값 이상이면 이유에 낱말 둘을 쓴다
        private const val CONTENT_REASON_THRESHOLD = 0.5
        private const val CONTENT_REASON_WORDS = 2
        const val LESS_FIELD_POINTS = 50.0

        // 기록의 가중치(계약 02 "맞춤 대기열의 추천"의 재료만). 찜 · 캘린더에만은 쓰지 않는다(2026-11-17 결정)
        const val CONFIRMED = 1.0 // 확정된 신청
        const val APPLIED = 0.7 // 신청(대기 · 선발 중 · 탈락, 본인 기록 포함)
        const val LIKE = 0.4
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

        const val PER_PROGRAM = 2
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

        val RELATION_REASONS = mapOf(
            ProgramRelation.CONFIRMED to "지난 기수에 참여했어요",
            ProgramRelation.APPLIED to "지난 기수에 신청했어요",
            ProgramRelation.LIKED to "관심 표시한 시리즈",
        )

        // 마감이 가까운 순(모르면 끝), 같으면 활동 id
        private val BY_DEADLINE: Comparator<Scored> = compareBy<Scored, LocalDateTime?>(nullsLast()) {
            it.facts.recruitEnd
        }
            .thenBy { it.facts.activityId }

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
