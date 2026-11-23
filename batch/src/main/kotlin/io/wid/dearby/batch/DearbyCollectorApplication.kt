package io.wid.dearby.batch

import org.springframework.boot.autoconfigure.SpringBootApplication
import org.springframework.boot.context.properties.ConfigurationPropertiesScan
import org.springframework.boot.runApplication
import org.springframework.scheduling.annotation.EnableScheduling

// 수집 배치(docs/api/collection.md "배치"). 웹 서버 없이 뜨고, 5분마다 오늘 돌 시리즈와 기다리는 최적화를 API 서버에 묻는다.
// 켜는 값(COLLECTION_ENABLED) · 서비스 토큰 · Claude 인증이 없으면 아무것도 하지 않고 기다린다
@SpringBootApplication
@EnableScheduling
@ConfigurationPropertiesScan
class DearbyCollectorApplication

fun main(args: Array<String>) {
    runApplication<DearbyCollectorApplication>(*args)
}
