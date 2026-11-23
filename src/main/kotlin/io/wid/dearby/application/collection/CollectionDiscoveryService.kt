package io.wid.dearby.application.collection

import io.wid.dearby.application.collection.required.CollectionDiscoveryRepository
import io.wid.dearby.application.collection.required.CollectionDiscoveryRepository.OrganizationInfo
import io.wid.dearby.domain.ConflictException
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.NotFoundException
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.collection.CandidateEvidence
import io.wid.dearby.domain.collection.CandidateStatus
import io.wid.dearby.domain.collection.CollectionCandidate
import io.wid.dearby.domain.collection.DiscoveryKeys
import io.wid.dearby.domain.collection.DiscoveryRun
import io.wid.dearby.domain.collection.DiscoveryRunStatus
import io.wid.dearby.domain.collection.DiscoveryStatus
import io.wid.dearby.domain.collection.DiscoveryTrigger
import io.wid.dearby.domain.collection.OrgDiscovery
import io.wid.dearby.domain.organization.OrganizationId
import io.wid.dearby.domain.program.ProgramKind
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.text.Normalizer
import java.time.Duration
import java.time.OffsetDateTime
import java.util.UUID

// 수집 대상 찾기(docs/api/collection.md "수집 대상 찾기"). 조직마다 한 번 배치가 "조직 이름 + 키워드"로 웹을 검색해
// 그 조직이 여는 시리즈의 후보를 올린다. 이미 있는 시리즈 · 이미 올라온 후보와 같으면 새 후보를 만들지 않고 그것에 잇는다.
// 찾은 것이 하나도 없으면 "찾아 봤지만 없음"으로 두고 다음 찾기에서 제외한다. 실패는 없음으로 치지 않고 다시 시도한다.
// 후보를 시리즈로 만드는 것(승인)은 CollectionCandidateService
@Service
@Suppress("TooManyFunctions") // 배치(가져가기 · 올리기 · 닫기)와 운영자 화면의 쓰임새마다 하나다
class CollectionDiscoveryService(private val store: CollectionDiscoveryRepository) {

    // 배치가 찾기에 쓰는 것
    data class Task(
        val run: DiscoveryRun,
        val organization: OrganizationInfo,
        val candidates: List<CollectionCandidate>,
    )

    // 제출 하나의 결과. NEW: 새 후보, LINKED: 이미 있는 시리즈에 이음, KNOWN: 이미 올라온 후보(확인 대기 · 만듦)와 같음,
    // DISMISSED: 운영자가 버린 후보와 같아 받지 않음(찾은 수에 세지 않는다)
    enum class Outcome { NEW, LINKED, KNOWN, DISMISSED }

    data class Submitted(val outcome: Outcome, val candidate: CollectionCandidate, val programName: String?)

    // 배치가 올리는 후보 하나
    data class Submission(
        val name: String?,
        val kind: String?,
        val websiteUrl: String?,
        val description: String?,
        val recurring: Boolean?,
        val evidence: List<CandidateEvidence>?,
        val evidenceVerified: Boolean?,
        // 배치가 "이 시리즈와 같다"고 가리킨 이미 있는 시리즈(요청의 knownPrograms의 id). 이름이 조금 달라도 그 시리즈에 잇는다
        val existingProgramId: UUID? = null,
    )

    data class Overview(
        val targetCount: Int,
        val statusCounts: Map<DiscoveryStatus, Int>,
        val excludedCount: Int,
        val candidateCounts: Map<CandidateStatus, Int>,
        val keywords: CollectionDiscoveryRepository.Keywords,
    )

    data class TargetView(
        val target: CollectionDiscoveryRepository.Target,
        val lastRun: DiscoveryRun?,
        val candidateCounts: Map<CandidateStatus, Int>,
    )

    data class TargetPage(val items: List<TargetView>, val totalCount: Int)

    data class OrganizationView(
        val target: TargetView,
        val runs: List<DiscoveryRun>,
        val candidates: List<CollectionCandidate>,
        val programNames: Map<UUID, String>,
    )

    @Transactional(readOnly = true)
    fun keywords(): CollectionDiscoveryRepository.Keywords = store.findKeywords()

