package io.wid.dearby.domain.upload

// 받는 파일 종류(docs/api/uploads.md "종류"). 요청·저장소에는 MIME 이름(mimeType)을, 공개 키에는 확장자를 쓴다.
// 붙일 때 파일 앞부분이 그 종류의 시그니처로 시작하는지 본다. 시그니처는 16진수 글자 패턴이고 .은 아무 반 바이트다.
// SVG는 스크립트를 담을 수 있어 받지 않는다(2026-11-09 사용자 결정)
enum class FileType(val mimeType: String, val extension: String, signature: String) {
    PNG("image/png", "png", "89504e470d0a1a0a"),
    JPEG("image/jpeg", "jpg", "ffd8ff"),
    WEBP("image/webp", "webp", "52494646........57454250"), // RIFF 컨테이너: "RIFF", 길이 4바이트, "WEBP"
    ;

    private val signature = Regex("^$signature")

    // head: 파일 앞부분(SIGNATURE_LENGTH 바이트, 파일이 더 짧으면 전부)
    fun matches(head: ByteArray) = signature.containsMatchIn(head.toHexString())

    companion object {
        const val SIGNATURE_LENGTH = 12 // 가장 긴 시그니처(WEBP)

        fun of(mimeType: String): FileType? = entries.firstOrNull { it.mimeType == mimeType }
    }
}
