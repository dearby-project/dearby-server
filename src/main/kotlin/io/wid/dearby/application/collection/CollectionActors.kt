package io.wid.dearby.application.collection

import io.wid.dearby.domain.user.User
import io.wid.dearby.domain.user.UserRole
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import java.util.UUID

// 수집 배치가 서비스 토큰으로 부를 때 활동 · 프로그램 서비스에 넘기는 행위자. 사람 계정이 아니라 users 행이 없다.
// 운영자 역할이라 권한 판정을 넘고(개설자 역할 부여도 운영자는 건너뛴다), 기록의 decided_by 같은 사용자 칸에는 넣지 않는다(null)
internal object CollectionActors {
    val COLLECTOR = User(UUID.fromString("00000000-0000-0000-0000-00000000c011"), listOf(UserRole.ADMIN))

    private val SEOUL: ZoneId = ZoneId.of("Asia/Seoul")

    fun now(): OffsetDateTime = OffsetDateTime.now(ZoneOffset.UTC)

    // "하루에 한 번"의 날짜는 서울 날짜다
    fun today(): LocalDate = LocalDate.now(SEOUL)

    // 프로그램 · 활동 조회의 기준 시각(서울 벽시계, 분까지)
    fun seoulNow(): LocalDateTime = LocalDateTime.now(SEOUL).truncatedTo(ChronoUnit.MINUTES)
}
