package io.wid.dearby.application.upload

// 붙인 파일: 공개 키와 누구나 읽는 주소, 크기. 파일을 받는 도메인이 키나 주소를 저장한다
data class AttachedFile(val key: String, val url: String, val size: Long)