    /**
     * 찾기 키워드를 바꾼다(다음 찾기부터). 앞뒤 공백을 지우고 같은 것은 하나로.
     * @throws InvalidInputException 1~20개, 하나에 1~20자가 아닐 때
     */
    @Throws(InvalidInputException::class)
    @Transactional
    fun saveKeywords(keywords: List<String>, by: UserId): CollectionDiscoveryRepository.Keywords {
        val cleaned = keywords.map { Normalizer.normalize(it, Normalizer.Form.NFC).trim() }.distinct()
        if (cleaned.size !in 1..MAX_KEYWORDS || !cleaned.all(::isKeyword)) {
            throw InvalidInputException("요청 값이 올바르지 않습니다: keywords")
        }
        store.saveKeywords(cleaned, by, CollectionActors.now())
        return store.findKeywords()
    }

    /**
     * 배치: 찾을 조직 하나를 가져간다. 운영자가 요청한 조직(QUEUED)이 먼저이고, auto면 그다음 자동 찾기 차례의 조직
     * (아직 안 찾은 조직, 또는 실패가 MAX_FAILURES번보다 적고 RETRY_AFTER가 지난 조직). 없으면 null.
     * 한 시간 넘게 도는 실행은 먼저 FAILED로 닫는다
     */
    @Transactional
    fun claim(auto: Boolean): Task? {
        val now = CollectionActors.now()
        store.failStaleRuns(now.minus(STALE_RUN), now)
        val requested = store.lockRequested()
        val (id, trigger) = when {
            requested != null -> requested to DiscoveryTrigger.MANUAL
            auto -> store.nextAutoTarget(now.minus(RETRY_AFTER), MAX_FAILURES) to DiscoveryTrigger.AUTO
            else -> null to DiscoveryTrigger.AUTO
        }
        return id?.let { start(it, store.findOrgDiscovery(it, forUpdate = true), trigger, now) }
    }

    private fun start(
        id: OrganizationId,
        current: OrgDiscovery?,
        trigger: DiscoveryTrigger,
        now: OffsetDateTime,
    ): Task? {
        val organization = store.findOrganization(id) ?: return null
        val keywords = store.findKeywords().keywords
        val run = DiscoveryRun(
            id = UUID.randomUUID(),
            organizationId = id,
            trigger = trigger,
            status = DiscoveryRunStatus.RUNNING,
            keywords = keywords,
            candidateCount = 0,
            linkedCount = 0,
            knownCount = 0,
            rejectedCount = 0,
            model = null,
            stats = null,
            error = null,
            requestedBy = current?.requestedBy.takeIf { trigger == DiscoveryTrigger.MANUAL },
            startedAt = now,
            finishedAt = null,
        )
        store.createRun(run)
        store.saveOrgDiscovery(
            OrgDiscovery(
                organizationId = id,
                status = DiscoveryStatus.RUNNING,
                excluded = current?.excluded ?: false,
                requestedAt = null,
                requestedBy = current?.requestedBy,
                failureCount = current?.failureCount ?: 0,
                lastRunId = run.id,
                searchedAt = current?.searchedAt,
                updatedAt = now,
            ),
        )
        return Task(run, organization, store.findCandidatesOf(id))
    }

    /**
     * 배치: 후보 하나를 올린다(거절 수는 배치가 세어 finish로 올린다: 거절은 트랜잭션을 되돌리므로). 이미 있는 시리즈(조직 가족의 시리즈 가운데
     * 배치가 가리킨 것, 같은 이름 · 같은 공식 사이트)면 그 시리즈에 잇고(LINKED),
     * 이미 올라온 후보면 그것에 잇고(KNOWN, 버린 후보면 DISMISSED), 아니면 새 후보(PENDING)를 만든다.
     * @throws NotFoundException 없는 실행일 때
     * @throws ConflictException 실행이 닫혔을 때(DISCOVERY_FINISHED)
     * @throws InvalidInputException 값이 틀릴 때(칸 이름을 단다)
     */
    @Throws(NotFoundException::class, ConflictException::class, InvalidInputException::class)
    @Transactional
    fun submit(runId: UUID, submission: Submission): Submitted {
        val organizationId = store.findRun(runId)?.organizationId ?: throw runNotFound(runId)
        store.findOrgDiscovery(organizationId, forUpdate = true) // 같은 조직의 제출 · 닫기를 차례로(실행의 수를 잠근 뒤 읽는다)
        val run = store.findRun(runId)!!
        if (run.status != DiscoveryRunStatus.RUNNING) {
            throw ConflictException("끝난 찾기 실행입니다", "Discovery finished: $runId", "DISCOVERY_FINISHED")
        }
        val organization = store.findOrganization(run.organizationId) ?: throw runNotFound(runId)
        val input = valid(submission, organization)
        val result = place(run, input, organization)
        store.updateRun(
            when (result.outcome) {
                Outcome.NEW -> run.copy(candidateCount = run.candidateCount + 1)
                Outcome.LINKED -> run.copy(linkedCount = run.linkedCount + 1)
                Outcome.KNOWN -> run.copy(knownCount = run.knownCount + 1)
                Outcome.DISMISSED -> run
            },
        )
        return result
    }

