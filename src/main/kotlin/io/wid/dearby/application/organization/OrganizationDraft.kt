package io.wid.dearby.application.organization

import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.organization.Address
import io.wid.dearby.domain.organization.Coordinates
import io.wid.dearby.domain.organization.OrganizationAttributes
import io.wid.dearby.domain.organization.OrganizationDesignation
import io.wid.dearby.domain.organization.OrganizationId
import io.wid.dearby.domain.organization.OrganizationIdentifier
import io.wid.dearby.domain.organization.OrganizationKind
import io.wid.dearby.domain.organization.SchoolDetails
import io.wid.dearby.domain.upload.UploadId
import java.util.Optional

// 관리자가 조직을 만들거나 고칠 때 보내는 값(POST·PUT /v1/organizations). 형식(색·길이)은 요청 DTO가 먼저 확인하고
// 정리와 규칙은 Organization이 맡는다. 고치기도 전체 바꾸기라 비운 칸은 지워진다. initial을 비우면 이름의 첫 글자를 쓴다.
// logoUploadId는 올린 로고(#130)이고 logoUrl과 함께 오지 않는다(요청 DTO가 막는다). 붙이면 그 공개 주소가 logoUrl이 된다.
// #176에서 더한 칸(kind부터)은 옛 본문을 보내는 클라이언트가 가져온 값을 지우지 않게 안 보내면(null) 그대로 둔다:
// 단일 값은 Optional.empty면 비우고 값이면 바꾸며, 식별 번호 · 연도별 표시는 목록을 보내면 통째로 바꾼다(빈 목록이면 모두 지운다).
// autoLogoBlocked는 자동 로고 막기다(null이면 그대로, 운영자만)
data class OrganizationDraft(
    val name: String,
    val parentId: OrganizationId?,
    val logoUrl: String?,
    val brandColor: String?,
    val initial: String?,
    val logoUploadId: UploadId? = null,
    val kind: Optional<OrganizationKind>? = null,
    val school: Optional<SchoolDetails>? = null,
    val homepageDomain: Optional<String>? = null,
    val address: Optional<Address>? = null,
    val coordinates: Optional<Coordinates>? = null,
    val identifiers: List<OrganizationIdentifier>? = null,
    val designations: List<OrganizationDesignation>? = null,
    val autoLogoBlocked: Boolean? = null,
) {
    init {
        if (identifiers != null && identifiers.distinctBy { it.source }.size != identifiers.size) {
            throw InvalidInputException("요청 값이 올바르지 않습니다: identifiers")
        }
        if (designations != null && designations.distinctBy { it.kind to it.year }.size != designations.size) {
            throw InvalidInputException("요청 값이 올바르지 않습니다: designations")
        }
    }

    // current 위에 보낸 칸만 바꾼 값. 종류를 학교 밖으로 바꾸면서 학교 세부를 보내지 않으면 학교 세부를 함께 비운다
    fun attributesOver(current: OrganizationAttributes): OrganizationAttributes {
        val newKind = kind.or(current.kind)
        val newSchool = school.or(current.school.takeIf { newKind == OrganizationKind.SCHOOL })
        return OrganizationAttributes(
            kind = newKind,
            school = newSchool,
            homepageDomain = homepageDomain.or(current.homepageDomain)?.let(OrganizationAttributes::normalizeDomain),
            address = address.or(current.address),
            coordinates = coordinates.or(current.coordinates),
        )
    }

    // 안 보냈으면(null) current, 보냈으면 그 값(Optional.empty면 null)
    private fun <T : Any> Optional<T>?.or(current: T?): T? = if (this == null) current else orElse(null)
}
