package io.wid.dearby.application.upload.required

import io.wid.dearby.domain.upload.UploadId
import java.time.OffsetDateTime

// 붙인 업로드 id의 기록(attached_uploads). 구현은 adaptor/persistence. 한 업로드 id는 한 번만 붙게 UploadService.attach가 쓴다.
// 파일을 받는 도메인의 트랜잭션 밖에서 부르므로 문장마다 바로 반영된다
interface AttachedUploadRepository {

    // 그 업로드 id를 붙인 것으로 잡는다. 이미 잡혀 있으면(붙였거나 다른 요청이 붙이는 중) false
    fun claim(uploadId: UploadId, at: OffsetDateTime): Boolean

    // 잡은 것을 푼다(저장소 호출이 실패해 같은 id로 다시 할 수 있게)
    fun release(uploadId: UploadId)
}