    /**
     * 배치: 찾기를 닫는다. 실패면(오류가 있고 찾은 것이 없으면) 조직은 FAILED(다시 시도), 찾은 것이 있으면 FOUND,
     * 없으면 NONE이고 다음 찾기에서 제외한다(excluded). 이미 닫혔으면 그대로 돌려준다.
     * @throws NotFoundException 없는 실행일 때
     */
    @Throws(NotFoundException::class)
    @Transactional
    fun finish(
        runId: UUID,
        status: DiscoveryRunStatus,
        rejectedCount: Int,
        error: String?,
        model: String?,
        stats: Map<String, Any?>?,
    ): DiscoveryRun {
        val organizationId = store.findRun(runId)?.organizationId ?: throw runNotFound(runId)
        val current = store.findOrgDiscovery(organizationId, forUpdate = true)
        val run = store.findRun(runId)!!
        if (run.status != DiscoveryRunStatus.RUNNING) return run
        val now = CollectionActors.now()
        val failed = status == DiscoveryRunStatus.FAILED
        val finished = run.copy(
            status = if (failed) DiscoveryRunStatus.FAILED else DiscoveryRunStatus.SUCCEEDED,
            rejectedCount = rejectedCount.coerceAtLeast(0),
            error = error?.take(TEXT_MAX_LENGTH) ?: if (failed) "실패(이유 없음)" else null,
            model = model?.take(MODEL_MAX_LENGTH),
            stats = stats,
            finishedAt = now,
        )
        store.updateRun(finished)
        if (current != null && current.lastRunId != run.id) return finished // 그새 운영자가 다시 요청함
        val base =
            current
                ?: OrgDiscovery(run.organizationId, DiscoveryStatus.RUNNING, false, null, null, 0, run.id, null, now)
        store.saveOrgDiscovery(
            when {
                finished.foundCount > 0 ->
                    base.copy(status = DiscoveryStatus.FOUND, excluded = false, failureCount = 0, searchedAt = now)

                failed -> base.copy(status = DiscoveryStatus.FAILED, failureCount = base.failureCount + 1)

                else -> base.copy(status = DiscoveryStatus.NONE, excluded = true, failureCount = 0, searchedAt = now)
            }.copy(updatedAt = now),
        )
        return finished
    }

    @Transactional(readOnly = true)
    fun overview() = Overview(
        targetCount = store.countTargets(CollectionDiscoveryRepository.TargetFilter(null, null, null)),
        statusCounts = store.countTargetsByStatus(),
        excludedCount = store.countExcluded(),
        candidateCounts = store.countCandidatesByStatus(),
        keywords = store.findKeywords(),
    )

    /**
     * 찾기 대상 조직 목록(이름 순).
     * @throws InvalidInputException q가 100자를 넘거나 쪽이 틀릴 때
     */
    @Throws(InvalidInputException::class)
    @Transactional(readOnly = true)
    fun targets(status: DiscoveryStatus?, excluded: Boolean?, query: String?, page: Int, size: Int): TargetPage {
        if (page < 0 || size !in 1..MAX_PAGE_SIZE) throw InvalidInputException("요청 값이 올바르지 않습니다: page")
        val q = query?.let { Normalizer.normalize(it, Normalizer.Form.NFC).trim() }?.ifEmpty { null }
        if (q != null && q.length > QUERY_MAX_LENGTH) throw InvalidInputException("요청 값이 올바르지 않습니다: q")
        val filter = CollectionDiscoveryRepository.TargetFilter(status, excluded, q)
        val targets = store.findTargets(filter, page.toLong() * size, size)
        return TargetPage(views(targets), store.countTargets(filter))
    }

