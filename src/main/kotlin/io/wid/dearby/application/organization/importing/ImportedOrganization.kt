package io.wid.dearby.application.organization.importing

import io.wid.dearby.domain.organization.Coordinates
import io.wid.dearby.domain.organization.Establishment
import io.wid.dearby.domain.organization.OrganizationDesignation
import io.wid.dearby.domain.organization.OrganizationIdentifier
import io.wid.dearby.domain.organization.OrganizationKind
import io.wid.dearby.domain.organization.SchoolKind
import io.wid.dearby.domain.organization.SchoolUnit

// 출처 한 행을 조직 하나로 옮긴 것(#176, docs/api/organization.md "가져오기"). 출처 읽기(adaptor/importing)가 만들고
// OrganizationImportService가 저장한다. identifiers의 어느 하나라도 이미 있는 조직이면 그 조직을 고치고 없으면 만든다.
// null인 칸은 그 출처가 모르는 칸이라 건드리지 않는다(가져오기는 값을 비우지 않는다. 단위가 본체가 아니게 되면 본체에만 두는 칸은 버린다,
// ImportFields.attributesOf). parent는 상위 조직의 식별 번호다.
// createOnly면 이름 · 칸은 새로 만들 때만 쓰고 이미 있는 조직은 식별 번호 · 상위 조직 · 표시만 더한다(다른 출처가 맡은 조직에 붙일 때,
// 예: 공정위 소속회사가 DART 회사를 찾으면 이름 · 주소는 DART 것을 둔다. 두 출처가 번갈아 덮지 않게 한다).
// parentRequired면 상위 조직이 아직 없을 때 만들지 않는다(학과 · 단과대학이 학교 없이 최상위 조직으로 떠 공개 목록에 나오지 않게). 상위는 앞 행에서 만들어도 된다
data class ImportedOrganization(
    val identifiers: List<OrganizationIdentifier>,
    val name: String,
    val kind: OrganizationKind? = null,
    val schoolKind: SchoolKind? = null,
    val establishment: Establishment? = null,
    val hasMedicalSchool: Boolean? = null,
    val schoolUnit: SchoolUnit? = null,
    val homepageDomain: String? = null,
    val roadAddress: String? = null,
    val lotAddress: String? = null,
    val coordinates: Coordinates? = null,
    val parent: OrganizationIdentifier? = null,
    val designations: List<OrganizationDesignation> = emptyList(),
    val createOnly: Boolean = false,
    val parentRequired: Boolean = false,
) {
    init {
        require(identifiers.isNotEmpty()) { "Imported organization without identifiers: $name" }
        require(!parentRequired || parent != null) { "Imported organization requires a parent: $name" }
    }
}

// 가져오기가 지난번에 쓴 값(organizations.import_snapshot): 칸 이름(ImportFields) → 글자. 다음 가져오기는 지금 값이 이 값과 같을 때만 새 값으로 바꾼다
typealias ImportSnapshot = Map<String, String>

// 한 번 돌린 결과(로그와 PR 확인용). keptEdited는 사람이 고친 값이라 바꾸지 않은 칸의 수, parentsMissing은 상위 조직을 찾지 못한 수
// (parentRequired라 만들지 않은 행 포함), parentsSkipped는 순환 · 미확인 상위라 잇지 않은 수다
data class ImportResult(
    var created: Int = 0,
    var updated: Int = 0,
    var unchanged: Int = 0,
    var skipped: Int = 0,
    var keptEdited: Int = 0,
    var identifierConflicts: Int = 0,
    var parentsLinked: Int = 0,
    var parentsMissing: Int = 0,
    var parentsSkipped: Int = 0,
)
