package io.wid.dearby.application.organization.importing

import io.wid.dearby.domain.organization.Address
import io.wid.dearby.domain.organization.Coordinates
import io.wid.dearby.domain.organization.Establishment
import io.wid.dearby.domain.organization.Organization
import io.wid.dearby.domain.organization.OrganizationAttributes
import io.wid.dearby.domain.organization.OrganizationKind
import io.wid.dearby.domain.organization.SchoolDetails
import io.wid.dearby.domain.organization.SchoolKind
import io.wid.dearby.domain.organization.SchoolUnit

// 가져오기가 맡는 칸의 표(#176). 조직 · 출처 행을 칸 이름 → 글자로 바꿔 같은 규칙으로 고른다:
// 행에 값이 있고 지금 값이 지난번 가져온 값과 같으면 새 값, 아니면 지금 값(사람이 고친 값). 좌표는 위도 · 경도를 한 칸으로 다룬다.
// 상위 조직(PARENT_ID)은 스냅샷에만 두고 잇기는 OrganizationImportService.linkParent가 한다. 조직의 칸을 더하면 여기에도 더한다
object ImportFields {

    const val NAME = "name"
    const val PARENT_ID = "parentId"
    private const val KIND = "kind"
    private const val SCHOOL_KIND = "schoolKind"
    private const val ESTABLISHMENT = "establishment"
    private const val HAS_MEDICAL_SCHOOL = "hasMedicalSchool"
    private const val SCHOOL_UNIT = "schoolUnit"
    private const val HOMEPAGE_DOMAIN = "homepageDomain"
    private const val ROAD_ADDRESS = "roadAddress"
    private const val LOT_ADDRESS = "lotAddress"
    private const val COORDINATES = "coordinates"

    private val FIELDS = listOf(
        NAME, KIND, SCHOOL_KIND, ESTABLISHMENT, HAS_MEDICAL_SCHOOL, SCHOOL_UNIT,
        HOMEPAGE_DOMAIN, ROAD_ADDRESS, LOT_ADDRESS, COORDINATES,
    )
    private val WHITESPACE = Regex("\\s+")

    fun values(organization: Organization): Map<String, String?> = with(organization.attributes) {
        mapOf(
            NAME to organization.name,
            KIND to kind?.name,
            SCHOOL_KIND to school?.kind?.name,
            ESTABLISHMENT to school?.establishment?.name,
            HAS_MEDICAL_SCHOOL to school?.hasMedicalSchool?.toString(),
            SCHOOL_UNIT to school?.unit?.name,
            HOMEPAGE_DOMAIN to homepageDomain,
            ROAD_ADDRESS to address?.road,
            LOT_ADDRESS to address?.lot,
            COORDINATES to coordinates?.let { "${it.latitude},${it.longitude}" },
        )
    }

    // 행의 값을 저장 모양으로: 겹친 공백을 하나로, 주소는 칸 길이를 넘으면 버린다(행 전체를 버리지 않는다)
    fun incoming(row: ImportedOrganization): Map<String, String?> = mapOf(
        NAME to oneLine(row.name),
        KIND to row.kind?.name,
        SCHOOL_KIND to row.schoolKind?.name,
        ESTABLISHMENT to row.establishment?.name,
        HAS_MEDICAL_SCHOOL to row.hasMedicalSchool?.toString(),
        SCHOOL_UNIT to row.schoolUnit?.name,
        HOMEPAGE_DOMAIN to row.homepageDomain,
        ROAD_ADDRESS to row.roadAddress?.let(::address),
        LOT_ADDRESS to row.lotAddress?.let(::address),
        COORDINATES to row.coordinates?.let { "${it.latitude},${it.longitude}" },
    )

    fun merge(now: Map<String, String?>, before: ImportSnapshot, incoming: Map<String, String?>): Map<String, String?> =
        FIELDS.associateWith { field ->
            val value = incoming[field]
            if (value != null && now[field] == before[field]) value else now[field]
        }

    // 행에 값이 있는데 사람이 고쳐 두어(지금 값이 지난번 값과 새 값 모두와 다르다) 바꾸지 않은 칸 수
    fun keptCount(now: Map<String, String?>, before: ImportSnapshot, incoming: Map<String, String?>): Int =
        FIELDS.count { incoming[it] != null && now[it] != before[it] && now[it] != incoming[it] }

    // 새 스냅샷: 이번에 쓴 칸과 사람이 새 값과 똑같이 고쳐 둔 칸은 쓴 값, 사람이 다르게 고쳐 둔 칸은 지난번 값 그대로.
    // 행에 값이 없는 칸은 사람이 비워 둔 것(지금 null)을 "새 값과 같다"고 보지 않는다(#210: 그러면 지난번 값이 스냅샷에서 빠져 다음 가져오기가 덮었다)
    fun nextSnapshot(
        now: Map<String, String?>,
        before: ImportSnapshot,
        incoming: Map<String, String?>,
        written: Map<String, String?>,
    ): ImportSnapshot {
        val fields = FIELDS.associateWith { field ->
            val sameAsIncoming = incoming[field] != null && now[field] == incoming[field]
            if (now[field] == before[field] || sameAsIncoming) written[field] else before[field]
        }
        return (fields + (PARENT_ID to before[PARENT_ID])).filterValues { it != null }.mapValues { it.value!! }
    }

    fun snapshot(values: Map<String, String?>): ImportSnapshot = values.filterValues {
        it != null
    }.mapValues { it.value!! }

    // 학교 세부는 종류가 학교일 때만 둔다(사람이 종류를 바꿨으면 가져온 학교 세부는 버린다). 단위가 본체가 아니면 본체에만 두는
    // 세부 종류 · 설립 구분 · 의학 계열을 버린다(#210: 본체로 들어왔던 대학원 행을 대학교 아래 단위로 옮길 때. 가져오기가 값을 비우는 유일한 경우다)
    fun attributesOf(values: Map<String, String?>): OrganizationAttributes {
        val kind = values[KIND]?.let(OrganizationKind::valueOf)
        val unit = values[SCHOOL_UNIT]?.let(SchoolUnit::valueOf)
        val institution = unit == null || unit == SchoolUnit.INSTITUTION
        val coordinates = values[COORDINATES]?.split(',')?.let { (latitude, longitude) ->
            Coordinates(latitude.toDouble(), longitude.toDouble())
        }
        return OrganizationAttributes(
            kind = kind,
            school = SchoolDetails.of(
                values[SCHOOL_KIND]?.takeIf { institution }?.let(SchoolKind::valueOf),
                values[ESTABLISHMENT]?.takeIf { institution }?.let(Establishment::valueOf),
                values[HAS_MEDICAL_SCHOOL]?.takeIf { institution }?.toBooleanStrict(),
                unit,
            ).takeIf { kind == OrganizationKind.SCHOOL },
            homepageDomain = values[HOMEPAGE_DOMAIN],
            address = Address.of(values[ROAD_ADDRESS], values[LOT_ADDRESS]),
            coordinates = coordinates,
        )
    }

    private fun oneLine(text: String) = text.replace(WHITESPACE, " ").trim()

    private fun address(text: String) = oneLine(text).takeIf { it.length <= Address.MAX_LENGTH }
}
