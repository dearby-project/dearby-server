package io.wid.dearby.application.profile

import io.wid.dearby.domain.profile.ProfileFields
import io.wid.dearby.domain.profile.ProfileLink
import io.wid.dearby.domain.profile.SocialLink

// 고치기(PATCH /v1/profiles/me)에서 보낸 칸. null인 칸은 보내지 않은 것이라 그대로 둔다.
// 선택 칸(job·bio)에 빈 문자열을 주면 비운다(ProfileFields.normalized가 null로 바꾼다).
// socialLinks·links는 주면 통째로 바꾼다(빈 목록이면 모두 지운다). 항목의 공개 여부도 보낸 대로 바뀐다
data class ProfilePatch(
    val handle: String? = null,
    val name: String? = null,
    val job: String? = null,
    val jobPublic: Boolean? = null,
    val bio: String? = null,
    val bioPublic: Boolean? = null,
    val socialLinks: List<SocialLink>? = null,
    val links: List<ProfileLink>? = null,
) {
    // 지금 항목에 보낸 칸을 합친다. 규칙 확인(normalized)은 합친 결과에 한다
    fun applyTo(fields: ProfileFields) = ProfileFields(
        name = name ?: fields.name,
        job = job ?: fields.job,
        jobPublic = jobPublic ?: fields.jobPublic,
        bio = bio ?: fields.bio,
        bioPublic = bioPublic ?: fields.bioPublic,
        socialLinks = socialLinks ?: fields.socialLinks,
        links = links ?: fields.links,
    )
}
