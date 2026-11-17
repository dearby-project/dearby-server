package io.wid.dearby.domain.recommendation

import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.activity.ActivityId
import io.wid.dearby.domain.tag.TagId
import java.time.OffsetDateTime

// 저장하는 반응 신호의 종류(docs/api/recommendation.md "신호"). (회원, 활동, 종류)마다 한 행이다.
// REMOVE는 회원이 보내지 않는다: 신청(지원함)을 내 활동에서 지우면(신청 취소) 서버가 남기고 다시 담으면 지운다.
// 예전 LIKE(관심 있어요)는 찜(참가 기록의 BOOKMARKED)으로 합쳐 저장하지 않는다(V80, docs/api/participation.md "찜")
enum class SignalKind {
    DISMISS, // 관심 없어요(그 활동을 다시 보이지 않는다)
    LESS_FIELD, // 분야 덜 보기(tagId의 분야)
    HIDE_PROGRAM, // 시리즈 숨기기(그 활동의 프로그램을 보이지 않는다)
    INELIGIBLE, // 자격 안 됨(그 활동을 다시 보이지 않는다)
    COMPLETE, // 끝까지 봄(화면이 저절로 남긴다)
    SKIP_EARLY, // 일찍 넘김(화면이 저절로 남긴다)
    OPEN_DETAIL, // 자세히 봄(화면이 저절로 남긴다)
    REMOVE, // 신청 취소: 신청(지원함)으로 담은 활동을 내 활동에서 지움(서버가 남긴다. 찜 · 캘린더에만을 지울 때는 남기지 않는다)
}

// 회원이 보내는 반응(POST /v1/me/recommendation-signals의 kind, DELETE의 kind). LIKE · UNLIKE는 옛 길이다: 신호로 저장하지 않고
// 찜하기 · 찜 취소로 잇는다(kind가 null). REMOVE는 회원이 보내지 않아 여기에 없다
enum class SignalAction(val kind: SignalKind?) {
    LIKE(null),
    UNLIKE(null),
    DISMISS(SignalKind.DISMISS),
    LESS_FIELD(SignalKind.LESS_FIELD),
    HIDE_PROGRAM(SignalKind.HIDE_PROGRAM),
    INELIGIBLE(SignalKind.INELIGIBLE),
    COMPLETE(SignalKind.COMPLETE),
    SKIP_EARLY(SignalKind.SKIP_EARLY),
    OPEN_DETAIL(SignalKind.OPEN_DETAIL),
}

// 반응 신호 하나. LESS_FIELD만 분야(tagId)가 있고 그 밖에는 없다(DB check도 같다)
data class RecommendationSignal(
    val userId: UserId,
    val activityId: ActivityId,
    val kind: SignalKind,
    val tagId: TagId?,
    val createdAt: OffsetDateTime,
) {
    init {
        if ((kind == SignalKind.LESS_FIELD) != (tagId != null)) {
            throw InvalidInputException("요청 값이 올바르지 않습니다: tagId")
        }
    }
}
