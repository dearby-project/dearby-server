package io.wid.dearby.adaptor.storage

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

// 파일 저장소 설정(application.yaml dearby.storage, docs/api/uploads.md). S3 호환이면 무엇이든 이 값만 바꿔 끼운다(개발은 compose의 MinIO).
// 버킷·키·공개 주소 가운데 하나라도 비어 있으면 업로드 경로만 503이다(이 설정이 없어도 기동한다). 지역·주소 수명의 기본값은 application.yaml에 있다
@ConfigurationProperties("dearby.storage")
data class StorageProperties(
    val endpoint: String? = null, // S3 API 주소(개발 MinIO는 http://127.0.0.1:9000 꼴). 비우면 AWS S3 기본 주소. 서명한 업로드 주소의 호스트가 된다
    val region: String, // R2는 auto
    val bucket: String? = null,
    val accessKey: String? = null,
    val secretKey: String? = null, // 저장소·로그에 넣지 않는다
    val pathStyle: Boolean = false, // 주소에 버킷을 경로로 넣는다(MinIO는 true, AWS S3·R2는 false)
    val publicBaseUrl: String? = null, // 공개 접두어(public/)를 누구나 읽는 주소. 이 뒤에 키를 붙인다(운영은 CDN·사용자 도메인)
    val uploadUrlTtl: Duration, // 서명한 업로드 주소의 수명
) {
    fun isConfigured(): Boolean = !bucket.isNullOrBlank() && !accessKey.isNullOrBlank() && !secretKey.isNullOrBlank() &&
        !publicBaseUrl.isNullOrBlank()
}
