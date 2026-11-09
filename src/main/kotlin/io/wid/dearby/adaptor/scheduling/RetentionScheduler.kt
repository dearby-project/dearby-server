package io.wid.dearby.adaptor.scheduling

import io.wid.dearby.application.retention.RetentionService
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.slf4j.LoggerFactory
import org.springframework.scheduling.annotation.EnableScheduling
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import java.time.OffsetDateTime
import java.time.ZoneOffset

// 지운 것 파기(RetentionService)를 하루 한 번 돌린다(#22). 시각은 dearby.retention.cron(서울 시각, 기본 4시).
// 서버가 여럿이어도 한 곳에서만 돌게 PostgreSQL advisory lock을 잡는다: 연결 하나를 빌려 세션 잠금을 잡고 작업이 끝나면 같은 연결에서 푼다.
// 작업 안의 쿼리는 풀의 다른 연결을 쓴다(트랜잭션 하나로 감싸지 않는다: 애플 토큰 폐기 같은 네트워크 호출이 들어 있다).
// 서버가 죽으면 연결이 끊겨 잠금도 풀린다. 잠금을 못 잡으면(다른 서버가 도는 중) 건너뛴다
@Component
@EnableScheduling
class RetentionScheduler(private val retentionService: RetentionService, private val dslContext: DSLContext) {

    private val log = LoggerFactory.getLogger(javaClass)

    @Scheduled(cron = "\${dearby.retention.cron}", zone = "Asia/Seoul")
    fun run() {
        dslContext.connection { connection ->
            val session = DSL.using(connection, dslContext.dialect())
            val locked = session.fetchValue("select pg_try_advisory_lock({0})", LOCK_KEY) as Boolean
            if (!locked) {
                log.info("Retention skipped: another server holds the lock")
                return@connection
            }
            try {
                retentionService.run(OffsetDateTime.now(ZoneOffset.UTC))
            } finally {
                session.fetchValue("select pg_advisory_unlock({0})", LOCK_KEY)
            }
        }
    }

    private companion object {
        // 이 작업의 잠금 번호(아무 숫자나 다른 잠금과 겹치지 않으면 된다)
        const val LOCK_KEY = 220_001L
    }
}
