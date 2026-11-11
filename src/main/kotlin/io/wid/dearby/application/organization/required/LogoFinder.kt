package io.wid.dearby.application.organization.required

import io.wid.dearby.application.organization.logo.LogoFindResult
import io.wid.dearby.application.organization.logo.LogoTarget

// 조직 홈페이지에서 로고 찾기(#176). 구현은 adaptor/logo(바깥 호출). 예외를 던지지 않고 결과로 돌려준다
fun interface LogoFinder {
    fun find(target: LogoTarget): LogoFindResult
}
