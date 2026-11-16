package io.wid.dearby.domain.assignment

import io.wid.dearby.domain.ConflictException
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.activity.Activity
import io.wid.dearby.domain.activity.ActivityId
import io.wid.dearby.domain.activity.Moment
import io.wid.dearby.domain.activity.RecruitmentStatus
import io.wid.dearby.domain.activity.ScheduleId
import io.wid.dearby.domain.activity.TrackId
import io.wid.dearby.domain.activity.TrackMode
import io.wid.dearby.domain.activity.TrackTarget
import io.wid.dearby.domain.activity.cleaned
import io.wid.dearby.domain.activity.groupOfTrack
import io.wid.dearby.domain.activity.isDistinct
import io.wid.dearby.domain.activity.isOneLine
import io.wid.dearby.domain.activity.requireValid
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.util.UUID

typealias ChapterId = UUID
typealias AssignmentId = UUID

// 챕터(docs/api/assignment.md, 계약 "챕터"): 프로그램의 일정과 과제를 묶는 단위. 이름과 순서(목록의 순서)를 호스트가 정한다.
// 기간은 저장하지 않고 속한 일정과 과제로 정한다. 대상 트랙은 없다(그 안의 일정과 과제가 가진다). 일정은 챕터 하나에만 속한다
data class Chapter(val id: ChapterId, val name: String, val scheduleIds: List<ScheduleId>) {
    init {
        requireValid(isOneLine(name, NAME_MAX_LENGTH), "chapters.name")
        requireValid(isDistinct(scheduleIds), "chapters.scheduleIds")
    }

    companion object {
        const val NAME_MAX_LENGTH = 50
        const val MAX_COUNT = 50 // 계약 D-50

        fun create(id: ChapterId, name: String, scheduleIds: List<ScheduleId>) = Chapter(id, cleaned(name), scheduleIds)

        // 활동 하나의 챕터 목록 검사: 50개까지, 일정은 그 활동의 것이고 챕터 하나에만 속한다
        fun requireValidList(activity: Activity, chapters: List<Chapter>) {
            requireValid(chapters.size <= MAX_COUNT, "chapters")
            val known = activity.allSchedules().map { it.id }.toSet()
            val all = chapters.flatMap { it.scheduleIds }
            requireValid(all.all { it in known } && isDistinct(all), "chapters.scheduleIds")
        }
    }
}

