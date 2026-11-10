package io.wid.dearby.adaptor.persistence

import io.wid.dearby.adaptor.persistence.jooq.tables.references.ATTACHED_UPLOADS
import io.wid.dearby.application.upload.required.AttachedUploadRepository
import io.wid.dearby.domain.upload.UploadId
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime

// 붙인 업로드 id(attached_uploads). 기본 키가 같은 id를 두 번 잡지 못하게 한다(동시에 잡아도 하나만 넣는다)
@Repository
class JooqAttachedUploadRepository(private val dslContext: DSLContext) : AttachedUploadRepository {

    override fun claim(uploadId: UploadId, at: OffsetDateTime): Boolean = dslContext.insertInto(ATTACHED_UPLOADS)
        .set(ATTACHED_UPLOADS.UPLOAD_ID, uploadId)
        .set(ATTACHED_UPLOADS.ATTACHED_AT, at)
        .onConflictDoNothing()
        .execute() == 1

    override fun release(uploadId: UploadId) {
        dslContext.deleteFrom(ATTACHED_UPLOADS).where(ATTACHED_UPLOADS.UPLOAD_ID.eq(uploadId)).execute()
    }
}
