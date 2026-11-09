package io.wid.dearby.application.profile.required

import io.wid.dearby.domain.AuthenticationFailedException
import io.wid.dearby.domain.ConflictException
import io.wid.dearby.domain.NotFoundException
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.profile.Profile
import io.wid.dearby.domain.profile.ProfileFields
import io.wid.dearby.domain.profile.SocialLink
import io.wid.dearby.domain.profile.SocialLinkType

// 프로필(profiles)과 소셜 링크(profile_social_links)·링크(profile_links) 저장소. 구현은 adaptor/persistence
interface ProfileRepository {

    fun find(userId: UserId): Profile?

    // 지금 그 핸들을 쓰는 프로필. 핸들은 소문자로 바꾼 값을 넘긴다
    fun findByHandle(handle: String): Profile?

    // 트랜잭션 안에서 프로필 행을 잠그고(select for update) 지금 핸들을 돌려준다. 프로필이 없으면 null
    fun lockHandle(userId: UserId): String?

    /**
     * 프로필과 소셜 링크·링크를 만든다. 만든 시각·고친 시각은 profile.createdAt.
     * @throws ConflictException 이미 프로필이 있을 때(PROFILE_ALREADY_EXISTS), 다른 사람이 그 핸들을 쓰고 있을 때(HANDLE_TAKEN)
     * @throws AuthenticationFailedException 계정이 지워졌을 때(사용자 FK 위반)
     */
    @Throws(ConflictException::class, AuthenticationFailedException::class)
    fun create(profile: Profile)

    // 핸들 밖의 항목을 통째로 바꾼다(입력 종류의 소셜 링크와 링크는 지우고 다시 넣는다, 연결 종류는 그대로). 프로필이 없으면 false
    fun updateFields(userId: UserId, fields: ProfileFields): Boolean

    /**
     * 핸들을 바꾼다.
     * @throws ConflictException 다른 사람이 지금 그 핸들을 쓰고 있을 때(HANDLE_TAKEN)
     */
    @Throws(ConflictException::class)
    fun updateHandle(userId: UserId, handle: String)

    /**
     * 연결 종류의 소셜 링크를 넣는다(공개 여부는 socialLink.isPublic). 그 종류가 이미 있으면 같은 계정(externalId)일 때만
     * 사용자 이름을 새로 받고 공개 여부는 그대로 둔다.
     * @return 저장한 소셜 링크. 다른 계정이 이미 연결돼 있으면 null(그대로 둔다)
     * @throws NotFoundException 프로필이 없을 때(PROFILE_NOT_FOUND)
     */
    @Throws(NotFoundException::class)
    fun connectSocialLink(userId: UserId, socialLink: SocialLink, externalId: String): SocialLink?

    // 그 종류의 소셜 링크를 교환 전 프로필에 보일지 바꾼다. 바꾼 소셜 링크, 없으면 null
    fun updateSocialLinkVisibility(userId: UserId, type: SocialLinkType, isPublic: Boolean): SocialLink?

    // 그 종류의 소셜 링크를 지운다. 없었으면 false
    fun deleteSocialLink(userId: UserId, type: SocialLinkType): Boolean
}
