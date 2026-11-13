package io.wid.dearby.adaptor.persistence

import io.wid.dearby.adaptor.persistence.jooq.tables.records.TagsRecord
import io.wid.dearby.adaptor.persistence.jooq.tables.references.TAGS
import io.wid.dearby.application.tag.required.TagRepository
import io.wid.dearby.domain.ConflictException
import io.wid.dearby.domain.tag.Tag
import io.wid.dearby.domain.tag.TagId
import org.jooq.DSLContext
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime

// 태그 사전(tags). 같은 이름(유일 색인) 위반은 제약 이름으로 가려 409로 바꾼다. 지우기의 무결성 위반은 태그를 가리키는 외래 키뿐이라
// (지금은 program_tags) 어느 제약이든 쓰이는 태그로 본다: 뒤에 태그를 가리키는 표가 늘어도 여기를 고치지 않는다
@Repository
class JooqTagRepository(private val dslContext: DSLContext) : TagRepository {

    // 이름 정렬은 열의 ICU 한국어 정렬을 따른다. 같은 이름이 없어(유일 색인) 쪽을 넘겨도 순서가 흔들리지 않는다
    override fun findPage(offset: Long, limit: Int): List<Tag> = dslContext.selectFrom(TAGS)
        .orderBy(TAGS.NAME)
        .limit(limit)
        .offset(offset)
        .fetch { it.toTag() }

    override fun count(): Int = dslContext.fetchCount(TAGS)

    override fun findAll(ids: Collection<TagId>): List<Tag> =
        dslContext.selectFrom(TAGS).where(TAGS.ID.`in`(ids)).fetch { it.toTag() }

    override fun findAll(): List<Tag> = dslContext.selectFrom(TAGS).orderBy(TAGS.NAME).fetch { it.toTag() }

    override fun create(tag: Tag, createdAt: OffsetDateTime) {
        nameChecked(tag) {
            dslContext.insertInto(TAGS)
                .set(TAGS.ID, tag.id)
                .set(TAGS.NAME, tag.name)
                .set(TAGS.CREATED_AT, createdAt)
                .execute()
        }
    }

    override fun update(tag: Tag): Boolean = nameChecked(tag) {
        dslContext.update(TAGS).set(TAGS.NAME, tag.name).where(TAGS.ID.eq(tag.id)).execute() == 1
    }

    override fun delete(id: TagId): Boolean = try {
        dslContext.deleteFrom(TAGS).where(TAGS.ID.eq(id)).execute() == 1
    } catch (e: DataIntegrityViolationException) {
        throw ConflictException(
            "쓰이고 있는 태그는 지울 수 없습니다. 붙인 곳에서 먼저 떼어 주세요",
            "Tag in use: $id (${constraintOf(e)})",
            "TAG_IN_USE",
        )
    }

    private fun <T> nameChecked(tag: Tag, write: () -> T): T = try {
        write()
    } catch (e: DataIntegrityViolationException) {
        if (constraintOf(e) != NAME_KEY) throw e
        throw ConflictException("같은 이름의 태그가 이미 있습니다", "Tag name taken: ${tag.name}", "TAG_NAME_TAKEN")
    }

    private fun TagsRecord.toTag() = Tag(id = id!!, name = name!!)

    private companion object {
        const val NAME_KEY = "tags_name_key"
    }
}
