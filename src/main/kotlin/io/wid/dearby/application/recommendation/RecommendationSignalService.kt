package io.wid.dearby.application.recommendation

import io.wid.dearby.application.activity.ActivityService
import io.wid.dearby.application.activity.ActivityView
import io.wid.dearby.application.participation.BookmarkService
import io.wid.dearby.application.recommendation.required.RecommendationRepository
import io.wid.dearby.domain.AuthenticationFailedException
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.NotFoundException
import io.wid.dearby.domain.Retention
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.activity.ActivityId
import io.wid.dearby.domain.participation.SaveType
import io.wid.dearby.domain.recommendation.RecommendationSignal
import io.wid.dearby.domain.recommendation.SignalAction
import io.wid.dearby.domain.recommendation.SignalKind
import io.wid.dearby.domain.tag.TagId
import io.wid.dearby.domain.user.User
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.OffsetDateTime
import java.time.ZoneOffset

// 맞춤 대기열의 반응 신호(docs/api/recommendation.md "신호"). activity(활동이 열리는지)와 participation의 찜을 한 방향으로 부른다.
// (회원, 활동, 종류)마다 한 행이다. 관심 있어요는 찜(BookmarkService)으로 합쳤다(V80): 옛 LIKE · UNLIKE는 찜하기 · 찜 취소로 잇고,
// 찜과 관심 없어요(DISMISS)는 서로를 지운다. 반응은 본인만 본다(호스트에게 보이는 곳이 없다)
@Service
class RecommendationSignalService(
    private val recommendationRepository: RecommendationRepository,
    private val activityService: ActivityService,
    private val bookmarkService: BookmarkService,
) {

    private val log = LoggerFactory.getLogger(javaClass)

    /**
     * 반응을 남긴다. 같은 반응이 있으면 시각만 새로 한다. 옛 길: LIKE는 찜하고(지원함으로 담은 활동이면 그대로 둔다) UNLIKE는 찜을 취소한다.
     * @throws InvalidInputException LESS_FIELD에 tagId가 없거나 그 활동의 분야가 아닐 때
     * @throws NotFoundException 없는 활동이거나 그 회원에게 열리지 않을 때
     * @throws AuthenticationFailedException 계정이 지워졌을 때
     */
    @Throws(InvalidInputException::class, NotFoundException::class, AuthenticationFailedException::class)
    @Transactional
    fun record(user: User, activityId: ActivityId, action: SignalAction, tagId: TagId?) {
        val activity = activityService.get(activityId, user)
        when (action) {
            SignalAction.LIKE -> {
                bookmarkService.bookmark(user, activityId, BookmarkService.OnApplied.IGNORE)
                saved(user.id, activityId, SaveType.BOOKMARKED)
            }

            SignalAction.UNLIKE -> bookmarkService.unbookmark(user.id, activityId)

            else -> action.kind?.let { save(user, activity, it, tagId) }
        }
    }

    // 저장하는 반응 하나를 남긴다. 관심 없어요는 찜을 지운다
    private fun save(user: User, activity: ActivityView, kind: SignalKind, tagId: TagId?) {
        val activityId = activity.activity.id
        val field = if (kind == SignalKind.LESS_FIELD) {
            tagId?.takeIf { it in activity.program.program.tagIds }
                ?: throw InvalidInputException("요청 값이 올바르지 않습니다: tagId")
        } else {
            null
        }
        if (kind == SignalKind.DISMISS) bookmarkService.unbookmark(user.id, activityId)
        recommendationRepository.save(RecommendationSignal(user.id, activityId, kind, field, now()))
    }

    /**
     * 반응을 되돌린다. 없어도 조용히 끝낸다. 옛 길: LIKE는 찜 취소다.
     * @throws InvalidInputException UNLIKE일 때
     */
    @Throws(InvalidInputException::class)
    fun undo(userId: UserId, activityId: ActivityId, action: SignalAction) {
        when (action) {
            SignalAction.LIKE -> bookmarkService.unbookmark(userId, activityId)
            SignalAction.UNLIKE -> throw InvalidInputException("요청 값이 올바르지 않습니다: kind")
            else -> action.kind?.let { recommendationRepository.delete(userId, activityId, it) }
        }
    }

    // 신청을 취소했다(지원함으로 담은 활동을 DELETE /v1/my-activities/{activityId}로 지움): REMOVE를 남긴다. 그 사이 활동 · 계정이 지워졌으면 남기지 않는다
    fun removed(userId: UserId, activityId: ActivityId) {
        try {
            recommendationRepository.save(RecommendationSignal(userId, activityId, SignalKind.REMOVE, null, now()))
        } catch (e: NotFoundException) {
            log.debug("Removal signal skipped: {}", e.message)
        } catch (e: AuthenticationFailedException) {
            log.debug("Removal signal skipped: {}", e.message)
        }
    }

    // 내 활동에 담았다(찜하기 포함): REMOVE를 지우고, 찜이면 관심 없어요(DISMISS)도 지운다(찜과 관심 없어요는 서로를 지운다)
    fun saved(userId: UserId, activityId: ActivityId, saveType: SaveType) {
        recommendationRepository.delete(userId, activityId, SignalKind.REMOVE)
        if (saveType == SaveType.BOOKMARKED) recommendationRepository.delete(userId, activityId, SignalKind.DISMISS)
    }

    // 하루 한 번 파기(#22, docs/api/auth.md "보관과 파기"): 탈퇴한 지 30일 지난 계정의 신호와 대기열
    fun destroyWithdrawn(at: OffsetDateTime) {
        val destroyed = recommendationRepository.deleteOfUsersWithdrawnBefore(at - Retention.WITHDRAWN_CONTENT)
        log.info("Retention recommendation signals: destroyed {}", destroyed)
    }

    private fun now() = OffsetDateTime.now(ZoneOffset.UTC)
}
