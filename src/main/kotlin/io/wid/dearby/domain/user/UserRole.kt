package io.wid.dearby.domain.user

// ADMIN·USER는 user_roles에 저장한다. DELETED는 저장하지 않고 탈퇴한 계정의 토큰·로그인 응답에만 싣는다(User.grantedRoles, #22)
enum class UserRole {
    ADMIN,
    USER,
    DELETED,
    ;

    // 핸들러 인가 애너테이션(@RolesAllowed)에 쓰는 역할 이름. Kotlin 애너테이션 인자는 const여야 해서 enum 이름과 같은 문자열 상수를 둔다
    object Name {
        const val ADMIN = "ADMIN"
        const val USER = "USER"
        const val DELETED = "DELETED"
    }
}
