package io.wid.dearby.application.organization.logo

import io.wid.dearby.domain.organization.OrganizationId
import io.wid.dearby.domain.organization.OrganizationKind

// 로고 자동 받기(#176, docs/api/organization.md "로고 자동 받기")의 값들

// 받을 조직: 홈페이지 도메인이 있고 막지 않았고 운영자 로고가 없는 조직(학교는 본체만)
data class LogoTarget(val id: OrganizationId, val name: String, val kind: OrganizationKind?, val homepageDomain: String)

// 정사각 아이콘(썸네일)과 가로 로고(상세 머리)
enum class LogoShape { ICON, WIDE }

// 어디서 찾았나: 상징 · CI 쪽, 머리(header · nav) 로고, 웹 앱 manifest 아이콘, apple-touch-icon
enum class LogoMethod { CI_PAGE, HEADER, MANIFEST, APPLE_TOUCH }

// 받기 결과. FOUND는 하나 이상 저장, NOT_UPLOADED는 찾았지만 올리지 않음(저장소 없이 돌림), NONE은 맞는 이미지 없음,
// ROBOTS는 robots.txt가 막음(또는 robots를 읽지 못함), MOVED는 홈페이지가 다른 도메인으로 옮겨짐, ERROR는 연결 · 응답 오류,
// SHARED는 찾은 이미지가 여러 조직에서 나와(SHARED_THRESHOLD곳 이상) 쓰지 않음
enum class LogoOutcome { FOUND, NOT_UPLOADED, NONE, ROBOTS, MOVED, ERROR, SHARED }

// 받은 이미지 한 장: 내용, 종류(image/png · image/jpeg · image/webp · image/svg+xml), 확장자, 원래 주소, 찾은 곳
class FoundLogo(
    val shape: LogoShape,
    val bytes: ByteArray,
    val contentType: String,
    val extension: String,
    val sourceUrl: String,
    val method: LogoMethod,
)

data class LogoFindResult(val outcome: LogoOutcome, val icon: FoundLogo? = null, val wide: FoundLogo? = null)

// 한 조직의 기록에 남기는 모양 하나(내용 해시, 저장 키 · 공개 주소는 올렸을 때만)
data class RecordedLogo(
    val hash: String,
    val key: String?,
    val url: String?,
    val sourceUrl: String,
    val method: LogoMethod,
)

// 실행 인자(README "로고 자동 받기")
data class LogoFetchOptions(
    val limit: Int,
    val kind: OrganizationKind?,
    val retryAfterDays: Long?,
    val skipUpload: Boolean,
    val parallelism: Int,
)
