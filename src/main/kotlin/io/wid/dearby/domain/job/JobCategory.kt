package io.wid.dearby.domain.job

import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.LocalizedText
import java.text.Normalizer
import java.util.UUID

typealias JobCategoryId = UUID

// 직무 분류(docs/api/job-category.md, fixabley/dearby-server#139): 계층 나무 하나. parentId가 null이면 맨 위 단계(직군: 개발, 디자인 …),
// 그 아래가 직무(백엔드, iOS …)이고 더 깊은 단계도 둘 수 있다(조직의 상위·하위 구조와 같다, 서버는 깊이를 막지 않고 순환만 막는다).
// 운영자가 관리하고 프로필의 현직업(조직과 짝)과 희망 직무가 어느 깊이든 하나를 고른다. 다른 도메인을 참조하지 않는다.
// 불변이고 칸 규칙은 init이 보므로 copy로도 어길 수 없다(#35). position은 형제 사이에서 보일 순서(작은 것부터, 같으면 한국어 이름 순)다.
// 이름은 언어마다 둔다(한국어 필수, 영어 선택, 2026-11-11 사용자 결정). 언어마다 같은 규칙(앞뒤 공백 없음, 30자까지, 한 줄)을 본다.
// 별칭(#173)은 고르기 화면 검색 전용 글이다: 한국어 · 영어를 가르지 않은 한 목록이고 하나는 이름과 같은 규칙에 노드당 20개까지다
data class JobCategory(
    val id: JobCategoryId,
    val parentId: JobCategoryId?,
    val name: LocalizedText,
    val position: Int,
    val aliases: List<String> = emptyList(),
) {
    init {
        if (!isValidName(name.ko)) throw InvalidInputException("요청 값이 올바르지 않습니다: name.ko")
        if (name.en != null && !isValidName(name.en)) throw InvalidInputException("요청 값이 올바르지 않습니다: name.en")
        if (position < 0) throw InvalidInputException("요청 값이 올바르지 않습니다: position")
        if (aliases.size > ALIASES_MAX_COUNT || !aliases.all(::isValidName)) {
            throw InvalidInputException("요청 값이 올바르지 않습니다: aliases")
        }
        if (parentId == id) throw InvalidInputException("요청 값이 올바르지 않습니다: parentId")
    }

    // parentId 아래로 옮긴 분류(null이면 맨 위). parentPath는 맨 위부터 새 부모까지의 분류로 application이 계층을 잠근 뒤 모아 넘긴다.
    // 그 안에 이 분류가 있으면 자기 자신이나 자손 아래로 옮기는 것이라 거절한다
    fun moveUnder(parentId: JobCategoryId?, parentPath: List<JobCategory>): JobCategory {
        if (parentPath.any { it.id == id }) {
            throw InvalidInputException(
                "자기 자신이나 그 아래 분류를 부모로 고를 수 없습니다",
                "Job category cycle: $id under $parentId",
            )
        }
        return copy(parentId = parentId)
    }

    companion object {
        // 요청 DTO의 형식 검사도 이 값을 쓴다(인가보다 먼저 400)
        const val NAME_MAX_LENGTH = 30 // job_categories.name의 언어마다, 별칭 하나
        const val ALIASES_MAX_COUNT = 20 // job_categories.aliases

        // 언어마다 이름의 앞뒤 공백을 지우고 한글을 조합형(NFC)으로 맞춘 분류(태그 이름과 같다: 풀어 쓴 자모가 같은 이름 검사를 비켜 가지 않게).
        // 영어가 비면(운영 화면이 빈 글을 보낸 것) 영어 없음으로 둔다.
        // id는 application이 정하고 고치기는 같은 id로 다시 만든다. 부모는 moveUnder로 확인한 뒤 둔다
        // 별칭도 같게 맞추고 빈 글은 버리며 대소문자 무시 중복은 앞의 것만 남긴다
        fun create(
            id: JobCategoryId,
            name: LocalizedText,
            position: Int,
            aliases: List<String> = emptyList(),
        ): JobCategory {
            val normalized = name.map { Normalizer.normalize(it, Normalizer.Form.NFC).trim() }
            val normalizedAliases = aliases.map { Normalizer.normalize(it, Normalizer.Form.NFC).trim() }
                .filter { it.isNotEmpty() }.distinctBy { it.lowercase() }
            return JobCategory(
                id,
                null,
                normalized.copy(
                    en = normalized.en?.ifEmpty {
                        null
                    },
                ),
                position,
                normalizedAliases,
            )
        }

        private fun isValidName(name: String) = name.isNotEmpty() &&
            name == name.trim() &&
            name.codePointCount(0, name.length) <= NAME_MAX_LENGTH &&
            name.none { it.isISOControl() }
    }
}

// 분류 하나와 맨 위부터 바로 위 부모까지의 조상 사슬(조직의 ancestors와 같은 차례)
data class JobCategoryPath(val category: JobCategory, val ancestors: List<JobCategory>) {
    val ancestorIds: Set<JobCategoryId> get() = ancestors.mapTo(HashSet()) { it.id }
}
