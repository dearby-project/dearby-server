package io.wid.dearby.application.rank

import io.wid.dearby.application.rank.required.RankCategoryRepository
import io.wid.dearby.domain.ConflictException
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.LocalizedText
import io.wid.dearby.domain.NotFoundException
import io.wid.dearby.domain.rank.RankCategory
import io.wid.dearby.domain.rank.RankCategoryId
import io.wid.dearby.domain.rank.RankCategoryPath
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

// 직급 분류(docs/api/rank-category.md, #225): 공개 나무와 관리자의 만들기·고치기·지우기. 직무 분류(application/job)와 같은 모양이고
// 다른 도메인을 참조하지 않는다. 고르는 도메인(profile의 현직업, #227)과 조직에서 쓸 직급(organizationrank, #231)이 이 서비스를 한 방향으로 부른다.
// 칸 규칙과 순환 확인은 RankCategory에 있다(#35). 짧은 목록이라 나무·조상 사슬은 모두 읽어 메모리에서 만든다.
// 같은 이름, 아래 분류가 있거나 고른 사람이 있는 분류의 삭제는 DB 제약이 막는다(저장소가 409로 바꾼다)
@Service
class RankCategoryService(private val rankCategoryRepository: RankCategoryRepository) {

    // 맨 위 단계부터의 나무. 형제는 position 순, 같으면 한국어 이름 순
    @Transactional(readOnly = true)
    fun tree(): List<RankCategoryNode> =
        nodes(rankCategoryRepository.findAll().groupBy(RankCategory::parentId), null, emptySet())

    // id 분류를 뿌리로 한 나무 조각(아래 분류 포함). 없는 분류면 null. 조직에서 쓸 직급(organizationrank)이 부른다
    @Transactional(readOnly = true)
    fun subtree(id: RankCategoryId): RankCategoryNode? {
        val rows = rankCategoryRepository.findAll()
        val root = rows.firstOrNull { it.id == id } ?: return null
        return RankCategoryNode(root, nodes(rows.groupBy(RankCategory::parentId), id, setOf(id)))
    }

    // ids 가운데 있는 분류를 조상 사슬과 함께 id로 찾게 둔다(고른 도메인이 이름·사슬을 채우고 있는지 확인할 때 쓴다). 없는 id는 빠진다
    @Transactional(readOnly = true)
    fun findPaths(ids: Collection<RankCategoryId>): Map<RankCategoryId, RankCategoryPath> {
        if (ids.isEmpty()) return emptyMap()
        val rows = rankCategoryRepository.findAll().associateBy { it.id }
        return ids.distinct().mapNotNull(rows::get).associate {
            it.id to RankCategoryPath(it, pathUpFrom(it.parentId, rows))
        }
    }

    /**
     * 분류를 만든다. id와 만든 시각은 서버가 정한다.
     * @throws InvalidInputException 칸이 규칙에 맞지 않을 때, 부모가 없을 때
     * @throws ConflictException 같은 부모 아래 같은 한국어 이름이 있을 때(RANK_CATEGORY_NAME_TAKEN)
     */
    @Throws(InvalidInputException::class, ConflictException::class)
    @Transactional
    fun create(
        parentId: RankCategoryId?,
        name: LocalizedText,
        position: Int,
        aliases: List<String>?,
    ): RankCategoryPath {
        val path = parentPath(parentId)
        val category = RankCategory.create(
            UUID.randomUUID(),
            name,
            position,
            aliases.orEmpty(),
        ).moveUnder(parentId, path)
        rankCategoryRepository.create(category, OffsetDateTime.now(ZoneOffset.UTC))
        return RankCategoryPath(category, path)
    }

    /**
     * 분류의 부모·이름·순서·별칭을 바꾼다(전체 바꾸기. 별칭을 빼면(null) 있던 별칭을 그대로 두고 빈 목록이면 비운다).
     * id는 그대로다. 부모를 바꾸면 계층 잠금을 먼저 잡고 순환을 본다.
     * @throws InvalidInputException 칸이 규칙에 맞지 않을 때, 부모가 없을 때, 자기 자신이나 그 아래 분류를 부모로 고를 때
     * @throws NotFoundException 없는 분류일 때
     * @throws ConflictException 같은 부모 아래 같은 한국어 이름의 다른 분류가 있을 때(RANK_CATEGORY_NAME_TAKEN)
     */
    @Throws(InvalidInputException::class, NotFoundException::class, ConflictException::class)
    @Transactional
    fun update(
        id: RankCategoryId,
        parentId: RankCategoryId?,
        name: LocalizedText,
        position: Int,
        aliases: List<String>?,
    ): RankCategoryPath {
        if (parentId != null) rankCategoryRepository.lockHierarchy()
        val current = rankCategoryRepository.findForUpdate(id) ?: throw notFound(id)
        val path = parentPath(parentId)
        val category = RankCategory.create(id, name, position, aliases ?: current.aliases).moveUnder(parentId, path)
        rankCategoryRepository.update(category)
        return RankCategoryPath(category, path)
    }

    /**
     * 분류를 지운다.
     * @throws NotFoundException 없는 분류일 때
     * @throws ConflictException 아래 분류가 있을 때(HAS_CHILDREN), 현직업으로 고른 사람이 있을 때(RANK_CATEGORY_IN_USE),
     * 조직에 붙었거나 종류 기본값일 때(RANK_CATEGORY_ATTACHED, #231)
     */
    @Throws(NotFoundException::class, ConflictException::class)
    @Transactional
    fun delete(id: RankCategoryId) {
        if (!rankCategoryRepository.delete(id)) throw notFound(id)
    }

    // parentId 아래 분류들의 나무(형제는 findAll 순서). 저장된 계층이 어긋나 같은 분류를 다시 만나도 멈춘다
    private fun nodes(
        children: Map<RankCategoryId?, List<RankCategory>>,
        parentId: RankCategoryId?,
        seen: Set<RankCategoryId>,
    ): List<RankCategoryNode> = children[parentId].orEmpty().filter { it.id !in seen }
        .map { RankCategoryNode(it, nodes(children, it.id, seen + it.id)) }

    // 맨 위부터 parentId 분류까지(없는 부모면 빈 목록이고 저장할 때 외래 키가 400으로 막는다)
    private fun parentPath(parentId: RankCategoryId?): List<RankCategory> {
        if (parentId == null) return emptyList()
        val rows = rankCategoryRepository.findAll().associateBy { it.id }
        return pathUpFrom(parentId, rows)
    }

    // id 분류부터 맨 위까지 거슬러 올라가 맨 위가 앞에 오게 돌려준다(마지막이 id 분류, id가 null이면 빈 목록).
    // 저장된 계층이 어긋나 같은 분류를 다시 만나도 멈춘다
    private fun pathUpFrom(id: RankCategoryId?, rows: Map<RankCategoryId, RankCategory>): List<RankCategory> {
        val path = ArrayDeque<RankCategory>()
        var nextId = id
        while (nextId != null && path.none { it.id == nextId }) {
            val next = rows[nextId] ?: break
            path.addFirst(next)
            nextId = next.parentId
        }
        return path.toList()
    }

    private fun notFound(id: RankCategoryId) = NotFoundException("직급 분류를 찾을 수 없습니다", "Rank category not found: $id")
}

// 나무의 분류 하나와 그 아래 분류들(position 순)
data class RankCategoryNode(val category: RankCategory, val children: List<RankCategoryNode>)
