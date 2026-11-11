package io.wid.dearby.application.upload.required

import io.wid.dearby.domain.ServiceUnavailableException
import io.wid.dearby.domain.UpstreamFailedException

// 파일 저장소(S3 호환 버킷 하나). 구현은 adaptor/storage. 설정이 없으면 publicUrl 밖의 모든 메서드가 ServiceUnavailableException(STORAGE_DISABLED)을 던진다
interface ObjectStorage {

    /**
     * key에 올릴 PUT 주소를 서명한다. 종류(Content-Type)와 크기(Content-Length)를 서명에 넣어 다른 값으로 보내면 저장소가 거절한다.
     * 주소 수명은 설정값(dearby.storage.upload-url-ttl)이다.
     * @throws ServiceUnavailableException 저장소 설정이 없을 때
     */
    @Throws(ServiceUnavailableException::class)
    fun presignPut(key: String, contentType: String, size: Long): PresignedPut

    /**
     * key에 있는 파일의 크기·종류·판(eTag). 없으면 null.
     * @throws UpstreamFailedException 저장소 호출이 실패했을 때
     * @throws ServiceUnavailableException 저장소 설정이 없을 때
     */
    @Throws(UpstreamFailedException::class, ServiceUnavailableException::class)
    fun find(key: String): StoredObject?

    /**
     * 그 판(eTag)인 파일의 앞 length 바이트(파일이 더 짧으면 전부). 그사이 바뀌었으면 null.
     * @throws UpstreamFailedException 저장소 호출이 실패했거나 파일이 없을 때
     * @throws ServiceUnavailableException 저장소 설정이 없을 때
     */
    @Throws(UpstreamFailedException::class, ServiceUnavailableException::class)
    fun readHead(key: String, length: Int, eTag: String): ByteArray?

    /**
     * 원본이 그 판(eTag)일 때만 복사한다. 그사이 바뀌었으면 false. 사용자가 올릴 때 붙인 다른 헤더(Cache-Control 등)는 가져가지 않고
     * 종류(Content-Type)만 contentType으로 새로 정한다.
     * @throws UpstreamFailedException 저장소 호출이 실패했을 때
     * @throws ServiceUnavailableException 저장소 설정이 없을 때
     */
    @Throws(UpstreamFailedException::class, ServiceUnavailableException::class)
    fun copy(sourceKey: String, targetKey: String, eTag: String, contentType: String): Boolean

    /**
     * bytes를 key에 올린다(서버가 직접 받은 파일, #176 로고 자동 받기). 있으면 덮어쓴다.
     * @throws UpstreamFailedException 저장소 호출이 실패했을 때
     * @throws ServiceUnavailableException 저장소 설정이 없을 때
     */
    @Throws(UpstreamFailedException::class, ServiceUnavailableException::class)
    fun put(key: String, bytes: ByteArray, contentType: String)

    /**
     * 지운다. 없어도 실패하지 않는다.
     * @throws UpstreamFailedException 저장소 호출이 실패했을 때
     * @throws ServiceUnavailableException 저장소 설정이 없을 때
     */
    @Throws(UpstreamFailedException::class, ServiceUnavailableException::class)
    fun delete(key: String)

    // 공개 접두어에 있는 key를 누구나 읽는 주소(dearby.storage.public-base-url 뒤에 key). 공개 주소 설정이 없으면 null이다:
    // 저장한 키를 응답의 주소로 바꿀 때도 쓰므로 저장소의 다른 설정이 없다고 503으로 만들지 않는다
    fun publicUrl(key: String): String?
}
