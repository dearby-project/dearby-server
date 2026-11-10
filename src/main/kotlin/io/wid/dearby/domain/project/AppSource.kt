package io.wid.dearby.domain.project

import io.wid.dearby.domain.verification.VerifiedSource

// 관련 앱을 어떻게 넣었는지. 링크로 넣은 앱은 화면에 직접 입력으로 표시한다(2026-11-09 사용자 결정).
// 콘솔 값은 서버가 그 콘솔에서 받아 사용자에게 돌려준 목록에 있던 앱에만 붙는다(확인 기록, #82). 클라이언트가 보낸 값으로는 정하지 않는다.
// 값을 더하면 DB check 제약(project_related_apps.app_source)에도 이름을 더한다
enum class AppSource(val verifiedSource: VerifiedSource?) {
    LINK(null),
    PLAY_CONSOLE(VerifiedSource.PLAY_CONSOLE),
    APP_STORE_CONNECT(VerifiedSource.APP_STORE_CONNECT),
}
