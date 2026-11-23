package io.wid.dearby.adaptor.persistence

import io.wid.dearby.adaptor.persistence.jooq.tables.records.CollectionCandidatesRecord
import io.wid.dearby.adaptor.persistence.jooq.tables.records.CollectionDiscoveryRunsRecord
import io.wid.dearby.adaptor.persistence.jooq.tables.records.CollectionOrgDiscoveriesRecord
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ACTIVITIES
import io.wid.dearby.adaptor.persistence.jooq.tables.references.COLLECTION_CANDIDATES
import io.wid.dearby.adaptor.persistence.jooq.tables.references.COLLECTION_DISCOVERY_RUNS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.COLLECTION_DISCOVERY_SETTINGS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.COLLECTION_ORG_DISCOVERIES
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ORGANIZATIONS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.PROGRAMS
import io.wid.dearby.application.collection.required.CollectionDiscoveryRepository
import io.wid.dearby.application.collection.required.CollectionDiscoveryRepository.KnownProgram
import io.wid.dearby.application.collection.required.CollectionDiscoveryRepository.OrganizationInfo
import io.wid.dearby.application.collection.required.CollectionDiscoveryRepository.Target
import io.wid.dearby.application.collection.required.CollectionDiscoveryRepository.TargetFilter
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.collection.CandidateEvidence
import io.wid.dearby.domain.collection.CandidateStatus
import io.wid.dearby.domain.collection.CollectionCandidate
import io.wid.dearby.domain.collection.DiscoveryRun
import io.wid.dearby.domain.collection.DiscoveryRunStatus
import io.wid.dearby.domain.collection.DiscoveryStatus
import io.wid.dearby.domain.collection.DiscoveryTrigger
import io.wid.dearby.domain.collection.OrgDiscovery
import io.wid.dearby.domain.organization.OrganizationId
import io.wid.dearby.domain.program.ProgramId
import io.wid.dearby.domain.program.ProgramKind
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.JSONB
import org.jooq.Record
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import tools.jackson.core.type.TypeReference
import tools.jackson.databind.json.JsonMapper
import java.time.OffsetDateTime
import java.util.UUID

