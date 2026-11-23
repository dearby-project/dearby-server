package io.wid.dearby.application.collection

import io.wid.dearby.application.program.ProgramDraft
import io.wid.dearby.application.program.ProgramService
import io.wid.dearby.domain.ConflictException
import io.wid.dearby.domain.ForbiddenException
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.NotFoundException
import io.wid.dearby.domain.collection.CandidateStatus
import io.wid.dearby.domain.collection.CollectionCandidate
import io.wid.dearby.domain.collection.CollectionSettings
import io.wid.dearby.domain.program.ProgramIntro
import io.wid.dearby.domain.program.ProgramKind
import io.wid.dearby.domain.user.User
import org.springframework.stereotype.Service
import java.util.UUID

// 수집 대상 후보의 운영자 확인(docs/api/collection.md "후보 확인"): 시리즈로 만들기(승인) · 버리기.
// 승인은 기존 프로그램 만들기(ProgramService.create)와 수집 설정 저장(CollectionService.saveSettings)을 그대로 부른다.
// 프로그램 만들기는 자기 트랜잭션에서 돈다(업로드를 붙이는 쪽, README "upload"). 그래서 이 서비스는 트랜잭션을 열지 않고
// 만든 뒤 후보를 APPROVED로 적는다(그사이 다른 운영자가 같은 후보를 승인하면 같은 이름이라 409 PROGRAM_NAME_TAKEN)
@Service
class CollectionCandidateService(
    private val discoveryService: CollectionDiscoveryService,
    private val programService: ProgramService,
    private val collectionService: CollectionService,
) {

    // 승인할 때 고칠 값. 빼면 후보의 값 · 기본값(수집 켬, 7일, 출처 = 공식 사이트, 확인 없이 공개 꺼짐, 바로 수집하지 않음)
    data class Approval(
        val name: String?,
        val kind: ProgramKind?,
        val websiteUrl: String?,
        val description: String?,
        val enabled: Boolean?,
        val intervalDays: Int?,
        val sourceUrls: List<String>?,
        val autoPublish: Boolean?,
        val collectNow: Boolean?,
    )

    /**
     * 후보를 시리즈로 만들고 수집을 켠다.
     * @throws NotFoundException 없는 후보일 때
     * @throws ConflictException 확인 대기가 아닐 때(CANDIDATE_NOT_PENDING), 같은 이름의 프로그램이 있을 때(PROGRAM_NAME_TAKEN)
     * @throws InvalidInputException 프로그램 · 수집 설정 값이 틀릴 때
     */
    @Throws(NotFoundException::class, ConflictException::class, InvalidInputException::class, ForbiddenException::class)
    fun approve(admin: User, id: UUID, approval: Approval): CollectionCandidate {
        val candidate = discoveryService.pendingCandidate(id)
        val website = approval.websiteUrl?.trim()?.ifEmpty { null } ?: candidate.websiteUrl
        val program = programService.create(
            admin,
            ProgramDraft(
                organizationId = candidate.organizationId,
                name = approval.name?.trim()?.ifEmpty { null } ?: candidate.name,
                kind = approval.kind ?: candidate.kind,
                description = approval.description?.trim()?.ifEmpty { null } ?: candidate.description,
                brandColor = null,
                cover = null,
                logo = null,
                websiteUrl = website,
                tagIds = emptyList(),
                visibility = null,
                intro = ProgramIntro.NONE,
            ),
        ).program
        collectionService.saveSettings(
            program.id,
            approval.enabled ?: true,
            approval.intervalDays ?: CollectionSettings.DEFAULT_INTERVAL_DAYS,
            approval.sourceUrls ?: listOf(website),
            approval.autoPublish ?: false,
            admin.id,
        )
        val approved = discoveryService.decide(id, CandidateStatus.APPROVED, program.id, admin.id)
        if (approval.collectNow == true) collectionService.requestNow(program.id, admin.id)
        return approved
    }

    /**
     * 후보를 버린다. 같은 후보(이름 · 공식 사이트 열쇠)는 다시 올라오지 않는다.
     * @throws NotFoundException 없는 후보일 때
     * @throws ConflictException 확인 대기가 아닐 때(CANDIDATE_NOT_PENDING)
     */
    @Throws(NotFoundException::class, ConflictException::class)
    fun dismiss(admin: User, id: UUID): CollectionCandidate =
        discoveryService.decide(id, CandidateStatus.DISMISSED, null, admin.id)
}
