package io.wid.dearby.domain.profile

import io.wid.dearby.domain.job.JobCategoryId
import io.wid.dearby.domain.organization.OrganizationId

// 프로필의 직업(#139, docs/api/profile.md "직업"): 지금 상태, 현직업, 희망 직무. 자유 글 직업(job)을 대신한다.
// 공개 여부는 셋을 묶어 jobPublic 하나로 정한다

// 지금 상태. 비워 둘 수 있다. 늘릴 때는 profiles_employment_status_check와 함께 바꾼다
enum class EmploymentStatus {
    EMPLOYED, // 재직
    STUDENT, // 학생
    UNEMPLOYED, // 무직(현직업이 없어야 한다)
    FREELANCE, // 프리랜서
}

// 현직업 하나: 조직 › 조직별 직업 › 현직업. 조직과 직무 분류(어느 깊이든 하나)의 짝이고 학생처럼 직무가 없는 소속은 jobCategoryId가 null.
// 조직별 직업(organization_jobs) 행은 저장소가 저장할 때 없으면 만든다
data class CurrentJob(val organizationId: OrganizationId, val jobCategoryId: JobCategoryId?)

// 희망 직무로 고른 분류와 그 조상들(application이 직무 분류에서 찾아 넘긴다). Profile.edit가 조상과 자손을 함께 고른 것을 정리할 때만 쓴다
data class DesiredJobChoice(val jobCategoryId: JobCategoryId, val ancestorIds: Set<JobCategoryId>)

// 희망 직무 정리: 같은 분류는 처음 것만, 다른 고른 분류의 조상인 것은 뺀다(자손이 조상을 품으므로 가장 깊은 것만 남긴다). 고른 순서는 지킨다
internal fun deepestOnly(choices: List<DesiredJobChoice>): List<JobCategoryId> {
    val distinct = choices.distinctBy { it.jobCategoryId }
    val ancestorsOfChosen = distinct.flatMapTo(HashSet()) { it.ancestorIds }
    return distinct.map { it.jobCategoryId }.filter { it !in ancestorsOfChosen }
}
