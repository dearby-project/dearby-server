package io.wid.dearby.application.tag.required

import io.wid.dearby.domain.ConflictException
import io.wid.dearby.domain.tag.Tag
import io.wid.dearby.domain.tag.TagId
import java.time.OffsetDateTime

// 태그 사전 저장소. 구현은 adaptor/persistence
interface TagRepository {

    // 이름 순 목록에서 offset번째부터 limit개
    fun findPage(offset: Long, limit: Int): List<Tag>

    fun count(): Int

    // ids 가운데 있는 태그만. 순서는 없다
    fun findAll(ids: Collection<TagId>): List<Tag>

    // 모든 태그를 이름 순으로(분야 목록, #106)
    fun findAll(): List<Tag>

    /**
     * 태그를 저장한다. 만든 시각은 application이 정해 넘긴다.
     * @throws ConflictException 같은 이름의 태그가 있을 때(TAG_NAME_TAKEN)
     */
    @Throws(ConflictException::class)
    fun create(tag: Tag, createdAt: OffsetDateTime)

    /**
     * 태그의 이름을 바꾼다. 없는 태그면 false.
     * @throws ConflictException 같은 이름의 다른 태그가 있을 때(TAG_NAME_TAKEN)
     */
    @Throws(ConflictException::class)
    fun update(tag: Tag): Boolean

    /**
     * 태그를 지운다. 없는 태그면 false.
     * @throws ConflictException 이 태그를 붙인 곳(프로그램)이 있을 때(TAG_IN_USE)
     */
    @Throws(ConflictException::class)
    fun delete(id: TagId): Boolean
}
