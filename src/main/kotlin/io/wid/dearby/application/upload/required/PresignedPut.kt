package io.wid.dearby.application.upload.required

import java.time.OffsetDateTime

// 서명한 PUT 주소와 클라이언트가 그대로 보내야 하는 헤더(Host·Content-Length는 HTTP 클라이언트가 채우므로 뺀다), 주소가 끝나는 시각
data class PresignedPut(val url: String, val headers: Map<String, String>, val expiresAt: OffsetDateTime)
