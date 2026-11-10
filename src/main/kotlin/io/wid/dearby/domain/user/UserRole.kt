package io.wid.dearby.domain.user

// user_roles에 저장하고 access token·로그인 응답의 roles에 싣는다
enum class UserRole {
    ADMIN,
    USER,
    ;

    // 핸들러 인가 애너테이션(@RolesAllowed)에 쓰는 역할 이름. Kotlin 애너테이션 인자는 const여야 해서 enum 이름과 같은 문자열 상수를 둔다
    object Name {
        const val ADMIN = "ADMIN"
        const val USER = "USER"
    }
}
