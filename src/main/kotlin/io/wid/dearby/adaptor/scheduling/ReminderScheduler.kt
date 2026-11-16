package io.wid.dearby.adaptor.scheduling

import io.wid.dearby.application.reminder.ReminderService
import io.wid.dearby.application.reminder.StageQuestionService
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.slf4j.LoggerFactory
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

// 모집 마감 · 시작 알림(ReminderService.sendDue)과 선발 결과 묻기(StageQuestionService.sendDue)를 1분마다 돌린다
// (docs/api/notification.md "모집 마감 · 시작 알림" · "선발 결과 묻기").
// 주기는 dearby.reminder.cron(서울 시각, 기본 매분 45초)이다. 다른 작업과 같은 방식으로 PostgreSQL advisory lock을 잡아 한 곳에서만 돈다
@Component
class ReminderScheduler(
    private val reminderService: ReminderService,
    private val stageQuestionService: StageQuestionService,
    private val dslContext: DSLContext,
) {

    private val log = LoggerFactory.getLogger(javaClass)

    @Scheduled(cron = "\${dearby.reminder.cron}", zone = "Asia/Seoul")
    fun run() {
        dslContext.connection { connection ->
            val session = DSL.using(connection, dslContext.dialect())
            val locked = session.fetchValue("select pg_try_advisory_lock({0})", LOCK_KEY) as Boolean
            if (!locked) {
                log.debug("Activity reminders skipped: another server holds the lock")
                return@connection
            }
            try {
                reminderService.sendDue()
                stageQuestionService.sendDue()
            } finally {
                session.fetchValue("select pg_advisory_unlock({0})", LOCK_KEY)
            }
        }
    }

    private companion object {
        // 이 작업의 잠금 번호(RetentionScheduler 220_001, RecruitmentAlertScheduler 220_002, AssignmentReminderScheduler 220_003과 겹치지 않는다)
        const val LOCK_KEY = 220_004L
    }
}
