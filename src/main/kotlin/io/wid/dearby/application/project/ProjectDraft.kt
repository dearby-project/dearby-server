package io.wid.dearby.application.project

import io.wid.dearby.application.upload.FileChange
import io.wid.dearby.domain.project.GitHubRepository
import java.time.YearMonth

// 만들기·고치기에서 보내는 값(POST /v1/projects, PUT /v1/projects/{projectId}). 형식(길이·개수·저장소 모양)은 요청 DTO가 먼저 확인한다.
// 고치기도 폼 하나를 통째로 저장한다(빠진 관련 앱·저장소는 지운다)
data class ProjectDraft(
    val name: String,
    val from: YearMonth,
    val to: YearMonth?,
    val relatedAppLinks: List<RelatedAppLink>,
    val gitHubRepositories: List<GitHubRepository>,
)

// 사용자가 넣은 관련 앱 링크와 이름. 이름은 Google Play·웹과 App Store에서 찾지 못한 앱에 쓰고, App Store에서 찾은 앱은 공개 조회한 이름을 쓴다.
// icon은 아이콘 바꾸기(#130): null이면 그대로(저장된 앱은 저장한 아이콘, 새 앱은 App Store 아이콘이나 없음), 지우기, 올린 아이콘
data class RelatedAppLink(val url: String, val name: String?, val icon: FileChange? = null)
