package io.wid.dearby.application.activity.required

import io.wid.dearby.application.activity.ActivitySummary
import io.wid.dearby.domain.ConflictException
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.activity.Activity
import io.wid.dearby.domain.activity.ActivityId
import io.wid.dearby.domain.activity.RecruitmentStatus
import io.wid.dearby.domain.program.ProgramId
import java.time.LocalDateTime
import java.time.OffsetDateTime

// 활동 저장소(활동과 그 일정·상태 선택지, 구분 묶음·항목·항목 일정). 구현은 adaptor/persistence
interface ActivityRepository {

    fun findById(id: ActivityId): Activity?

    // 고치기 전에 활동 행을 잠그고(select for update) 읽는다. 트랜잭션이 끝날 때까지 같은 활동의 다른 고치기·지우기는 기다린다
    fun findForUpdate(id: ActivityId): Activity?

    // 그 프로그램의 활동을 최근에 만든 순으로 offset번째부터 limit개
    fun findPage(programId: ProgramId, offset: Long, limit: Int): List<Activity>

    fun count(programId: ProgramId): Int

    // 공개 목록(#97): 모집 상태가 status인 활동(null이면 OPEN → UPCOMING → CLOSED 순으로 모두)을 그 상태의 순서대로
    // offset번째부터 limit개. programId가 있으면 그 프로그램의 것만. CLOSED는 지난 3년 안의 것만. now는 서울 시각(분까지)
    fun findSummaries(
        status: RecruitmentStatus?,
        programId: ProgramId?,
        now: LocalDateTime,
        offset: Long,
        limit: Int,
    ): List<ActivitySummary>

    fun countSummaries(status: RecruitmentStatus?, programId: ProgramId?, now: LocalDateTime): Int

    /**
     * 활동과 일정·상태 선택지를 저장한다. 시각은 application이 정해 넘긴다.
     * @throws InvalidInputException 프로그램이 없을 때
     * @throws ConflictException 그 프로그램에 같은 이름의 활동이 있을 때(ACTIVITY_NAME_TAKEN)
     */
    @Throws(InvalidInputException::class, ConflictException::class)
    fun create(activity: Activity, at: OffsetDateTime)

    /**
     * 활동의 값을 모두 바꾼다. findForUpdate로 잠근 활동을 고친 것을 넘긴다. 일정·상태 선택지·묶음·항목은 id가 같은 행을 그대로 두고 고치며
     * (그 행을 가리키는 다른 표의 행이 남는다), 새 id는 넣고, 넘긴 활동에 없는 행은 지운다.
     * @throws InvalidInputException 프로그램이 없을 때
     * @throws ConflictException 그 프로그램에 같은 이름의 다른 활동이 있을 때(ACTIVITY_NAME_TAKEN)
     */
    @Throws(InvalidInputException::class, ConflictException::class)
    fun update(activity: Activity, at: OffsetDateTime)

    // 활동을 지운다(일정·상태 선택지·구분도 함께). 없는 활동이면 false
    fun delete(id: ActivityId): Boolean
}
