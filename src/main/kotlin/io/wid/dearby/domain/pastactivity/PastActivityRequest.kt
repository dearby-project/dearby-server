package io.wid.dearby.domain.pastactivity

import io.wid.dearby.domain.ConflictException
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.activity.ActivityId
import io.wid.dearby.domain.activity.Moment
import io.wid.dearby.domain.activity.MomentRange
import io.wid.dearby.domain.organization.OrganizationId
import io.wid.dearby.domain.program.ProgramKind
import io.wid.dearby.domain.program.ProgramMode
import java.net.URI
import java.text.Normalizer
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.YearMonth
import java.util.UUID

// 목록에 없는 지난 활동의 등록 요청(docs/api/participation.md "지난 활동 추가", 계약 05 "지난 활동 추가").
// 적자마자 그 회원의 활동 기록에 개인 기록("본인이 기록함")으로 나온다. 운영자가 수집한 활동으로 만들거나 이미 있는 활동에 이으면(LINKED)
// 그 활동의 참가 기록(참가 확정 · 수료 본인 기록)이 대신하고, 반려(REJECTED)하면 개인 기록으로 남는다.
// 조직은 고른 조직(organizationId)이나 자유 글이다. organizationName은 늘 있다(고른 조직이면 그때 이름)
data class PastActivityRequest(
    val id: UUID,
    val userId: UserId,
    val name: String,
    val organizationId: OrganizationId?,
    val organizationName: String,
    val kind: ProgramKind,
    val from: YearMonth,
    val to: YearMonth?,
    val url: String?,
    val completed: Boolean,
    val status: PastActivityRequestStatus,
    val activityId: ActivityId?,
    val reason: String?,
    val decidedBy: UserId?,
    val decidedAt: OffsetDateTime?,
    val createdAt: OffsetDateTime,
    val updatedAt: OffsetDateTime,
) {
    // 활동 기록에 개인 기록으로 나오는지(이어지지 않았다)
    val personal: Boolean get() = status != PastActivityRequestStatus.LINKED

    // 활동 기간: 시작 달의 1일부터 끝 달의 말일까지(끝을 모르면 끝나지 않는다)
    val period: MomentRange
        get() = MomentRange(Moment(from.atDay(1), null), to?.let { Moment(it.atEndOfMonth(), null) })

    /**
     * 회원이 고친다(이어지지 않은 요청만). 상태는 그대로다(반려된 요청을 고쳐도 반려로 남는다).
     * @throws ConflictException 이미 활동에 이어졌을 때(PAST_ACTIVITY_LINKED)
     */
    @Throws(ConflictException::class, InvalidInputException::class)
    fun edited(draft: PastActivityDraft, organizationName: String?, at: OffsetDateTime): PastActivityRequest {
        requireNotLinked()
        val valid = draft.validated(organizationName)
        return copy(
            name = valid.name,
            organizationId = valid.organizationId,
            organizationName = valid.organizationName!!,
            kind = valid.kind,
            from = valid.from,
            to = valid.to,
            url = valid.url,
            completed = valid.completed,
            updatedAt = at,
        )
    }

    /**
     * 운영자가 활동에 잇는다(그 활동의 참가 기록이 대신한다). 반려한 요청도 이을 수 있다.
     * @throws ConflictException 이미 이어졌을 때(PAST_ACTIVITY_LINKED)
     */
    @Throws(ConflictException::class)
    fun linked(activityId: ActivityId, by: UserId, at: OffsetDateTime): PastActivityRequest {
        requireNotLinked()
        return copy(
            status = PastActivityRequestStatus.LINKED,
            activityId = activityId,
            reason = null,
            decidedBy = by,
            decidedAt = at,
            updatedAt = at,
        )
    }

    /**
     * 운영자가 반려한다(개인 기록으로 남는다).
     * @throws ConflictException 대기 중이 아닐 때(PAST_ACTIVITY_DECIDED)
     */
    @Throws(ConflictException::class, InvalidInputException::class)
    fun rejected(reason: String?, by: UserId, at: OffsetDateTime): PastActivityRequest {
        if (status != PastActivityRequestStatus.PENDING) {
            throw ConflictException("이미 처리한 요청입니다", "Past activity request decided: $id", "PAST_ACTIVITY_DECIDED")
        }
        val cleaned = reason?.let(::clean)?.ifEmpty { null }
        if ((cleaned?.length ?: 0) > REASON_MAX) invalid("reason")
        return copy(
            status = PastActivityRequestStatus.REJECTED,
            reason = cleaned,
            decidedBy = by,
            decidedAt = at,
            updatedAt = at,
        )
    }

    private fun requireNotLinked() {
        if (status == PastActivityRequestStatus.LINKED) {
            throw ConflictException("이미 활동에 이어진 기록입니다", "Past activity request linked: $id", "PAST_ACTIVITY_LINKED")
        }
    }

    companion object {
        const val NAME_MAX = 100
        const val ORGANIZATION_NAME_MAX = 100
        const val URL_MAX = 500
        const val REASON_MAX = 500
        val MIN_MONTH: YearMonth = YearMonth.of(1970, 1)

        /**
         * 새 요청. organizationName은 고른 조직이 있으면 그 조직의 지금 이름(부르는 쪽이 찾아 넘긴다), 없으면 null이고 draft의 자유 글을 쓴다.
         * @throws InvalidInputException 어길 때(name, organizationName, from, to, url)
         */
        @Throws(InvalidInputException::class)
        fun request(
            id: UUID,
            userId: UserId,
            draft: PastActivityDraft,
            organizationName: String?,
            at: OffsetDateTime,
        ): PastActivityRequest {
            val valid = draft.validated(organizationName)
            return PastActivityRequest(
                id = id,
                userId = userId,
                name = valid.name,
                organizationId = valid.organizationId,
                organizationName = valid.organizationName!!,
                kind = valid.kind,
                from = valid.from,
                to = valid.to,
                url = valid.url,
                completed = valid.completed,
                status = PastActivityRequestStatus.PENDING,
                activityId = null,
                reason = null,
                decidedBy = null,
                decidedAt = null,
                createdAt = at,
                updatedAt = at,
            )
        }

        internal fun clean(text: String): String = Normalizer.normalize(text, Normalizer.Form.NFC).trim()

        internal fun invalid(field: String): Nothing = throw InvalidInputException("요청 값이 올바르지 않습니다: $field")
    }
}

