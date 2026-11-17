package io.wid.dearby.adaptor.scheduling

import io.wid.dearby.application.follow.FollowService
import io.wid.dearby.application.recruitmentalert.RecruitmentAlertService
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.slf4j.LoggerFactory
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

// "열리면 알림"(RecruitmentAlertService.sendDue)을 1분마다 돌린다(docs/api/discover.md "열리면 알림"). 모집 상태가 분 단위라 모집 시작
// 분의 다음 실행에서 알림이 나간다. 주기는 dearby.recruitment-alert.cron(서울 시각, 기본 매분 0초)이다.
// RetentionScheduler와 같은 방식으로 PostgreSQL advisory lock을 잡아 서버가 여럿이어도 한 곳에서만 돈다(스케줄링은 그쪽이 켠다).
// 잠금을 못 잡으면 건너뛴다(다음 분에 다시 본다).
// 팔로워의 새 모집 알림(FollowService.sendDue, docs/api/follow.md)도 같은 때에 먼저 돌린다: "열리면 알림"을 건 회원을 빼고 보내므로
// 그 행을 거두는 RecruitmentAlertService.sendDue보다 앞서야 한다
@Component
class RecruitmentAlertScheduler(
    private val recruitmentAlertService: RecruitmentAlertService,
    private val followService: FollowService,
    private val dslContext: DSLContext,
) {

    private val log = LoggerFactory.getLogger(javaClass)

    @Scheduled(cron = "\${dearby.recruitment-alert.cron}", zone = "Asia/Seoul")
    fun run() {
        dslContext.connection { connection ->
            val session = DSL.using(connection, dslContext.dialect())
            val locked = session.fetchValue("select pg_try_advisory_lock({0})", LOCK_KEY) as Boolean
            if (!locked) {
                log.debug("Recruitment alerts skipped: another server holds the lock")
                return@connection
            }
            try {
                runCatching { followService.sendDue() }
                    .onFailure { log.error("Follow recruitment notices failed", it) }
                recruitmentAlertService.sendDue()
            } finally {
                session.fetchValue("select pg_advisory_unlock({0})", LOCK_KEY)
            }
        }
    }

    private companion object {
        // 이 작업의 잠금 번호(RetentionScheduler의 220_001과 겹치지 않는다)
        const val LOCK_KEY = 220_002L
    }
}
