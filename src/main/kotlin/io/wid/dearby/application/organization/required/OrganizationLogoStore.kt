package io.wid.dearby.application.organization.required

import io.wid.dearby.application.organization.logo.LogoOutcome
import io.wid.dearby.application.organization.logo.LogoTarget
import io.wid.dearby.application.organization.logo.RecordedLogo
import io.wid.dearby.domain.organization.OrganizationId
import io.wid.dearby.domain.organization.OrganizationKind
import java.time.OffsetDateTime

// 로고 자동 받기(#176)의 저장(organizations의 자동 로고 칸과 organization_logo_fetches). 구현은 adaptor/persistence
interface OrganizationLogoStore {

    // 받을 조직(id 순 limit개): 받기 기록이 없거나, 올리지 않았거나(NOT_UPLOADED, uploading일 때), retryBefore 전에 실패한 조직
    fun findTargets(
        limit: Int,
        kind: OrganizationKind?,
        uploading: Boolean,
        retryBefore: OffsetDateTime?,
    ): List<LogoTarget>

    // 그 해시가 다른 조직의 받기 기록에 몇 곳 나오나(아이콘 · 가로 로고 모두)
    fun countOthersWithHash(hash: String, except: OrganizationId): Int

    // 받기 기록을 쓰고, 막지 않았으면 자동 로고 칸을 기록의 주소로 바꾼다. 더 쓰지 않는 주소(바뀐 옛 주소, 그사이 막혔으면 새로 올린 주소)를 돌려준다
    fun record(
        id: OrganizationId,
        at: OffsetDateTime,
        outcome: LogoOutcome,
        icon: RecordedLogo?,
        wide: RecordedLogo?,
    ): List<String>

    // threshold곳 이상에서 나온 해시의 모양을 자동 로고에서 빼고(기록의 해시는 남긴다) 남은 것이 없으면 SHARED로 둔다.
    // 빼서 더 쓰지 않는 공개 주소를 돌려준다
    fun dropShared(threshold: Int): List<String>
}