// 과제(계약 "과제", 01-domain "과제"): 참가자가 마감까지 링크와 메모로 내는 것. 사람마다 내고(D-51), 채점은 없고(D-52), 낸 것은 호스트만 본다(D-53).
// 대상 트랙(target)은 일정그룹과 같은 읽는 법이다(TrackTarget). 시각을 모르는 마감은 그날 23:59, 시작은 그날 00:00으로 본다
data class Assignment(
    val id: AssignmentId,
    val activityId: ActivityId,
    val chapterId: ChapterId?,
    val title: String,
    val description: String?,
    val howToSubmit: String?,
    val opensAt: Moment?,
    val dueAt: Moment,
    val acceptLate: Boolean,
    val target: TrackTarget,
) {
    init {
        requireValid(isOneLine(title, TITLE_MAX_LENGTH), "title")
        requireValid(description == null || isText(description, DESCRIPTION_MAX_LENGTH), "description")
        requireValid(howToSubmit == null || isText(howToSubmit, HOW_TO_SUBMIT_MAX_LENGTH), "howToSubmit")
        requireValid(opensAt == null || !dueAt.isBefore(opensAt), "dueAt")
    }

    val due: LocalDateTime get() = dueAt.date.atTime(dueAt.time ?: RecruitmentStatus.UNKNOWN_END)

    val opens: LocalDateTime? get() = opensAt?.let { it.date.atTime(it.time ?: RecruitmentStatus.UNKNOWN_START) }

    // 고른 구분 항목(mine)의 참가자가 대상인지
    fun appliesTo(activity: Activity, mine: Collection<TrackId>): Boolean =
        target.matches(mine.toSet(), activity.groupOfTrack())

    /**
     * 확정된 참가자의 제출(링크 3개까지 https, 메모 500자). 낼 수 있기 전(ASSIGNMENT_NOT_OPEN), 마감 뒤에 늦은 제출을 받지 않으면
     * (ASSIGNMENT_CLOSED) 받지 않는다. 마감 뒤에 낸 것은 늦게 냄이다. 마감 분까지는 마감 전이다(모집 마감과 같다).
     */
    @Throws(ConflictException::class, InvalidInputException::class)
    fun submit(userId: UserId, links: List<String>, memo: String?, at: OffsetDateTime, now: LocalDateTime): Submission {
        requireOpen(now)
        val cleanedLinks = links.map(::cleaned).filter { it.isNotEmpty() }
        val cleanedMemo = memo?.let(::cleaned)?.ifEmpty { null }
        requireValid(cleanedLinks.size <= MAX_LINK_COUNT && cleanedLinks.all { Activity.isUrl(it) }, "links")
        requireValid(cleanedMemo == null || isText(cleanedMemo, MEMO_MAX_LENGTH), "memo")
        requireValid(cleanedLinks.isNotEmpty() || cleanedMemo != null, "links")
        return Submission(id, userId, cleanedLinks, cleanedMemo, at, late = now > due)
    }

    // 낸 것을 거둔다. 낼 수 있는 동안만이다(마감 뒤에 늦은 제출을 받지 않으면 낸 것이 남는다)
    @Throws(ConflictException::class)
    fun requireCancellable(now: LocalDateTime) = requireOpen(now)

    private fun requireOpen(now: LocalDateTime) {
        opens?.let {
            if (now < it) throw ConflictException("아직 낼 수 없는 과제입니다", "Assignment not open: $id", "ASSIGNMENT_NOT_OPEN")
        }
        if (now > due && !acceptLate) {
            throw ConflictException("마감이 지난 과제입니다", "Assignment closed: $id", "ASSIGNMENT_CLOSED")
        }
    }

    // 참가자에게 보이는 상태(계약: 아직 안 냄, 냈어요, 늦게 냈어요, 내지 않았어요)
    fun statusOf(submission: Submission?, now: LocalDateTime): SubmissionStatus = when {
        submission?.late == true -> SubmissionStatus.LATE
        submission != null -> SubmissionStatus.SUBMITTED
        now > due -> SubmissionStatus.MISSED
        else -> SubmissionStatus.NOT_SUBMITTED
    }

    companion object {
        const val TITLE_MAX_LENGTH = 100
        const val DESCRIPTION_MAX_LENGTH = 5000
        const val HOW_TO_SUBMIT_MAX_LENGTH = 500
        const val MEMO_MAX_LENGTH = 500
        const val MAX_LINK_COUNT = 3
        const val MAX_COUNT = 200 // 활동 하나에 둘 수 있는 과제(정한 것)

        /**
         * 만들거나 고친 과제. 대상 트랙은 그 활동의 참가자가 속하는 구분(지원할 때 고름 · 호스트가 배정)의 항목이어야 하고, 챕터는 그 활동의 것이어야 한다.
         * @throws InvalidInputException 칸 규칙, 그 활동의 항목 · 챕터가 아닐 때
         */
        @Throws(InvalidInputException::class)
        @Suppress("LongParameterList") // 과제의 칸이다
        fun create(
            id: AssignmentId,
            activity: Activity,
            chapters: Collection<ChapterId>,
            chapterId: ChapterId?,
            title: String,
            description: String?,
            howToSubmit: String?,
            opensAt: Moment?,
            dueAt: Moment,
            acceptLate: Boolean,
            trackIds: List<TrackId>,
        ): Assignment {
            requireValid(chapterId == null || chapterId in chapters, "chapterId")
            val allowed = activity.trackGroups.filter { it.mode != TrackMode.PICK }.flatMap { it.tracks }.map { it.id }
            requireValid(trackIds.all { it in allowed } && isDistinct(trackIds), "trackIds")
            return Assignment(
                id = id,
                activityId = activity.id,
                chapterId = chapterId,
                title = cleaned(title),
                description = description?.let(::cleaned)?.ifEmpty { null },
                howToSubmit = howToSubmit?.let(::cleaned)?.ifEmpty { null },
                opensAt = opensAt,
                dueAt = dueAt,
                acceptLate = acceptLate,
                // 묶음 순서로 둔다
                target = TrackTarget(allowed.filter { it in trackIds }),
            )
        }

        // 여러 줄 글: 줄바꿈과 탭만 받는다
        internal fun isText(text: String, maxLength: Int) = text.isNotEmpty() &&
            text == text.trim() &&
            text.length <= maxLength &&
            text.none { it.isISOControl() && it != '\n' && it != '\t' }
    }
}

// 참가자 한 사람이 과제 하나에 낸 것(마지막에 낸 것만 남는다)
data class Submission(
    val assignmentId: AssignmentId,
    val userId: UserId,
    val links: List<String>,
    val memo: String?,
    val submittedAt: OffsetDateTime,
    val late: Boolean,
)

// JSON에 이름 그대로 쓴다
enum class SubmissionStatus {
    NOT_SUBMITTED, // 아직 안 냄
    SUBMITTED, // 냈어요
    LATE, // 늦게 냈어요
    MISSED, // 내지 않았어요(마감이 지났고 내지 않음)
}
