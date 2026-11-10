package io.wid.dearby.domain.activity

import io.wid.dearby.domain.InvalidInputException
import java.time.LocalDate
import java.time.LocalTime

// 날짜와, 알면 시각(docs/api/activity.md "날짜와 시각"). 한국 시각의 달력 날짜와 벽시계 시각이다.
// 시각을 모르면 null로 둔다: 마감을 23:59로, 시작을 00:00으로 채워 보이는 것은 화면의 표시 규칙이고 저장하는 값이 아니다(시안 ③).
// 시각은 분까지만 둔다
data class Moment(val date: LocalDate, val time: LocalTime?) {
    init {
        if (date.year !in MIN_YEAR..MAX_YEAR) throw InvalidInputException("요청 값이 올바르지 않습니다: date")
        if (time != null && (time.second != 0 || time.nano != 0)) {
            throw InvalidInputException("요청 값이 올바르지 않습니다: time")
        }
    }

    companion object {
        // 연도는 네 자리만 받는다: yyyy-MM-dd로 적을 수 있고 DB의 date 범위 안이다
        const val MIN_YEAR = 1000
        const val MAX_YEAR = 9999

        // 요청 DTO의 형식 검사가 쓰는 시각 모양(인가보다 먼저 400): 24시간제 HH:mm
        const val TIME_PATTERN = "^([01]\\d|2[0-3]):[0-5]\\d$"
    }

    // 이 날짜·시각이 other보다 앞서는지. 날짜로 견주고, 같은 날이면 둘 다 시각이 있을 때만 시각으로 견준다
    // (한쪽 시각을 모르면 같은 날 안에서는 앞뒤를 가리지 않는다)
    fun isBefore(other: Moment): Boolean =
        date < other.date || (date == other.date && time != null && other.time != null && time < other.time)
}

// 시작과 끝(모집 기간·활동 기간). 한쪽만 알 수 있다(마감만 공지된 모집, 시작일만 정해진 활동).
// 끝이 시작보다 앞설 수 없다는 규칙은 이 범위를 든 Activity가 본다(어느 기간이 틀렸는지 알리려는 것이다)
data class MomentRange(val from: Moment?, val to: Moment?) {

    // 둘 다 있는데 끝이 시작보다 앞서는지
    fun endsBeforeStart(): Boolean = from != null && to != null && to.isBefore(from)

    companion object {
        val UNKNOWN = MomentRange(null, null)
    }
}
