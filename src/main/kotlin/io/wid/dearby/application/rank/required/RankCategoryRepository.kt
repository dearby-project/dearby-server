package io.wid.dearby.application.rank.required

import io.wid.dearby.domain.ConflictException
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.rank.RankCategory
import io.wid.dearby.domain.rank.RankCategoryId
import java.time.OffsetDateTime

// 직급 분류 저장소. 구현은 adaptor/persistence
interface RankCategoryRepository {

    // 모든 분류. 운영자가 관리하는 짧은 목록이라 나무와 조상 사슬은 application이 이것으로 만든다.
    // 순서는 position, 같으면 한국어 이름 순
    fun findAll(): List<RankCategory>

    // 고치기 전에 행을 잠그고 읽는다
    fun findForUpdate(id: RankCategoryId): RankCategory?

    /**
     * 분류를 저장한다. 만든 시각은 application이 정해 넘긴다.
     * @throws InvalidInputException 부모가 없을 때
     * @throws ConflictException 같은 부모 아래 같은 한국어 이름이 있을 때(RANK_CATEGORY_NAME_TAKEN)
     */
    @Throws(InvalidInputException::class, ConflictException::class)
    fun create(category: RankCategory, createdAt: OffsetDateTime)

    /**
     * 분류의 부모·이름·순서·별칭을 바꾼다. findForUpdate로 잠근 분류를 넘긴다.
     * @throws InvalidInputException 부모가 없을 때
     * @throws ConflictException 같은 부모 아래 같은 한국어 이름의 다른 분류가 있을 때(RANK_CATEGORY_NAME_TAKEN)
     */
    @Throws(InvalidInputException::class, ConflictException::class)
    fun update(category: RankCategory)

    /**
     * 분류를 지운다. 없는 분류면 false.
     * @throws ConflictException 아래 분류가 있을 때(HAS_CHILDREN), 현직업으로 고른 사람이 있을 때(RANK_CATEGORY_IN_USE),
     * 조직에 붙었거나 종류 기본값일 때(RANK_CATEGORY_ATTACHED, #231)
     */
    @Throws(ConflictException::class)
    fun delete(id: RankCategoryId): Boolean

    // 트랜잭션이 끝날 때까지 다른 트랜잭션의 부모 바꾸기를 기다리게 한다(순환 확인과 저장 사이에 계층이 바뀌지 않게)
    fun lockHierarchy()
}
