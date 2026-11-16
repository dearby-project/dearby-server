package io.wid.dearby.adaptor.scheduling

import io.wid.dearby.application.assignment.AssignmentService
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.slf4j.LoggerFactory
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

// 과제 마감 24시간 전 알림(AssignmentService.sendDueReminders)을 1분마다 돌린다(docs/api/assignment.md "알림").
// 주기는 dearby.assignment-reminder.cron(서울 시각, 기본 매분 30초)이다. RecruitmentAlertScheduler와 같은 방식으로 PostgreSQL advisory lock을
// 잡아 서버가 여럿이어도 한 곳에서만 돈다. 잠금을 못 잡으면 건너뛴다(다음 분에 다시 본다)
@Component
class AssignmentReminderScheduler(
    private val assignmentService: AssignmentService,
    private val dslContext: DSLContext,
) {

    private val log = LoggerFactory.getLogger(javaClass)

    @Scheduled(cron = "\${dearby.assignment-reminder.cron}", zone = "Asia/Seoul")
    fun run() {
        dslContext.connection { connection ->
            val session = DSL.using(connection, dslContext.dialect())
            val locked = session.fetchValue("select pg_try_advisory_lock({0})", LOCK_KEY) as Boolean
            if (!locked) {
                log.debug("Assignment reminders skipped: another server holds the lock")
                return@connection
            }
            try {
                assignmentService.sendDueReminders()
            } finally {
                session.fetchValue("select pg_advisory_unlock({0})", LOCK_KEY)
            }
        }
    }

    private companion object {
        // 이 작업의 잠금 번호(RetentionScheduler 220_001, RecruitmentAlertScheduler 220_002와 겹치지 않는다)
        const val LOCK_KEY = 220_003L
    }
}
