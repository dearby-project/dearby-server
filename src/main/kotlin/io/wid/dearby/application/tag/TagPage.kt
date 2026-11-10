package io.wid.dearby.application.tag

import io.wid.dearby.domain.tag.Tag

// 이름 순 태그 목록의 한 쪽과 전체 태그 수
data class TagPage(val tags: List<Tag>, val totalCount: Int)
