package io.wid.dearby.application.recommendation

import io.wid.dearby.application.activity.ActivityService
import io.wid.dearby.application.activity.ActivityView
import io.wid.dearby.application.recommendation.required.RecommendationRepository
import io.wid.dearby.domain.AuthenticationFailedException
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.NotFoundException
import io.wid.dearby.domain.Retention
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.activity.ActivityId
import io.wid.dearby.domain.recommendation.RecommendationSignal
import io.wid.dearby.domain.recommendation.SignalAction
import io.wid.dearby.domain.recommendation.SignalKind
import io.wid.dearby.domain.tag.TagId
import io.wid.dearby.domain.user.User
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.time.Instant
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import java.util.Base64
import java.util.UUID

// 맞춤 대기열의 반응 신호(docs/api/recommendation.md "신호"). activity(활동이 열리는지)를 한 방향으로 부른다.
// (회원, 활동, 종류)마다 한 행이고 LIKE와 DISMISS는 서로를 지운다. 반응은 본인만 본다(호스트에게 보이는 곳이 없다)
@Service
class RecommendationSignalService(
    private val recommendationRepository: RecommendationRepository,
    private val activityService: ActivityService,
) {

    private val log = LoggerFactory.getLogger(javaClass)

    /**
     * 반응을 남긴다. 같은 반응이 있으면 시각만 새로 한다. UNLIKE는 LIKE를 지운다.
     * @throws InvalidInputException LESS_FIELD에 tagId가 없거나 그 활동의 분야가 아닐 때
     * @throws NotFoundException 없는 활동이거나 그 회원에게 열리지 않을 때
     * @throws AuthenticationFailedException 계정이 지워졌을 때
     */
    @Throws(InvalidInputException::class, NotFoundException::class, AuthenticationFailedException::class)
    @Transactional
    fun record(user: User, activityId: ActivityId, action: SignalAction, tagId: TagId?) {
        val activity = activityService.get(activityId, user)
        val kind = action.kind
        if (kind == null) {
            recommendationRepository.delete(user.id, activityId, SignalKind.LIKE)
            return
        }
        val field = if (kind == SignalKind.LESS_FIELD) {
            tagId?.takeIf { it in activity.program.program.tagIds }
                ?: throw InvalidInputException("요청 값이 올바르지 않습니다: tagId")
        } else {
            null
        }
        when (kind) {
            SignalKind.LIKE -> recommendationRepository.delete(user.id, activityId, SignalKind.DISMISS)
            SignalKind.DISMISS -> recommendationRepository.delete(user.id, activityId, SignalKind.LIKE)
            else -> Unit
        }
        recommendationRepository.save(RecommendationSignal(user.id, activityId, kind, field, now()))
    }

    /**
     * 반응을 되돌린다. 없어도 조용히 끝낸다.
     * @throws InvalidInputException 회원이 보내지 않는 종류(REMOVE)일 때
     */
    @Throws(InvalidInputException::class)
    fun undo(userId: UserId, activityId: ActivityId, kind: SignalKind) {
        if (!kind.sendable) throw InvalidInputException("요청 값이 올바르지 않습니다: kind")
        recommendationRepository.delete(userId, activityId, kind)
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

    // 내 활동에 다시 담았다: REMOVE를 지운다
    fun saved(userId: UserId, activityId: ActivityId) {
        recommendationRepository.delete(userId, activityId, SignalKind.REMOVE)
    }

    // 그 회원이 LIKE를 남긴 활동(대기열 카드의 "관심 있어요" 켜짐)
    fun liked(userId: UserId, activityIds: Collection<ActivityId>): Set<ActivityId> {
        if (activityIds.isEmpty()) return emptySet()
        val ids = activityIds.toSet()
        return recommendationRepository.findSignals(userId)
            .filter { it.kind == SignalKind.LIKE && it.activityId in ids }
            .mapTo(HashSet()) { it.activityId }
    }

    /**
     * 관심 표시한 활동(docs/api/recommendation.md "관심 표시한 활동"): LIKE가 남은 활동을 남긴 때의 최근 순(같으면 활동 id 역순)으로 한 쪽.
     * 숨긴 프로그램 · 연 사람이 탈퇴한 프로그램의 활동은 뺀다(대기열과 같은 판정). 지운 활동의 신호는 함께 지워져 나오지 않는다.
     * cursor는 앞 쪽의 nextCursor
     * @throws InvalidInputException size가 1~100 밖이거나 cursor를 읽을 수 없을 때
     */
    @Throws(InvalidInputException::class)
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun likedActivities(userId: UserId, size: Int, cursor: String?): LikedActivityPage {
        if (size !in 1..MAX_LIKED_PAGE_SIZE) throw InvalidInputException("요청 값이 올바르지 않습니다: size")
        val after = cursor?.let {
            LikedPosition.decode(it) ?: throw InvalidInputException("요청 값이 올바르지 않습니다: cursor")
        }
        val likes = recommendationRepository.findSignals(userId).filter { it.kind == SignalKind.LIKE }
            .map { LikedPosition(it.createdAt.toInstant(), it.activityId) }
            .sortedWith(LikedPosition.RECENT_FIRST)
        val now = LocalDateTime.now(SEOUL).truncatedTo(ChronoUnit.MINUTES)
        val views = activityService.find(likes.map { it.activityId }, now).filterValues { it.program.viewable }
        val visible = likes.filter { it.activityId in views }
        val rest = after?.let { position -> visible.filter { LikedPosition.RECENT_FIRST.compare(it, position) > 0 } }
            ?: visible
        val shown = rest.take(size)
        return LikedActivityPage(
            shown.map { LikedActivity(views.getValue(it.activityId), it.at.atOffset(ZoneOffset.UTC)) },
            shown.lastOrNull()?.takeIf { rest.size > size }?.encode(),
            visible.size,
        )
    }

    // 하루 한 번 파기(#22, docs/api/auth.md "보관과 파기"): 탈퇴한 지 30일 지난 계정의 신호와 대기열
    fun destroyWithdrawn(at: OffsetDateTime) {
        val destroyed = recommendationRepository.deleteOfUsersWithdrawnBefore(at - Retention.WITHDRAWN_CONTENT)
        log.info("Retention recommendation signals: destroyed {}", destroyed)
    }

    private fun now() = OffsetDateTime.now(ZoneOffset.UTC)

    private companion object {
        val SEOUL: ZoneId = ZoneId.of("Asia/Seoul")
        const val MAX_LIKED_PAGE_SIZE = 100
    }
}

// 관심 표시한 활동 하나: 활동(프로그램 요약 포함)과 관심 있어요를 남긴 때
data class LikedActivity(val activity: ActivityView, val likedAt: OffsetDateTime)

// 관심 표시한 활동의 한 쪽: 항목, 다음 쪽의 커서(더 없으면 null), 보이는 관심 표시한 활동의 전체 수
data class LikedActivityPage(val items: List<LikedActivity>, val nextCursor: String?, val totalCount: Int)

// 관심 표시한 활동 목록의 자리: LIKE를 남긴 때와 활동 id. 커서는 그 둘을 base64url로 묶은 글이고 클라이언트는 뜻을 읽지 않는다
data class LikedPosition(val at: Instant, val activityId: ActivityId) {

    fun encode(): String = Base64.getUrlEncoder().withoutPadding().encodeToString("$at|$activityId".toByteArray())

    companion object {
        private const val PARTS = 2
        private const val MAX_LENGTH = 200

        // 최근 순, 같으면 활동 id 역순
        val RECENT_FIRST: Comparator<LikedPosition> =
            compareByDescending<LikedPosition> { it.at }.thenByDescending { it.activityId }

        // 읽을 수 없는 글이면 null
        @Suppress("TooGenericExceptionCaught", "SwallowedException") // 모양이 틀린 커서는 모두 같은 400이다
        fun decode(cursor: String): LikedPosition? = try {
            val parts = String(Base64.getUrlDecoder().decode(cursor.takeIf { it.length <= MAX_LENGTH })).split("|")
            require(parts.size == PARTS)
            LikedPosition(Instant.parse(parts[0]), UUID.fromString(parts[1]))
        } catch (e: RuntimeException) {
            null
        }
    }
}
