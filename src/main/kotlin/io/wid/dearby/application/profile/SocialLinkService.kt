package io.wid.dearby.application.profile

import io.wid.dearby.application.profile.required.GitHubAccountVerifier
import io.wid.dearby.application.profile.required.GitHubAuthorization
import io.wid.dearby.application.profile.required.ProfileRepository
import io.wid.dearby.domain.AuthenticationFailedException
import io.wid.dearby.domain.ConflictException
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.NotFoundException
import io.wid.dearby.domain.ServiceUnavailableException
import io.wid.dearby.domain.UpstreamFailedException
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.profile.SocialLink
import io.wid.dearby.domain.profile.SocialLinkType
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

// 연결 종류의 소셜 링크(docs/api/profile.md "GitHub 연결"): 그 서비스 계정을 확인해 프로필에 넣고 끊는다.
// 사용자 이름을 입력하는 종류는 프로필 고치기(ProfileService.patch)가 다룬다. 저장은 한 문장씩이라 연결에는 트랜잭션을 걸지 않는다
@Service
class SocialLinkService(
    private val gitHubAccountVerifier: GitHubAccountVerifier,
    private val profileRepository: ProfileRepository,
) {

    /**
     * GitHub 계정을 연결한다: 인가 code를 GitHub 계정으로 바꾸고(네트워크 호출) 사용자 이름(login)과 GitHub 사용자 id를 저장한다.
     * 새로 연결한 항목은 비공개로 시작한다(#33). 같은 GitHub 계정을 다시 연결하면 사용자 이름만 새로 받고 공개 여부는 그대로 둔다
     * (GitHub에서 이름을 바꿨을 때 다시 연결한다).
     * @throws ConflictException 다른 GitHub 계정이 이미 연결돼 있을 때(SOCIAL_LINK_ALREADY_CONNECTED)
     * @throws NotFoundException 프로필이 없을 때(PROFILE_NOT_FOUND)
     * @throws ServiceUnavailableException GitHub 연결 설정이 비어 꺼져 있을 때(PROVIDER_DISABLED)
     * @throws InvalidInputException 허용하지 않은 redirectUri일 때
     * @throws AuthenticationFailedException 인가 code가 틀렸거나 만료됐을 때, codeVerifier·redirectUri가 인가 요청과 다를 때
     * @throws UpstreamFailedException GitHub가 응답하지 않거나 예상하지 못한 오류를 냈을 때
     */
    @Throws(
        ConflictException::class,
        NotFoundException::class,
        ServiceUnavailableException::class,
        InvalidInputException::class,
        AuthenticationFailedException::class,
        UpstreamFailedException::class,
    )
    fun connectGitHub(userId: UserId, gitHubAuthorization: GitHubAuthorization): SocialLink {
        val gitHubAccount = gitHubAccountVerifier.verify(gitHubAuthorization)
        return profileRepository.connectSocialLink(
            userId,
            SocialLink(SocialLinkType.GITHUB, gitHubAccount.login, isPublic = false),
            gitHubAccount.id,
        ) ?: throw ProfileErrors.socialLinkAlreadyConnected(SocialLinkType.GITHUB, userId)
    }

    /**
     * 연결 종류의 소셜 링크를 교환 전 프로필에 보일지 바꾼다(#33). 입력 종류는 프로필 고치기의 socialLinks로 바꾼다.
     * @throws NotFoundException 연결돼 있지 않을 때
     */
    @Throws(NotFoundException::class)
    @Transactional
    fun changeVisibility(userId: UserId, type: SocialLinkType, isPublic: Boolean): SocialLink =
        profileRepository.updateSocialLinkVisibility(userId, type, isPublic)
            ?: throw ProfileErrors.socialLinkNotConnected(type, userId)

    /**
     * 연결 종류의 소셜 링크를 끊는다(지운다). 그 서비스 쪽의 앱 승인은 그대로 둔다.
     * @throws NotFoundException 연결돼 있지 않을 때
     */
    @Throws(NotFoundException::class)
    @Transactional
    fun disconnect(userId: UserId, type: SocialLinkType) {
        if (!profileRepository.deleteSocialLink(userId, type)) throw ProfileErrors.socialLinkNotConnected(type, userId)
    }
}
