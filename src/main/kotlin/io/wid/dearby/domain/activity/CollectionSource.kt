package io.wid.dearby.domain.activity

import java.time.OffsetDateTime

// 자동 수집이 이 활동에 마지막으로 반영하거나 같다고 확인한 결과의 출처 페이지와 수집 시각(계약 02 "수집한 정보": 출처 링크 · 수집한 날짜).
// 활동 응답의 collected로 싣는다(docs/api/activity.md "수집한 정보")
data class CollectionSource(val sourceUrl: String, val collectedAt: OffsetDateTime) {
    init {
        requireValid(Activity.isUrl(sourceUrl), "collected.sourceUrl")
    }
}
