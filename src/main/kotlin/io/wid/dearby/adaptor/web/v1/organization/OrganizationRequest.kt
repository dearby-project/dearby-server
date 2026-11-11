package io.wid.dearby.adaptor.web.v1.organization

import io.wid.dearby.application.organization.OrganizationDraft
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.organization.Address
import io.wid.dearby.domain.organization.Coordinates
import io.wid.dearby.domain.organization.Establishment
import io.wid.dearby.domain.organization.Organization
import io.wid.dearby.domain.organization.OrganizationDesignation
import io.wid.dearby.domain.organization.OrganizationDesignationKind
import io.wid.dearby.domain.organization.OrganizationIdentifier
import io.wid.dearby.domain.organization.OrganizationIdentifierSource
import io.wid.dearby.domain.organization.OrganizationKind
import io.wid.dearby.domain.organization.SchoolDetails
import io.wid.dearby.domain.organization.SchoolKind
import io.wid.dearby.domain.organization.SchoolUnit
import jakarta.validation.constraints.AssertTrue
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Size
import java.util.Optional
import java.util.UUID

// 만들기·고치기 본문(POST /v1/organizations, PUT /v1/organizations/{id}). 고치기도 전체 바꾸기라 빠진 칸은 지워진다.
// logoUrl은 https 주소, logoUploadId는 ORGANIZATION_LOGO 용도로 올린 로고의 업로드 id(#130, 둘 중 하나만),
// brandColor는 #RRGGBB(대소문자 무관, 대문자로 저장), initial은 한 글자(비우면 이름 첫 글자).
// 형식은 Organization 규칙의 값으로 인가보다 먼저 본다(@Valid). 정리와 나머지 규칙은 Organization이 맡는다.
// kind부터는 #176에서 더한 칸이고 안 보내면 그대로 둔다(옛 본문이 가져온 값을 지우지 않게): null을 보내면 비우고 값이면 바꾼다.
// 식별 번호 · 연도별 표시는 목록을 보내면 통째로 바꾼다(null이나 빈 목록이면 모두 지운다). 모르는 종류 · 출처 이름은 400.
// 새 칸의 형식은 Optional이라 @Valid가 보지 않고 도메인(OrganizationAttributes 등)이 400으로 막는다.
// autoLogoBlocked는 자동 로고 막기(운영자만, 빼거나 null이면 그대로). 자동 로고 주소(autoIconUrl · wideLogoUrl)는 받지 않는다(보내도 무시한다)
data class OrganizationRequest(
    @field:NotBlank @field:Size(max = Organization.NAME_MAX_LENGTH) val name: String,
    val parentId: UUID? = null,
    @field:Size(max = Organization.LOGO_URL_MAX_LENGTH)
    @field:Pattern(regexp = Organization.LOGO_URL_PATTERN)
    val logoUrl: String? = null,
    @field:Pattern(regexp = Organization.BRAND_COLOR_PATTERN) val brandColor: String? = null,
    @field:Pattern(regexp = Organization.INITIAL_PATTERN) val initial: String? = null,
    val logoUploadId: UUID? = null,
    val kind: Optional<String>? = null,
    val school: Optional<SchoolBody>? = null,
    val homepageDomain: Optional<String>? = null,
    val address: Optional<AddressBody>? = null,
    val coordinates: Optional<CoordinatesBody>? = null,
    val identifiers: Optional<List<IdentifierBody>>? = null,
    val designations: Optional<List<DesignationBody>>? = null,
    val autoLogoBlocked: Boolean? = null,
) {
    // 로고 주소와 업로드 id는 함께 보내지 않는다(400 "요청 값이 올바르지 않습니다: logoUrlOrUploadId")
    @get:AssertTrue
    val logoUrlOrUploadId: Boolean
        get() = logoUrl == null || logoUploadId == null

    fun toDraft() = OrganizationDraft(
        name = name,
        parentId = parentId,
        logoUrl = logoUrl,
        brandColor = brandColor,
        initial = initial,
        logoUploadId = logoUploadId,
        kind = kind?.map { enumOf<OrganizationKind>(it, "kind") },
        school = school?.flatMap { Optional.ofNullable(it.toSchool()) },
        homepageDomain = homepageDomain,
        address = address?.flatMap { Optional.ofNullable(Address.of(it.road, it.lot)) },
        coordinates = coordinates?.map { Coordinates(it.latitude, it.longitude) },
        identifiers = identifiers?.orElse(emptyList())?.map { it.requireElement("identifiers").toIdentifier() },
        designations = designations?.orElse(emptyList())?.map { it.requireElement("designations").toDesignation() },
        autoLogoBlocked = autoLogoBlocked,
    )
}