// 수집 대상 찾기의 표들(V94). 조직 · 프로그램 표는 읽기만 한다.
// 찾기 대상(docs/api/collection.md "찾기 대상"): 확인된 조직 가운데 상태 행이 있거나, 가져오기로 들어오지 않았거나(운영자가 등록),
// 연합동아리이거나, 프로그램이 하나라도 있는 조직
@Repository
@Suppress("TooManyFunctions") // CollectionDiscoveryRepository의 함수마다 하나다
class JooqCollectionDiscoveryRepository(private val dslContext: DSLContext, private val jsonMapper: JsonMapper) :
    CollectionDiscoveryRepository {

    override fun findKeywords(): CollectionDiscoveryRepository.Keywords {
        val row = dslContext.selectFrom(ST).where(ST.ID.eq(SETTINGS_ID)).fetchOne()
        return CollectionDiscoveryRepository.Keywords(
            row?.keywords.orEmpty().filterNotNull(),
            row?.updatedBy,
            row?.updatedAt ?: OffsetDateTime.now(),
        )
    }

    override fun saveKeywords(keywords: List<String>, by: UserId, at: OffsetDateTime) {
        dslContext.insertInto(ST)
            .set(ST.ID, SETTINGS_ID)
            .set(ST.KEYWORDS, keywords.toTypedArray<String?>())
            .set(ST.UPDATED_BY, by)
            .set(ST.UPDATED_AT, at)
            .onConflict(ST.ID)
            .doUpdate()
            .set(ST.KEYWORDS, keywords.toTypedArray<String?>())
            .set(ST.UPDATED_BY, by)
            .set(ST.UPDATED_AT, at)
            .execute()
    }

    override fun findOrganization(id: OrganizationId): OrganizationInfo? {
        val parent = ORGANIZATIONS.`as`("parent")
        val row = dslContext.select(O.ID, O.NAME, O.KIND, O.HOMEPAGE_DOMAIN, O.VERIFIED, O.PARENT_ID, parent.NAME)
            .from(O)
            .leftJoin(parent).on(parent.ID.eq(O.PARENT_ID))
            .where(O.ID.eq(id))
            .fetchOne() ?: return null
        val children = dslContext.select(O.NAME).from(O)
            .where(O.PARENT_ID.eq(id), O.VERIFIED.isTrue)
            // 조직 이름이 든 하위 조직(계열사 "카카오게임즈" 등)을 먼저: 넘기는 수에 한도가 있어 헷갈리기 쉬운 것부터 알린다
            .orderBy(DSL.`when`(O.NAME.contains(row[O.NAME]!!), 0).otherwise(1), O.NAME)
            .limit(MAX_CHILDREN)
            .fetch(O.NAME)
            .filterNotNull()
        // 조직 가족: 그 조직 · 상위 조직 · 하위 조직(확인 여부와 관계없이). 같은 시리즈가 상위 · 하위 조직에 걸쳐 잡혀 있을 수 있다
        val family = O.ID.eq(id).or(O.PARENT_ID.eq(id)).let { c -> row[O.PARENT_ID]?.let { c.or(O.ID.eq(it)) } ?: c }
        val programs = dslContext.select(P.ID, P.NAME, P.KIND, P.WEBSITE_URL, P.HIDDEN_AT, O.ID, O.NAME)
            .from(P)
            .join(O).on(O.ID.eq(P.ORGANIZATION_ID))
            .where(family)
            .orderBy(DSL.`when`(O.ID.eq(id), 0).otherwise(1), O.NAME, P.NAME)
            .limit(MAX_KNOWN_PROGRAMS)
            .fetch()
        val rounds = roundNames(programs.map { it[P.ID]!! })
        val domains = dslContext.select(O.HOMEPAGE_DOMAIN).from(O)
            .where(family, O.HOMEPAGE_DOMAIN.isNotNull)
            .fetch(O.HOMEPAGE_DOMAIN)
            .filterNotNull()
        return OrganizationInfo(
            id = row[O.ID]!!,
            name = row[O.NAME]!!,
            kind = row[O.KIND],
            homepageDomain = row[O.HOMEPAGE_DOMAIN],
            verified = row[O.VERIFIED] == true,
            parentName = row[parent.NAME],
            childNames = children,
            programs = programs.map {
                KnownProgram(
                    id = it[P.ID]!!,
                    name = it[P.NAME]!!,
                    kind = it[P.KIND]!!,
                    websiteUrl = it[P.WEBSITE_URL],
                    organizationId = it[O.ID]!!,
                    organizationName = it[O.NAME]!!,
                    hidden = it[P.HIDDEN_AT] != null,
                    roundNames = rounds[it[P.ID]].orEmpty(),
                )
            },
            familyHomepageDomains = domains,
        )
    }

    // 프로그램마다 활동(기수) 이름 몇 개(최근에 만든 것부터)
    private fun roundNames(programIds: List<ProgramId>): Map<ProgramId, List<String>> {
        if (programIds.isEmpty()) return emptyMap()
        val ranked = DSL.rowNumber().over(DSL.partitionBy(A.PROGRAM_ID).orderBy(A.CREATED_AT.desc())).`as`("rn")
        val inner = dslContext.select(A.PROGRAM_ID, A.NAME, A.CREATED_AT, ranked)
            .from(A)
            .where(A.PROGRAM_ID.`in`(programIds))
            .asTable("ranked")
        return dslContext.select(inner.field(A.PROGRAM_ID), inner.field(A.NAME))
            .from(inner)
            .where(inner.field(ranked)!!.le(MAX_ROUND_NAMES))
            .orderBy(inner.field(A.CREATED_AT)!!.desc())
            .fetch()
            .groupBy({ it.value1()!! }, { it.value2()!! })
    }

    override fun findOrgDiscovery(organizationId: OrganizationId, forUpdate: Boolean): OrgDiscovery? {
        val query = dslContext.selectFrom(D).where(D.ORGANIZATION_ID.eq(organizationId))
        return (if (forUpdate) query.forUpdate().fetchOne() else query.fetchOne())?.toDiscovery()
    }

    override fun findOrgDiscoveries(organizationIds: Collection<OrganizationId>): Map<OrganizationId, OrgDiscovery> =
        if (organizationIds.isEmpty()) {
            emptyMap()
        } else {
            dslContext.selectFrom(D).where(D.ORGANIZATION_ID.`in`(organizationIds))
                .fetch { it.toDiscovery() }
                .associateBy { it.organizationId }
        }

    override fun saveOrgDiscovery(discovery: OrgDiscovery) {
        dslContext.insertInto(D)
            .set(D.ORGANIZATION_ID, discovery.organizationId)
            .set(D.STATUS, discovery.status.name)
            .set(D.EXCLUDED, discovery.excluded)
            .set(D.REQUESTED_AT, discovery.requestedAt)
            .set(D.REQUESTED_BY, discovery.requestedBy)
            .set(D.FAILURE_COUNT, discovery.failureCount)
            .set(D.LAST_RUN_ID, discovery.lastRunId)
            .set(D.SEARCHED_AT, discovery.searchedAt)
            .set(D.UPDATED_AT, discovery.updatedAt)
            .onConflict(D.ORGANIZATION_ID)
            .doUpdate()
            .set(D.STATUS, discovery.status.name)
            .set(D.EXCLUDED, discovery.excluded)
            .set(D.REQUESTED_AT, discovery.requestedAt)
            .set(D.REQUESTED_BY, discovery.requestedBy)
            .set(D.FAILURE_COUNT, discovery.failureCount)
            .set(D.LAST_RUN_ID, discovery.lastRunId)
            .set(D.SEARCHED_AT, discovery.searchedAt)
            .set(D.UPDATED_AT, discovery.updatedAt)
            .execute()
    }

    override fun lockRequested(): OrganizationId? = dslContext.select(D.ORGANIZATION_ID).from(D)
        .where(D.STATUS.eq(DiscoveryStatus.QUEUED.name))
        .orderBy(D.REQUESTED_AT, D.ORGANIZATION_ID)
        .limit(1)
        .forUpdate()
        .skipLocked()
        .fetchOne(D.ORGANIZATION_ID)

    override fun nextAutoTarget(retryBefore: OffsetDateTime, maxFailures: Int): OrganizationId? =
        dslContext.select(O.ID).from(O)
            .leftJoin(D).on(D.ORGANIZATION_ID.eq(O.ID))
            .where(
                target(),
                D.ORGANIZATION_ID.isNull.or(
                    D.STATUS.eq(DiscoveryStatus.FAILED.name)
                        .and(D.FAILURE_COUNT.lt(maxFailures))
                        .and(D.UPDATED_AT.lt(retryBefore)),
                ),
            )
            .orderBy(
                DSL.`when`(hasProgram(), 0).otherwise(1),
                DSL.`when`(O.KIND.eq(CLUB), 0).otherwise(1),
                O.CREATED_AT,
                O.ID,
            )
            .limit(1)
            .fetchOne(O.ID)

    override fun failStaleRuns(startedBefore: OffsetDateTime, now: OffsetDateTime): Int {
        val stale = dslContext.select(R.ID, R.ORGANIZATION_ID).from(R)
            .where(R.STATUS.eq(DiscoveryRunStatus.RUNNING.name), R.STARTED_AT.lt(startedBefore))
            .fetch()
        stale.forEach { row ->
            dslContext.update(R)
                .set(R.STATUS, DiscoveryRunStatus.FAILED.name)
                .set(R.FINISHED_AT, now)
                .set(R.ERROR, "배치가 끝을 알리지 않아 중단된 것으로 봄")
                .where(R.ID.eq(row[R.ID]))
                .execute()
            dslContext.update(D)
                .set(D.STATUS, DiscoveryStatus.FAILED.name)
                .set(D.FAILURE_COUNT, D.FAILURE_COUNT.plus(1))
                .set(D.UPDATED_AT, now)
                .where(D.ORGANIZATION_ID.eq(row[R.ORGANIZATION_ID]), D.STATUS.eq(DiscoveryStatus.RUNNING.name))
                .execute()
        }
        return stale.size
    }

    override fun createRun(run: DiscoveryRun) {
        dslContext.insertInto(R)
            .set(R.ID, run.id)
            .set(R.ORGANIZATION_ID, run.organizationId)
            .set(R.TRIGGER, run.trigger.name)
            .set(R.STATUS, run.status.name)
            .set(R.KEYWORDS, run.keywords.toTypedArray<String?>())
            .set(R.REQUESTED_BY, run.requestedBy)
            .set(R.STARTED_AT, run.startedAt)
            .execute()
    }

    override fun updateRun(run: DiscoveryRun) {
        dslContext.update(R)
            .set(R.STATUS, run.status.name)
            .set(R.CANDIDATE_COUNT, run.candidateCount)
            .set(R.LINKED_COUNT, run.linkedCount)
            .set(R.KNOWN_COUNT, run.knownCount)
            .set(R.REJECTED_COUNT, run.rejectedCount)
            .set(R.MODEL, run.model)
            .set(R.STATS, run.stats?.let(::json))
            .set(R.ERROR, run.error)
            .set(R.FINISHED_AT, run.finishedAt)
            .where(R.ID.eq(run.id))
            .execute()
    }

    override fun findRun(id: UUID): DiscoveryRun? = dslContext.selectFrom(R).where(R.ID.eq(id)).fetchOne()?.toRun()

    override fun findRuns(organizationId: OrganizationId?, offset: Long, limit: Int): List<DiscoveryRun> =
        dslContext.selectFrom(R)
            .where(organizationId?.let { R.ORGANIZATION_ID.eq(it) } ?: DSL.noCondition())
            .orderBy(R.STARTED_AT.desc(), R.ID.desc())
            .offset(offset)
            .limit(limit)
            .fetch { it.toRun() }

    override fun countRuns(organizationId: OrganizationId?): Int = dslContext.fetchCount(
        R,
        organizationId?.let { R.ORGANIZATION_ID.eq(it) } ?: DSL.noCondition(),
    )

    override fun findRunsByIds(ids: Collection<UUID>): Map<UUID, DiscoveryRun> = if (ids.isEmpty()) {
        emptyMap()
    } else {
        dslContext.selectFrom(R).where(R.ID.`in`(ids)).fetch { it.toRun() }.associateBy { it.id }
    }

    override fun findCandidatesOf(organizationId: OrganizationId): List<CollectionCandidate> =
        dslContext.selectFrom(C).where(C.ORGANIZATION_ID.eq(organizationId))
            .orderBy(C.CREATED_AT)
            .fetch { it.toCandidate() }

    override fun findCandidate(id: UUID, forUpdate: Boolean): CollectionCandidate? {
        val query = dslContext.selectFrom(C).where(C.ID.eq(id))
        return (if (forUpdate) query.forUpdate().fetchOne() else query.fetchOne())?.toCandidate()
    }

    override fun createCandidate(candidate: CollectionCandidate) {
        dslContext.insertInto(C)
            .set(C.ID, candidate.id)
            .set(C.ORGANIZATION_ID, candidate.organizationId)
            .set(C.RUN_ID, candidate.runId)
            .set(C.CREATED_AT, candidate.createdAt)
            .set(C.NAME, candidate.name)
            .set(C.NAME_KEY, candidate.nameKey)
            .set(C.KIND, candidate.kind.name)
            .set(C.WEBSITE_URL, candidate.websiteUrl)
            .set(C.WEBSITE_KEY, candidate.websiteKey)
            .set(C.EVIDENCE, json(candidate.evidence))
            .set(C.EVIDENCE_VERIFIED, candidate.evidenceVerified)
            .set(C.STATUS, candidate.status.name)
            .set(C.LAST_SEEN_AT, candidate.lastSeenAt)
            .execute()
        updateCandidate(candidate)
    }

    override fun updateCandidate(candidate: CollectionCandidate) {
        dslContext.update(C)
            .set(C.LAST_RUN_ID, candidate.lastRunId)
            .set(C.STATUS, candidate.status.name)
            .set(C.NAME, candidate.name)
            .set(C.KIND, candidate.kind.name)
            .set(C.WEBSITE_URL, candidate.websiteUrl)
            .set(C.WEBSITE_KEY, candidate.websiteKey)
            .set(C.DESCRIPTION, candidate.description)
            .set(C.RECURRING, candidate.recurring)
            .set(C.EVIDENCE, json(candidate.evidence))
            .set(C.EVIDENCE_VERIFIED, candidate.evidenceVerified)
            .set(C.PROGRAM_ID, candidate.programId)
            .set(C.SEEN_COUNT, candidate.seenCount)
            .set(C.LAST_SEEN_AT, candidate.lastSeenAt)
            .set(C.DECIDED_AT, candidate.decidedAt)
            .set(C.DECIDED_BY, candidate.decidedBy)
            .where(C.ID.eq(candidate.id))
            .execute()
    }

    override fun findCandidates(
        organizationId: OrganizationId?,
        status: CandidateStatus?,
        offset: Long,
        limit: Int,
    ): List<CollectionCandidate> = dslContext.selectFrom(C)
        .where(candidateCondition(organizationId, status))
        .orderBy(C.CREATED_AT.desc(), C.ID.desc())
        .offset(offset)
        .limit(limit)
        .fetch { it.toCandidate() }

    override fun countCandidates(organizationId: OrganizationId?, status: CandidateStatus?): Int =
        dslContext.fetchCount(C, candidateCondition(organizationId, status))

    override fun countCandidatesByOrganization(
        organizationIds: Collection<OrganizationId>,
    ): Map<OrganizationId, Map<CandidateStatus, Int>> = if (organizationIds.isEmpty()) {
        emptyMap()
    } else {
        dslContext.select(C.ORGANIZATION_ID, C.STATUS, DSL.count()).from(C)
            .where(C.ORGANIZATION_ID.`in`(organizationIds))
            .groupBy(C.ORGANIZATION_ID, C.STATUS)
            .fetch()
            .groupBy({ it.value1()!! }, { CandidateStatus.valueOf(it.value2()!!) to it.value3() })
            .mapValues { (_, pairs) -> pairs.toMap() }
    }

    override fun countCandidatesByStatus(): Map<CandidateStatus, Int> =
        dslContext.select(C.STATUS, DSL.count()).from(C).groupBy(C.STATUS)
            .fetch()
            .associate { CandidateStatus.valueOf(it.value1()!!) to it.value2() }

    override fun findTargets(filter: TargetFilter, offset: Long, limit: Int): List<Target> {
        val parent = ORGANIZATIONS.`as`("parent")
        val programCount = DSL.field(
            DSL.selectCount().from(P).where(P.ORGANIZATION_ID.eq(O.ID)),
        ).`as`("program_count")
        val rows = dslContext.select(O.ID, O.NAME, O.KIND, parent.NAME, programCount)
            .from(O)
            .leftJoin(D).on(D.ORGANIZATION_ID.eq(O.ID))
            .leftJoin(parent).on(parent.ID.eq(O.PARENT_ID))
            .where(target(), filtered(filter))
            .orderBy(O.NAME, O.ID)
            .offset(offset)
            .limit(limit)
            .fetch()
        val discoveries = findOrgDiscoveries(rows.map { it[O.ID]!! })
        return rows.map { row: Record ->
            Target(
                organizationId = row[O.ID]!!,
                name = row[O.NAME]!!,
                kind = row[O.KIND],
                parentName = row[parent.NAME],
                programCount = row[programCount] ?: 0,
                discovery = discoveries[row[O.ID]!!],
            )
        }
    }

    override fun countTargets(filter: TargetFilter): Int = dslContext.selectCount().from(O)
        .leftJoin(D).on(D.ORGANIZATION_ID.eq(O.ID))
        .where(target(), filtered(filter))
        .fetchOne(0, Int::class.java) ?: 0

    override fun countTargetsByStatus(): Map<DiscoveryStatus, Int> {
        val status = DSL.coalesce(D.STATUS, DSL.inline(DiscoveryStatus.NOT_SEARCHED.name))
        return dslContext.select(status, DSL.count()).from(O)
            .leftJoin(D).on(D.ORGANIZATION_ID.eq(O.ID))
            .where(target())
            .groupBy(status)
            .fetch()
            .associate { DiscoveryStatus.valueOf(it.value1()!!) to it.value2() }
    }

    override fun countExcluded(): Int = dslContext.selectCount().from(O)
        .join(D).on(D.ORGANIZATION_ID.eq(O.ID))
        .where(target(), D.EXCLUDED.isTrue)
        .fetchOne(0, Int::class.java) ?: 0

    override fun findProgramNames(ids: Collection<ProgramId>): Map<ProgramId, String> = if (ids.isEmpty()) {
        emptyMap()
    } else {
        dslContext.select(P.ID, P.NAME).from(P).where(P.ID.`in`(ids)).fetch().associate {
            it.value1()!! to it.value2()!!
        }
    }

    override fun findOrganizationNames(ids: Collection<OrganizationId>): Map<OrganizationId, String> =
        if (ids.isEmpty()) {
            emptyMap()
        } else {
            dslContext.select(O.ID, O.NAME).from(O).where(O.ID.`in`(ids)).fetch()
                .associate { it.value1()!! to it.value2()!! }
        }

    private fun hasProgram(): Condition = DSL.exists(DSL.selectOne().from(P).where(P.ORGANIZATION_ID.eq(O.ID)))

    // 찾기 대상(위 주석). D를 left join한 질의에서 쓴다
    private fun target(): Condition = O.VERIFIED.isTrue.and(
        D.ORGANIZATION_ID.isNotNull
            .or(O.IMPORT_SNAPSHOT.isNull)
            .or(O.KIND.eq(CLUB))
            .or(hasProgram()),
    )

    private fun filtered(filter: TargetFilter): Condition {
        var condition = DSL.noCondition()
        when (filter.status) {
            null -> Unit
            DiscoveryStatus.NOT_SEARCHED -> condition = condition.and(D.ORGANIZATION_ID.isNull)
            else -> condition = condition.and(D.STATUS.eq(filter.status.name))
        }
        when (filter.excluded) {
            null -> Unit
            true -> condition = condition.and(D.EXCLUDED.isTrue)
            false -> condition = condition.and(D.EXCLUDED.isNull.or(D.EXCLUDED.isFalse))
        }
        filter.query?.let { condition = condition.and(O.NAME.containsIgnoreCase(it)) }
        return condition
    }

    private fun candidateCondition(organizationId: OrganizationId?, status: CandidateStatus?): Condition = DSL.and(
        listOfNotNull(
            organizationId?.let { C.ORGANIZATION_ID.eq(it) },
            status?.let { C.STATUS.eq(it.name) },
        ),
    )

    private fun json(value: Any): JSONB = JSONB.valueOf(jsonMapper.writeValueAsString(value))

    private fun CollectionOrgDiscoveriesRecord.toDiscovery() = OrgDiscovery(
        organizationId = organizationId!!,
        status = DiscoveryStatus.valueOf(status!!),
        excluded = excluded == true,
        requestedAt = requestedAt,
        requestedBy = requestedBy,
        failureCount = failureCount ?: 0,
        lastRunId = lastRunId,
        searchedAt = searchedAt,
        updatedAt = updatedAt!!,
    )

    @Suppress("UNCHECKED_CAST")
    private fun CollectionDiscoveryRunsRecord.toRun() = DiscoveryRun(
        id = id!!,
        organizationId = organizationId!!,
        trigger = DiscoveryTrigger.valueOf(trigger!!),
        status = DiscoveryRunStatus.valueOf(status!!),
        keywords = keywords.orEmpty().filterNotNull(),
        candidateCount = candidateCount ?: 0,
        linkedCount = linkedCount ?: 0,
        knownCount = knownCount ?: 0,
        rejectedCount = rejectedCount ?: 0,
        model = model,
        stats = stats?.let { jsonMapper.readValue(it.data(), Map::class.java) as Map<String, Any?> },
        error = error,
        requestedBy = requestedBy,
        startedAt = startedAt!!,
        finishedAt = finishedAt,
    )

    private fun CollectionCandidatesRecord.toCandidate() = CollectionCandidate(
        id = id!!,
        organizationId = organizationId!!,
        runId = runId,
        lastRunId = lastRunId,
        status = CandidateStatus.valueOf(status!!),
        name = name!!,
        nameKey = nameKey!!,
        kind = ProgramKind.valueOf(kind!!),
        websiteUrl = websiteUrl!!,
        websiteKey = websiteKey!!,
        description = description,
        recurring = recurring,
        evidence = jsonMapper.readValue(evidence!!.data(), EVIDENCE),
        evidenceVerified = evidenceVerified == true,
        programId = programId,
        seenCount = seenCount ?: 1,
        createdAt = createdAt!!,
        lastSeenAt = lastSeenAt!!,
        decidedAt = decidedAt,
        decidedBy = decidedBy,
    )

    private companion object {
        const val SETTINGS_ID: Short = 1
        const val MAX_CHILDREN = 30
        const val MAX_KNOWN_PROGRAMS = 200
        const val MAX_ROUND_NAMES = 5
        const val CLUB = "CLUB"
        val EVIDENCE = object : TypeReference<List<CandidateEvidence>>() {}
        val ST = COLLECTION_DISCOVERY_SETTINGS
        val D = COLLECTION_ORG_DISCOVERIES
        val R = COLLECTION_DISCOVERY_RUNS
        val C = COLLECTION_CANDIDATES
        val O = ORGANIZATIONS
        val P = PROGRAMS
        val A = ACTIVITIES
    }
}
