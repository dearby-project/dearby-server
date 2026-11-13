package io.wid.dearby.application.notification.required

import io.wid.dearby.domain.AuthenticationFailedException
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.notification.NotificationSettings
import io.wid.dearby.domain.notification.NotificationSettingsChange
import java.time.OffsetDateTime

// 알림 설정 저장소. 구현은 adaptor/persistence
interface NotificationSettingsRepository {

    // 그 사용자의 설정. 바꾼 적이 없으면(행이 없으면) 기본값(모두 켜짐)
    fun find(userId: UserId): NotificationSettings

    /**
     * 준 칸(null이 아닌 칸)만 덮어쓴다. 행이 없으면 기본값에 준 칸을 얹어 만든다. 문장 하나라 동시에 다른 칸을 바꿔도 둘 다 남는다.
     * @return 바꾼 뒤의 설정
     * @throws AuthenticationFailedException 사용자가 없을 때(토큰은 맞지만 계정이 지워졌다)
     */
    @Throws(AuthenticationFailedException::class)
    fun update(userId: UserId, change: NotificationSettingsChange): NotificationSettings

    // 그 시각 전에 탈퇴한 계정의 설정을 지우고 그 수를 돌려준다
    fun deleteOfUsersWithdrawnBefore(before: OffsetDateTime): Int
}
