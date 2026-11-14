package io.wid.dearby.application.legacyimport.required

import io.wid.dearby.application.legacyimport.OrganizationCandidate
import io.wid.dearby.domain.activity.ActivityId
import io.wid.dearby.domain.organization.OrganizationId
import io.wid.dearby.domain.program.ProgramId

// 옛 Dearby 가져오기(#238)만 쓰는 읽기. 구현은 adaptor/persistence
interface LegacyImportStore {

    // 확인된 조직 전부(맞출 후보). 학교 안 단위(단과대학 · 학과)는 뺀다: 같은 이름이 학교마다 있다. 이름 맞추기와 상위 사슬 보기는 받은 쪽이 한다
    fun findVerifiedOrganizations(): List<OrganizationCandidate>

    // 그 조직에 딸린 같은 이름(대소문자 무시)의 프로그램
    fun findProgramId(organizationId: OrganizationId, name: String): ProgramId?

    // 그 프로그램에 딸린 같은 이름(대소문자 무시)의 활동
    fun findActivityId(programId: ProgramId, name: String): ActivityId?

    // 합치며 지울 활동(#240)을 잠그고(for update) 그 활동을 가리키는 사용자 기록을 센다: 표 이름과 행 수(있는 것만).
    // 참가 기록, 역할과 역할 부여, 알림을 본다
    fun lockAndCountUserRecords(id: ActivityId): Map<String, Int>
}