// 요청의 상태. DB(past_activity_requests.status)·JSON에 이름 그대로 쓴다
enum class PastActivityRequestStatus {
    PENDING, // 운영자가 보기 전(개인 기록)
    LINKED, // 수집한 활동에 이어짐(그 활동의 참가 기록이 대신한다)
    REJECTED, // 반려(개인 기록으로 남는다)
}

// 회원이 적은 값. 조직은 고른 조직(organizationId)이나 자유 글(organizationName) 가운데 하나다(고르면 자유 글은 무시한다)
data class PastActivityDraft(
    val name: String,
    val organizationId: OrganizationId?,
    val organizationName: String?,
    val kind: ProgramKind,
    val from: YearMonth,
    val to: YearMonth?,
    val url: String?,
    val completed: Boolean,
) {
    /**
     * 정리하고 검사한 값. chosenName은 고른 조직의 이름(고르지 않았으면 null). 이름 · 조직 이름은 한 줄 100자, 시작 달은 1970년 1월부터
     * 이번 달까지, 끝 달은 시작 달부터 2년 뒤까지(아직 하는 중인 활동)다. 링크는 https 500자다.
     * 수료는 이벤트 종류에 없다.
     */
    @Throws(InvalidInputException::class)
    fun validated(chosenName: String?, today: LocalDate = LocalDate.now(SEOUL)): PastActivityDraft {
        val cleanName = line(PastActivityRequest.clean(name), "name")
        // 고른 조직이면 그 조직의 이름(칸 길이에 맞춰 자른다), 아니면 자유 글
        val organization = line(
            chosenName?.take(PastActivityRequest.ORGANIZATION_NAME_MAX)
                ?: organizationName?.let(PastActivityRequest::clean).orEmpty(),
            "organizationName",
        )
        requirePeriod(YearMonth.from(today))
        val cleanUrl = url?.trim()?.ifEmpty { null }
        if (cleanUrl != null && (cleanUrl.length > PastActivityRequest.URL_MAX || !isHttps(cleanUrl))) {
            PastActivityRequest.invalid("url")
        }
        if (completed && kind.mode == ProgramMode.EVENT) PastActivityRequest.invalid("completed")
        return copy(
            name = cleanName,
            organizationId = organizationId.takeIf { chosenName != null },
            organizationName = organization,
            url = cleanUrl,
        )
    }

    // 한 줄 100자(이름 · 조직 이름 모두 같은 한도)
    private fun line(text: String, field: String): String {
        if (text.isEmpty() || text.length > PastActivityRequest.NAME_MAX || '\n' in text) {
            PastActivityRequest.invalid(field)
        }
        return text
    }

    private fun requirePeriod(thisMonth: YearMonth) {
        if (from < PastActivityRequest.MIN_MONTH || from > thisMonth) PastActivityRequest.invalid("from")
        if (to != null && (to < from || to > thisMonth.plusYears(MAX_YEARS_AHEAD))) PastActivityRequest.invalid("to")
    }

    private fun isHttps(url: String): Boolean = runCatching {
        val uri = URI(url)
        uri.scheme == "https" && !uri.host.isNullOrEmpty()
    }.getOrDefault(false)

    private companion object {
        val SEOUL: java.time.ZoneId = java.time.ZoneId.of("Asia/Seoul")
        const val MAX_YEARS_AHEAD = 2L
    }
}
