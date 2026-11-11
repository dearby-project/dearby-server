package io.wid.dearby.domain.organization

import java.time.OffsetDateTime

// 홈페이지에서 자동으로 받은 로고(#176, docs/api/organization.md "로고 자동 받기"): 정사각 아이콘(썸네일)과 가로 로고(상세 머리).
// 운영자가 올린 로고(Organization.logoUrl)와 따로 둔다. 받기 작업만 채우고, 운영자는 막기(blocked)만 한다: 막으면 두 로고를 비우고
// 받기 작업이 그 조직을 건너뛴다. sourceUrl은 받은 이미지의 원래 주소다
data class AutoLogo(
    val iconUrl: String? = null,
    val iconSourceUrl: String? = null,
    val wideUrl: String? = null,
    val wideSourceUrl: String? = null,
    val fetchedAt: OffsetDateTime? = null,
    val blocked: Boolean = false,
) {
    init {
        require(!blocked || (iconUrl == null && wideUrl == null)) { "Blocked auto logo with images" }
    }

    companion object {
        val NONE = AutoLogo()
        val BLOCKED = AutoLogo(blocked = true)
    }
}