    /**
     * 조직 하나의 찾기 상태 · 실행 기록(최근 10개) · 후보 모두.
     * @throws NotFoundException 없는 조직일 때
     */
    @Throws(NotFoundException::class)
    @Transactional(readOnly = true)
    fun organization(id: OrganizationId): OrganizationView {
        val info = store.findOrganization(id) ?: throw organizationNotFound(id)
        val target = CollectionDiscoveryRepository.Target(
            id,
            info.name,
            info.kind,
            info.parentName,
            info.ownProgramCount,
            store.findOrgDiscovery(id, forUpdate = false),
        )
        val candidates = store.findCandidatesOf(id)
        return OrganizationView(
            target = views(listOf(target)).single(),
            runs = store.findRuns(id, 0, RECENT_RUNS),
            candidates = candidates,
            programNames = store.findProgramNames(candidates.mapNotNull { it.programId }),
        )
    }

    /**
     * 운영자: 이 조직을 (다시) 찾게 한다. 다음 확인 때 배치가 가져간다(자동 찾기가 꺼져 있어도, docs "켜는 값").
     * 제외는 그대로이고 결과가 나오면 다시 정한다. 이미 요청해 두었으면 그대로 돌려준다.
     * @throws NotFoundException 없는 조직일 때
     * @throws ConflictException 미확인 조직(ORGANIZATION_UNVERIFIED), 찾는 중(DISCOVERY_IN_PROGRESS)일 때
     */
    @Throws(NotFoundException::class, ConflictException::class)
    @Transactional
    fun request(id: OrganizationId, by: UserId): OrganizationView {
        val info = store.findOrganization(id) ?: throw organizationNotFound(id)
        if (!info.verified) {
            throw ConflictException("확인되지 않은 조직은 찾을 수 없습니다", "Unverified: $id", "ORGANIZATION_UNVERIFIED")
        }
        val current = store.findOrgDiscovery(id, forUpdate = true)
        if (current?.status == DiscoveryStatus.RUNNING) {
            throw ConflictException("이 조직을 찾는 중입니다", "Discovery running: $id", "DISCOVERY_IN_PROGRESS")
        }
        if (current?.status != DiscoveryStatus.QUEUED) {
            val now = CollectionActors.now()
            store.saveOrgDiscovery(
                (current ?: OrgDiscovery(id, DiscoveryStatus.QUEUED, false, null, null, 0, null, null, now))
                    .copy(status = DiscoveryStatus.QUEUED, requestedAt = now, requestedBy = by, updatedAt = now),
            )
        }
        return organization(id)
    }

    /**
     * 운영자: 제외를 푼다(다시 찾지는 않는다. 다시 찾으려면 request).
     * @throws NotFoundException 없는 조직일 때
     * @throws ConflictException 제외되지 않은 조직일 때(NOT_EXCLUDED)
     */
    @Throws(NotFoundException::class, ConflictException::class)
    @Transactional
    fun unexclude(id: OrganizationId): OrganizationView {
        store.findOrganization(id) ?: throw organizationNotFound(id)
        val current = store.findOrgDiscovery(id, forUpdate = true)
        if (current?.excluded != true) {
            throw ConflictException("제외된 조직이 아닙니다", "Not excluded: $id", "NOT_EXCLUDED")
        }
        store.saveOrgDiscovery(current.copy(excluded = false, updatedAt = CollectionActors.now()))
        return organization(id)
    }

    /**
     * 찾기 실행 기록(최신순).
     * @throws InvalidInputException 쪽이 틀릴 때
     */
    @Throws(InvalidInputException::class)
    @Transactional(readOnly = true)
    fun runs(organizationId: OrganizationId?, page: Int, size: Int): Pair<List<DiscoveryRun>, Int> {
        if (page < 0 || size !in 1..MAX_PAGE_SIZE) throw InvalidInputException("요청 값이 올바르지 않습니다: page")
        return store.findRuns(organizationId, page.toLong() * size, size) to store.countRuns(organizationId)
    }

