package io.wid.dearby.application.upload

import io.wid.dearby.application.upload.required.AttachedUploadRepository
import io.wid.dearby.application.upload.required.DiscardedFileRepository
import io.wid.dearby.application.upload.required.ObjectStorage
import io.wid.dearby.application.upload.required.StoredObject
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.ServiceUnavailableException
import io.wid.dearby.domain.TooManyRequestsException
import io.wid.dearby.domain.UpstreamFailedException
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.upload.FileType
import io.wid.dearby.domain.upload.UploadId
import io.wid.dearby.domain.upload.UploadPurpose
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionSynchronizationManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.Duration
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

// 파일 업로드(docs/api/uploads.md). 2026-11-09 사용자 결정: 클라이언트가 미리 서명한 주소로 저장소에 바로 올리고 서버는 파일 내용을 중계하지 않는다.
// 업로드는 다른 도메인과 따로 두고, 파일을 받는 도메인(프로필 사진·프로그램 커버와 로고·조직 로고·관련 앱 아이콘, #130)이
// attachAndSave로 붙여 저장한다(한 방향). upload는 그 도메인들을 모른다.
// 주인과 용도는 저장소의 임시 키(용도·사용자·업로드 id)로 가리고, 붙지 않은 파일은 저장소의 수명 규칙이 지운다.
// DB에는 붙인 업로드 id(attached_uploads, 한 업로드 id는 한 번만 붙는다)와 지울 공개 키의 대기열(discarded_files, #167)만 남긴다
@Service
class UploadService(
    private val objectStorage: ObjectStorage,
    private val attachedUploadRepository: AttachedUploadRepository,
    private val discardedFileRepository: DiscardedFileRepository,
    private val transactionTemplate: TransactionTemplate,
) {

    private val log = LoggerFactory.getLogger(javaClass)

    private val issues = ConcurrentHashMap<UserId, IssueWindow>()

    /**
     * 올릴 주소를 서명해 준다. 키는 서버가 정하고(용도·사용자·새 업로드 id) 종류와 크기는 서명에 넣는다.
     * 한 사용자가 10분에 30번까지 받는다(종류·크기 확인을 지난 요청을 센다, #130).
     * @throws InvalidInputException 종류가 그 용도에 허용되지 않을 때(UPLOAD_TYPE_NOT_ALLOWED), 크기가 0 이하이거나 최대보다 클 때(UPLOAD_TOO_LARGE)
     * @throws TooManyRequestsException 한 사용자가 너무 자주 받았을 때(UPLOAD_RATE_LIMITED)
     * @throws ServiceUnavailableException 파일 저장소 설정이 없을 때(STORAGE_DISABLED)
     */
    @Throws(InvalidInputException::class, TooManyRequestsException::class, ServiceUnavailableException::class)
    fun issue(userId: UserId, purpose: UploadPurpose, contentType: String, size: Long): UploadTicket {
        val fileType = purpose.requireAllowed(contentType, size)
        countIssue(userId)
        val uploadId = UUID.randomUUID()
        val presignedPut = objectStorage.presignPut(purpose.temporaryKey(userId, uploadId), fileType.mimeType, size)
        return UploadTicket(uploadId, presignedPut)
    }

    /**
     * 올린 파일을 붙여 자원을 저장한다(#130). 파일을 받는 서비스는 만들기·고치기를 save로 넘기고 트랜잭션을 열지 않는다.
     * uploads가 비면 save(빈 맵)를 트랜잭션 하나로 돌린다(지금까지와 같다). 있으면:
     * 1. 같은 업로드 id가 두 칸에 있으면 400이다. 올린 파일이 모두 있는지 먼저 본다(없으면 UPLOAD_NOT_FOUND, 아무것도 붙이지 않는다).
     * 2. save를 자리표시 파일(PENDING)로 한 트랜잭션에서 해 보고 되돌린다. 형식·이름 충돌·없는 조직이나 태그·상한 같은 실패를
     *    붙이기 전에 그대로 알아내 공개 파일만 남는 일을 줄인다. 그래서 save는 DB 쓰기 밖의 부작용(네트워크·기록 남기기)을 하지 않는다.
     * 3. 트랜잭션과 행 잠금 밖에서 차례로 붙인다(attach). 저장소 호출 동안 DB 연결과 잠금을 쥐지 않는다.
     * 4. 붙인 파일(업로드 id로 찾는다)로 save를 새 트랜잭션에서 다시 한다. 잠금은 여기서 다시 잡는다.
     * 붙인 뒤 4가 실패하면(2와 4 사이에 다른 요청이 같은 이름을 가져간 경우 등) 공개 파일은 어디에도 쓰이지 않고 남고 그 업로드 id는 끝난다.
     * 붙이기가 하나라도 실패하면 앞서 붙인 파일도 같다. 클라이언트는 새로 올린다.
     * @throws InvalidInputException 같은 업로드 id가 두 번 있을 때, attach와 같을 때(UPLOAD_NOT_FOUND·UPLOAD_MISMATCH), save가 던질 때
     * @throws UpstreamFailedException 저장소 호출이 실패했을 때
     * @throws ServiceUnavailableException 파일 저장소 설정이 없을 때(STORAGE_DISABLED)
     */
    @Throws(InvalidInputException::class, UpstreamFailedException::class, ServiceUnavailableException::class)
    fun <T : Any> attachAndSave(
        userId: UserId,
        uploads: List<Pair<UploadId, UploadPurpose>>,
        save: (attached: Map<UploadId, AttachedFile>) -> T,
    ): T {
        // 붙이기를 트랜잭션 밖에서 하고 미리 저장을 되돌리려면 바깥 트랜잭션이 없어야 한다(있으면 바깥 전체가 되돌려진다)
        check(!TransactionSynchronizationManager.isActualTransactionActive()) { "attachAndSave inside a transaction" }
        if (uploads.isNotEmpty()) {
            if (uploads.distinctBy { it.first }.size != uploads.size) {
                throw InvalidInputException("같은 업로드를 두 칸에 넣을 수 없습니다", "Upload used twice: $uploads")
            }
        }
        // 올린 파일이 모두 있는지 먼저 본다: 하나가 없으면 미리 저장도, 다른 업로드의 붙이기도 하지 않는다
        val found = uploads.map { (uploadId, purpose) -> find(userId, uploadId, purpose) }
        if (uploads.isNotEmpty()) {
            // 자리표시는 실제 공개 주소와 같은 기준 주소로 만든다(주소 규칙·길이를 실제 값과 같게 본다)
            val pending = AttachedFile(PENDING_KEY, checkNotNull(objectStorage.publicUrl(PENDING_KEY)))
            transactionTemplate.executeWithoutResult { status ->
                save(uploads.associate { it.first to pending })
                status.setRollbackOnly()
            }
        }
        val attached = found.associate { it.uploadId to attach(it) }
        return checkNotNull(transactionTemplate.execute { save(attached) })
    }

    /**
     * 쓰지 않게 된 공개 파일을 지울 대기열에 넣는다(#167). 파일 칸을 바꾸거나 떼는 저장, 자원을 지우는 트랜잭션 안에서 부른다
     * (되돌리면 함께 빠진다. 붙이기 전에 미리 저장해 볼 때도 그렇다). before에 있고 after에 없는 값만 넣는다.
     * 값은 공개 키(프로필 사진)나 공개 주소(커버·로고·아이콘)이고 이 저장소의 공개 파일이 아닌 값(관리자가 넣은 바깥 주소, App Store 아이콘)은 뺀다.
     * 넣은 키를 돌려준다. 부르는 쪽이 커밋 뒤 deleteDiscarded에 넘기거나, 하루 한 번 작업이 대기열째 지운다
     */
    fun discard(before: Collection<String?>, after: Collection<String?> = emptyList()): List<String> {
        check(TransactionSynchronizationManager.isActualTransactionActive()) { "discard outside a transaction" }
        val keys = (before.filterNotNull() - after.filterNotNull().toSet()).mapNotNull(::publicKeyOf).distinct()
        if (keys.isNotEmpty()) {
            discardedFileRepository.add(keys, OffsetDateTime.now(ZoneOffset.UTC))
            log.info("Discarded files queued: {}", keys)
        }
        return keys
    }

    /**
     * 대기열의 공개 파일을 저장소에서 지운다(#167). 트랜잭션 밖에서 부른다: 저장한 요청은 커밋 뒤 discard가 준 키만, 하루 한 번 작업은
     * 대기열 모두(keys가 null). 아직 그 파일을 가리키는 행이 있으면 지우지 않고 대기열에서만 뺀다(가리키던 행이 바뀔 때 다시 들어온다).
     * 저장소 호출이 실패하면(삭제 권한이 없는 403 포함, 어댑터가 상태 코드를 로그로 남긴다) 그 키부터 대기열에 두고 멈춘다. 다음 하루 작업이
     * 다시 지운다. 저장소 설정이 없으면 지우지 않는다. 던지지 않으므로 파일을 바꾼 요청은 그대로 성공한다
     */
    fun deleteDiscarded(keys: Collection<String>? = null) {
        for (key in keys ?: discardedFileRepository.findAll()) {
            if (discardedFileRepository.isReferenced(key, objectStorage.publicUrl(key))) {
                log.info("Discarded file still referenced, not deleted: {}", key)
            } else if (!deleteFromStorage(key)) {
                return
            }
            discardedFileRepository.remove(key)
        }
    }

    // 저장한 공개 키를 누구나 읽는 주소로 바꾼다. 키가 없거나 이 서버에 공개 주소 설정이 없으면 null
    fun publicUrl(key: String?): String? = key?.let(objectStorage::publicUrl)

    /**
     * 찾아 둔 임시 파일을 붙인다. attachAndSave가 트랜잭션 밖에서 부른다.
     * 저장소의 실제 종류·크기·앞부분(시그니처)을 확인해 공개 접두어로 복사하고 임시 파일을 지운다. 맞지 않으면 임시 파일을 지운다.
     * 공개 키는 업로드 id로 정해진다. 한 업로드 id는 한 번만 붙는다: 임시 파일을 찾은 뒤 붙인 기록(attached_uploads)에 그 id를 넣고,
     * 이미 있으면 붙이지 않는다. 그래서 올릴 주소가 살아 있는 동안 같은 사용자가 다시 올려 임시 파일이 다시 생겨도, 두 요청이 같은 id를
     * 동시에 붙여도 공개 파일은 한 번만 만들어지고 한 자원에만 붙는다. 저장소 호출이 실패하면(502) 기록을 지워 같은 id로 다시 할 수 있게 한다.
     * 확인에 실패하면(UPLOAD_MISMATCH) 임시 파일을 지우므로 기록은 남는다.
     * @throws InvalidInputException 올린 파일이 없을 때(UPLOAD_NOT_FOUND: 올리지 않았거나, 다른 사람·다른 용도의 id거나, 이미 붙였거나,
     * 수명 규칙으로 지워졌을 때), 확인에 실패했을 때(UPLOAD_MISMATCH)
     * @throws UpstreamFailedException 저장소 호출이 실패했을 때
     */
    private fun attach(foundUpload: FoundUpload): AttachedFile = with(foundUpload) {
        if (!attachedUploadRepository.claim(uploadId, OffsetDateTime.now(ZoneOffset.UTC))) {
            throw notFound("Upload already attached: $temporaryKey")
        }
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
        } catch (e: UpstreamFailedException) {
            attachedUploadRepository.release(uploadId)
            throw e
        }
        // 공개 키로 복사까지 끝났으니 임시 파일 정리가 실패해도 붙이기는 성공이다(저장소 실패는 어댑터가 로그로 남기고, 임시 파일은 수명 규칙이 지운다.
        // 다시 붙는 것은 붙인 기록이 막는다)
        deleteQuietly(temporaryKey)
        AttachedFile(publicKey, checkNotNull(objectStorage.publicUrl(publicKey)) { "Public base URL missing" })
    }

    // 지운 공개 파일이면 true. 실패하면 대기열에 남기고 false(위 deleteDiscarded)
    @Suppress("SwallowedException")
    private fun deleteFromStorage(key: String): Boolean = try {
        objectStorage.delete(key)
        log.info("Discarded file deleted: {}", key)
        true
    } catch (e: UpstreamFailedException) {
        log.warn("Discarded file not deleted, kept for the next retention run: {}", key)
        false
    } catch (e: ServiceUnavailableException) {
        log.info("Storage disabled, discarded file kept: {}", key)
        false
    }

    // 저장한 값(공개 키나 공개 주소)에서 이 저장소의 공개 키. 공개 주소는 공개 기준 주소를 떼면 키다(publicUrl("")이 기준 주소와 '/'다).
    // 용도의 공개 접두어 밖(바깥 주소, 자리표시 키)이면 null
    private fun publicKeyOf(value: String): String? {
        val key = objectStorage.publicUrl("")?.let(value::removePrefix) ?: value
        return key.takeIf(UploadPurpose::isPublicKey)
    }

    // 그 사용자가 그 용도로 올린 임시 파일. 다른 사람·다른 용도의 id면 그런 키가 없다(UPLOAD_NOT_FOUND)
    private fun find(userId: UserId, uploadId: UploadId, purpose: UploadPurpose): FoundUpload {
        val temporaryKey = purpose.temporaryKey(userId, uploadId)
        val storedObject = objectStorage.find(temporaryKey) ?: throw notFound("Upload not found: $temporaryKey")
        return FoundUpload(uploadId, purpose, temporaryKey, storedObject)
    }

    // 사용자마다 10분 고정 창으로 센다(SocialLinkService·ProjectService와 같은 방식). 서버 메모리에만 세어 다시 띄우면 비워지고
    // 인스턴스가 여럿이면 인스턴스마다 따로 센다(지금은 하나다). 지난 창은 맵이 커졌을 때만 치운다
    private fun countIssue(userId: UserId) {
        val now = Instant.now()
        if (issues.size > WINDOWS_TO_KEEP) issues.values.removeIf { it.startedAt + ISSUE_WINDOW <= now }
        val window = issues.compute(userId) { _, current ->
            if (current == null ||
                current.startedAt + ISSUE_WINDOW <= now
            ) {
                IssueWindow(now, 1)
            } else {
                current.copy(count = current.count + 1)
            }
        }!!
        if (window.count > ISSUE_LIMIT) {
            throw TooManyRequestsException(
                "파일을 너무 자주 올렸습니다. 잠시 뒤 다시 시도해 주세요",
                "Upload rate limited: $userId",
                UPLOAD_RATE_LIMITED,
            )
        }
    }

    private fun notFound(logMessage: String) =
        InvalidInputException("올린 파일을 찾을 수 없습니다. 다시 올려 주세요", logMessage, UPLOAD_NOT_FOUND)

    // 임시 파일 정리는 실패해도 원래 결과를 바꾸지 않는다: 저장소 실패는 어댑터가 로그로 남기고, 남은 임시 파일은 수명 규칙이 지운다
    @Suppress("SwallowedException")
    private fun deleteQuietly(temporaryKey: String) {
        try {
            objectStorage.delete(temporaryKey)
        } catch (e: UpstreamFailedException) {
            // 위 설명대로 삼킨다
        }
    }

    // 찾아 둔 임시 파일과 그 판(StoredObject)
    private data class FoundUpload(
        val uploadId: UploadId,
        val purpose: UploadPurpose,
        val temporaryKey: String,
        val storedObject: StoredObject,
    )

    // 한 사용자의 올릴 주소 받기 횟수 창: 시작 시각과 그 뒤 받은 횟수
    private data class IssueWindow(val startedAt: Instant, val count: Int)

    private companion object {
        const val UPLOAD_NOT_FOUND = "UPLOAD_NOT_FOUND"
        const val UPLOAD_RATE_LIMITED = "UPLOAD_RATE_LIMITED"

        // 올릴 주소 받기: 한 사용자가 10분에 30번까지(프로필 사진·프로젝트 아이콘 열 개를 몇 번 바꿔도 넉넉하다)
        val ISSUE_WINDOW: Duration = Duration.ofMinutes(10)
        const val ISSUE_LIMIT = 30
        const val WINDOWS_TO_KEEP = 10_000

        // 미리 저장해 볼 때 붙인 파일 대신 넣는 키(주소는 공개 기준 주소와 합친다). 되돌리는 트랜잭션에서만 쓰여 커밋되지 않는다
        const val PENDING_KEY = "public/pending-upload/00000000-0000-0000-0000-000000000000.webp"
    }
}
