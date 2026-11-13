package io.wid.dearby.application.tag

import io.wid.dearby.application.tag.required.TagRepository
import io.wid.dearby.domain.ConflictException
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.NotFoundException
import io.wid.dearby.domain.tag.Tag
import io.wid.dearby.domain.tag.TagId
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

// 태그 사전(docs/api/program.md "태그", #94): 공개 목록과 관리자의 만들기·이름 바꾸기·지우기. 다른 도메인을 참조하지 않고,
// 태그를 붙이는 도메인(program)이 이 서비스를 한 방향으로 부른다. 이름 규칙은 Tag에 있다(#35).
// 같은 이름과 쓰이는 태그 지우기는 DB 제약이 막는다(저장소가 409로 바꾼다)
@Service
class TagService(private val tagRepository: TagRepository) {

    /**
     * 이름 순 목록의 한 쪽(page는 0부터)과 전체 태그 수.
     * @throws InvalidInputException page가 음수이거나 size가 1~100 밖일 때
     */
    @Throws(InvalidInputException::class)
    @Transactional(readOnly = true)
    fun list(page: Int, size: Int): TagPage {
        if (page < 0) throw InvalidInputException("요청 값이 올바르지 않습니다: page")
        if (size !in 1..MAX_PAGE_SIZE) throw InvalidInputException("요청 값이 올바르지 않습니다: size")
        return TagPage(tagRepository.findPage(page.toLong() * size, size), tagRepository.count())
    }

    // 모든 태그를 이름 순으로. 분야 목록(#106)이 쓴다. 필터 구성(#98)이 생기면 그 분야 섹션의 태그로 좁힌다
    @Transactional(readOnly = true)
    fun all(): List<Tag> = tagRepository.findAll()

    // ids 가운데 있는 태그를 id로 찾게 둔다(태그를 붙인 도메인이 이름을 채울 때 쓴다). 없는 id는 빠진다
    @Transactional(readOnly = true)
    fun find(ids: Collection<TagId>): Map<TagId, Tag> =
        if (ids.isEmpty()) emptyMap() else tagRepository.findAll(ids).associateBy { it.id }

    /**
     * 태그를 만든다. id와 만든 시각은 서버가 정한다.
     * @throws InvalidInputException 이름이 규칙에 맞지 않을 때
     * @throws ConflictException 같은 이름의 태그가 있을 때(TAG_NAME_TAKEN)
     */
    @Throws(InvalidInputException::class, ConflictException::class)
    @Transactional
    fun create(name: String): Tag {
        val tag = Tag.create(UUID.randomUUID(), name)
        tagRepository.create(tag, OffsetDateTime.now(ZoneOffset.UTC))
        return tag
    }

    /**
     * 태그의 이름을 바꾼다. id는 그대로라 이 태그를 붙인 프로그램은 새 이름으로 보인다.
     * @throws InvalidInputException 이름이 규칙에 맞지 않을 때
     * @throws NotFoundException 없는 태그일 때
     * @throws ConflictException 같은 이름의 다른 태그가 있을 때(TAG_NAME_TAKEN)
     */
    @Throws(InvalidInputException::class, NotFoundException::class, ConflictException::class)
    @Transactional
    fun rename(id: TagId, name: String): Tag {
        val tag = Tag.create(id, name)
        if (!tagRepository.update(tag)) throw notFound(id)
        return tag
    }

    /**
     * 태그를 지운다.
     * @throws NotFoundException 없는 태그일 때
     * @throws ConflictException 이 태그를 붙인 프로그램이 있을 때(TAG_IN_USE)
     */
    @Throws(NotFoundException::class, ConflictException::class)
    @Transactional
    fun delete(id: TagId) {
        if (!tagRepository.delete(id)) throw notFound(id)
    }

    private fun notFound(id: TagId) = NotFoundException("태그를 찾을 수 없습니다", "Tag not found: $id")

    private companion object {
        const val MAX_PAGE_SIZE = 100
    }
}