    /**
     * @throws NotFoundException 없는 실행일 때
     */
    @Throws(NotFoundException::class)
    @Transactional(readOnly = true)
    fun run(id: UUID): DiscoveryRun = store.findRun(id) ?: throw runNotFound(id)

    @Transactional(readOnly = true)
    fun organizationNames(ids: Collection<OrganizationId>) = store.findOrganizationNames(ids)

    /**
     * 확인 대기 후보를 잠그고 돌려준다(승인 · 버리기 전에).
     * @throws NotFoundException 없는 후보일 때
     * @throws ConflictException 확인 대기가 아닐 때(CANDIDATE_NOT_PENDING)
     */
    @Throws(NotFoundException::class, ConflictException::class)
    @Transactional
    fun pendingCandidate(id: UUID): CollectionCandidate {
        val candidate = store.findCandidate(id, forUpdate = true) ?: throw candidateNotFound(id)
        if (candidate.status != CandidateStatus.PENDING) {
            throw ConflictException("확인 대기 중인 후보가 아닙니다", "Candidate not pending: $id", "CANDIDATE_NOT_PENDING")
        }
        return candidate
    }

    /**
     * 후보의 결정을 적는다(시리즈로 만듦 APPROVED · 버림 DISMISSED).
     * @throws NotFoundException 없는 후보일 때
     * @throws ConflictException 확인 대기가 아닐 때(CANDIDATE_NOT_PENDING)
     */
    @Throws(NotFoundException::class, ConflictException::class)
    @Transactional
    fun decide(id: UUID, status: CandidateStatus, programId: UUID?, by: UserId): CollectionCandidate {
        val decided = pendingCandidate(id).copy(
            status = status,
            programId = programId,
            decidedAt = CollectionActors.now(),
            decidedBy = by,
        )
        store.updateCandidate(decided)
        return decided
    }

    /**
     * @throws NotFoundException 없는 후보일 때
     */
    @Throws(NotFoundException::class)
    @Transactional(readOnly = true)
    fun candidate(id: UUID): CollectionCandidate =
        store.findCandidate(id, forUpdate = false) ?: throw candidateNotFound(id)

    /**
     * 후보 목록(최신순).
     * @throws InvalidInputException 쪽이 틀릴 때
     */
    @Throws(InvalidInputException::class)
    @Transactional(readOnly = true)
    fun candidates(
        organizationId: OrganizationId?,
        status: CandidateStatus?,
        page: Int,
        size: Int,
    ): Pair<List<CollectionCandidate>, Int> {
        if (page < 0 || size !in 1..MAX_PAGE_SIZE) throw InvalidInputException("요청 값이 올바르지 않습니다: page")
        return store.findCandidates(organizationId, status, page.toLong() * size, size) to
            store.countCandidates(organizationId, status)
    }

    @Transactional(readOnly = true)
    fun programNames(ids: Collection<UUID>) = store.findProgramNames(ids)

    private fun views(targets: List<CollectionDiscoveryRepository.Target>): List<TargetView> {
        val runs = store.findRunsByIds(targets.mapNotNull { it.discovery?.lastRunId })
        val counts = store.countCandidatesByOrganization(targets.map { it.organizationId })
        return targets.map { target ->
            TargetView(target, target.discovery?.lastRunId?.let(runs::get), counts[target.organizationId].orEmpty())
        }
    }

    private data class Valid(
        val name: String,
        val kind: ProgramKind,
        val websiteUrl: String,
        val description: String?,
        val recurring: Boolean?,
        val evidence: List<CandidateEvidence>,
        val evidenceVerified: Boolean,
        val existingProgramId: UUID?,
    )

