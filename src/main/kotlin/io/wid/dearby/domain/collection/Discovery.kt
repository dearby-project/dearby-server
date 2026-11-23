package io.wid.dearby.domain.collection

import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.organization.OrganizationId
import io.wid.dearby.domain.program.ProgramId
import io.wid.dearby.domain.program.ProgramKind
import java.net.URI
import java.text.Normalizer
import java.time.OffsetDateTime
import java.util.UUID

// 수집 대상 찾기(docs/api/collection.md "수집 대상 찾기"). 저장 모양은 V94

// 조직의 찾기 상태. 행이 없으면 아직 안 찾음(NOT_SEARCHED는 응답에만 쓴다).
// QUEUED: 운영자가 요청함, RUNNING: 찾는 중, FOUND: 후보(또는 이미 있는 시리즈)가 있음, NONE: 찾아 봤지만 없음, FAILED: 실패(없음으로 치지 않는다)
enum class DiscoveryStatus { NOT_SEARCHED, QUEUED, RUNNING, FOUND, NONE, FAILED }

// AUTO: 배치가 차례로 고른 조직, MANUAL: 운영자가 "다시 찾기"를 누른 조직
enum class DiscoveryTrigger { AUTO, MANUAL }

enum class DiscoveryRunStatus { RUNNING, SUCCEEDED, FAILED }

// PENDING: 운영자 확인 대기, APPROVED: 시리즈로 만듦, DISMISSED: 버림(다시 올라오지 않는다), LINKED: 이미 있는 시리즈에 이음
enum class CandidateStatus { PENDING, APPROVED, DISMISSED, LINKED }

data class OrgDiscovery(
    val organizationId: OrganizationId,
    val status: DiscoveryStatus,
    val excluded: Boolean,
    val requestedAt: OffsetDateTime?,
    val requestedBy: UserId?,
    val failureCount: Int,
    val lastRunId: UUID?,
    val searchedAt: OffsetDateTime?,
    val updatedAt: OffsetDateTime,
)

data class DiscoveryRun(
    val id: UUID,
    val organizationId: OrganizationId,
    val trigger: DiscoveryTrigger,
    val status: DiscoveryRunStatus,
    val keywords: List<String>,
    val candidateCount: Int,
    val linkedCount: Int,
    val knownCount: Int,
    val rejectedCount: Int,
    val model: String?,
    val stats: Map<String, Any?>?,
    val error: String?,
    val requestedBy: UserId?,
    val startedAt: OffsetDateTime,
    val finishedAt: OffsetDateTime?,
) {
    // 찾은 것(새 후보 · 이미 있는 시리즈 · 이미 올라온 후보)의 수. 0이면 "찾아 봤지만 없음"
    val foundCount: Int get() = candidateCount + linkedCount + knownCount
}

// 후보의 근거 하나: 받은 페이지(또는 검색 결과) 주소와 그 페이지에서 그대로 옮긴 구절. verified는 배치가 받은 페이지 글과 대조한 결과
data class CandidateEvidence(val url: String, val quote: String, val verified: Boolean?)

data class CollectionCandidate(
    val id: UUID,
    val organizationId: OrganizationId,
    val runId: UUID?,
    val lastRunId: UUID?,
    val status: CandidateStatus,
    val name: String,
    val nameKey: String,
    val kind: ProgramKind,
    val websiteUrl: String,
    val websiteKey: String,
    val description: String?,
    // 되풀이되는 시리즈인지(Claude의 판단). null이면 모름
    val recurring: Boolean?,
    val evidence: List<CandidateEvidence>,
    val evidenceVerified: Boolean,
    val programId: ProgramId?,
    val seenCount: Int,
    val createdAt: OffsetDateTime,
    val lastSeenAt: OffsetDateTime,
    val decidedAt: OffsetDateTime?,
    val decidedBy: UserId?,
)

// 같은 시리즈인지 견주는 열쇠(docs/api/collection.md "중복")
object DiscoveryKeys {

    // 이름 열쇠: 호환 정규화(NFKC) · 소문자, 앞뒤의 회차 · 연도 꼬리("제12회" · "15기" · "2026" · "시즌 3" · "vol.2")를 떼고 글자 · 숫자만 남긴다.
    // 꼬리를 떼고 남는 것이 없으면 꼬리째 쓴다
    fun nameKey(name: String): String {
        val normalized = Normalizer.normalize(name, Normalizer.Form.NFKC).lowercase().trim()
        var stripped = normalized
        repeat(MAX_STRIPS) {
            val next = stripped.replace(LEADING_ROUND, "").replace(TRAILING_ROUND, "").trim()
            if (next == stripped) return@repeat
            stripped = next
        }
        return comparable(stripped).ifEmpty { comparable(normalized) }
    }

