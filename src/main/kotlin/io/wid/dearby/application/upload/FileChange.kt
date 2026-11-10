package io.wid.dearby.application.upload

import io.wid.dearby.domain.upload.UploadId

// 고치기에서 파일 칸 하나를 바꾸는 요청(프로필 사진, 관련 앱 아이콘). 칸을 보내지 않은 것(그대로 둔다)은 null로 나타낸다
sealed interface FileChange {

    // 지금 파일을 뗀다(저장소의 공개 파일은 남는다, docs/api/uploads.md "나중에")
    data object Remove : FileChange

    // 올린 파일로 바꾼다. 파일을 받는 서비스가 UploadService.attachAndSave로 붙인다
    data class Attach(val uploadId: UploadId) : FileChange
}
