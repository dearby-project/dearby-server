package io.wid.dearby.domain.relatedactivity

import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.activity.Activity
import io.wid.dearby.domain.activity.ActivityId
import io.wid.dearby.domain.program.ProgramId
import java.time.OffsetDateTime

// 관련 활동(docs/api/activity.md "관련 활동", 계약 02 "관련 활동"): 활동 하나가 다른 활동(특정 회차) 하나나 시리즈(프로그램) 하나를 가리킨다.
// 활동마다 하나까지다(DECISIONS "관련 활동은 하나만 고름"). 시리즈를 가리키면 회차와 상관없이 그 시리즈 전체에 딸린다

// 가리키는 대상: 활동(회차) 하나 또는 시리즈 하나
sealed interface RelatedTarget {
    data class OfActivity(val activityId: ActivityId) : RelatedTarget

    data class OfSeries(val programId: ProgramId) : RelatedTarget
}

// 대상의 종류. JSON에 이름 그대로 쓴다
enum class RelatedKind { ACTIVITY, SERIES }

val RelatedTarget.kind: RelatedKind
    get() = when (this) {
        is RelatedTarget.OfActivity -> RelatedKind.ACTIVITY
        is RelatedTarget.OfSeries -> RelatedKind.SERIES
    }

// 신청 자격(계약 "신청 자격"). DB(activity_related_links.eligibility)·JSON에 이름 그대로 쓴다.
// 출시 범위는 NONE(제한 없음)만이다. 나머지는 호스트 계약 뒤라 받지 않는다(값만 미리 둔다)
enum class RelatedEligibility { NONE, PARTICIPATING, COMPLETED, PARTICIPATING_OR_COMPLETED }

data class RelatedLink(
    val activityId: ActivityId,
    val target: RelatedTarget,
    val eligibility: RelatedEligibility,
    val createdBy: UserId?,
    val createdAt: OffsetDateTime,
) {
    init {
        require(target != RelatedTarget.OfActivity(activityId)) { "자기 자신을 가리키는 관련 활동" }
    }

    companion object {
        /**
         * source 활동이 target을 관련 활동으로 고른다. targetProgramId는 대상 활동의 프로그램(시리즈를 가리키면 그 시리즈)이다.
         * @throws InvalidInputException 자기 자신이나 자기가 속한 시리즈를 가리킬 때(target), 지금 받지 않는 자격(eligibility)
         */
        @Throws(InvalidInputException::class)
        fun link(
            source: Activity,
            target: RelatedTarget,
            eligibility: RelatedEligibility,
            by: UserId,
            at: OffsetDateTime,
        ): RelatedLink {
            val self = when (target) {
                is RelatedTarget.OfActivity -> target.activityId == source.id
                is RelatedTarget.OfSeries -> target.programId == source.programId
            }
            if (self) throw InvalidInputException("요청 값이 올바르지 않습니다: target")
            if (eligibility != RelatedEligibility.NONE) {
                throw InvalidInputException(
                    "지금은 신청 자격을 제한할 수 없습니다",
                    "Related eligibility not supported: $eligibility",
                    "ELIGIBILITY_NOT_SUPPORTED",
                )
            }
            return RelatedLink(source.id, target, eligibility, by, at)
        }
    }
}