// 학교 세부(#176): kind는 SchoolKind, establishment는 NATIONAL · PUBLIC · PRIVATE, unit은 INSTITUTION · COLLEGE · GRADUATE_SCHOOL ·
// DEPARTMENT 이름. 칸마다 비워도 되고 모두 비우면 학교 세부 없음(null). 본체가 아닌 단위에는 kind · establishment · hasMedicalSchool을 두지 않는다
data class SchoolBody(
    val kind: String? = null,
    val establishment: String? = null,
    val hasMedicalSchool: Boolean? = null,
    val unit: String? = null,
) {
    fun toSchool() = SchoolDetails.of(
        kind?.let { enumOf<SchoolKind>(it, "school") },
        establishment?.let { enumOf<Establishment>(it, "school") },
        hasMedicalSchool,
        unit?.let { enumOf<SchoolUnit>(it, "school") },
    )

    companion object {
        fun from(school: SchoolDetails) =
            SchoolBody(school.kind?.name, school.establishment?.name, school.hasMedicalSchool, school.unit?.name)
    }
}

// 주소(#176): 도로명 · 지번(각 200자까지, Address가 본다). 둘 다 비우면 주소 없음
data class AddressBody(val road: String? = null, val lot: String? = null) {
    companion object {
        fun from(address: Address) = AddressBody(address.road, address.lot)
    }
}

// WGS84 위도 · 경도(#176)
data class CoordinatesBody(val latitude: Double, val longitude: Double) {
    companion object {
        fun from(coordinates: Coordinates) = CoordinatesBody(coordinates.latitude, coordinates.longitude)
    }
}

// 식별 번호(#176): source는 OrganizationIdentifierSource 이름, value는 출처 형식(번호는 하이픈을 지운다)
data class IdentifierBody(val source: String, val value: String) {
    fun toIdentifier() = OrganizationIdentifier.of(enumOf<OrganizationIdentifierSource>(source, "identifiers"), value)

    companion object {
        fun from(identifier: OrganizationIdentifier) = IdentifierBody(identifier.source.name, identifier.value)
    }
}

// 연도별 표시(#176): kind는 OrganizationDesignationKind 이름, year는 기준 연도, sourceUrl은 확인할 공식 페이지(https, 선택)
data class DesignationBody(val kind: String, val year: Int, val sourceUrl: String? = null) {
    fun toDesignation() =
        OrganizationDesignation(enumOf<OrganizationDesignationKind>(kind, "designations"), year, sourceUrl)

    companion object {
        fun from(designation: OrganizationDesignation) =
            DesignationBody(designation.kind.name, designation.year, designation.sourceUrl)
    }
}

// JSON 목록의 null 원소(Kotlin 모듈은 목록 원소의 null을 검사하지 않는다)는 400
private fun <T> T?.requireElement(field: String): T = this ?: throw InvalidInputException("요청 값이 올바르지 않습니다: $field")

private inline fun <reified E : Enum<E>> enumOf(name: String, field: String): E =
    enumValues<E>().firstOrNull { it.name == name } ?: throw InvalidInputException("요청 값이 올바르지 않습니다: $field")

// 확인하기 본문(PATCH /v1/organizations/{id}, #139). 확인을 되돌리지 않으므로 true만 받는다(false는 400, 빠짐은 읽을 수 없는 본문 400)
data class OrganizationVerifyRequest(val verified: Boolean)
