package io.wid.dearby.application.upload

import io.wid.dearby.application.upload.required.ObjectStorage
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.ServiceUnavailableException
import io.wid.dearby.domain.UpstreamFailedException
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.upload.FileType
import io.wid.dearby.domain.upload.UploadId
import io.wid.dearby.domain.upload.UploadPurpose
import org.springframework.stereotype.Service
import java.util.UUID

// 파일 업로드(docs/api/uploads.md). 2026-11-09 사용자 결정: 클라이언트가 미리 서명한 주소로 저장소에 바로 올리고 서버는 파일 내용을 중계하지 않는다.
// 업로드는 다른 도메인과 따로 두고, 파일을 받는 도메인(조직 로고 등, #37 2단계)이 저장하기 전에 attach를 불러 쓴다(한 방향). upload는 그 도메인들을 모른다.
// 업로드 기록은 DB에 두지 않는다: 임시 키에 용도·사용자·업로드 id를 넣어 붙일 때 그 셋으로 키를 다시 만들고, 붙지 않은 파일은 저장소의 수명 규칙이 지운다
@Service
class UploadService(private val objectStorage: ObjectStorage) {

    /**
     * 올릴 주소를 서명해 준다. 키는 서버가 정하고(용도·사용자·새 업로드 id) 종류와 크기는 서명에 넣는다.
     * @throws InvalidInputException 종류가 그 용도에 허용되지 않을 때(UPLOAD_TYPE_NOT_ALLOWED), 크기가 0 이하이거나 최대보다 클 때(UPLOAD_TOO_LARGE)
     * @throws ServiceUnavailableException 파일 저장소 설정이 없을 때(STORAGE_DISABLED)
     */
    @Throws(InvalidInputException::class, ServiceUnavailableException::class)
    fun issue(userId: UserId, purpose: UploadPurpose, contentType: String, size: Long): UploadTicket {
        val fileType = purpose.requireAllowed(contentType, size)
        val uploadId = UUID.randomUUID()
        val presignedPut = objectStorage.presignPut(purpose.temporaryKey(userId, uploadId), fileType.mimeType, size)
        return UploadTicket(uploadId, presignedPut)
    }

    /**
     * 그 사용자가 그 용도로 올린 파일을 자원에 붙인다. 파일을 받는 도메인이 자원을 저장하기 전에 부르고 돌려받은 키·주소를 저장한다.
     * 저장소의 실제 종류·크기·앞부분(시그니처)을 확인해 공개 접두어로 복사하고 임시 파일을 지운다. 맞지 않으면 임시 파일을 지운다.
     * 공개 키는 업로드 id로 정해진다. 붙인 뒤에는 임시 파일이 없지만 올릴 때 받은 서명 주소가 살아 있는 동안(기본 5분) 같은 사용자가
     * 같은 주소로 다시 올리면 임시 파일이 다시 생기고, 같은 업로드 id로 다시 붙이면 공개 파일을 덮어쓴다.
     * 그래서 파일을 받는 도메인은 한 업로드 id를 한 번만 붙인다(이미 쓴 id는 받지 않는다).
     * @throws InvalidInputException 올린 파일이 없을 때(UPLOAD_NOT_FOUND: 올리지 않았거나, 다른 사람·다른 용도의 id거나, 이미 붙였거나,
     * 수명 규칙으로 지워졌을 때), 확인에 실패했을 때(UPLOAD_MISMATCH)
     * @throws UpstreamFailedException 저장소 호출이 실패했을 때
     * @throws ServiceUnavailableException 파일 저장소 설정이 없을 때(STORAGE_DISABLED)
     */
    @Throws(InvalidInputException::class, UpstreamFailedException::class, ServiceUnavailableException::class)
    fun attach(userId: UserId, uploadId: UploadId, purpose: UploadPurpose): AttachedFile {
        val temporaryKey = purpose.temporaryKey(userId, uploadId)
        val storedObject = objectStorage.find(temporaryKey)
            ?: throw InvalidInputException(
                "올린 파일을 찾을 수 없습니다. 다시 올려 주세요",
                "Upload not found: $temporaryKey",
                UPLOAD_NOT_FOUND,
            )
        val publicKey = try {
            if (!purpose.fits(storedObject.size)) throw UploadPurpose.mismatch("Upload size mismatch: $temporaryKey")
            // 확인과 복사가 모두 같은 판(eTag)이어야 한다: 확인하는 사이에 같은 주소로 다른 파일을 올려 바꿔치기하지 못하게
            val head = objectStorage.readHead(temporaryKey, FileType.SIGNATURE_LENGTH, storedObject.eTag)
                ?: throw UploadPurpose.mismatch("Upload changed while reading: $temporaryKey")
            val fileType = purpose.verify(storedObject.contentType, storedObject.size, head)
            purpose.publicKey(uploadId, fileType).also {
                if (!objectStorage.copy(temporaryKey, it, storedObject.eTag, fileType.mimeType)) {
                    throw UploadPurpose.mismatch("Upload changed while attaching: $temporaryKey")
                }
            }
        } catch (e: InvalidInputException) {
            deleteQuietly(temporaryKey)
            throw e
        }
        // 공개 키로 복사까지 끝났으니 임시 파일 정리가 실패해도 붙이기는 성공이다(저장소 실패는 어댑터가 로그로 남기고, 임시 파일은 수명 규칙이 지운다)
        deleteQuietly(temporaryKey)
        return AttachedFile(publicKey, objectStorage.publicUrl(publicKey))
    }

    // 임시 파일 정리는 실패해도 원래 결과를 바꾸지 않는다: 저장소 실패는 어댑터가 로그로 남기고, 남은 임시 파일은 수명 규칙이 지운다
    @Suppress("SwallowedException")
    private fun deleteQuietly(temporaryKey: String) {
        try {
            objectStorage.delete(temporaryKey)
        } catch (e: UpstreamFailedException) {
            // 위 설명대로 삼킨다
        }
    }

    private companion object {
        const val UPLOAD_NOT_FOUND = "UPLOAD_NOT_FOUND"
    }
}