    // 공식 사이트 열쇠: 호스트(소문자, 앞의 www. 뗌) + 경로(끝의 / · index 파일 뗌, 소문자). 질의 · 조각은 뺀다. 읽지 못하면 소문자 주소 그대로
    fun websiteKey(url: String): String {
        val uri = runCatching { URI(url.trim()) }.getOrNull()
        val host = uri?.host?.lowercase()?.removePrefix("www.") ?: return url.trim().lowercase()
        val path = (uri.rawPath ?: "").lowercase().replace(INDEX_FILE, "").trimEnd('/')
        return host + path
    }

    // 조직 홈페이지 도메인(www. 뗌)만 가리키는 열쇠인지. 조직 첫 화면은 시리즈의 공식 사이트로 견주지 않는다(다른 시리즈가 모두 같아진다)
    fun isOrganizationHome(websiteKey: String, homepageDomain: String?): Boolean =
        homepageDomain != null && websiteKey == homepageDomain.lowercase().removePrefix("www.")

    // 공식 사이트 열쇠의 줄기: 경로 끝의 숫자 · 연도 꼬리를 뗀다("toss.im/slash-24" → "toss.im/slash", "conf.kr/2025" → "conf.kr").
    // 글자에 붙은 숫자("slash24" · "slash-24" · "slash_2024")와 연도만인 마지막 마디("/2025")만 떼고, 숫자만인 다른 마디("/events/123")는
    // 글 번호일 수 있어 그대로 둔다. 경로가 없는 열쇠(호스트만)는 그대로다. 같은 호스트에서 이 꼬리만 다른 주소는 같은 시리즈로 본다
    fun websiteStem(websiteKey: String): String = generateSequence(websiteKey) { stem ->
        stem.takeIf { '/' in it }
            ?.replace(ATTACHED_NUMBER, "$1")?.replace(YEAR_SEGMENT, "")?.trimEnd('/', '-', '_')
            ?.takeIf { it != stem }
    }.take(MAX_STRIPS + 1).last()

    // 이름의 다른 이름들: 이름 열쇠, 괄호를 뗀 이름의 열쇠, 괄호 속 영문 약칭("삼성청년SW·AI아카데미(SSAFY)"의 "ssafy").
    // 약칭은 영문 대문자(숫자 섞임) 3~10자만 쓴다("(온라인)" 같은 설명 괄호로 다른 시리즈가 같아지지 않게)
    fun nameAliases(name: String): Set<String> {
        val normalized = Normalizer.normalize(name, Normalizer.Form.NFKC)
        val acronyms = PARENTHESIZED.findAll(normalized)
            .map { match -> match.groupValues[1].filter(Char::isLetterOrDigit) }
            .filter { ACRONYM.matches(it) }
            .map { it.lowercase() }
        val bare = normalized.replace(PARENTHESIZED, " ").trim()
        return buildSet {
            add(nameKey(name))
            if (bare.isNotEmpty()) add(nameKey(bare))
            addAll(acronyms)
        }
    }

    private fun comparable(text: String) = text.filter(Char::isLetterOrDigit)

    private const val MAX_STRIPS = 3
    private val LEADING_ROUND = Regex("^(제\\s*\\d+\\s*(회|기|차)|\\d{4}\\s*년?|\\d+\\s*(회|기|차))\\s*[.:·\\-]?\\s*")
    private val TRAILING_ROUND = Regex(
        "\\s*[(\\[]?\\s*(제?\\s*\\d+\\s*(회|기|차|th|st|nd|rd)|\\d{4}\\s*년?|'\\d{2}|시즌\\s*\\d+|season\\s*\\d+|vol\\.?\\s*\\d+)\\s*[)\\]]?$",
    )
    private val INDEX_FILE = Regex("/index\\.(html?|do|php|jsp)$")
    private val ATTACHED_NUMBER = Regex("(\\p{L})[-_]?\\d{1,4}$")
    private val YEAR_SEGMENT = Regex("/(19|20)\\d{2}$")
    private val PARENTHESIZED = Regex("[(\\[]([^)\\]]*)[)\\]]")
    private val ACRONYM = Regex("^[A-Z][A-Z0-9]{2,9}$")
}