    private fun valid(submission: Submission, organization: OrganizationInfo): Valid {
        val name = submission.name?.let { Normalizer.normalize(it, Normalizer.Form.NFC).trim() }
            ?.takeIf { it.isNotEmpty() && it.length <= NAME_MAX_LENGTH && it.none(Char::isISOControl) }
            ?: throw invalid("name")
        val kind = ProgramKind.entries.firstOrNull { it.name == submission.kind?.trim()?.uppercase() }
            ?: throw InvalidInputException(
                "요청 값이 올바르지 않습니다: kind (${ProgramKind.entries.joinToString(" · ") { it.name }} 가운데 하나)",
            )
        val website = submission.websiteUrl?.trim()?.takeIf(::isUrl) ?: throw invalid("websiteUrl")
        val evidence = submission.evidence.orEmpty()
            .mapNotNull { item ->
                val quote = item.quote.trim().replace(Regex("\\s+"), " ").take(QUOTE_MAX_LENGTH)
                if (isUrl(item.url.trim()) &&
                    quote.isNotEmpty()
                ) {
                    CandidateEvidence(item.url.trim(), quote, item.verified)
                } else {
                    null
                }
            }
            .take(MAX_EVIDENCE)
        if (evidence.isEmpty()) throw invalid("evidence")
        val description = submission.description?.replace(Regex("\\s+"), " ")?.trim()?.ifEmpty { null }
            ?.take(DESCRIPTION_MAX_LENGTH)
        return Valid(
            name,
            kind,
            website,
            description,
            submission.recurring,
            evidence,
            submission.evidenceVerified ?: evidence.all { it.verified == true },
            submission.existingProgramId?.also { id ->
                if (organization.programs.none { it.id == id }) {
                    throw InvalidInputException(
                        "요청 값이 올바르지 않습니다: existingProgramId (요청의 이미 있는 시리즈 가운데 하나여야 합니다)",
                    )
                }
            },
        )
    }

    // 제출 하나를 이미 있는 시리즈 · 후보와 견주어 잇거나 새 후보로 만든다(docs "중복").
    // 이미 있는 시리즈는 조직 가족(그 조직 · 상위 · 하위 조직)의 시리즈 모두(숨긴 것 포함)이고, 그 조직의 것을 먼저 본다.
    // 배치가 가리킨 시리즈(existingProgramId)가 있으면 그것에 잇는다. 아니면 이름(다른 이름 포함) → 공식 사이트(숫자 · 연도 꼬리만 다른 것 포함)
    private fun place(run: DiscoveryRun, input: Valid, organization: OrganizationInfo): Submitted {
        val now = CollectionActors.now()
        val match = Match(input.name, input.websiteUrl, organization.familyHomepageDomains)
        val nameKey = match.nameKey
        val websiteKey = match.websiteKey
        val candidates = store.findCandidatesOf(run.organizationId)
        val program = input.existingProgramId?.let { id -> organization.programs.first { it.id == id } }
            ?: organization.programs.firstOrNull { match.sameName(it.name) }
            ?: organization.programs.firstOrNull { match.sameSite(it.websiteUrl?.let(DiscoveryKeys::websiteKey)) }
        if (program != null) {
            val linked = candidates.firstOrNull { it.programId == program.id }
            val saved = linked?.let { seen(it, input, run.id, now).also(store::updateCandidate) }
                ?: newCandidate(run, input, nameKey, websiteKey, now)
                    .copy(status = CandidateStatus.LINKED, programId = program.id)
                    .also(store::createCandidate)
            return Submitted(Outcome.LINKED, saved, program.name)
        }
        val open = candidates.filter { it.status != CandidateStatus.LINKED }
        val known = open.firstOrNull { it.nameKey == nameKey || match.sameName(it.name) }
            ?: open.firstOrNull { match.sameSite(it.websiteKey) }
        return when {
            known == null -> Submitted(
                Outcome.NEW,
                newCandidate(run, input, nameKey, websiteKey, now).also(store::createCandidate),
                null,
            )

            known.status == CandidateStatus.DISMISSED -> Submitted(
                Outcome.DISMISSED,
                known.copy(lastSeenAt = now, seenCount = known.seenCount + 1, lastRunId = run.id)
                    .also(store::updateCandidate),
                null,
            )

            else -> Submitted(Outcome.KNOWN, seen(known, input, run.id, now).also(store::updateCandidate), null)
        }
    }

    // 제출 하나와 견주는 법(docs "중복"): 이름(괄호 속 약칭 등 다른 이름 포함), 공식 사이트(열쇠나 숫자 · 연도 꼬리를 뗀 줄기가 같음).
    // 가족 조직의 첫 화면만 가리키는 주소는 견주지 않는다
    private class Match(name: String, websiteUrl: String, private val homeDomains: List<String>) {
        val nameKey = DiscoveryKeys.nameKey(name)
        val websiteKey = DiscoveryKeys.websiteKey(websiteUrl)
        private val aliases = DiscoveryKeys.nameAliases(name)
        private val home = isHome(websiteKey)
        private val stem = DiscoveryKeys.websiteStem(websiteKey).takeUnless(::isHome)

