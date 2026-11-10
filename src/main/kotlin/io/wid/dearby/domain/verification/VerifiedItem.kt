package io.wid.dearby.domain.verification

// 서버가 바깥에서 받은 목록에 있던 항목 하나(확인 기록, #82). 증명하는 것은 그 시점에 그 계정·키로 접근할 수 있었다는 것까지다.
// owned는 GitHub 저장소 목록의 owned(저장소 소유자가 연결한 계정인지)이고 앱은 null이다
data class VerifiedItem(val itemKey: String, val owned: Boolean? = null) {
    companion object {
        const val MAX_ITEM_KEY_LENGTH = 200 // verified_items.item_key
    }
}
