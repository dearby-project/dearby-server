package io.wid.dearby.application.project

import io.wid.dearby.domain.project.GitHubRepository
import java.time.YearMonth

// 프로젝트 폼(만들기·고치기 본문). 고치기도 폼 하나를 통째로 저장한다(빠진 관련 앱·저장소는 지운다)
data class ProjectForm(
    val name: String,
    val from: YearMonth,
    val to: YearMonth?,
    val relatedAppLinks: List<RelatedAppLink>,
    val gitHubRepositories: List<GitHubRepository>,
)

// 사용자가 넣은 관련 앱 링크와 이름. 이름은 Google Play·웹에만 쓰고 App Store는 공개 조회한 이름을 쓴다
data class RelatedAppLink(val url: String, val name: String?)
