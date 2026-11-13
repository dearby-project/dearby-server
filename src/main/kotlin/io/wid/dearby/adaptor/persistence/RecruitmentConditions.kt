package io.wid.dearby.adaptor.persistence

import io.wid.dearby.adaptor.persistence.jooq.tables.references.ACTIVITIES
import io.wid.dearby.domain.activity.RecruitmentStatus
import org.jooq.Condition
import org.jooq.Field
import org.jooq.impl.DSL.coalesce
import org.jooq.impl.DSL.field
import org.jooq.impl.DSL.inline
import org.jooq.impl.DSL.not
import org.jooq.impl.SQLDataType
import java.time.LocalDate
import java.time.LocalDateTime

// 모집 상태와 지난 활동 묶음의 SQL(docs/api/activity.md "모집 상태", #97). 규칙의 기준은 RecruitmentStatus.of이고 이 파일은 그것을
// activities 표의 조건으로 옮긴 것이다. 활동 저장소(목록 거르기·정렬)와 프로그램 저장소(프로그램별 개수·최근 활동 날짜)가 함께 쓴다.
// now는 서울 벽시계 시각을 분까지 자른 값이고 application이 넘긴다(DB의 current_date는 DB 시간대를 따르므로 쓰지 않는다).
// 날짜만 보는 조건(recruit_to_date >= 오늘 등)은 결과를 바꾸지 않고 색인을 탈 수 있게 덧붙인 것이다(색인은 아직 없다)
internal object RecruitmentConditions {

    // 지난 활동 묶음의 기간: 기준일이 오늘에서 3년 안
    private const val CLOSED_WINDOW_YEARS = 3L

    // 모집 시작 순간과 마감 분(시각을 모르면 00:00과 23:59). PostgreSQL에서 date + time은 timestamp다
    private val start: Field<LocalDateTime> = field(
        "{0} + coalesce({1}, {2})",
        SQLDataType.LOCALDATETIME,
        ACTIVITIES.RECRUIT_FROM_DATE,
        ACTIVITIES.RECRUIT_FROM_TIME,
        inline(RecruitmentStatus.UNKNOWN_START),
    )
    private val end: Field<LocalDateTime> = field(
        "{0} + coalesce({1}, {2})",
        SQLDataType.LOCALDATETIME,
        ACTIVITIES.RECRUIT_TO_DATE,
        ACTIVITIES.RECRUIT_TO_TIME,
        inline(RecruitmentStatus.UNKNOWN_END),
    )

    // 정렬에 쓰는 시각(같은 날 안의 순서). 모르면 00:00·23:59
    val startTime = coalesce(ACTIVITIES.RECRUIT_FROM_TIME, inline(RecruitmentStatus.UNKNOWN_START))
    val endTime = coalesce(ACTIVITIES.RECRUIT_TO_TIME, inline(RecruitmentStatus.UNKNOWN_END))

    // 지난 활동의 기준일: 기본 활동 기간의 끝, 없으면 시작, 그다음 모집 마감, 모집 시작(항목이 덮어쓴 기간은 보지 않는다)
    val referenceDate: Field<LocalDate?> = coalesce(
        ACTIVITIES.PERIOD_TO_DATE,
        ACTIVITIES.PERIOD_FROM_DATE,
        ACTIVITIES.RECRUIT_TO_DATE,
        ACTIVITIES.RECRUIT_FROM_DATE,
    )

    // 모든 조건은 null이 아니라 참·거짓으로 끝나게 짠다(not으로 뒤집어 CLOSED를 만든다). 개설자가 닫은 활동(closed_at, #117)은
    // 모집 중도 모집 예정도 아니다(RecruitmentStatus.of의 closed)
    fun upcoming(now: LocalDateTime): Condition = ACTIVITIES.CLOSED_AT.isNull
        .and(ACTIVITIES.RECRUIT_FROM_DATE.isNotNull)
        .and(ACTIVITIES.RECRUIT_FROM_DATE.ge(now.toLocalDate()))
        .and(start.gt(now))

    fun open(now: LocalDateTime): Condition = ACTIVITIES.CLOSED_AT.isNull
        .and(ACTIVITIES.RECRUIT_TO_DATE.isNotNull)
        .and(ACTIVITIES.RECRUIT_TO_DATE.ge(now.toLocalDate()))
        .and(end.ge(now))
        .and(ACTIVITIES.RECRUIT_FROM_DATE.isNull.or(start.le(now)))

    fun closed(now: LocalDateTime): Condition = not(open(now)).and(not(upcoming(now)))

    // 지난 활동 묶음에 넣는 것: CLOSED이고 기준일이 오늘 − 3년 이후이거나 날짜가 하나도 없다
    fun closedListed(now: LocalDateTime): Condition = closed(now).and(
        referenceDate.isNull.or(referenceDate.ge(now.toLocalDate().minusYears(CLOSED_WINDOW_YEARS))),
    )

    // 공개 목록에 나오는 것(세 묶음 모두). 지역의 프로그램 · 개수(#106)가 쓴다
    fun listed(now: LocalDateTime): Condition = open(now).or(upcoming(now)).or(closedListed(now))

    fun of(status: RecruitmentStatus, now: LocalDateTime): Condition = when (status) {
        RecruitmentStatus.OPEN -> open(now)
        RecruitmentStatus.UPCOMING -> upcoming(now)
        RecruitmentStatus.CLOSED -> closedListed(now)
    }
}
