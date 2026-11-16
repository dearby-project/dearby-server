package io.wid.dearby.adaptor.web.v1.activities

import io.wid.dearby.adaptor.web.v1.programs.ProgramResponse
import io.wid.dearby.application.relatedactivity.ActivityRef
import io.wid.dearby.application.relatedactivity.PointingView
import io.wid.dearby.application.relatedactivity.RelatedView
import io.wid.dearby.domain.relatedactivity.RelatedEligibility
import io.wid.dearby.domain.relatedactivity.RelatedKind
import io.wid.dearby.domain.relatedactivity.kind

// 고른 관련 활동(docs/api/activity.md "관련 활동"): 대상의 종류, 시리즈(활동을 가리키면 그 활동의 프로그램), 활동(가리킨 활동, 시리즈면 지금 회차),
// 신청 자격, 같은 호스트인지(false면 화면이 "회원이 연 활동"으로 표시한다)
data class RelatedActivityResponse(
    val kind: RelatedKind,
    val series: ProgramResponse,
    val activity: ActivitySummaryResponse?,
    val eligibility: RelatedEligibility,
    val sameHost: Boolean,
) {
    companion object {
        fun from(view: RelatedView) = RelatedActivityResponse(
            view.link.target.kind,
            ProgramResponse.from(view.series),
            view.activity?.let {
                when (it) {
                    is ActivityRef.Full -> ActivitySummaryResponse.from(it.view)
                    is ActivityRef.Summary -> ActivitySummaryResponse.from(it.view)
                }
            },
            view.link.eligibility,
            view.sameHost,
        )
    }
}

// 이 활동 · 시리즈를 고른 활동 하나: 그 활동, 무엇을 가리켰는지(ACTIVITY는 이 활동, SERIES는 이 시리즈), 같은 호스트인지
data class PointingActivityResponse(
    val activity: ActivitySummaryResponse,
    val kind: RelatedKind,
    val sameHost: Boolean,
) {
    companion object {
        fun from(view: PointingView) =
            PointingActivityResponse(ActivitySummaryResponse.from(view.activity), view.link.target.kind, view.sameHost)
    }
}

data class PointingActivityListResponse(val items: List<PointingActivityResponse>, val totalCount: Int)
