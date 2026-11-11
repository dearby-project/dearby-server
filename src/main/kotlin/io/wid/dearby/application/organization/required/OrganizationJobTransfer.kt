package io.wid.dearby.application.organization.required

import io.wid.dearby.domain.organization.OrganizationId

// 미확인 조직 합치기(#139, OrganizationService.merge)에서 원본 조직의 조직별 직업과 그것을 고른 현직업을 대상 조직으로 옮기는 포트.
// 조직별 직업은 프로필이 현직업을 저장할 때 생기므로 profile의 저장소가 구현한다(organization은 profile을 모른다,
// activity의 RecordedOptions와 같은 방식). 조직과 같은 트랜잭션에서 부른다
interface OrganizationJobTransfer {

    // source의 짝을 target으로 옮긴다. target에 같은 직무(직무 없음끼리 포함)의 짝이 있으면 현직업을 그 짝으로 다시 가리키고
    // (한 사람이 둘 다 골랐으면 source 쪽 현직업을 지운다) source의 짝은 지운다. 끝나면 source를 가리키는 행이 남지 않는다
    fun transfer(sourceId: OrganizationId, targetId: OrganizationId)
}
