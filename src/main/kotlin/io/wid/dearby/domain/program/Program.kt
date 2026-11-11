package io.wid.dearby.domain.program

import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.organization.OrganizationId
import io.wid.dearby.domain.tag.TagId
import java.text.Normalizer
import java.time.OffsetDateTime

// 프로그램: 조직이 여는 것(시안 ⑤, docs/api/program.md, #94). 활동(기수·회차)은 뒤 이슈에서 이 프로그램을 가리킨다.
// 조직과 태그는 id로만 가리킨다(program → organization·tag 한 방향). 종류가 프로그램 목록인지 이벤트 목록인지를 정한다(ProgramKind.mode).
// 커버·로고·브랜드 색은 이 프로그램에 넣은 값만 든다. 없을 때 조직의 로고·색으로 대신 그리는 것은 화면의 일이다.
// 불변이고 바꾸기는 메서드가 새 프로그램으로 돌려준다(#35). 칸 규칙은 init이 보므로 copy로도 어길 수 없다
// 여는 쪽(#117, 2026-11-11 사용자 결정 1안): 조직이 열면 organizationId, 사용자가 열면 openedBy가 있고 둘이 함께 있지 않다.
// 사용자가 연 프로그램의 연 사람 계정 행이 지워지면(탈퇴 2년 뒤) 둘 다 null이 되고 공개 조회에서 빠진다.
// visibility는 공개 범위, hiddenAt은 운영자가 숨긴 시각, intro는 소개 세 칸(둘째 시안 L②-d)이다
data class Program(
    val id: ProgramId,
    val organizationId: OrganizationId?,
    val name: String,
    val kind: ProgramKind,
    val description: String?, // 발견 행에 두 줄로 보이는 한 줄 설명(시안 ⑬)
    val brandColor: String?, // #RRGGBB 대문자
    val cover: ProgramImage?,
    val logo: ProgramImage?,
    val websiteUrl: String?, // 공식 사이트(시안 ⑤ 맨 아래 링크, #95)
    val tagIds: List<TagId>, // 붙인 순서
    val openedBy: UserId? = null,
    val visibility: ProgramVisibility = ProgramVisibility.PUBLIC,
    val hiddenAt: OffsetDateTime? = null,
    val intro: ProgramIntro = ProgramIntro.NONE,
) {
    init {
        requireValid(organizationId == null || openedBy == null, "organizationId")
        requireValid(isOneLine(name, NAME_MAX_LENGTH), "name")
        requireValid(description == null || isOneLine(description, DESCRIPTION_MAX_LENGTH), "description")
        requireValid(brandColor == null || STORED_BRAND_COLOR.matches(brandColor), "brandColor")
        requireValid(
            websiteUrl == null || (websiteUrl.length <= WEBSITE_URL_MAX_LENGTH && WEBSITE_URL.matches(websiteUrl)),
            "websiteUrl",
        )
        requireValid(tagIds.size <= MAX_TAG_COUNT && tagIds.distinct().size == tagIds.size, "tagIds")
    }

    // 값을 모두 바꾼 프로그램(전체 바꾸기). 만들 때와 같은 규칙으로 정리한다. 다른 조직으로 옮기는 것도 된다
    // 조직이 여는 프로그램과 사용자가 연 프로그램은 서로 바꿀 수 없다(권한 사슬과 개설자의 뜻이 바뀐다). 연 사람 · 숨김은 그대로다
    fun edit(
        organizationId: OrganizationId?,
        name: String,
        kind: ProgramKind,
        description: String?,
        brandColor: String?,
        cover: ProgramImage?,
        logo: ProgramImage?,
        websiteUrl: String?,
        tagIds: List<TagId>,
        visibility: ProgramVisibility,
        intro: ProgramIntro,
    ): Program {
        requireValid((organizationId == null) == (this.organizationId == null), "organizationId")
        return create(id, organizationId, name, kind, description, brandColor, cover, logo, websiteUrl, tagIds)
            .copy(openedBy = openedBy, visibility = visibility, hiddenAt = hiddenAt, intro = intro)
    }

    // 사용자가 연 프로그램인지(조직이 없다)
    val userOpened: Boolean get() = organizationId == null

    // 운영자가 숨긴 프로그램. 이미 숨겼으면 그대로다
    fun hide(at: OffsetDateTime): Program = if (hiddenAt != null) this else copy(hiddenAt = at)

    fun unhide(): Program = copy(hiddenAt = null)

    companion object {
        // 요청 DTO의 형식 검사도 이 값을 쓴다(인가보다 먼저 400)
        const val NAME_MAX_LENGTH = 100 // programs.name
        const val DESCRIPTION_MAX_LENGTH = 200 // programs.description
        const val BRAND_COLOR_PATTERN = "^#[0-9A-Fa-f]{6}$"
        const val WEBSITE_URL_MAX_LENGTH = ProgramImage.URL_MAX_LENGTH // programs.website_url
        const val WEBSITE_URL_PATTERN = ProgramImage.URL_PATTERN // 이미지 주소와 같은 https 주소 규칙
        const val MAX_TAG_COUNT = 10

        private val STORED_BRAND_COLOR = Regex("^#[0-9A-F]{6}$")
        private val WEBSITE_URL = Regex(WEBSITE_URL_PATTERN)

        // 새 프로그램. 이름·설명은 앞뒤 공백을 지우고(설명이 비면 없는 것으로) 색은 대문자로 맞춘다. 이름의 한글은 조합형(NFC)으로
        // 맞춰 풀어 쓴 자모(NFD)가 같은 이름의 다른 프로그램으로 들어가지 않게 한다. id는 application이 정한다
        fun create(
            id: ProgramId,
            organizationId: OrganizationId?,
            name: String,
            kind: ProgramKind,
            description: String?,
            brandColor: String?,
            cover: ProgramImage?,
            logo: ProgramImage?,
            websiteUrl: String?,
            tagIds: List<TagId>,
        ) = Program(
            id = id,
            organizationId = organizationId,
            name = Normalizer.normalize(name, Normalizer.Form.NFC).trim(),
            kind = kind,
            description = description?.trim()?.ifEmpty { null },
            brandColor = brandColor?.uppercase(),
            cover = cover,
            logo = logo,
            websiteUrl = websiteUrl,
            tagIds = tagIds,
        )

        // 정리된 한 줄 글: 비지 않고 앞뒤 공백이 없으며 줄바꿈 같은 제어 문자가 없다
        private fun isOneLine(text: String, maxLength: Int) = text.isNotEmpty() &&
            text == text.trim() &&
            text.length <= maxLength &&
            text.none { it.isISOControl() }

        private fun requireValid(valid: Boolean, field: String) {
            if (!valid) throw InvalidInputException("요청 값이 올바르지 않습니다: $field")
        }
    }
}
