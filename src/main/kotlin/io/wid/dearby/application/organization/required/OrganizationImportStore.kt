package io.wid.dearby.application.organization.required

import io.wid.dearby.application.organization.importing.ImportSnapshot
import io.wid.dearby.domain.organization.OrganizationDesignation
import io.wid.dearby.domain.organization.OrganizationId
import io.wid.dearby.domain.organization.OrganizationIdentifier
import io.wid.dearby.domain.organization.OrganizationIdentifierSource

// 조직 가져오기(#176)만 쓰는 저장. 구현은 adaptor/persistence
interface OrganizationImportStore {

    // identifiers 가운데 앞에서부터 처음 맞는 식별 번호를 가진 조직
    fun findIdByIdentifiers(identifiers: List<OrganizationIdentifier>): OrganizationId?

    fun findSnapshot(id: OrganizationId): ImportSnapshot?

    fun saveSnapshot(id: OrganizationId, snapshot: ImportSnapshot)

    // 비어 있으면 넣고 true. 그 조직에 같은 출처의 다른 값이 있거나 다른 조직이 같은 값을 가지면 넣지 않고 false
    fun addIdentifierIfFree(id: OrganizationId, identifier: OrganizationIdentifier): Boolean

    // 조직 × 종류 × 연도가 있으면 출처 주소만 바꾸고 없으면 넣는다
    fun upsertDesignation(id: OrganizationId, designation: OrganizationDesignation)

    // 그 출처의 식별 번호 값 전부(정부기관 가져오기가 NEIS 학교코드와 견준다, #216)
    fun findIdentifierValues(source: OrganizationIdentifierSource): Set<String>

    // 가져온 확인된 학교 본체(단위가 본체이거나 모름)의 이름
    fun findSchoolNames(): Set<String>

    // 하위 조직 id(미확인 포함)
    fun findChildIds(id: OrganizationId): List<OrganizationId>

    // 지우기 전에 볼 참조 수(0인 것은 빼고 programs · currentJobs · roles · roleAssignments). 하위 조직은 findChildIds로 따로 본다
    fun countReferences(id: OrganizationId): Map<String, Int>
}
