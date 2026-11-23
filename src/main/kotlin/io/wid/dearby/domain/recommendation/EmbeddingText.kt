package io.wid.dearby.domain.recommendation

import io.wid.dearby.domain.activity.ActivityId
import io.wid.dearby.domain.job.JobCategory
import io.wid.dearby.domain.program.ProgramKind
import java.security.MessageDigest

// 임베딩할 활동 하나의 글 재료(docs/api/recommendation.md "임베딩 글"). 저장소가 활동 · 프로그램 · 조직 · 태그 표에서 읽는다.
// intro는 프로그램 소개의 "얻어 가는 것"(핵심), audience는 활동의 자격 · 우대 줄과 프로그램의 "이런 분께 추천해요"(대상 원문),
// region은 활동 장소의 시 · 도 약칭(place_region_code)
data class EmbeddingSource(
    val activityId: ActivityId,
    val programName: String,
    val organizationNames: List<String>,
    val activityName: String,
    val kind: ProgramKind,
    val tags: List<String>,
    val summary: String?,
    val highlights: List<String>,
    val audience: List<String>,
    val region: String?,
    val description: String?,
)

/**
 * 임베딩 글(포스터 RECOMMENDATION ①, 예전 dearby-api의 EmbeddingText를 옮겼다): 프로그램 이름 · 조직 이름 · 활동 이름 · 종류 · 분야(태그) ·
 * 한 줄 소개 · 핵심 · 대상 원문 · 지역(시 · 도) · 설명 전체. 날짜 · 시각 · 마감 · 비용 숫자 · 나이 조건 · URL · 연락처는 규칙이 따로 보므로 지우고,
 * 설명을 맨 뒤에 두어 모델 최대 길이에서 잘리면 설명 끝이 잘린다. 이 서버의 태그에는 종류(분야 · 성격)가 없어 한 줄로 둔다
 */
object EmbeddingText {

    private val REMOVE = listOf(
        Regex("""https?://\S+|www\.\S+"""), // URL
        Regex("""[\w.+-]+@[\w-]+\.[\w.]+"""), // 이메일
        Regex("""\(?0\d{1,2}\)?[-. ]?\d{3,4}[-. ]?\d{4}|\b1[5-9]\d{2}-\d{4}\b"""), // 전화
        Regex("""\d{2,4}\s*[./-]\s*\d{1,2}\s*[./-]\s*\d{1,2}\.?"""), // 2026.11.01
        Regex("""(\d{2,4}\s*년\s*)?\d{1,2}\s*월(\s*\d{1,2}\s*일)?(\s*\([월화수목금토일]\))?"""), // 11월 1일(토)
        Regex("""\d{1,2}\s*:\s*\d{2}"""), // 시각
        Regex("""\d[\d,]*\s*(만\s*)?원"""), // 금액
        Regex("""만?\s*\d{1,3}\s*세(\s*(이상|이하|미만|초과))?"""), // 나이 조건
    )
    private val SPACES = Regex("""[ \t]+""")
    private val LINE_BREAKS = Regex("""\s*\n\s*""")

    fun of(source: EmbeddingSource): String = listOfNotNull(
        "프로그램: ${source.programName}",
        source.organizationNames.ifEmpty { null }?.let { "조직: ${it.joinToString(", ")}" },
        "활동: ${source.activityName}",
        "종류: ${QueueRules.KIND_NAMES.getValue(source.kind)}",
        source.tags.ifEmpty { null }?.let { "분야: ${it.joinToString(", ")}" },
        source.summary?.let(::clean)?.ifEmpty { null }?.let { "소개: $it" },
        lines(source.highlights)?.let { "핵심: $it" },
        lines(source.audience)?.let { "대상: $it" },
        source.region?.let { "지역: $it" },
        source.description?.let(::clean)?.ifEmpty { null }?.let { "설명: $it" },
    ).joinToString("\n")

    // 직무 분류의 글: 맨 위부터 그 분류까지의 한국어 이름(영어 이름은 괄호), 별칭. 기록이 없는 회원의 취향(희망 직무 · 현직업)에 쓴다
    fun of(path: List<JobCategory>): String {
        val category = path.last()
        val names = path.joinToString(" > ") { node -> node.name.ko + (node.name.en?.let { " ($it)" } ?: "") }
        return listOfNotNull(
            "직무: $names",
            category.aliases.ifEmpty { null }?.let { "별칭: ${it.joinToString(", ")}" },
        ).joinToString("\n")
    }

    // 글이 바뀐 것만 다시 임베딩한다: sha256(모델 + 글)
    fun hash(model: String, text: String): String = MessageDigest.getInstance("SHA-256")
        .digest("$model\n$text".toByteArray())
        .joinToString("") { "%02x".format(it) }

    fun clean(text: String): String = REMOVE.fold(text) { acc, pattern -> pattern.replace(acc, " ") }
        .replace(SPACES, " ")
        .replace(LINE_BREAKS, "\n")
        .trim()

    private fun lines(lines: List<String>): String? =
        lines.map(::clean).filter { it.isNotEmpty() }.ifEmpty { null }?.joinToString(" / ")
}
