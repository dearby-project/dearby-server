package io.wid.dearby.application.participation

import io.wid.dearby.application.activity.ActivityService
import io.wid.dearby.application.activity.ActivityView
import io.wid.dearby.application.participation.required.ParticipationRepository
import io.wid.dearby.domain.AuthenticationFailedException
import io.wid.dearby.domain.ConflictException
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.NotFoundException
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.activity.ActivityId
import io.wid.dearby.domain.participation.ParticipationState
import io.wid.dearby.domain.participation.SaveType
import io.wid.dearby.domain.user.User
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.time.Instant
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import java.util.Base64
import java.util.UUID

// 찜(docs/api/participation.md "찜", 2026-11-17 사용자 결정 "찜과 관심 있어요를 하나로"). 찜은 참가 기록의 담은 방식 BOOKMARKED 하나이고
// 활동 상세 · 맞춤 대기열 어디서 눌러도 같다. 맞춤 대기열은 찜을 관심 신호로 읽는다(recommendation이 이 서비스를 부른다. 이쪽은 추천을 모른다).
// 찜한 때는 참가 기록 행의 updated_at이다
@Service
class BookmarkService(
    private val participationService: ParticipationService,
    private val participationRepository: ParticipationRepository,
    private val activityService: ActivityService,
) {

    /**
     * 찜한다. 담지 않은 활동은 찜으로 담고, 캘린더에만 넣은 활동은 찜으로 올린다(고른 구분은 그대로). 이미 찜이면 그대로 둔다.
     * 지원함으로 담은 활동은 바꾸지 않는다: applied가 CONFLICT면 409 ALREADY_APPLIED, IGNORE면 그대로 끝낸다(옛 길).
     * @return 찜을 새로 남겼는지(이미 찜이거나 지원함이면 false)
     * @throws NotFoundException 없는 활동이거나 그 회원에게 열리지 않을 때(숨긴 프로그램 · 연 사람 탈퇴. 링크 전용은 열린다)
     * @throws ConflictException 지원함으로 담은 활동일 때(ALREADY_APPLIED)
     * @throws AuthenticationFailedException 계정이 지워졌을 때
     */
    @Throws(NotFoundException::class, ConflictException::class, AuthenticationFailedException::class)
    @Transactional
    fun bookmark(user: User, activityId: ActivityId, applied: OnApplied = OnApplied.CONFLICT): Boolean {
        activityService.get(activityId, user)
        val current = participationService.find(user.id, activityId)?.participation
        if (current?.saveType == SaveType.APPLIED && applied == OnApplied.CONFLICT) {
            throw ConflictException(
                "지원함에 담은 활동은 찜하지 않습니다",
                "Bookmark applied activity: $activityId",
                "ALREADY_APPLIED",
            )
        }
        val changes = current == null || current.saveType == SaveType.CALENDAR_ONLY
        if (changes) participationService.save(user.id, activityId, SaveType.BOOKMARKED, current?.trackIds.orEmpty())
        return changes
    }

    // 찜을 취소한다: 찜인 기록만 지운다(지원함 · 캘린더에만은 그대로). 없어도 조용히 끝낸다. 지운 것이 있으면 true
    @Transactional
    fun unbookmark(userId: UserId, activityId: ActivityId): Boolean =
        participationRepository.deleteBookmark(userId, activityId)

    // 그 회원이 찜한 활동과 찜한 때(맞춤 대기열의 관심 신호 · 카드의 찜 표시)
    fun bookmarkedAt(userId: UserId): Map<ActivityId, OffsetDateTime> = participationRepository.findBookmarks(userId)

    /**
     * 찜한 활동(docs/api/participation.md "찜한 활동"): 찜한 때의 최근 순(같으면 활동 id 역순)으로 한 쪽.
     * 숨긴 프로그램 · 연 사람이 탈퇴한 프로그램의 활동은 뺀다(맞춤 대기열과 같은 판정). cursor는 앞 쪽의 nextCursor
     * @throws InvalidInputException size가 1~100 밖이거나 cursor를 읽을 수 없을 때
     */
    @Throws(InvalidInputException::class)
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun page(userId: UserId, size: Int, cursor: String?): BookmarkPage {
        if (size !in 1..MAX_PAGE_SIZE) throw InvalidInputException("요청 값이 올바르지 않습니다: size")
        val after = cursor?.let {
            BookmarkPosition.decode(it) ?: throw InvalidInputException("요청 값이 올바르지 않습니다: cursor")
        }
        val bookmarks = participationRepository.findBookmarks(userId)
            .map { (activityId, at) -> BookmarkPosition(at.toInstant(), activityId) }
            .sortedWith(BookmarkPosition.RECENT_FIRST)
        val now = LocalDateTime.now(ParticipationState.SEOUL).truncatedTo(ChronoUnit.MINUTES)
        val views = activityService.find(bookmarks.map { it.activityId }, now).filterValues { it.program.viewable }
        val visible = bookmarks.filter { it.activityId in views }
        val rest = after?.let { position ->
            visible.filter { BookmarkPosition.RECENT_FIRST.compare(it, position) > 0 }
        } ?: visible
        val shown = rest.take(size)
        return BookmarkPage(
            shown.map { Bookmark(views.getValue(it.activityId), it.at.atOffset(ZoneOffset.UTC)) },
            shown.lastOrNull()?.takeIf { rest.size > size }?.encode(),
            visible.size,
        )
    }

    // 지원함으로 담은 활동을 찜하려 할 때: 409로 알리거나(새 길) 조용히 그대로 둔다(옛 길 "관심 있어요")
    enum class OnApplied { CONFLICT, IGNORE }

    private companion object {
        const val MAX_PAGE_SIZE = 100
    }
}

// 찜한 활동 하나: 활동(프로그램 요약 포함)과 찜한 때
data class Bookmark(val activity: ActivityView, val bookmarkedAt: OffsetDateTime)

// 찜한 활동의 한 쪽: 항목, 다음 쪽의 커서(더 없으면 null), 보이는 찜한 활동의 전체 수
data class BookmarkPage(val items: List<Bookmark>, val nextCursor: String?, val totalCount: Int)

// 찜한 활동 목록의 자리: 찜한 때와 활동 id. 커서는 그 둘을 base64url로 묶은 글이고 클라이언트는 뜻을 읽지 않는다
// (옛 /v1/me/liked-activities의 커서와 같은 모양이다)
data class BookmarkPosition(val at: Instant, val activityId: ActivityId) {

    fun encode(): String = Base64.getUrlEncoder().withoutPadding().encodeToString("$at|$activityId".toByteArray())

    companion object {
        private const val PARTS = 2
        private const val MAX_LENGTH = 200

        // 최근 순, 같으면 활동 id 역순
        val RECENT_FIRST: Comparator<BookmarkPosition> =
            compareByDescending<BookmarkPosition> { it.at }.thenByDescending { it.activityId }

        // 읽을 수 없는 글이면 null
        @Suppress("TooGenericExceptionCaught", "SwallowedException") // 모양이 틀린 커서는 모두 같은 400이다
        fun decode(cursor: String): BookmarkPosition? = try {
            val parts = String(Base64.getUrlDecoder().decode(cursor.takeIf { it.length <= MAX_LENGTH })).split("|")
            require(parts.size == PARTS)
            BookmarkPosition(Instant.parse(parts[0]), UUID.fromString(parts[1]))
        } catch (e: RuntimeException) {
            null
        }
    }
}
