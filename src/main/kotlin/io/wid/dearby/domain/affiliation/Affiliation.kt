package io.wid.dearby.domain.affiliation

import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.organization.OrganizationId
import io.wid.dearby.domain.program.ProgramId
import java.net.URI
import java.text.Normalizer
import java.time.OffsetDateTime
import java.util.UUID

// 소속(docs/api/affiliation.md, 계약 02 "소속", [미정 D-16] 기본안 "기관 이메일 인증", [미정 D-19] 기본안 "1년").
// 기관 이메일로 인증한 소속: 회원은 최하위 조직에만 소속되고, 인증한 주소의 도메인이 그 조직이나 상위 조직의 홈페이지 도메인(또는 그 하위 도메인)과
// 맞아야 한다. 1년마다 다시 인증하고 기한이 지나면 소속이 아니다. 주소는 두지 않고 도메인만 둔다
data class Affiliation(
    val id: UUID,
    val userId: UserId,
    val organizationId: OrganizationId,
    val emailDomain: String,
    val verifiedAt: OffsetDateTime,
    val expiresAt: OffsetDateTime,
) {
    fun active(now: OffsetDateTime): Boolean = now.isBefore(expiresAt)

    // 다시 인증한 소속(기한을 인증한 때부터 1년으로)
    fun renewed(emailDomain: String, at: OffsetDateTime) =
        copy(emailDomain = emailDomain, verifiedAt = at, expiresAt = at.plus(VALIDITY))

    companion object {
        val VALIDITY: java.time.Period = java.time.Period.ofYears(1)

        fun verified(
            id: UUID,
            userId: UserId,
            organizationId: OrganizationId,
            emailDomain: String,
            at: OffsetDateTime,
        ) = Affiliation(id, userId, organizationId, emailDomain, at, at.plus(VALIDITY))

        // 주소의 도메인(소문자). @ 뒤가 없으면 null
        fun domainOf(email: String): String? =
            email.substringAfterLast('@', "").trim().trimEnd('.').lowercase().takeIf { it.isNotEmpty() }

        // 도메인이 조직의 도메인과 같거나 그 하위 도메인인지(mail.snu.ac.kr은 snu.ac.kr에 맞는다)
        fun matches(emailDomain: String, organizationDomains: Collection<String>): Boolean =
            organizationDomains.any { emailDomain == it || emailDomain.endsWith(".$it") }
    }
}

// 사용자가 연 프로그램의 조직 등록("소속 회원이 연 활동", 계약 "활동 등록")
data class ProgramRegistration(
    val programId: ProgramId,
    val organizationId: OrganizationId,
    val registeredBy: UserId?,
    val registeredAt: OffsetDateTime,
)

// 동아리 등록 요청의 상태. DB(club_requests.status)·JSON에 이름 그대로 쓴다
enum class ClubRequestStatus { PENDING, APPROVED, REJECTED }

// 동아리 등록 요청(계약 "동아리"): 이름, 소개, 공식 링크(홈페이지나 SNS, https), 교내 동아리이면 대학(상위 조직)
data class ClubRequest(
    val id: UUID,
    val userId: UserId,
    val name: String,
    val description: String?,
    val officialUrl: String,
    val parentOrganizationId: OrganizationId?,
    val status: ClubRequestStatus,
    val organizationId: OrganizationId?,
    val reason: String?,
    val decidedBy: UserId?,
    val decidedAt: OffsetDateTime?,
    val createdAt: OffsetDateTime,
) {
    init {
        require(status != ClubRequestStatus.APPROVED || organizationId != null) { "승인한 요청에는 만든 동아리가 있다" }
    }

    /**
     * 운영자가 결정한 요청. 승인이면 만든(또는 이미 있는) 동아리 조직을 단다. 이미 결정한 요청은 바꾸지 않는다.
     * @throws io.wid.dearby.domain.ConflictException 이미 결정한 요청(CLUB_REQUEST_DECIDED)
     */
    fun decided(
        approved: Boolean,
        organizationId: OrganizationId?,
        reason: String?,
        by: UserId,
        at: OffsetDateTime,
    ): ClubRequest {
        if (status != ClubRequestStatus.PENDING) {
            throw io.wid.dearby.domain.ConflictException(
                "이미 결정한 요청입니다",
                "Club request decided: $id",
                "CLUB_REQUEST_DECIDED",
            )
        }
        return copy(
            status = if (approved) ClubRequestStatus.APPROVED else ClubRequestStatus.REJECTED,
            organizationId = organizationId.takeIf { approved },
            reason = reason?.let(::clean)?.ifEmpty { null },
            decidedBy = by,
            decidedAt = at,
        )
    }

    companion object {
        const val NAME_MAX = 100
        const val DESCRIPTION_MAX = 1000
        const val URL_MAX = 500
        const val REASON_MAX = 500

        /**
         * 새 요청. 이름 한 줄 100자, 소개 1000자, 공식 링크는 https 500자.
         * @throws InvalidInputException 어길 때(name, description, officialUrl)
         */
        fun request(
            id: UUID,
            userId: UserId,
            name: String,
            description: String?,
            officialUrl: String,
            parentOrganizationId: OrganizationId?,
            at: OffsetDateTime,
        ): ClubRequest {
            val cleanName = clean(name)
            if (cleanName.isEmpty() || cleanName.length > NAME_MAX || cleanName.contains('\n')) invalid("name")
            val cleanDescription = description?.let(::clean)?.ifEmpty { null }
            if ((cleanDescription?.length ?: 0) > DESCRIPTION_MAX) invalid("description")
            val url = officialUrl.trim()
            if (url.length > URL_MAX || !isHttps(url)) invalid("officialUrl")
            return ClubRequest(
                id, userId, cleanName, cleanDescription, url, parentOrganizationId,
                ClubRequestStatus.PENDING, null, null, null, null, at,
            )
        }

        private fun isHttps(url: String): Boolean = runCatching {
            val uri = URI(url)
            uri.scheme == "https" && !uri.host.isNullOrEmpty()
        }.getOrDefault(false)

        private fun clean(text: String) = Normalizer.normalize(text, Normalizer.Form.NFC).trim()

        private fun invalid(field: String): Nothing = throw InvalidInputException("요청 값이 올바르지 않습니다: $field")
    }
}
