package io.wid.dearby.application.upload

import io.wid.dearby.application.upload.required.PresignedPut
import io.wid.dearby.domain.upload.UploadId

// 올릴 주소. id는 파일을 받는 API(#130, docs/api/uploads.md "파일을 받는 API")에 그대로 보낸다
data class UploadTicket(val id: UploadId, val presignedPut: PresignedPut)
