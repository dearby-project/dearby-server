package io.wid.dearby.adaptor.web.v1.programs

import io.wid.dearby.adaptor.web.v1.organization.OrganizationSummaryResponse
import io.wid.dearby.adaptor.web.v1.tags.TagResponse
import io.wid.dearby.application.program.ProgramPage
import io.wid.dearby.application.program.ProgramView
import io.wid.dearby.domain.program.ProgramImage
import io.wid.dearby.domain.program.ProgramKind
import io.wid.dearby.domain.program.ProgramMode
import java.util.UUID

// 프로그램 하나(조회·만들기·고치기 응답과 목록의 항목이 같은 모양이다). mode는 kind가 정하는 목록(프로그램·이벤트)이다.
// cover·logo·brandColor는 이 프로그램에 넣은 값 그대로다. 없을 때 organization의 로고·색·첫 글자로 대신 그리는 것은 화면이 한다
// (docs/api/program.md "썸네일과 커버"). organization은 조직 목록의 요약과 같고 logoUrl은 상위 조직의 로고를 이어 쓴 값일 수 있다
data class ProgramResponse(
    val id: UUID,
    val name: String,
    val kind: ProgramKind,
    val mode: ProgramMode,
    val description: String?,
    val brandColor: String?,
    val cover: ProgramImage?,
    val logo: ProgramImage?,
    val websiteUrl: String?,
    val tags: List<TagResponse>,
    val organization: OrganizationSummaryResponse,
) {
    companion object {
        fun from(programView: ProgramView) = with(programView.program) {
            ProgramResponse(
                id = id,
                name = name,
                kind = kind,
                mode = kind.mode,
                description = description,
                brandColor = brandColor,
                cover = cover,
                logo = logo,
                websiteUrl = websiteUrl,
                tags = programView.tags.map(TagResponse::from),
                organization = OrganizationSummaryResponse.from(programView.organization),
            )
        }
    }
}

// 목록·조직별 목록 응답. totalCount는 쪽과 관계없는 전체 수(목록은 모든 프로그램, 조직별 목록은 그 조직에 바로 딸린 프로그램)
data class ProgramListResponse(val items: List<ProgramResponse>, val totalCount: Int) {
    companion object {
        fun from(programPage: ProgramPage) = ProgramListResponse(
            programPage.programs.map(ProgramResponse::from),
            programPage.totalCount,
        )
    }
}
