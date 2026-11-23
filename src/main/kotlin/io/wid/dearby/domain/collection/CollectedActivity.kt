package io.wid.dearby.domain.collection

import com.fasterxml.jackson.annotation.JsonSetter
import com.fasterxml.jackson.annotation.Nulls
import io.wid.dearby.domain.activity.SchedulePhase
import io.wid.dearby.domain.timetable.TimetableItemKind
import java.text.Normalizer

// 수집한 기수 하나의 값(docs/api/collection.md "수집한 활동"). 활동 본문(POST /v1/activities)의 칸 가운데 수집이 채우는 것만 같은 모양으로 둔다.
// 날짜는 글자 그대로("2026-11-09", "17:00") 받아 두고 반영할 때 활동 규칙으로 확인한다(그래서 저장 · 비교 · 라벨이 올라온 모양을 그대로 쓴다)
data class CollectedActivity(
    val name: String,
    // 수집기가 null로 보내도(모르는 기간) 빈 기간으로 받는다. 전에는 본문 전체가 "읽을 수 없음"으로 거절됐다(2026-11-24 실제 수집)
    @param:JsonSetter(nulls = Nulls.SKIP) val recruitment: CollectedRange = CollectedRange(),
    @param:JsonSetter(nulls = Nulls.SKIP) val period: CollectedRange = CollectedRange(),
    val place: CollectedPlace? = null,
    val applyUrl: String? = null,
    val officialUrl: String? = null,
    val description: String? = null,
    val descriptionSourceUrl: String? = null,
    @param:JsonSetter(nulls = Nulls.SKIP) val eligibility: List<String> = emptyList(),
    @param:JsonSetter(nulls = Nulls.SKIP) val preferredEligibility: List<String> = emptyList(),
    val fee: String? = null,
    @param:JsonSetter(nulls = Nulls.SKIP) val benefits: List<String> = emptyList(),
    @param:JsonSetter(nulls = Nulls.SKIP) val schedules: List<CollectedSchedule> = emptyList(),
    // 블록(일정이나 활동 기간) 안의 세부 순서(docs/api/collection.md "수집한 시간표"). 원문에 세부 순서가 없으면 빈 목록이다
    @param:JsonSetter(nulls = Nulls.SKIP) val timetable: List<CollectedTimetableItem> = emptyList(),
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
        CollectedField.TIMETABLE -> timetable.map { it.normalized() }.ifEmpty { null }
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
        CollectedField.TIMETABLE -> timetable
    }

    // 값이 있는 칸(빈 글 · 빈 목록 · 모두 빈 기간은 없는 칸)
    fun present(field: CollectedField): Boolean = normalized(field) != null

    // 정리한 값이 다른 칸들
    fun differingFields(other: CollectedActivity): List<CollectedField> =
        CollectedField.entries.filter { normalized(it) != other.normalized(it) }

    // 뜻이 같은지 너그럽게 견준다(docs/api/collection.md "앞 결과와 견줌"): 다시 수집의 "바뀐 칸" · 정답을 이번에 맞혔는지 · 힌트의 틀린 횟수에 쓴다.
    // 글 칸(소개 · 참가비)은 글자 · 숫자만(공백 · 구두점 · 대소문자 무시), 목록 칸(자격 · 우대 · 혜택)은 그렇게 정리한 줄의 모임(순서 무시),
    // 일정은 항목의 모임으로 견주고 묶음 · 시작 · 끝이 같으면 제목이 달라도 같은 항목이다(시작이 없는 항목은 묶음 · 괄호 설명을 뗀 제목 · 글자 날짜).
    // 시간표도 항목의 모임으로 견주고 블록 · 트랙 · 시작 · 끝이 같으면 제목 · 발표자 · 소개가 달라도 같은 항목이다.
    // 나머지 칸은 normalized와 같다. 운영자가 고친 칸(correctedFields) · 반영 판정은 지금처럼 normalized로 엄격하게 본다
    fun sameMeaning(field: CollectedField, other: CollectedActivity): Boolean = loose(field) == other.loose(field)

    fun looselyDifferingFields(other: CollectedActivity): List<CollectedField> =
        CollectedField.entries.filterNot { sameMeaning(it, other) }

    private fun loose(field: CollectedField): Any? = when (field) {
        CollectedField.DESCRIPTION -> letters(description)
        CollectedField.FEE -> letters(fee)
        CollectedField.ELIGIBILITY -> letterSet(eligibility)
        CollectedField.PREFERRED_ELIGIBILITY -> letterSet(preferredEligibility)
        CollectedField.BENEFITS -> letterSet(benefits)
        CollectedField.SCHEDULES -> schedules.map { it.looseKey() }.toSet().ifEmpty { null }
        CollectedField.TIMETABLE -> timetable.map { it.looseKey() }.toSet().ifEmpty { null }
        else -> normalized(field)
    }

    // fields의 칸만 source의 값으로 바꾼 것. 소개를 바꾸면 소개의 원문 주소도 함께 바꾼다
    @Suppress("CyclomaticComplexMethod") // 칸마다 한 갈래다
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

                CollectedField.TIMETABLE -> result.copy(timetable = source.timetable)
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

        // 글자 · 숫자만(호환 정규화 · 소문자). 비면 null
        fun letters(value: String?): String? = value?.let { Normalizer.normalize(it, Normalizer.Form.NFKC) }
            ?.lowercase()?.filter(Char::isLetterOrDigit)?.ifEmpty { null }

        private fun letterSet(values: List<String>): Set<String>? = values.mapNotNull(::letters).toSet().ifEmpty {
            null
        }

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
    // 너그러운 견주기의 열쇠: 시작이 있으면 (묶음, 시작, 끝), 없으면 (묶음, 괄호 설명을 뗀 제목, 정리한 글자 날짜).
    // 날짜 없는 일정은 제목의 괄호 설명만 달라도("프리 코스 (웹 개발 기초 학습, 5주)" · "프리 코스 (웹 개발 기초 학습)") 같은 항목이다.
    // 제목의 머리는 남긴다(묶음 · 글자 날짜만으로 견주면 같은 달의 다른 일정이 하나로 합쳐진다)
    fun looseKey(): List<String?> = if (from != null) {
        listOf(phase.name, from.normalized(), to?.normalized())
    } else {
        listOf(phase.name, titleHead(), CollectedActivity.letters(dateLabel))
    }

    fun normalized(): List<String?> = listOf(
        phase.name,
        CollectedActivity.text(title),
        from?.normalized(),
        to?.normalized(),
        CollectedActivity.text(dateLabel),
    )

    // 괄호((…) · […] · 전각 괄호) 속 설명을 뗀 제목의 글자 · 숫자. 떼고 남는 것이 없으면 제목 전체
    private fun titleHead(): String? =
        CollectedActivity.letters(title.replace(BRACKETED, " ")) ?: CollectedActivity.letters(title)

    private companion object {
        val BRACKETED = Regex("[(\\[（［][^)\\]）］]*[)\\]）］]")
    }
}

