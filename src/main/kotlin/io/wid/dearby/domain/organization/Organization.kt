package io.wid.dearby.domain.organization

import io.wid.dearby.domain.InvalidInputException
import java.text.Normalizer

// 조직: 프로그램을 여는 주체(2026-11-09 사용자 결정). user·profile·project와 서로 참조하지 않는다. 주소는 id로만 가리킨다(#29).
// parentId는 상위 조직(없으면 최상위). 로고가 없으면 썸네일을 brandColor(#RRGGBB 대문자, 없으면 앱 기본색) 바탕에 initial로 그린다.
// verified는 확인 여부다(#139): 운영자가 만든 조직은 확인됨이고, 사용자가 현직업을 고르며 이름으로 더한 조직은 운영자가 확인하기 전까지
// 미확인이다. 미확인 조직은 공개 조회에 나오지 않고 상위 조직이 될 수 없으며 프로그램을 붙일 수 없다. 확인은 되돌리지 않는다.
// attributes는 종류 · 학교 세부 · 홈페이지 도메인 · 주소 · 좌표다(#176, 모두 비어 있어도 된다). 식별 번호(OrganizationIdentifier)와
// 연도별 표시(OrganizationDesignation)는 목록이라 따로 읽고 쓴다(목록 · 위쪽 조직 읽기마다 붙이지 않는다).
// 불변이고 바꾸기는 메서드가 새 조직으로 돌려준다(#35). 칸 규칙은 init이 보므로 copy로도 어길 수 없다
data class Organization(
    val id: OrganizationId,
    val name: String,
    val parentId: OrganizationId?,
    val logoUrl: String?,
    val brandColor: String?,
    val initial: String,
    val verified: Boolean,
    val attributes: OrganizationAttributes = OrganizationAttributes.NONE,
    val autoLogo: AutoLogo = AutoLogo.NONE,
) {
    init {
        requireValid(name.isNotEmpty() && name == name.trim() && name.length <= NAME_MAX_LENGTH, "name")
        requireValid(logoUrl == null || (logoUrl.length <= LOGO_URL_MAX_LENGTH && LOGO_URL.matches(logoUrl)), "logoUrl")
        requireValid(brandColor == null || STORED_BRAND_COLOR.matches(brandColor), "brandColor")
        requireValid(INITIAL.matches(initial), "initial")
        requireValid(parentId != id, "parentId")
    }

    // 이름·로고·색·첫 글자를 바꾼 조직. 만들 때와 같은 규칙으로 정리한다. 상위 조직은 moveUnder로, 종류 · 주소 등은 describe로 바꾸고
    // 확인 여부는 그대로다
    fun edit(name: String, logoUrl: String?, brandColor: String?, initial: String?): Organization =
        create(id, name, parentId, logoUrl, brandColor, initial)
            .copy(verified = verified, attributes = attributes, autoLogo = autoLogo)

    // 종류 · 학교 세부 · 홈페이지 도메인 · 주소 · 좌표를 바꾼 조직(#176). 칸 규칙은 OrganizationAttributes가 본다
    fun describe(attributes: OrganizationAttributes): Organization = copy(attributes = attributes)

    // parentId 조직 아래로 옮긴 조직(null이면 최상위). parentPath는 최상위부터 새 상위 조직까지로, application이 계층을
    // 잠근 뒤 모아 넘긴다. 그 안에 이 조직이 있으면 자기 자신이나 하위 조직 아래로 옮기는 것이라 거절한다.
    // 미확인 조직은 상위 조직이 될 수 없다(#139: 공개 응답의 상위 조직 사슬에 미확인 조직이 들어가지 않게 한다)
    fun moveUnder(parentId: OrganizationId?, parentPath: List<Organization>): Organization {
        if (parentPath.any { it.id == id }) {
            throw InvalidInputException(
                "자기 자신이나 하위 조직은 상위 조직으로 고를 수 없습니다",
                "Organization cycle: $id under $parentId",
            )
        }
        if (parentPath.lastOrNull()?.verified == false) {
            throw InvalidInputException(
                "확인되지 않은 조직은 상위 조직으로 고를 수 없습니다",
                "Unverified parent: $parentId for $id",
            )
        }
        return copy(parentId = parentId)
    }

    // 자동 로고를 막거나(두 로고를 비운다) 막기를 푼 조직(#176). 막기를 풀면 다음 받기 작업이 다시 받는다
    fun blockAutoLogo(blocked: Boolean): Organization =
        if (blocked == autoLogo.blocked) this else copy(autoLogo = if (blocked) AutoLogo.BLOCKED else AutoLogo.NONE)

    // 운영자가 확인한 조직. 이미 확인됐으면 그대로다
    fun verify(): Organization = copy(verified = true)

    // 이 조직을 target에 합칠 수 있는지(#139). 합치기는 사용자가 더한 미확인 조직의 중복을 정리하는 것이라 원본은 미확인만 받는다.
    // 미확인 조직은 상위 조직이 될 수 없고 프로그램을 붙일 수 없어 옮길 하위 조직·프로그램이 없다. 옮기는 것은 조직별 직업뿐이다
    fun requireMergeableInto(target: Organization) {
        if (verified) throw InvalidInputException("확인된 조직은 합칠 수 없습니다", "Merge source verified: $id")
        if (target.id == id) throw InvalidInputException("같은 조직으로는 합칠 수 없습니다", "Merge into itself: $id")
    }

    // 보여 줄 로고: 이 조직의 로고, 없으면 가장 가까운 상위 조직의 로고, 어디에도 없으면 null(시안 ⑥·⑦의 로고 계승, #29).
    // ancestors는 최상위부터 바로 위 상위 조직까지로 application이 모아 넘긴다. 단계 수는 세지 않는다
    fun displayLogoUrl(ancestors: List<Organization>): String? =
        logoUrl ?: ancestors.lastOrNull { it.logoUrl != null }?.logoUrl

    // 보여 줄 자동 아이콘(#176): 이 조직의 것, 없으면 가장 가까운 상위 조직의 것(학과 · 단과대학은 학교 것을 이어 쓴다).
    // 막은 조직은 이어 쓰지도 않는다(지우기 요청은 그 조직 자리에 자동 로고를 보이지 말라는 것으로 본다)
    fun displayAutoIconUrl(ancestors: List<Organization>): String? = when {
        autoLogo.blocked -> null
        else -> autoLogo.iconUrl ?: ancestors.lastOrNull { it.autoLogo.iconUrl != null }?.autoLogo?.iconUrl
    }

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

        // 운영자가 만드는 새 조직(확인됨). 이름은 앞뒤 공백을 지우고 한글을 조합형(NFC)으로 맞추며(이름 검색 q도 NFC다, #176),
        // 색은 대문자로 맞추고 initial을 비우면 이름의 첫 글자를 쓴다.
        // id는 application이 정한다. 상위 조직은 moveUnder로 확인한 뒤 둔다
        fun create(
            id: OrganizationId,
            name: String,
            parentId: OrganizationId?,
            logoUrl: String?,
            brandColor: String?,
            initial: String?,
        ): Organization {
            val trimmedName = Normalizer.normalize(name, Normalizer.Form.NFC).trim()
            return Organization(
                id = id,
                name = trimmedName,
                parentId = parentId,
                logoUrl = logoUrl,
                brandColor = brandColor?.uppercase(),
                initial = initial ?: firstLetterOf(trimmedName),
                verified = true,
            )
        }

        // 사용자가 현직업을 고르며 이름으로 더하는 조직(미확인, #139). 이름만 받고 상위 조직·로고·색은 없다. 첫 글자는 이름에서 정한다.
        // 같은 이름(대소문자 · 앞뒤 공백 무시)의 미확인 조직을 다시 쓰도록 한글은 조합형(NFC)으로 맞춘다(태그 이름과 같다)
        fun unverified(id: OrganizationId, name: String): Organization {
            val normalized = Normalizer.normalize(name, Normalizer.Form.NFC).trim()
            if (normalized.isEmpty() || normalized.length > NAME_MAX_LENGTH || normalized.any { it.isISOControl() }) {
                throw InvalidInputException("조직 이름은 한 줄로 ${NAME_MAX_LENGTH}자까지 써 주세요")
            }
            return create(id, normalized, null, null, null, null).copy(verified = false)
        }

        // 이름의 첫 글자(유니코드 문자 하나). 공백뿐이라 비워진 이름은 init이 name 오류로 막는다
        private fun firstLetterOf(name: String) =
            if (name.isEmpty()) "" else String(Character.toChars(name.codePointAt(0)))

        private fun requireValid(valid: Boolean, field: String) {
            if (!valid) throw InvalidInputException("요청 값이 올바르지 않습니다: $field")
        }
    }
}
