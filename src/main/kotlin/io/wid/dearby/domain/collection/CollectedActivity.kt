package io.wid.dearby.domain.collection

import io.wid.dearby.domain.activity.SchedulePhase
import java.text.Normalizer

// 수집한 기수 하나의 값(docs/api/collection.md "수집한 활동"). 활동 본문(POST /v1/activities)의 칸 가운데 수집이 채우는 것만 같은 모양으로 둔다.
// 날짜는 글자 그대로("2026-11-09", "17:00") 받아 두고 반영할 때 활동 규칙으로 확인한다(그래서 저장 · 비교 · 라벨이 올라온 모양을 그대로 쓴다)
data class CollectedActivity(
    val name: String,
    val recruitment: CollectedRange = CollectedRange(),
    val period: CollectedRange = CollectedRange(),
    val place: CollectedPlace? = null,
    val applyUrl: String? = null,
    val officialUrl: String? = null,
    val description: String? = null,
    val descriptionSourceUrl: String? = null,
    val eligibility: List<String> = emptyList(),
    val preferredEligibility: List<String> = emptyList(),
    val fee: String? = null,
    val benefits: List<String> = emptyList(),
    val schedules: List<CollectedSchedule> = emptyList(),
) {
    // 칸의 값을 견줄 수 있게 정리한 모양. 글은 조합형 · 공백 하나 · 앞뒤 공백 없음, 빈 글은 null, 빈 목록은 null이다
    fun normalized(field: CollectedField): Any? = when (field) {
        CollectedField.NAME -> text(name)
        CollectedField.RECRUITMENT -> recruitment.normalized()
        CollectedField.PERIOD -> period.normalized()
        CollectedField.PLACE -> place?.normalized()
        CollectedField.APPLY_URL -> text(applyUrl)
        CollectedField.OFFICIAL_URL -> text(officialUrl)
        CollectedField.DESCRIPTION -> text(description)
        CollectedField.ELIGIBILITY -> lines(eligibility)
        CollectedField.PREFERRED_ELIGIBILITY -> lines(preferredEligibility)
        CollectedField.FEE -> text(fee)
        CollectedField.BENEFITS -> lines(benefits)
        CollectedField.SCHEDULES -> schedules.map { it.normalized() }.ifEmpty { null }
    }

    // 칸의 값 그대로(피드백 · 라벨 응답에 싣는다)
    fun value(field: CollectedField): Any? = when (field) {
        CollectedField.NAME -> name
        CollectedField.RECRUITMENT -> recruitment
        CollectedField.PERIOD -> period
        CollectedField.PLACE -> place
        CollectedField.APPLY_URL -> applyUrl
        CollectedField.OFFICIAL_URL -> officialUrl
        CollectedField.DESCRIPTION -> description
        CollectedField.ELIGIBILITY -> eligibility
        CollectedField.PREFERRED_ELIGIBILITY -> preferredEligibility
        CollectedField.FEE -> fee
        CollectedField.BENEFITS -> benefits
        CollectedField.SCHEDULES -> schedules
    }

    // 값이 있는 칸(빈 글 · 빈 목록 · 모두 빈 기간은 없는 칸)
    fun present(field: CollectedField): Boolean = normalized(field) != null

    // 정리한 값이 다른 칸들
    fun differingFields(other: CollectedActivity): List<CollectedField> =
        CollectedField.entries.filter { normalized(it) != other.normalized(it) }

    // fields의 칸만 source의 값으로 바꾼 것. 소개를 바꾸면 소개의 원문 주소도 함께 바꾼다
    fun overlay(source: CollectedActivity, fields: Collection<CollectedField>): CollectedActivity {
        var result = this
        fields.forEach { field ->
            result = when (field) {
                CollectedField.NAME -> result.copy(name = source.name)

                CollectedField.RECRUITMENT -> result.copy(recruitment = source.recruitment)

                CollectedField.PERIOD -> result.copy(period = source.period)

                CollectedField.PLACE -> result.copy(place = source.place)

                CollectedField.APPLY_URL -> result.copy(applyUrl = source.applyUrl)

                CollectedField.OFFICIAL_URL -> result.copy(officialUrl = source.officialUrl)

                CollectedField.DESCRIPTION ->
                    result.copy(description = source.description, descriptionSourceUrl = source.descriptionSourceUrl)

                CollectedField.ELIGIBILITY -> result.copy(eligibility = source.eligibility)

                CollectedField.PREFERRED_ELIGIBILITY -> result.copy(preferredEligibility = source.preferredEligibility)

                CollectedField.FEE -> result.copy(fee = source.fee)

                CollectedField.BENEFITS -> result.copy(benefits = source.benefits)

                CollectedField.SCHEDULES -> result.copy(schedules = source.schedules)
            }
        }
        return result
    }

    companion object {
        // 견주는 글: 조합형, 연속 공백은 하나, 앞뒤 공백 없음. 비면 null
        fun text(value: String?): String? = value?.let { Normalizer.normalize(it, Normalizer.Form.NFC) }
            ?.replace(WHITESPACE, " ")?.trim()?.ifEmpty { null }

        fun key(value: String?): String? = text(value)?.lowercase()

        private fun lines(values: List<String>): List<String>? = values.mapNotNull(::text).ifEmpty { null }

        private val WHITESPACE = Regex("\\s+")
    }
}

data class CollectedMoment(val date: String, val time: String? = null) {
    fun normalized() = "${date.trim()}${time?.trim()?.ifEmpty { null }?.let { " $it" } ?: ""}"
}

data class CollectedRange(val from: CollectedMoment? = null, val to: CollectedMoment? = null) {
    fun normalized(): String? = if (from == null && to == null) null else "${from?.normalized()}~${to?.normalized()}"
}

data class CollectedPlace(val name: String? = null, val address: String? = null, val short: String? = null) {
    fun normalized(): List<String?>? = listOf(name, address, short).map(CollectedActivity::text)
        .takeIf { values -> values.any { it != null } }
}

// 일정 하나. sourceUrl은 그 항목의 원문 링크(세션 상세 페이지 등). 견줄 때는 원문 링크를 보지 않는다
data class CollectedSchedule(
    val phase: SchedulePhase,
    val title: String,
    val from: CollectedMoment? = null,
    val to: CollectedMoment? = null,
    val dateLabel: String? = null,
    val sourceUrl: String? = null,
) {
    fun normalized(): List<String?> = listOf(
        phase.name,
        CollectedActivity.text(title),
        from?.normalized(),
        to?.normalized(),
        CollectedActivity.text(dateLabel),
    )
}

// 라벨 · 일치율 · 반영의 칸 단위. key는 API의 칸 이름이다
enum class CollectedField(val key: String) {
    NAME("name"),
    RECRUITMENT("recruitment"),
    PERIOD("period"),
    PLACE("place"),
    APPLY_URL("applyUrl"),
    OFFICIAL_URL("officialUrl"),
    DESCRIPTION("description"),
    ELIGIBILITY("eligibility"),
    PREFERRED_ELIGIBILITY("preferredEligibility"),
    FEE("fee"),
    BENEFITS("benefits"),
    SCHEDULES("schedules"),
    ;

    companion object {
        fun ofKey(key: String): CollectedField? = entries.firstOrNull { it.key == key }
    }
}
