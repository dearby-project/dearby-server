package io.wid.dearby.domain.contactshare

import io.wid.dearby.domain.activity.Activity
import java.time.LocalDate

// 참가자 목록에서 공유(docs/api/contact-share.md, 계약 02 "참가자 목록에서 공유")의 기간: 활동이 끝난 뒤 30일이 지나면 목록을 닫는다
// (계약 [미정 D-9] 기본안 30일). 끝은 활동 기간의 끝과 구분 항목이 덮어쓴 기간의 끝 가운데 가장 늦은 날이다. 끝을 모르면 닫지 않는다
object ContactList {
    const val OPEN_DAYS_AFTER_END = 30L

    // 목록을 닫는 날(이날부터 닫힌다). 끝을 모르면 null
    fun closesOn(activity: Activity): LocalDate? {
        val ends = listOfNotNull(activity.period.to?.date) +
            activity.trackGroups.flatMap { group -> group.tracks.mapNotNull { it.overrides.period?.to?.date } }
        return ends.maxOrNull()?.plusDays(OPEN_DAYS_AFTER_END + 1)
    }

    fun closed(activity: Activity, today: LocalDate): Boolean = closesOn(activity)?.let { !today.isBefore(it) } ?: false
}
