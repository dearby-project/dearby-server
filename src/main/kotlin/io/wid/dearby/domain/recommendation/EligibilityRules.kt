package io.wid.dearby.domain.recommendation

import io.wid.dearby.domain.profile.EmploymentStatus
import java.text.Normalizer

/**
 * 맞춤 대기열에서 자격이 맞지 않는 활동을 빼는 판정(docs/api/recommendation.md "자격"). 서버의 자격은 화면에 그대로 보이는 글 줄이고
 * 구조화한 자격 키가 없다(docs/api/activity.md "자격: 필수와 우대"). 그래서 판정할 수 있는 범위만 본다:
 * 필수 자격 줄 하나가 아래 낱말 그대로(공백 · 가운뎃점을 빼고)일 때만 프로필의 지금 상태와 견준다. "또는"이 든 줄, 나이 · 학년 · 지역 · 전공 같은
 * 그 밖의 줄, 지금 상태를 비운 회원은 판정하지 않는다(뺄 이유가 없다). 구분 항목이 필수 자격을 덮어쓴 활동도 판정하지 않는다.
 */
object EligibilityRules {

    // 미취업자만: 재직이면 뺀다
    private val UNEMPLOYED_ONLY = setOf("미취업자", "미취업자만", "미취업청년", "현재미취업자", "미취업상태인자")

    // 재직자만: 학생 · 무직이면 뺀다
    private val EMPLOYED_ONLY = setOf("재직자", "재직자만", "현직자", "현업종사자", "직장인", "재직중인자")

    // 학생만: 재직 · 무직 · 프리랜서면 뺀다
    private val STUDENT_ONLY = setOf(
        "재학생", "재학생만", "대학생", "대학(원)생", "대학생및대학원생", "대학재학생", "대학교재학생", "대학(원)재학생",
        "재학생및휴학생", "재학휴학생", "대학재학휴학생", "재학중인학생",
    )

    private val IGNORED = Regex("[\\s·ㆍ・,]")

    // 그 활동이 이 회원에게 맞지 않는 것이 분명한지
    fun excludes(facts: ActivityFacts, status: EmploymentStatus?): Boolean {
        if (status == null || facts.eligibilityOverridden) return false
        return facts.eligibility.map(::normalized).any { line ->
            when (line) {
                in UNEMPLOYED_ONLY -> status == EmploymentStatus.EMPLOYED
                in EMPLOYED_ONLY -> status == EmploymentStatus.STUDENT || status == EmploymentStatus.UNEMPLOYED
                in STUDENT_ONLY -> status != EmploymentStatus.STUDENT
                else -> false
            }
        }
    }

    private fun normalized(line: String) = Normalizer.normalize(line, Normalizer.Form.NFC).replace(IGNORED, "")
}
