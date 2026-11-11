package io.wid.dearby.application.program

import io.wid.dearby.application.upload.AttachedFile
import io.wid.dearby.domain.organization.OrganizationId
import io.wid.dearby.domain.program.ProgramImage
import io.wid.dearby.domain.program.ProgramIntro
import io.wid.dearby.domain.program.ProgramKind
import io.wid.dearby.domain.program.ProgramVisibility
import io.wid.dearby.domain.tag.TagId
import io.wid.dearby.domain.upload.UploadId

// 프로그램을 만들거나 고칠 때 보내는 값(POST·PUT /v1/programs). organizationId가 null이면 사용자가 여는 프로그램이다(#117).
// visibility가 null이면 여는 쪽의 기본값(조직 PUBLIC, 사용자 LINK_ONLY). 형식(색·길이·이미지 크기)은 요청 DTO가 먼저 확인하고
// 정리와 규칙은 Program이 맡는다. 고치기도 전체 바꾸기라 비운 칸은 지워진다
data class ProgramDraft(
    val organizationId: OrganizationId?,
    val name: String,
    val kind: ProgramKind,
    val description: String?,
    val brandColor: String?,
    val cover: ProgramImageDraft?,
    val logo: ProgramImageDraft?,
    val websiteUrl: String?,
    val tagIds: List<TagId>,
    val visibility: ProgramVisibility?,
    val intro: ProgramIntro,
)

// 커버·로고 입력(#130): 주소(그대로 저장)나 업로드 id(붙인 공개 주소를 저장) 가운데 하나와 픽셀 크기. 둘 중 하나만 오는 것은 요청 DTO가 막는다.
// 서버는 이미지를 열지 않으므로 업로드로 넣어도 크기는 올리는 쪽이 잰 값이다
data class ProgramImageDraft(val url: String?, val uploadId: UploadId?, val width: Int, val height: Int) {

    // attached: 붙인 파일(업로드 id로 찾는다). 업로드 id로 보냈으면 붙인 공개 주소, 아니면 보낸 주소로 만든 이미지
    fun toImage(attached: Map<UploadId, AttachedFile>) =
        ProgramImage(uploadId?.let { attached.getValue(it).url } ?: checkNotNull(url), width, height)
}
