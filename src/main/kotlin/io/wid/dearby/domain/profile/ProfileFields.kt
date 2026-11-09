package io.wid.dearby.domain.profile

import io.wid.dearby.domain.InvalidInputException
import java.net.URI

// 사용자가 고치는 프로필 항목(핸들 빼고, docs/api/profile.md "항목"). 만들 때와 고칠 때 같은 규칙으로 다듬고 확인한다(normalized).
// 시안에 숫자가 없는 길이는 화면 배치(㉗-a)로 정했다: 이름·직업은 한 줄, 소개는 최대 3줄. DB 컬럼 길이와 같아야 한다.
// 링크(links)의 개수·길이도 시안에 숫자가 없어 정한 기본값이다(2026-11-09).
// jobPublic·bioPublic은 교환 전 프로필에 직업·소개를 보일지다(#33, 소셜 링크·링크는 항목마다 isPublic)
data class ProfileFields(
    val name: String,
    val job: String?,
    val jobPublic: Boolean,
    val bio: String?,
    val bioPublic: Boolean,
    val socialLinks: List<SocialLink>,
    val links: List<ProfileLink>,
) {

    /**
     * 앞뒤 공백을 지우고 비운 선택 항목은 null로 바꾼 뒤 길이·줄·주소 규칙을 확인한다. 소셜 링크는 종류 순서로, 링크는 넣은 순서로 둔다.
     * 소셜 링크는 사용자 이름을 입력하는 종류만 여기 둔다. 연결 종류(GitHub)는 연결 경로로 넣고 Profile.connectedSocialLinks에 따로 있다.
     * 값이 없는 직업·소개는 공개 여부도 끈다: 비운 뒤 다시 넣으면 새로 넣은 항목이라 비공개로 시작한다(#33).
     * @throws InvalidInputException 이름이 비었거나 규칙에 맞지 않는 항목이 있을 때, 같은 종류의 소셜 링크가 둘 이상일 때,
     *   연결 종류의 소셜 링크를 넣었을 때, 링크가 5개를 넘거나 같은 주소가 두 번 있을 때
     */
    @Throws(InvalidInputException::class)
    fun normalized(): ProfileFields {
        if (socialLinks.distinctBy { it.type }.size != socialLinks.size) {
            throw InvalidInputException("소셜 링크는 종류마다 하나만 넣을 수 있습니다")
        }
        val job = text(job, "직업", JOB_MAX)
        val bio = text(bio?.replace("\r\n", "\n"), "소개", BIO_MAX, multiline = true)
        if (bio != null && bio.lines().size > BIO_MAX_LINES) {
            throw InvalidInputException("소개는 ${BIO_MAX_LINES}줄까지 쓸 수 있습니다")
        }
        return ProfileFields(
            name = text(name, "이름", NAME_MAX) ?: throw InvalidInputException("이름을 입력해 주세요"),
            job = job,
            jobPublic = jobPublic && job != null,
            bio = bio,
            bioPublic = bioPublic && bio != null,
            socialLinks = socialLinks.map(::normalizedSocialLink).sortedBy { it.type },
            links = normalizedLinks(links),
        )
    }

    companion object {
        const val NAME_MAX = 30
        const val JOB_MAX = 40
        const val BIO_MAX = 150
        const val BIO_MAX_LINES = 3
        const val LINK_MAX = 500
        const val LINKS_MAX = 5
        const val LINK_TITLE_MAX = 30
    }
}

private val WEB_SCHEMES = setOf("http", "https")

// 앞뒤 공백을 지우고 비면 null. 글자 수는 유니코드 문자(code point) 단위로 DB varchar와 같다.
// 줄바꿈은 여러 줄 항목(소개)만 받고 다른 제어 문자는 받지 않는다
private fun text(value: String?, label: String, max: Int, multiline: Boolean = false): String? {
    val text = value?.trim()?.ifEmpty { null } ?: return null
    if (text.codePointCount(0, text.length) > max) throw InvalidInputException("$label 길이는 ${max}자까지입니다")
    if (text.any { it.isISOControl() && !(multiline && it == '\n') }) {
        throw InvalidInputException("${label}에 쓸 수 없는 문자가 있습니다")
    }
    return text
}

// 스킴(http·https)과 호스트가 있는 절대 주소만 받는다. 스킴을 붙여 주지 않는다. 비면 null. label은 '링크'로 끝난다
private fun link(value: String?, label: String): String? {
    val link = text(value, label, ProfileFields.LINK_MAX) ?: return null
    val uri = runCatching { URI(link) }.getOrNull()
    if (uri == null || uri.scheme?.lowercase() !in WEB_SCHEMES || uri.host.isNullOrEmpty()) {
        throw InvalidInputException("${label}는 http나 https로 시작하는 주소여야 합니다")
    }
    return link
}

// 사용자 이름을 입력하는 종류만 받는다. 앞뒤 공백과 앞의 @를 떼고 그 서비스의 사용자 이름 형식을 확인한다(SocialLinkType)
private fun normalizedSocialLink(socialLink: SocialLink): SocialLink {
    val type = socialLink.type
    if (type.connected) throw InvalidInputException("${type.label} 계정은 연결해서 넣습니다")
    val username = socialLink.username.trim().removePrefix("@")
    if (username.isEmpty()) throw InvalidInputException("${type.label} 사용자 이름을 입력해 주세요")
    if (!type.matches(username)) throw InvalidInputException("${type.label} 사용자 이름이 올바르지 않습니다")
    return SocialLink(type, username, socialLink.isPublic)
}

// 링크: 넣은 순서를 지키고 5개까지, 주소는 http·https 절대 주소, 이름은 선택이고 한 줄. 같은 주소는 한 번만 넣는다
private fun normalizedLinks(links: List<ProfileLink>): List<ProfileLink> {
    if (links.size > ProfileFields.LINKS_MAX) {
        throw InvalidInputException("링크는 ${ProfileFields.LINKS_MAX}개까지 넣을 수 있습니다")
    }
    val normalized = links.map {
        ProfileLink(
            url = link(it.url, "링크") ?: throw InvalidInputException("링크 주소를 입력해 주세요"),
            title = text(it.title, "링크 이름", ProfileFields.LINK_TITLE_MAX),
            isPublic = it.isPublic,
        )
    }
    if (normalized.distinctBy { it.url }.size != normalized.size) throw InvalidInputException("같은 링크가 두 번 들어 있습니다")
    return normalized
}
