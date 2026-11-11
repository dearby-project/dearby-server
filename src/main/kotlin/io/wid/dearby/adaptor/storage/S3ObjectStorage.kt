package io.wid.dearby.adaptor.storage

import io.wid.dearby.application.upload.required.ObjectStorage
import io.wid.dearby.application.upload.required.PresignedPut
import io.wid.dearby.application.upload.required.StoredObject
import io.wid.dearby.domain.ServiceUnavailableException
import io.wid.dearby.domain.UpstreamFailedException
import org.slf4j.LoggerFactory
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Component
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider
import software.amazon.awssdk.core.checksums.RequestChecksumCalculation
import software.amazon.awssdk.core.checksums.ResponseChecksumValidation
import software.amazon.awssdk.core.exception.SdkException
import software.amazon.awssdk.core.sync.RequestBody
import software.amazon.awssdk.regions.Region
import software.amazon.awssdk.services.s3.S3Client
import software.amazon.awssdk.services.s3.S3Configuration
import software.amazon.awssdk.services.s3.model.MetadataDirective
import software.amazon.awssdk.services.s3.model.S3Exception
import software.amazon.awssdk.services.s3.presigner.S3Presigner
import java.net.URI
import java.time.ZoneOffset

// 파일 저장소 포트의 S3 구현(AWS SDK for Java v2). S3 호환 저장소(R2 등)는 dearby.storage의 주소·지역·키·path-style만 바꿔 쓴다.
// 설정이 없으면 클라이언트를 만들지 않고 모든 호출이 503 STORAGE_DISABLED다. SDK 예외는 여기서 502(UpstreamFailedException)로 바꾸고
// 로그에는 상태 코드와 S3 오류 이름만 남긴다(서명한 주소는 남기지 않는다)
@Component
@EnableConfigurationProperties(StorageProperties::class)
class S3ObjectStorage(private val storageProperties: StorageProperties) :
    ObjectStorage,
    AutoCloseable {

    private val log = LoggerFactory.getLogger(javaClass)
    private val s3Client: S3Client?
    private val s3Presigner: S3Presigner?

    // 설정이 있을 때만 만든다(키가 비면 SDK가 자격 증명을 만들지 못한다). 서명기에도 지역·키·주소·path-style을 똑같이 준다
    // (S3Presigner.builder().s3Client()는 지역을 물려받지 않는다). 체크섬은 S3 API가 요구할 때만 보낸다:
    // SDK 기본값(늘 계산)은 S3 호환 저장소가 모르는 헤더를 보낼 수 있다
    init {
        if (storageProperties.isConfigured()) {
            val region = Region.of(storageProperties.region)
            val credentials = StaticCredentialsProvider.create(
                AwsBasicCredentials.create(storageProperties.accessKey, storageProperties.secretKey),
            )
            val endpoint = storageProperties.endpoint?.takeIf(String::isNotBlank)?.let(::URI)
            s3Client = S3Client.builder().region(region).credentialsProvider(credentials)
                .apply { endpoint?.let(::endpointOverride) }
                .forcePathStyle(storageProperties.pathStyle)
                .requestChecksumCalculation(RequestChecksumCalculation.WHEN_REQUIRED)
                .responseChecksumValidation(ResponseChecksumValidation.WHEN_REQUIRED)
                .build()
            s3Presigner = S3Presigner.builder().region(region).credentialsProvider(credentials)
                .apply { endpoint?.let(::endpointOverride) }
                .serviceConfiguration(
                    S3Configuration.builder().pathStyleAccessEnabled(storageProperties.pathStyle).build(),
                )
                .build()
        } else {
            s3Client = null
            s3Presigner = null
        }
    }

    override fun presignPut(key: String, contentType: String, size: Long): PresignedPut {
        val presigned = presigner().presignPutObject { request ->
            request.signatureDuration(storageProperties.uploadUrlTtl)
                .putObjectRequest { it.bucket(bucket()).key(key).contentType(contentType).contentLength(size) }
        }
        val headers = presigned.signedHeaders()
            .filterKeys { it.lowercase() !in CLIENT_SET_HEADERS }
            .mapValues { it.value.joinToString(",") }
        return PresignedPut(presigned.url().toString(), headers, presigned.expiration().atOffset(ZoneOffset.UTC))
    }

    override fun find(key: String): StoredObject? = call("head") {
        try {
            val head = client().headObject { it.bucket(bucket()).key(key) }
            StoredObject(head.contentLength(), head.contentType(), head.eTag())
        } catch (e: S3Exception) {
            if (e.statusCode() != HttpStatus.NOT_FOUND.value()) throw e
            null
        }
    }

    override fun readHead(key: String, length: Int, eTag: String): ByteArray? = call("read") {
        try {
            client().getObjectAsBytes {
                it.bucket(bucket()).key(key).ifMatch(eTag).range("bytes=0-${length - 1}")
            }.asByteArray()
        } catch (e: S3Exception) {
            if (e.statusCode() != HttpStatus.PRECONDITION_FAILED.value()) throw e
            null
        }
    }

    override fun copy(sourceKey: String, targetKey: String, eTag: String, contentType: String): Boolean = call("copy") {
        try {
            client().copyObject {
                it.sourceBucket(bucket()).sourceKey(sourceKey)
                    .destinationBucket(bucket()).destinationKey(targetKey)
                    .copySourceIfMatch(eTag)
                    .metadataDirective(MetadataDirective.REPLACE).contentType(contentType)
            }
            true
        } catch (e: S3Exception) {
            if (e.statusCode() != HttpStatus.PRECONDITION_FAILED.value()) throw e
            false
        }
    }

    override fun put(key: String, bytes: ByteArray, contentType: String) = call("put") {
        client().putObject({ it.bucket(bucket()).key(key).contentType(contentType) }, RequestBody.fromBytes(bytes))
        Unit
    }

    override fun delete(key: String) = call("delete") {
        client().deleteObject { it.bucket(bucket()).key(key) }
        Unit
    }

    override fun publicUrl(key: String): String? =
        storageProperties.publicBaseUrl?.takeIf(String::isNotBlank)?.let { "${it.trimEnd('/')}/$key" }

    override fun close() {
        s3Client?.close()
        s3Presigner?.close()
    }

    private fun <T> call(action: String, block: () -> T): T = try {
        block()
    } catch (e: S3Exception) {
        log.warn("Storage {} failed: {} {}", action, e.statusCode(), e.awsErrorDetails()?.errorCode())
        throw UpstreamFailedException("파일 저장소에서 오류가 났습니다", "Storage $action failed: ${e.statusCode()}", e)
    } catch (e: SdkException) {
        log.warn("Storage {} failed: {}", action, e.javaClass.simpleName)
        throw UpstreamFailedException("파일 저장소에 연결하지 못했습니다", "Storage $action failed", e)
    }

    private fun client() = s3Client ?: throw disabled()

    private fun presigner() = s3Presigner ?: throw disabled()

    private fun bucket() = storageProperties.bucket!!

    private fun disabled() = ServiceUnavailableException(
        "파일 업로드를 쓸 수 없습니다",
        "dearby.storage bucket·access-key·secret-key·public-base-url(STORAGE_*) missing",
        ServiceUnavailableException.STORAGE_DISABLED,
    )

    private companion object {
        val CLIENT_SET_HEADERS = setOf("host", "content-length") // HTTP 클라이언트가 채우는 서명 헤더
    }
}
