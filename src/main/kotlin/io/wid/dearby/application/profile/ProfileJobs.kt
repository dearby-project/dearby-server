package io.wid.dearby.application.profile

import io.wid.dearby.application.organization.OrganizationDetail
import io.wid.dearby.domain.job.JobCategoryId
import io.wid.dearby.domain.job.JobCategoryPath
import io.wid.dearby.domain.organization.OrganizationId
import io.wid.dearby.domain.profile.EmploymentStatus
import io.wid.dearby.domain.profile.Profile
import io.wid.dearby.domain.profile.PublicProfile
import io.wid.dearby.domain.rank.RankCategoryId
import io.wid.dearby.domain.rank.RankCategoryPath
import java.util.Optional

// 만들기·고치기에서 보낸 직업 칸(#139). null인 칸은 보내지 않은 것이라 그대로 둔다. employmentStatus는 빈 Optional이면 비운다.
// currentJobs·desiredJobIds는 주면 통째로 바꾼다(빈 목록이면 모두 지운다). ProfileService가 조직·직무 분류를 찾아 ProfileEdit로 바꾼다
data class ProfileJobInput(
    val employmentStatus: Optional<EmploymentStatus>? = null,
    val currentJobs: List<CurrentJobInput>? = null,
    val desiredJobIds: List<JobCategoryId>? = null,
)

// 현직업 하나: 조직은 id(목록에서 고름)나 이름(목록에 없어 새로 넣음) 가운데 하나, 직무 분류 · 직급 분류(#227)는 비울 수 있다
data class CurrentJobInput(
    val organizationId: OrganizationId?,
    val organizationName: String?,
    val jobCategoryId: JobCategoryId?,
    val rankCategoryId: RankCategoryId?,
)

// 현직업을 그릴 값: 조직(상위 조직 사슬·확인 여부 포함)과 고른 직무 분류 · 직급 분류(조상 사슬 포함, 없으면 null)
data class CurrentJobView(val organization: OrganizationDetail, val job: JobCategoryPath?, val rank: RankCategoryPath?)

// 프로필 응답이 한 번에 그릴 직업: 현직업과 희망 직무(고른 순서)
data class ProfileJobsView(val currentJobs: List<CurrentJobView>, val desiredJobs: List<JobCategoryPath>)

data class ProfileView(val profile: Profile, val jobs: ProfileJobsView)

data class PublicProfileView(val profile: PublicProfile, val jobs: ProfileJobsView)