// 시간표 항목 하나(docs/api/collection.md "수집한 시간표"). 시간표 API의 항목(docs/api/timetable.md)을 수집기가 내기 쉬운 꼴로 둔 것이다:
// schedule은 딸린 블록(일정)의 제목이고 비면 활동의 전체 시간(활동 기간)이다. 시각은 날짜 + 시각으로 받고 반영할 때 서버가 그 블록의 시작 날짜에서 센
// {day, time}으로 바꾼다. place · track은 이름이다(트랙은 반영할 때 활동의 구분 항목에 잇는다). sourceUrl은 그 항목의 원문 링크(세션 상세 페이지)
data class CollectedTimetableItem(
    val schedule: String? = null,
    val title: String,
    @param:JsonSetter(nulls = Nulls.SKIP) val kind: TimetableItemKind = TimetableItemKind.ITEM,
    val start: CollectedMoment? = null, // 꼭 있어야 하지만 빠졌을 때 칸 자리를 단 400을 주려고 null을 받는다(CollectedConversion)
    val end: CollectedMoment? = null,
    val place: String? = null,
    val track: String? = null,
    @param:JsonSetter(nulls = Nulls.SKIP) val speakers: List<CollectedSpeaker> = emptyList(),
    val description: String? = null,
    val sourceUrl: String? = null,
) {
    fun normalized(): List<Any?> = listOf(
        CollectedActivity.key(schedule),
        kind.name,
        CollectedActivity.text(title),
        start?.normalized(),
        end?.normalized(),
        CollectedActivity.text(place),
        CollectedActivity.key(track),
        speakers.map { listOf(CollectedActivity.text(it.name), CollectedActivity.text(it.affiliation)) },
        CollectedActivity.text(description),
    )

    // 너그러운 견주기의 열쇠: 블록 · 트랙 · 시작 · 끝(제목 · 발표자 · 소개 · 장소의 말바꿈은 같은 항목으로 본다)
    fun looseKey(): List<String?> = listOf(
        CollectedActivity.letters(schedule),
        CollectedActivity.letters(track),
        start?.normalized(),
        end?.normalized(),
    )
}

// 발표자: 이름과 소속 · 직함(시간표 API 발표자의 name · affiliation)
data class CollectedSpeaker(val name: String, val affiliation: String? = null)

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
    TIMETABLE("timetable"),
    ;

    companion object {
        fun ofKey(key: String): CollectedField? = entries.firstOrNull { it.key == key }
    }
}
