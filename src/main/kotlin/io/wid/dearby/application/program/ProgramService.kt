package io.wid.dearby.application.program

import io.wid.dearby.application.organization.OrganizationService
import io.wid.dearby.application.program.required.ProgramRepository
import io.wid.dearby.application.tag.TagService
import io.wid.dearby.application.upload.UploadService
import io.wid.dearby.domain.ConflictException
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.NotFoundException
import io.wid.dearby.domain.ServiceUnavailableException
import io.wid.dearby.domain.UpstreamFailedException
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.organization.OrganizationId
import io.wid.dearby.domain.program.Program
import io.wid.dearby.domain.program.ProgramId
import io.wid.dearby.domain.upload.UploadPurpose
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

// 프로그램(docs/api/program.md, #94): 공개 조회와 관리자의 만들기·고치기·지우기. organization(여는 조직의 요약)과
// tag(붙인 태그의 이름)를 한 방향으로 부르고 그쪽은 program을 모른다. 바꾸는 규칙은 Program의 메서드에 있고 여기서는
// 불러오기·잠금, 메서드 부르기, 저장과 트랜잭션만 한다(#35). 없는 조직·태그는 DB 외래 키가 막는다(저장소가 400으로 바꾼다).
// 조회는 프로그램, 조직, 태그를 차례로 읽으므로 한 시점의 DB를 보게 한다(REPEATABLE_READ): 그 사이에 프로그램을 다른 조직으로
// 옮기고 옛 조직을 지워도 읽은 프로그램의 조직과 태그는 늘 찾는다. 격리 수준은 트랜잭션을 여는 쪽이 정하므로, 다른 서비스가
// 자기 트랜잭션 안에서 이 조회를 부를 때는 그쪽이 REPEATABLE_READ로 열어야 한다.
// 올린 커버·로고(#130)는 만들기·고치기가 UploadService.attachAndSave로 붙여 그 공개 주소를 저장한다. 그래서 그 둘에는
// @Transactional을 붙이지 않고 attachAndSave가 트랜잭션을 연다(붙이기는 트랜잭션과 행 잠금 밖에서 한다)
@Service
class ProgramService(
    private val programRepository: ProgramRepository,
    private val organizationService: OrganizationService,
    private val tagService: TagService,
    private val uploadService: UploadService,
) {

    /**
     * id로 찾은 프로그램.
     * @throws NotFoundException 없는 프로그램일 때
     */
    @Throws(NotFoundException::class)
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun get(id: ProgramId): ProgramView = view(programRepository.findById(id) ?: throw notFound(id))

    /**
     * 이름 순 목록의 한 쪽(page는 0부터)과 전체 프로그램 수.
     * @throws InvalidInputException page가 음수이거나 size가 1~100 밖일 때
     */
    @Throws(InvalidInputException::class)
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun list(page: Int, size: Int): ProgramPage = page(null, offsetOf(page, size), size)

    /**
     * 그 조직에 바로 딸린 프로그램의 이름 순 목록 한 쪽과 전체 수. 하위 조직의 프로그램은 넣지 않는다.
     * @throws InvalidInputException page가 음수이거나 size가 1~100 밖일 때
     * @throws NotFoundException 없는 조직일 때
     */
    @Throws(InvalidInputException::class, NotFoundException::class)
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun listByOrganization(organizationId: OrganizationId, page: Int, size: Int): ProgramPage {
        val offset = offsetOf(page, size)
        if (organizationId !in organizationService.find(listOf(organizationId))) {
            throw NotFoundException("조직을 찾을 수 없습니다", "Organization not found: $organizationId")
        }
        return page(organizationId, offset, size)
    }

    /**
     * 프로그램을 만든다. id와 만든 시각은 서버가 정한다. 커버·로고를 업로드 id로 보냈으면 그 파일(PROGRAM_COVER·PROGRAM_LOGO,
     * userId가 올린 것만)을 붙인다.
     * @throws InvalidInputException 값이 규칙에 맞지 않을 때, 조직이나 태그가 없을 때, 같은 업로드 id를 두 칸에 넣었을 때,
     * 파일을 붙이지 못했을 때(UPLOAD_NOT_FOUND·UPLOAD_MISMATCH)
     * @throws ConflictException 그 조직에 같은 이름의 프로그램이 있을 때(PROGRAM_NAME_TAKEN)
     * @throws UpstreamFailedException 파일을 붙이다 저장소 호출이 실패했을 때
     * @throws ServiceUnavailableException 업로드 id를 보냈는데 파일 저장소 설정이 없을 때(STORAGE_DISABLED)
     */
    @Throws(
        InvalidInputException::class,
        ConflictException::class,
        UpstreamFailedException::class,
        ServiceUnavailableException::class,
    )
    fun create(userId: UserId, programDraft: ProgramDraft): ProgramView =
        uploadService.attachAndSave(userId, uploads(programDraft)) { attached ->
            val program = with(programDraft) {
                Program.create(
                    UUID.randomUUID(),
                    organizationId,
                    name,
                    kind,
                    description,
                    brandColor,
                    cover?.toImage(attached),
                    logo?.toImage(attached),
                    websiteUrl,
                    tagIds,
                )
            }
            programRepository.create(program, now())
            view(program)
        }

    /**
     * 프로그램의 값을 모두 바꾼다. 프로그램 행을 잠그고 읽으므로 동시에 고쳐도 차례로 저장된다. 커버·로고는 만들기와 같다.
     * 바뀐 옛 커버·로고의 공개 파일은 저장소에 남는다(삭제 권한이 없다).
     * @throws NotFoundException 없는 프로그램일 때
     * @throws InvalidInputException 만들기와 같다
     * @throws ConflictException 그 조직에 같은 이름의 다른 프로그램이 있을 때(PROGRAM_NAME_TAKEN)
     * @throws UpstreamFailedException 파일을 붙이다 저장소 호출이 실패했을 때
     * @throws ServiceUnavailableException 업로드 id를 보냈는데 파일 저장소 설정이 없을 때(STORAGE_DISABLED)
     */
    @Throws(
        NotFoundException::class,
        InvalidInputException::class,
        ConflictException::class,
        UpstreamFailedException::class,
        ServiceUnavailableException::class,
    )
    fun update(userId: UserId, id: ProgramId, programDraft: ProgramDraft): ProgramView =
        uploadService.attachAndSave(userId, uploads(programDraft)) { attached ->
            val current = programRepository.findForUpdate(id) ?: throw notFound(id)
            val program = with(programDraft) {
                current.edit(
                    organizationId,
                    name,
                    kind,
                    description,
                    brandColor,
                    cover?.toImage(attached),
                    logo?.toImage(attached),
                    websiteUrl,
                    tagIds,
                )
            }
            programRepository.update(program, now())
            view(program)
        }

    /**
     * 프로그램을 지운다. 붙인 태그도 함께 지워진다(태그 사전의 태그는 남는다).
     * @throws NotFoundException 없는 프로그램일 때
     * @throws ConflictException 이 프로그램에 활동이 있을 때(HAS_ACTIVITIES)
     */
    @Throws(NotFoundException::class, ConflictException::class)
    @Transactional
    fun delete(id: ProgramId) {
        if (!programRepository.delete(id)) throw notFound(id)
    }

    private fun uploads(programDraft: ProgramDraft) = listOfNotNull(
        programDraft.cover?.uploadId?.let { it to UploadPurpose.PROGRAM_COVER },
        programDraft.logo?.uploadId?.let { it to UploadPurpose.PROGRAM_LOGO },
    )

    private fun page(organizationId: OrganizationId?, offset: Long, size: Int) = ProgramPage(
        views(programRepository.findPage(organizationId, offset, size)),
        programRepository.count(organizationId),
    )

    private fun view(program: Program) = views(listOf(program)).single()

    // 목록의 프로그램마다 조직 요약과 태그 이름을 한 번씩 읽어 붙인다. 조직과 태그는 외래 키가 있어 늘 찾는다
    // (만들기·고치기는 방금 쓴 행의 외래 키가 그 조직·태그를 잡고 있다)
    private fun views(programs: List<Program>): List<ProgramView> {
        val organizations = organizationService.find(programs.map { it.organizationId })
        val tags = tagService.find(programs.flatMap { it.tagIds })
        return programs.map { program ->
            ProgramView(
                program,
                organizations.getValue(program.organizationId),
                program.tagIds.map(tags::getValue),
            )
        }
    }

    // 쪽 번호·크기를 확인하고 그 쪽 첫 프로그램의 위치를 돌려준다(목록·조직별 목록 공통)
    private fun offsetOf(page: Int, size: Int): Long {
        if (page < 0) throw InvalidInputException("요청 값이 올바르지 않습니다: page")
        if (size !in 1..MAX_PAGE_SIZE) throw InvalidInputException("요청 값이 올바르지 않습니다: size")
        return page.toLong() * size
    }

    private fun now() = OffsetDateTime.now(ZoneOffset.UTC)

    private fun notFound(id: ProgramId) = NotFoundException("프로그램을 찾을 수 없습니다", "Program not found: $id")

    private companion object {
        const val MAX_PAGE_SIZE = 100
    }
}
