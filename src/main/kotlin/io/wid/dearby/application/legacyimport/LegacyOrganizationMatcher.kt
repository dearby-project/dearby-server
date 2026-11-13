package io.wid.dearby.application.legacyimport

import io.wid.dearby.domain.organization.OrganizationId
import io.wid.dearby.domain.organization.OrganizationKind
import java.text.Normalizer

// 이미 있는 확인된 조직 하나(맞출 후보)
data class OrganizationCandidate(
    val id: OrganizationId,
    val name: String,
    val parentId: OrganizationId?,
    val kind: OrganizationKind?,
)

// 옛 조직을 이미 있는 조직에 이름으로 맞춘다(#238, docs/import-legacy.md "조직 맞추기"). DB를 보지 않는다.
// 이름은 NFC · 소문자 · 공백 없이 견준다. 후보는 같은 이름, 두 쪽 모두 영문자를 낱자 이름으로 읽으면 같은 이름(공시 자료의 회사 이름이
// "케이티" · "LG씨엔에스" · "신세계I&C"다), 끝의 "그룹"을 뗀 이름(공정위 기업집단은 "현대자동차" · "포스코"다)이다.
// 후보가 하나면 그 조직이다. 여럿이면 모두 한 상위 사슬에 있을 때만(기업집단 "카카오"와 그 아래 회사 "카카오") 맨 위 조직으로 맞추고
// 아니면 사람이 고른다. 틀리게 붙이느니 묻는다
internal class LegacyOrganizationMatcher(existing: List<OrganizationCandidate>) {

    sealed interface Match

    data class Found(val id: OrganizationId, val rule: String) : Match

    data class Ambiguous(val reason: String) : Match

    data object None : Match

    private val byId = existing.associateBy { it.id }
    private val byName = existing.groupBy { normalize(it.name) }
    private val bySpelledName = existing.groupBy { spelled(it.name) }

    // kind가 있으면(묶음 아래의 옛 조직) 그 종류의 조직만 후보다: 동아리 "DF"를 회사 "디에프"에 붙이지 않는다.
    // 같은 이름인데 종류가 다른 조직만 있으면 같은 곳인지 알 수 없어 사람이 고른다
    fun match(name: String, kind: OrganizationKind?): Match {
        val exact = byName[normalize(name)].orEmpty()
        val withoutGroup = name.trim().removeSuffix(GROUP_SUFFIX)
        val alike = setOf(spelled(name), spelled(withoutGroup)).flatMap { bySpelledName[it].orEmpty() }
        val candidates = (exact + alike).distinct().filter { kind == null || it.kind == kind }
        val top = candidates.singleOrNull { top -> candidates.all { top.id in chain(it) } }
        return when {
            candidates.isEmpty() && exact.isNotEmpty() -> Ambiguous("이름이 같은 조직이 있지만 종류가 다름: ${describe(exact)}")
            candidates.isEmpty() -> None
            candidates.size == 1 -> Found(top!!.id, if (top in exact) "같은 이름" else "바꿔 읽은 이름 \"${top.name}\"")
            top != null -> Found(top.id, "같은 이름 사슬의 맨 위 \"${top.name}\"(${candidates.size}곳)")
            else -> Ambiguous("후보가 여럿: ${describe(candidates)}")
        }
    }

    // 그 조직과 위쪽 조직의 id
    private fun chain(candidate: OrganizationCandidate): List<OrganizationId> =
        generateSequence(candidate) { it.parentId?.let(byId::get) }.take(MAX_DEPTH).map { it.id }.toList()

    private fun describe(candidates: List<OrganizationCandidate>) = candidates.joinToString(", ") { candidate ->
        val parent = candidate.parentId?.let(byId::get)?.name
        "${candidate.name}${parent?.let { " (상위 $it)" }.orEmpty()} ${candidate.id}"
    }

    // 영문자와 &를 한글 낱자 이름으로 읽은 꼴: "LG CNS"와 "LG씨엔에스"가 모두 "엘지씨엔에스"
    private fun spelled(name: String) =
        normalize(name.map { LETTERS[it.uppercaseChar()] ?: it.toString() }.joinToString(""))

    private fun normalize(name: String) =
        Normalizer.normalize(name, Normalizer.Form.NFC).lowercase().filterNot { it.isWhitespace() }

    private companion object {
        const val GROUP_SUFFIX = "그룹"
        const val MAX_DEPTH = 20 // 상위 사슬이 꼬여 있어도 멈춘다
        val LETTERS = mapOf(
            'A' to "에이", 'B' to "비", 'C' to "씨", 'D' to "디", 'E' to "이", 'F' to "에프", 'G' to "지",
            'H' to "에이치", 'I' to "아이", 'J' to "제이", 'K' to "케이", 'L' to "엘", 'M' to "엠", 'N' to "엔",
            'O' to "오", 'P' to "피", 'Q' to "큐", 'R' to "알", 'S' to "에스", 'T' to "티", 'U' to "유",
            'V' to "브이", 'W' to "더블유", 'X' to "엑스", 'Y' to "와이", 'Z' to "제트", '&' to "앤",
        )
    }
}
