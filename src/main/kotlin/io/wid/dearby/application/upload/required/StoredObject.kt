package io.wid.dearby.application.upload.required

// 저장소에 있는 파일의 크기·종류(Content-Type)·판(eTag)
data class StoredObject(val size: Long, val contentType: String?, val eTag: String)
