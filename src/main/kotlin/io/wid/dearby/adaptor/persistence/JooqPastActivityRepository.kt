package io.wid.dearby.adaptor.persistence

import io.wid.dearby.adaptor.persistence.jooq.tables.records.PastActivityRequestsRecord
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ORGANIZATIONS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.PAST_ACTIVITY_REQUESTS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.USERS
import io.wid.dearby.application.participation.OrganizationRef
import io.wid.dearby.application.pastactivity.required.PastActivityRepository
import io.wid.dearby.domain.AuthenticationFailedException
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.organization.OrganizationId
import io.wid.dearby.domain.pastactivity.PastActivityRequest
import io.wid.dearby.domain.pastactivity.PastActivityRequestStatus
import io.wid.dearby.domain.program.ProgramKind
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.jooq.impl.DSL.noCondition
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime
import java.time.YearMonth
import java.time.ZoneOffset
import java.util.UUID

// 지난 활동 등록 요청(past_activity_requests, V81). 조직 이름은 organizations를 읽기만 한다(고른 조직의 지금 이름)
@Repository
class JooqPastActivityRepository(private val dslContext: DSLContext) : PastActivityRepository {

    override fun findByUser(userId: UserId): List<Pair<PastActivityRequest, OrganizationRef?>> {
        val requests = dslContext.selectFrom(PAST_ACTIVITY_REQUESTS)
            .where(PAST_ACTIVITY_REQUESTS.USER_ID.eq(userId))
            .orderBy(PAST_ACTIVITY_REQUESTS.CREATED_AT.desc(), PAST_ACTIVITY_REQUESTS.ID)
            .fetch { it.toRequest() }
        val organizations = organizations(requests)
        return requests.map { it to it.organizationId?.let(organizations::get) }
    }

    override fun find(id: UUID, forUpdate: Boolean): PastActivityRequest? {
        val select = dslContext.selectFrom(PAST_ACTIVITY_REQUESTS).where(PAST_ACTIVITY_REQUESTS.ID.eq(id))
        return (if (forUpdate) select.forUpdate().fetchOne() else select.fetchOne())?.toRequest()
    }

    override fun findPage(
        status: PastActivityRequestStatus?,
        offset: Long,
        size: Int,
    ): Pair<List<PastActivityRequest>, Int> {
        val condition = (status?.let { PAST_ACTIVITY_REQUESTS.STATUS.eq(it.name) } ?: noCondition())
            .and(
                PAST_ACTIVITY_REQUESTS.USER_ID.`in`(DSL.select(USERS.ID).from(USERS).where(USERS.DELETED_AT.isNull)),
            )
        val items = dslContext.selectFrom(PAST_ACTIVITY_REQUESTS)
            .where(condition)
            .orderBy(PAST_ACTIVITY_REQUESTS.CREATED_AT, PAST_ACTIVITY_REQUESTS.ID)
            .offset(offset)
            .limit(size)
            .fetch { it.toRequest() }
        return items to dslContext.fetchCount(PAST_ACTIVITY_REQUESTS, condition)
    }

    override fun organizations(requests: Collection<PastActivityRequest>): Map<OrganizationId, OrganizationRef> {
        val ids = requests.mapNotNull { it.organizationId }.distinct()
        if (ids.isEmpty()) return emptyMap()
        return dslContext.select(ORGANIZATIONS.ID, ORGANIZATIONS.NAME)
            .from(ORGANIZATIONS)
            .where(ORGANIZATIONS.ID.`in`(ids))
            .fetch()
            .associate { it.value1()!! to OrganizationRef(it.value1()!!, it.value2()!!) }
    }

    // 없으면 넣고 있으면 바꾼다. 사용자 FK 위반은 계정이 지워진 것이다
    override fun save(request: PastActivityRequest) {
        val values = mapOf(
            PAST_ACTIVITY_REQUESTS.NAME to request.name,
            PAST_ACTIVITY_REQUESTS.ORGANIZATION_ID to request.organizationId,
            PAST_ACTIVITY_REQUESTS.ORGANIZATION_NAME to request.organizationName,
            PAST_ACTIVITY_REQUESTS.PROGRAM_KIND to request.kind.name,
            PAST_ACTIVITY_REQUESTS.START_MONTH to request.from.atDay(1),
            PAST_ACTIVITY_REQUESTS.END_MONTH to request.to?.atDay(1),
            PAST_ACTIVITY_REQUESTS.URL to request.url,
            PAST_ACTIVITY_REQUESTS.COMPLETED to request.completed,
            PAST_ACTIVITY_REQUESTS.STATUS to request.status.name,
            PAST_ACTIVITY_REQUESTS.ACTIVITY_ID to request.activityId,
            PAST_ACTIVITY_REQUESTS.REASON to request.reason,
            PAST_ACTIVITY_REQUESTS.DECIDED_BY to request.decidedBy,
            PAST_ACTIVITY_REQUESTS.DECIDED_AT to request.decidedAt,
            PAST_ACTIVITY_REQUESTS.UPDATED_AT to request.updatedAt,
        )
        try {
            dslContext.insertInto(PAST_ACTIVITY_REQUESTS)
                .set(PAST_ACTIVITY_REQUESTS.ID, request.id)
                .set(PAST_ACTIVITY_REQUESTS.USER_ID, request.userId)
                .set(PAST_ACTIVITY_REQUESTS.CREATED_AT, request.createdAt)
                .set(values)
                .onConflict(PAST_ACTIVITY_REQUESTS.ID)
                .doUpdate()
                .set(values)
                .execute()
        } catch (e: DataIntegrityViolationException) {
            if (constraintOf(e) != USER_FOREIGN_KEY) throw e
            throw AuthenticationFailedException("계정을 찾을 수 없습니다", "User not found: ${request.userId}", e)
        }
    }

    override fun delete(id: UUID) {
        dslContext.deleteFrom(PAST_ACTIVITY_REQUESTS).where(PAST_ACTIVITY_REQUESTS.ID.eq(id)).execute()
    }

    override fun deleteOfUsersWithdrawnBefore(before: OffsetDateTime): Int = dslContext
        .deleteFrom(PAST_ACTIVITY_REQUESTS)
        .where(
            PAST_ACTIVITY_REQUESTS.USER_ID.`in`(DSL.select(USERS.ID).from(USERS).where(USERS.DELETED_AT.lt(before))),
        )
        .execute()

    private fun PastActivityRequestsRecord.toRequest() = PastActivityRequest(
        id = id!!,
        userId = userId!!,
        name = name!!,
        organizationId = organizationId,
        organizationName = organizationName!!,
        kind = ProgramKind.valueOf(programKind!!),
        from = YearMonth.from(startMonth!!),
        to = endMonth?.let(YearMonth::from),
        url = url,
        completed = completed!!,
        status = PastActivityRequestStatus.valueOf(status!!),
        activityId = activityId,
        reason = reason,
        decidedBy = decidedBy,
        decidedAt = decidedAt?.withOffsetSameInstant(ZoneOffset.UTC),
        createdAt = createdAt!!.withOffsetSameInstant(ZoneOffset.UTC),
        updatedAt = updatedAt!!.withOffsetSameInstant(ZoneOffset.UTC),
    )

    private companion object {
        const val USER_FOREIGN_KEY = "past_activity_requests_user_id_fkey"
    }
}
