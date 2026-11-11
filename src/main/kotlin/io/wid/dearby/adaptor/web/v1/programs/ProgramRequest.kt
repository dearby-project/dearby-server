package io.wid.dearby.adaptor.web.v1.programs

import io.wid.dearby.application.program.ProgramDraft
import io.wid.dearby.application.program.ProgramImageDraft
import io.wid.dearby.domain.program.Program
import io.wid.dearby.domain.program.ProgramImage
import io.wid.dearby.domain.program.ProgramIntro
import io.wid.dearby.domain.program.ProgramKind
import io.wid.dearby.domain.program.ProgramVisibility
import jakarta.validation.Valid
import jakarta.validation.constraints.AssertTrue
import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Size
import java.util.UUID

// 만들기·고치기 본문(POST /v1/programs, PUT /v1/programs/{id}). 고치기도 전체 바꾸기라 빠진 칸은 지워진다.
// name·kind는 꼭 넣는다(빠졌거나 모르는 kind면 읽을 수 없는 본문 400). organizationId를 빼거나 null이면 사용자가 여는 프로그램이다(#117).
// visibility는 PUBLIC · LINK_ONLY(빼면 만들기는 조직 PUBLIC · 사용자 LINK_ONLY, 고치기는 지금 값 그대로).
// recommendedFor · goodToKnow · takeaways는 소개 세 칸(칸마다 10줄, 줄마다 100자, 빼면 빈 목록). brandColor는 #RRGGBB(대소문자 무관,
// 대문자로 저장), cover·logo는 없거나 주소(또는 업로드 id)·너비·높이를 모두 넣는다. websiteUrl은 공식 사이트의 https 주소다.
// 형식은 Program 규칙의 값으로 인가보다 먼저 본다(@Valid).
// 정리와 나머지 규칙(겹친 tagIds 등)은 Program이 맡는다
data class ProgramRequest(
    val organizationId: UUID? = null,
    @field:NotBlank @field:Size(max = Program.NAME_MAX_LENGTH) val name: String,
    val kind: ProgramKind,
    @field:Size(max = Program.DESCRIPTION_MAX_LENGTH) val description: String? = null,
    @field:Pattern(regexp = Program.BRAND_COLOR_PATTERN) val brandColor: String? = null,
    @field:Valid val cover: ProgramImageRequest? = null,
    @field:Valid val logo: ProgramImageRequest? = null,
    @field:Size(max = Program.WEBSITE_URL_MAX_LENGTH)
    @field:Pattern(regexp = Program.WEBSITE_URL_PATTERN)
    val websiteUrl: String? = null,
    @field:Size(max = Program.MAX_TAG_COUNT) val tagIds: List<UUID> = emptyList(),
    val visibility: ProgramVisibility? = null,
    @field:Size(max = ProgramIntro.MAX_LINES) val recommendedFor: List<String> = emptyList(),
    @field:Size(max = ProgramIntro.MAX_LINES) val goodToKnow: List<String> = emptyList(),
    @field:Size(max = ProgramIntro.MAX_LINES) val takeaways: List<String> = emptyList(),
) {
    fun toDraft() = ProgramDraft(
        organizationId = organizationId,
        name = name,
        kind = kind,
        description = description,
        brandColor = brandColor,
        cover = cover?.toDraft(),
        logo = logo?.toDraft(),
        websiteUrl = websiteUrl,
        tagIds = tagIds,
        visibility = visibility,
        intro = ProgramIntro.create(recommendedFor, goodToKnow, takeaways),
    )
}

// 커버·로고: https 주소나 업로드 id(커버는 PROGRAM_COVER, 로고는 PROGRAM_LOGO 용도로 올린 것, #130) 가운데 하나와 픽셀 크기.
// 너비·높이는 꼭 넣는다(빠지면 읽을 수 없는 본문 400). 주소와 업로드 id는 정확히 하나만 보낸다
// (둘 다·둘 다 없음은 400 "요청 값이 올바르지 않습니다: cover.urlOrUploadId"). 받은 응답의 {url, width, height}를 그대로 보내도 된다
data class ProgramImageRequest(
    @field:Size(max = ProgramImage.URL_MAX_LENGTH)
    @field:Pattern(regexp = ProgramImage.URL_PATTERN)
    val url: String? = null,
    val uploadId: UUID? = null,
    @field:Min(1) @field:Max(ProgramImage.MAX_SIDE) val width: Int,
    @field:Min(1) @field:Max(ProgramImage.MAX_SIDE) val height: Int,
) {
    @get:AssertTrue
    val urlOrUploadId: Boolean
        get() = (url == null) != (uploadId == null)

    fun toDraft() = ProgramImageDraft(url, uploadId, width, height)
}
