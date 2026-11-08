package io.wid.dearby.adaptor.web

import jakarta.servlet.ServletRequest
import org.springframework.beans.MutablePropertyValues
import org.springframework.boot.webmvc.autoconfigure.WebMvcRegistrations
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.validation.DataBinder
import org.springframework.web.bind.ServletRequestDataBinder
import org.springframework.web.context.request.NativeWebRequest
import org.springframework.web.method.annotation.InitBinderDataBinderFactory
import org.springframework.web.method.support.InvocableHandlerMethod
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerAdapter
import org.springframework.web.servlet.mvc.method.annotation.ServletRequestDataBinderFactory
import org.springframework.web.servlet.support.ExtendedServletRequestDataBinder

// 폼·쿼리 값을 객체로 바인딩할 때(@ModelAttribute) snake_case 요청 이름도 camelCase 속성에 넣는다(2026-11-08 사용자 결정).
// 외부가 정한 이름(애플 form_post의 id_token 등)을 코드에서는 camelCase 속성으로 받기 위해서다.
// JSON 본문과 이름을 직접 적은 @RequestParam은 바꾸지 않는다. 같은 값이 두 이름으로 다 오면 camelCase 이름이 이긴다
@Configuration
class SnakeCaseBinding {

    // Boot의 MVC 자동 설정이 이 어댑터를 쓴다. 기본 어댑터에서 데이터 바인더 공장만 바꾼다
    @Bean
    fun snakeCaseBindingRegistrations(): WebMvcRegistrations = object : WebMvcRegistrations {
        override fun getRequestMappingHandlerAdapter(): RequestMappingHandlerAdapter =
            object : RequestMappingHandlerAdapter() {
                override fun createDataBinderFactory(
                    binderMethods: List<InvocableHandlerMethod>,
                ): InitBinderDataBinderFactory =
                    object : ServletRequestDataBinderFactory(binderMethods, webBindingInitializer) {
                        override fun createBinderInstance(
                            target: Any?,
                            objectName: String,
                            request: NativeWebRequest,
                        ): ServletRequestDataBinder = SnakeCaseRequestDataBinder(target, objectName)
                    }
            }
    }
}

// Spring의 기본 바인더(요청 값, 그다음 URI 변수·헤더)에 snake_case 별칭을 더한다
class SnakeCaseRequestDataBinder(target: Any?, objectName: String) :
    ExtendedServletRequestDataBinder(target, objectName) {

    // 생성자 바인딩(Kotlin data class): 이름 idToken으로 찾다가 없으면 camelCase로 바꾸면 idToken이 되는 요청 이름(id_token)으로 찾는다
    override fun construct(request: ServletRequest) {
        construct(SnakeCaseValueResolver(createValueResolver(request)))
    }

    // setter 바인딩: 요청 이름 id_token을 idToken으로도 넣는다. 같은 camelCase 이름이 이미 있으면 넣지 않는다.
    // URI 변수·헤더(super)보다 먼저 넣어 요청 값이 그보다 앞선다는 Spring의 순서를 지킨다
    override fun addBindValues(mpvs: MutablePropertyValues, request: ServletRequest) {
        mpvs.propertyValues.forEach { value ->
            val camel = snakeToCamel(value.name)
            if (camel != value.name && !mpvs.contains(camel)) mpvs.add(camel, value.value)
        }
        super.addBindValues(mpvs, request)
    }

    private class SnakeCaseValueResolver(private val delegate: DataBinder.ValueResolver) : DataBinder.ValueResolver {

        override fun resolveValue(name: String, paramType: Class<*>): Any? = delegate.resolveValue(name, paramType)
            ?: delegate.names.firstOrNull { it != name && snakeToCamel(it) == name }
                ?.let { delegate.resolveValue(it, paramType) }

        // 중첩 객체·목록 생성자 바인딩이 이름 목록으로 값이 있는지 본다. camelCase 별칭도 보이게 한다
        override fun getNames(): Set<String> = delegate.names + delegate.names.map(::snakeToCamel)
    }
}

// id_token → idToken. 밑줄이 없거나 Spring 바인더의 표지(_필드·!필드)로 시작하는 이름은 그대로 둔다
internal fun snakeToCamel(name: String): String {
    if ('_' !in name || name.startsWith('_') || name.startsWith('!')) return name
    val parts = name.split('_').filter { it.isNotEmpty() }
    return parts.first() + parts.drop(1).joinToString("") { it.replaceFirstChar(Char::uppercaseChar) }
}
