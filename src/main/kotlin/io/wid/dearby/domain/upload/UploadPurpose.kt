package io.wid.dearby.domain.upload

import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.UserId

// 올리는 용도와 그 허용 목록(docs/api/uploads.md "용도"). 요청·JSON에는 이름 그대로, 저장소 키에는 pathName을 쓴다.
// 용도는 메인 시안에서 이미지를 받는 칸이고(#37) 모두 누구나 보는 이미지라 공개 접두어로 붙인다. 관리자만 보는 증빙 파일은 비공개 접두어와
// 읽기용 서명 주소가 필요해 그 도메인을 만들 때 더한다. 용도를 더하면 여기에 값 하나와 문서의 표 한 줄을 더하고,
// 그 파일을 받는 도메인이 UploadService.attachAndSave에 이 용도를 넘긴다
enum class UploadPurpose(val pathName: String, val fileTypes: Set<FileType>, val maxSize: Long) {
    PROFILE_IMAGE("profile-images", IMAGES, PHOTO_MAX_SIZE), // 프로필 사진(㉗-b 사진 바꾸기)
    PROGRAM_COVER("program-covers", IMAGES, PHOTO_MAX_SIZE), // 프로그램 커버(공식 프로그램, ㉙-b2 직접 개설의 커버 추가)
    PROGRAM_LOGO("program-logos", IMAGES, MARK_MAX_SIZE), // 프로그램 로고
    ORGANIZATION_LOGO("organization-logos", IMAGES, MARK_MAX_SIZE), // 조직 로고(⑦)
    APP_ICON("app-icons", IMAGES, MARK_MAX_SIZE), // 프로젝트 관련 앱 아이콘(㉙-u9 Google Play 앱의 아이콘 바꾸기)
    ;

    // 키는 서버가 만들어 사용자가 경로를 고르지 못한다. 임시 키에 용도·사용자를 넣어 두면 붙일 때 그 둘과 업로드 id로 키를 다시 만들므로
    // 다른 사람이 올린 파일이나 다른 용도로 올린 파일은 없는 파일이 된다. 공개 키에는 사용자 id를 넣지 않는다
    fun temporaryKey(userId: UserId, uploadId: UploadId) = "$TEMPORARY_PREFIX$pathName/$userId/$uploadId"

    fun publicKey(uploadId: UploadId, fileType: FileType) = "$PUBLIC_PREFIX$pathName/$uploadId.${fileType.extension}"

    // 올리기 전: 보낸 종류(MIME)·크기가 이 용도에 맞으면 그 종류
    fun requireAllowed(contentType: String, size: Long): FileType {
        val fileType = FileType.of(contentType)?.takeIf { it in fileTypes }
            ?: throw InvalidInputException(
                "이 용도에 올릴 수 없는 종류입니다. ${fileTypes.joinToString { it.mimeType }}만 받습니다",
                "Upload type not allowed: $name $contentType",
                UPLOAD_TYPE_NOT_ALLOWED,
            )
        if (size <= 0) throw InvalidInputException("파일 크기가 올바르지 않습니다")
        if (size > maxSize) {
            throw InvalidInputException(
                "파일이 너무 큽니다. ${maxSize / MB}MB까지 올릴 수 있습니다",
                "Upload too large: $name $size",
                UPLOAD_TOO_LARGE,
            )
        }
        return fileType
    }

    // 붙일 때 저장소에 있는 파일의 크기가 이 용도에 맞는지(앞부분을 읽기 전에 거른다)
    fun fits(size: Long) = size in 1..maxSize

    // 붙일 때: 저장소에 있는 파일의 종류(Content-Type)·크기·앞부분(head)이 이 용도에 맞고 앞부분이 그 종류의 시그니처면 그 종류.
    // 종류·크기는 서명에 넣었지만 저장소가 서명한 헤더를 지키는지에 기대지 않고 여기서 다시 본다
    fun verify(contentType: String?, size: Long, head: ByteArray): FileType {
        val fileType = contentType?.let(FileType::of)?.takeIf { it in fileTypes && it.matches(head) }
        if (fileType == null || !fits(size)) {
            throw mismatch("Upload mismatch: $name $contentType $size")
        }
        return fileType
    }

    companion object {
        // 어느 용도의 공개 키(public/{용도 경로}/…)인지. 지울 공개 파일을 고를 때 이 밖의 키는 건드리지 않는다(#167)
        fun isPublicKey(key: String) = entries.any { key.startsWith("$PUBLIC_PREFIX${it.pathName}/") }

        // 버킷 설정과 짝이다(docs/api/uploads.md "버킷 준비"): tmp/는 수명 규칙으로 지우고 public/은 누구나 읽는다
        private const val TEMPORARY_PREFIX = "tmp/"
        private const val PUBLIC_PREFIX = "public/"

        fun mismatch(logMessage: String) = InvalidInputException(
            "올린 파일이 신청한 종류·크기와 맞지 않습니다. 다시 올려 주세요",
            logMessage,
            UPLOAD_MISMATCH,
        )

        private const val UPLOAD_TYPE_NOT_ALLOWED = "UPLOAD_TYPE_NOT_ALLOWED"
        private const val UPLOAD_TOO_LARGE = "UPLOAD_TOO_LARGE"
        private const val UPLOAD_MISMATCH = "UPLOAD_MISMATCH"
    }
}

private const val MB = 1024L * 1024
private const val PHOTO_MAX_SIZE = 5 * MB // 사진·커버
private const val MARK_MAX_SIZE = 2 * MB // 로고·아이콘
private val IMAGES = setOf(FileType.PNG, FileType.JPEG, FileType.WEBP)
