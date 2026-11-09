package io.wid.dearby.domain.organization

import io.wid.dearby.domain.InvalidInputException

// 조직: 프로그램을 여는 주체(2026-11-09 사용자 결정). user·profile·project와 서로 참조하지 않는다. 주소는 id로만 가리킨다(#29).
// parentId는 상위 조직(없으면 최상위). 로고가 없으면 썸네일을 brandColor(#RRGGBB 대문자, 없으면 앱 기본색) 바탕에 initial로 그린다.
// 불변이고 바꾸기는 메서드가 새 조직으로 돌려준다(#35). 칸 규칙은 init이 보므로 copy로도 어길 수 없다
data class Organization(
    val id: OrganizationId,
    val name: String,
    val parentId: OrganizationId?,
    val logoUrl: String?,
    val brandColor: String?,
    val initial: String,
) {
    init {
        requireValid(name.isNotEmpty() && name == name.trim() && name.length <= NAME_MAX_LENGTH, "name")
        requireValid(logoUrl == null || (logoUrl.length <= LOGO_URL_MAX_LENGTH && LOGO_URL.matches(logoUrl)), "logoUrl")
        requireValid(brandColor == null || STORED_BRAND_COLOR.matches(brandColor), "brandColor")
        requireValid(INITIAL.matches(initial), "initial")
        requireValid(parentId != id, "parentId")
    }

    // 이름·로고·색·첫 글자를 바꾼 조직. 만들 때와 같은 규칙으로 정리한다. 상위 조직은 moveUnder로 바꾼다
    fun edit(name: String, logoUrl: String?, brandColor: String?, initial: String?): Organization =
        create(id, name, parentId, logoUrl, brandColor, initial)

    // parentId 조직 아래로 옮긴 조직(null이면 최상위). parentPath는 새 상위 조직부터 최상위까지의 id로, application이 계층을
    // 잠근 뒤 모아 넘긴다. 그 안에 이 조직이 있으면 자기 자신이나 하위 조직 아래로 옮기는 것이라 거절한다
    fun moveUnder(parentId: OrganizationId?, parentPath: Collection<OrganizationId>): Organization {
        if (id in parentPath) {
            throw InvalidInputException(
                "자기 자신이나 하위 조직은 상위 조직으로 고를 수 없습니다",
                "Organization cycle: $id under $parentId",
            )
        }
        return copy(parentId = parentId)
    }

    // 보여 줄 로고: 이 조직의 로고, 없으면 가장 가까운 상위 조직의 로고, 어디에도 없으면 null(시안 ⑥·⑦의 로고 계승, #29).
    // ancestors는 최상위부터 바로 위 상위 조직까지로 application이 모아 넘긴다. 단계 수는 세지 않는다
    fun displayLogoUrl(ancestors: List<Organization>): String? =
        logoUrl ?: ancestors.lastOrNull { it.logoUrl != null }?.logoUrl

    companion object {
        // 요청 DTO의 형식 검사도 이 값을 쓴다(인가보다 먼저 400)
        const val NAME_MAX_LENGTH = 100
        const val LOGO_URL_MAX_LENGTH = 500
        const val LOGO_URL_PATTERN = "^https://\\S+$"
        const val BRAND_COLOR_PATTERN = "^#[0-9A-Fa-f]{6}$"
        const val INITIAL_PATTERN = "^\\S$"

        private val LOGO_URL = Regex(LOGO_URL_PATTERN)
        private val STORED_BRAND_COLOR = Regex("^#[0-9A-F]{6}$")
        private val INITIAL = Regex(INITIAL_PATTERN)

        // 새 조직. 이름은 앞뒤 공백을 지우고 색은 대문자로 맞추며, initial을 비우면 이름의 첫 글자를 쓴다. id는 application이 정한다
        fun create(
            id: OrganizationId,
            name: String,
            parentId: OrganizationId?,
            logoUrl: String?,
            brandColor: String?,
            initial: String?,
        ): Organization {
            val trimmedName = name.trim()
            return Organization(
                id = id,
                name = trimmedName,
                parentId = parentId,
                logoUrl = logoUrl,
                brandColor = brandColor?.uppercase(),
                initial = initial ?: firstLetterOf(trimmedName),
            )
        }

        // 이름의 첫 글자(유니코드 문자 하나). 공백뿐이라 비워진 이름은 init이 name 오류로 막는다
        private fun firstLetterOf(name: String) =
            if (name.isEmpty()) "" else String(Character.toChars(name.codePointAt(0)))

        private fun requireValid(valid: Boolean, field: String) {
            if (!valid) throw InvalidInputException("요청 값이 올바르지 않습니다: $field")
        }
    }
}
