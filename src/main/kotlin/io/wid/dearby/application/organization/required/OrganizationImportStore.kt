package io.wid.dearby.application.organization.required

import io.wid.dearby.application.organization.importing.ImportSnapshot
import io.wid.dearby.domain.organization.OrganizationDesignation
import io.wid.dearby.domain.organization.OrganizationId
import io.wid.dearby.domain.organization.OrganizationIdentifier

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
}