        fun sameName(other: String) = DiscoveryKeys.nameAliases(other).any(aliases::contains)

        fun sameSite(key: String?) = key != null && !home &&
            (key == websiteKey || (stem != null && DiscoveryKeys.websiteStem(key) == stem))

        private fun isHome(key: String) = homeDomains.any { DiscoveryKeys.isOrganizationHome(key, it) }
    }

    private fun newCandidate(
        run: DiscoveryRun,
        input: Valid,
        nameKey: String,
        websiteKey: String,
        now: OffsetDateTime,
    ) = CollectionCandidate(
        id = UUID.randomUUID(),
        organizationId = run.organizationId,
        runId = run.id,
        lastRunId = run.id,
        status = CandidateStatus.PENDING,
        name = input.name,
        nameKey = nameKey,
        kind = input.kind,
        websiteUrl = input.websiteUrl,
        websiteKey = websiteKey,
        description = input.description,
        recurring = input.recurring,
        evidence = input.evidence,
        evidenceVerified = input.evidenceVerified,
        programId = null,
        seenCount = 1,
        createdAt = now,
        lastSeenAt = now,
        decidedAt = null,
        decidedBy = null,
    )

    // 이미 있는 후보 · 이음을 다시 찾음: 본 횟수 · 시각을 늘리고 새 근거를 (주소가 다르면) 5개까지 더한다. 확인 대기 후보는 비어 있던 설명을 채운다
    private fun seen(
        candidate: CollectionCandidate,
        input: Valid,
        runId: UUID,
        now: OffsetDateTime,
    ): CollectionCandidate {
        val evidence = (candidate.evidence + input.evidence.filter { e -> candidate.evidence.none { it.url == e.url } })
            .take(MAX_EVIDENCE)
        return candidate.copy(
            lastRunId = runId,
            seenCount = candidate.seenCount + 1,
            lastSeenAt = now,
            evidence = evidence,
            evidenceVerified = candidate.evidenceVerified || input.evidenceVerified,
            description = candidate.description ?: input.description,
            recurring = candidate.recurring ?: input.recurring,
        )
    }

    private fun isKeyword(keyword: String) = keyword.length in 1..KEYWORD_MAX_LENGTH && keyword.none(Char::isISOControl)

    private fun isUrl(url: String) = url.startsWith("https://") && url.length <= URL_MAX_LENGTH &&
        url.none { it.isWhitespace() || it.isISOControl() }

    private fun invalid(field: String) = InvalidInputException("요청 값이 올바르지 않습니다: $field")

    private fun runNotFound(id: UUID) =
        NotFoundException("찾기 실행을 찾을 수 없습니다", "Discovery run not found: $id", "DISCOVERY_NOT_FOUND")

    private fun candidateNotFound(id: UUID) =
        NotFoundException("후보를 찾을 수 없습니다", "Candidate not found: $id", "CANDIDATE_NOT_FOUND")

    private fun organizationNotFound(id: OrganizationId) =
        NotFoundException("조직을 찾을 수 없습니다", "Organization not found: $id")

    companion object {
        // 자동 찾기가 실패한 조직을 다시 고르기까지의 시간과 자동으로 다시 시도하는 수(그 뒤로는 운영자의 다시 찾기만)
        val RETRY_AFTER: Duration = Duration.ofHours(6)
        const val MAX_FAILURES = 3
        private val STALE_RUN: Duration = Duration.ofHours(1)
        private const val MAX_KEYWORDS = 20
        private const val KEYWORD_MAX_LENGTH = 20
        private const val NAME_MAX_LENGTH = 100
        private const val DESCRIPTION_MAX_LENGTH = 200
        private const val QUOTE_MAX_LENGTH = 500
        private const val URL_MAX_LENGTH = 500
        private const val MAX_EVIDENCE = 5
        private const val TEXT_MAX_LENGTH = 1000
        private const val MODEL_MAX_LENGTH = 100
        private const val MAX_PAGE_SIZE = 100
        private const val QUERY_MAX_LENGTH = 100
        private const val RECENT_RUNS = 10
    }
}
