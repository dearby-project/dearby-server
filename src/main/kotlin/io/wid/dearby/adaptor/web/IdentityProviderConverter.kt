package io.wid.dearby.adaptor.web

import io.wid.dearby.domain.user.IdentityProvider
import org.springframework.core.convert.converter.Converter
import org.springframework.stereotype.Component

// 경로 변수의 제공자 이름(apple·google·discord)을 IdentityProvider로 바꾼다. 모르는 이름이면 400(ApiExceptionHandler)
@Component
class IdentityProviderConverter : Converter<String, IdentityProvider> {

    override fun convert(source: String): IdentityProvider =
        IdentityProvider.fromApiName(source) ?: throw IllegalArgumentException("Unknown identity provider")
}
