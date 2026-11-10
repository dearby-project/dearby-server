package io.wid.dearby.domain.verification

// 서버가 바깥에서 받은 목록에 있던 항목 하나(확인 기록, #82). 증명하는 것은 그 시점에 그 계정·키로 접근할 수 있었다는 것까지다.
// itemKey는 그 목록의 키(패키지 이름·앱 번호·소유자/저장소)이고 저장소에는 해시로만 간다(VerifiedItemService).
// owned는 GitHub 저장소 목록의 owned(저장소 소유자가 연결한 계정인지)이고 앱은 null이다
data class VerifiedItem(val itemKey: String, val owned: Boolean? = null)
