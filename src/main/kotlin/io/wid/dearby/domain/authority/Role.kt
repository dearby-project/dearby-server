package io.wid.dearby.domain.authority

import io.wid.dearby.domain.ConflictException
import io.wid.dearby.domain.InvalidInputException
import java.text.Normalizer
import java.util.UUID

typealias RoleId = UUID

// 역할: 이름과 권한 묶음(#136). scope는 정의한 범위이고 그 범위와 아래에서 부여할 수 있다. 권한이 없는 역할은 이름표다(멘토, 수강생).
// 개설자 역할(founder)은 시스템 역할 하나다: 범위가 없고(어디서나 보인다) 권한은 늘 전체 목록이며 고치거나 지울 수 없다.
// 불변이고 칸 규칙은 init이 본다
data class Role(
    val id: RoleId,
    val scope: Scope?,
    val name: String,
    val founder: Boolean,
    val permissions: Set<Permission>,
) {
    init {
        requireValid(name.isNotEmpty() && name == name.trim() && name.length <= NAME_MAX_LENGTH, "name")
        requireValid(founder == (scope == null), "scope")
        requireValid(founder || permissions.all { scope!!.level.accepts(it) }, "permissions")
    }

    // 이 역할이 주는 권한. 개설자는 전체 목록이다(그 범위에서 뜻을 가지는 것만 실제로 쓰인다: 프로그램 개설자의 program.create는
    // 조직 범위의 판정에 쓰이지 않는다)
    val granted: Set<Permission> get() = if (founder) Permission.entries.toSet() else permissions

    // 이름과 권한을 바꾼 역할. 개설자는 고칠 수 없다
    fun edit(name: String, permissions: Set<Permission>): Role {
        requireNotFounder()
        return create(id, scope!!, name, permissions)
    }

    fun requireNotFounder() {
        if (founder) throw ConflictException("개설자 역할은 고치거나 지울 수 없습니다", "Founder role is fixed", "FOUNDER_ROLE")
    }

    // 같은 이름인지(대소문자 무시, 한글 조합형으로 맞춘 뒤)
    fun sameName(other: String) = name.lowercase() == normalize(other).lowercase()

    companion object {
        const val NAME_MAX_LENGTH = 30
        val FOUNDER_ID: RoleId = UUID.fromString("00000000-0000-0000-0000-00000000f0de")

        // 앞뒤 공백을 지우고 조합형으로 맞춘다. 정의한 범위의 층에서 뜻이 없는 권한이 있으면 400
        fun create(id: RoleId, scope: Scope, name: String, permissions: Set<Permission>) =
            Role(id, scope, normalize(name), false, permissions)

        private fun normalize(name: String) = Normalizer.normalize(name.trim(), Normalizer.Form.NFC)
    }
}

private fun requireValid(valid: Boolean, field: String) {
    if (!valid) throw InvalidInputException("요청 값이 올바르지 않습니다: $field")
}
