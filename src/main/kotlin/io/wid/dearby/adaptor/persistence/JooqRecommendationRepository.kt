package io.wid.dearby.adaptor.persistence

import io.wid.dearby.adaptor.persistence.jooq.tables.references.ACTIVITIES
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ACTIVITY_TRACKS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ACTIVITY_TRACK_GROUPS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.DISCOVER_QUEUE_ITEMS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ORGANIZATIONS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.PROGRAMS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.PROGRAM_REGISTRATIONS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.PROGRAM_TAGS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.RECOMMENDATION_SIGNALS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.TAGS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.USERS
import io.wid.dearby.application.recommendation.QueueEntry
import io.wid.dearby.application.recommendation.required.RecommendationRepository
import io.wid.dearby.domain.AuthenticationFailedException
import io.wid.dearby.domain.NotFoundException
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.activity.ActivityId
import io.wid.dearby.domain.activity.RecruitmentStatus
import io.wid.dearby.domain.organization.OrganizationId
import io.wid.dearby.domain.program.ProgramId
import io.wid.dearby.domain.program.ProgramKind
import io.wid.dearby.domain.recommendation.ActivityFacts
import io.wid.dearby.domain.recommendation.ContentText
import io.wid.dearby.domain.recommendation.OrganizationNode
import io.wid.dearby.domain.recommendation.RecommendationSignal
import io.wid.dearby.domain.recommendation.SignalKind
import io.wid.dearby.domain.tag.Tag
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.Record
import org.jooq.impl.DSL.exists
import org.jooq.impl.DSL.field
import org.jooq.impl.DSL.name
import org.jooq.impl.DSL.select
import org.jooq.impl.DSL.selectCount
import org.jooq.impl.DSL.selectOne
import org.jooq.impl.DSL.table
import org.jooq.impl.SQLDataType
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Repository
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneOffset

// 맞춤 대기열(recommendation_signals와 후보 · 기록의 사실). 사실은 활동 · 프로그램 · 태그 · 등록 · 조직 표를 읽기만 한다.
// 모집 상태와 공개 범위의 SQL은 RecruitmentConditions · ProgramListing 한 벌을 활동 저장소와 함께 쓴다
@Repository
class JooqRecommendationRepository(private val dslContext: DSLContext) : RecommendationRepository {

    override fun save(signal: RecommendationSignal) {
        try {
            dslContext.insertInto(RECOMMENDATION_SIGNALS)
                .set(RECOMMENDATION_SIGNALS.USER_ID, signal.userId)
                .set(RECOMMENDATION_SIGNALS.ACTIVITY_ID, signal.activityId)
                .set(RECOMMENDATION_SIGNALS.KIND, signal.kind.name)
                .set(RECOMMENDATION_SIGNALS.TAG_ID, signal.tagId)
                .set(RECOMMENDATION_SIGNALS.CREATED_AT, signal.createdAt)
                .onConflict(
                    RECOMMENDATION_SIGNALS.USER_ID,
                    RECOMMENDATION_SIGNALS.ACTIVITY_ID,
                    RECOMMENDATION_SIGNALS.KIND,
                )
                .doUpdate()
                .set(RECOMMENDATION_SIGNALS.TAG_ID, signal.tagId)
                .set(RECOMMENDATION_SIGNALS.CREATED_AT, signal.createdAt)
                .execute()
        } catch (e: DataIntegrityViolationException) {
            when (constraintOf(e)) {
                USER_FOREIGN_KEY -> throw AuthenticationFailedException(
                    "계정을 찾을 수 없습니다",
                    "User not found: ${signal.userId}",
                    e,
                )

                ACTIVITY_FOREIGN_KEY -> throw NotFoundException(
                    "활동을 찾을 수 없습니다",
                    "Activity not found: ${signal.activityId}",
                )

                else -> throw e
            }
        }
    }

    override fun delete(userId: UserId, activityId: ActivityId, kind: SignalKind): Boolean =
        dslContext.deleteFrom(RECOMMENDATION_SIGNALS)
            .where(
                RECOMMENDATION_SIGNALS.USER_ID.eq(userId),
                RECOMMENDATION_SIGNALS.ACTIVITY_ID.eq(activityId),
                RECOMMENDATION_SIGNALS.KIND.eq(kind.name),
            )
            .execute() == 1

    override fun findSignals(userId: UserId): List<RecommendationSignal> = dslContext.selectFrom(RECOMMENDATION_SIGNALS)
        .where(RECOMMENDATION_SIGNALS.USER_ID.eq(userId))
        .fetch {
            RecommendationSignal(
                it.userId!!,
                it.activityId!!,
                SignalKind.valueOf(it.kind!!),
                it.tagId,
                it.createdAt!!.withOffsetSameInstant(ZoneOffset.UTC),
            )
        }

    override fun deleteOfUsersWithdrawnBefore(before: OffsetDateTime): Int {
        val withdrawn = select(USERS.ID).from(USERS).where(USERS.DELETED_AT.lt(before))
        dslContext.deleteFrom(DISCOVER_QUEUE_ITEMS).where(DISCOVER_QUEUE_ITEMS.USER_ID.`in`(withdrawn)).execute()
        return dslContext.deleteFrom(
            RECOMMENDATION_SIGNALS,
        ).where(RECOMMENDATION_SIGNALS.USER_ID.`in`(withdrawn)).execute()
    }

    override fun findQueue(userId: UserId, date: LocalDate): List<QueueEntry> =
        dslContext.selectFrom(DISCOVER_QUEUE_ITEMS)
            .where(DISCOVER_QUEUE_ITEMS.USER_ID.eq(userId), DISCOVER_QUEUE_ITEMS.QUEUE_DATE.eq(date))
            .orderBy(DISCOVER_QUEUE_ITEMS.POSITION)
            .fetch {
                QueueEntry(
                    it.position!!.toInt(),
                    it.programId!!,
                    it.activityId,
                    it.reasons!!.filterNotNull(),
                    it.createdAt!!,
                )
            }

    override fun appendQueue(userId: UserId, date: LocalDate, entries: List<QueueEntry>, at: OffsetDateTime) {
        if (entries.isEmpty()) return
        val insert = entries.fold(
            dslContext.insertInto(
                DISCOVER_QUEUE_ITEMS,
                DISCOVER_QUEUE_ITEMS.USER_ID,
                DISCOVER_QUEUE_ITEMS.QUEUE_DATE,
                DISCOVER_QUEUE_ITEMS.POSITION,
                DISCOVER_QUEUE_ITEMS.PROGRAM_ID,
                DISCOVER_QUEUE_ITEMS.ACTIVITY_ID,
                DISCOVER_QUEUE_ITEMS.REASONS,
                DISCOVER_QUEUE_ITEMS.CREATED_AT,
            ),
        ) { step, entry ->
            step.values(
                userId,
                date,
                entry.position.toShort(),
                entry.programId,
                entry.activityId,
                entry.reasons.toTypedArray(),
                at,
            )
        }
        insert.onConflictDoNothing().execute()
    }

    override fun deleteQueuesBefore(userId: UserId, date: LocalDate) {
        dslContext.deleteFrom(DISCOVER_QUEUE_ITEMS)
            .where(DISCOVER_QUEUE_ITEMS.USER_ID.eq(userId), DISCOVER_QUEUE_ITEMS.QUEUE_DATE.lt(date))
            .execute()
    }

    // 공개 목록에 나오는 모든 활동(모집 중 · 모집 예정 · 지난 활동 묶음, RecruitmentConditions.listed)
    override fun findCandidates(now: LocalDateTime): List<ActivityFacts> =
        facts(RecruitmentConditions.listed(now).and(ProgramListing.listed()))

    override fun findFacts(ids: Collection<ActivityId>): List<ActivityFacts> =
        if (ids.isEmpty()) emptyList() else facts(ACTIVITIES.ID.`in`(ids))

    // 재귀 CTE 한 번: ids에서 parent_id를 따라 맨 위까지 모은다(JooqOrganizationRepository.findWithAncestors와 같은 방식).
    // 바로 아래 조직 수는 확인된 하위 조직만 센다(하위 조직 목록과 같다)
    override fun findOrganizationChains(ids: Collection<OrganizationId>): Map<OrganizationId, OrganizationNode> {
        if (ids.isEmpty()) return emptyMap()
        val upward = name("upward")
        val upwardId = field(name("upward", "id"), SQLDataType.UUID)
        val ancestry = upward.fields("id").`as`(
            select(ORGANIZATIONS.ID)
                .from(ORGANIZATIONS)
                .where(ORGANIZATIONS.ID.`in`(ids.distinct()))
                .union(
                    select(ORGANIZATIONS.PARENT_ID)
                        .from(ORGANIZATIONS)
                        .join(table(upward)).on(ORGANIZATIONS.ID.eq(upwardId))
                        .where(ORGANIZATIONS.PARENT_ID.isNotNull),
                ),
        )
        val children = ORGANIZATIONS.`as`("children")
        val childCount = field(
            selectCount().from(children).where(children.PARENT_ID.eq(ORGANIZATIONS.ID), children.VERIFIED.isTrue),
        )
        return dslContext.withRecursive(ancestry)
            .select(ORGANIZATIONS.ID, ORGANIZATIONS.NAME, ORGANIZATIONS.PARENT_ID, childCount)
            .from(ORGANIZATIONS)
            .where(ORGANIZATIONS.ID.`in`(select(upwardId).from(ancestry)))
            .fetch { OrganizationNode(it.value1()!!, it.value2()!!, it.value3(), it.value4() ?: 0) }
            .associateBy { it.id }
    }

    // 활동 행과 그 프로그램(이름 · 종류 · 여는 조직 · 등록된 조직), 내용 유사도에 쓸 글(활동 이름 · 소개, 프로그램 소개, 여는 조직
    // 이름 · 등록된 조직 이름)을 한 번에, 태그는 프로그램마다 한 번 더 읽는다
    private fun facts(condition: Condition): List<ActivityFacts> {
        val registered = ORGANIZATIONS.`as`("registered")
        val rows = dslContext.select(
            ACTIVITIES.ID,
            ACTIVITIES.PROGRAM_ID,
            PROGRAMS.NAME,
            ACTIVITIES.NAME,
            ACTIVITIES.DESCRIPTION,
            PROGRAMS.DESCRIPTION,
            ORGANIZATIONS.NAME,
            registered.NAME,
            PROGRAMS.KIND,
            PROGRAMS.ORGANIZATION_ID,
            PROGRAM_REGISTRATIONS.ORGANIZATION_ID,
            ACTIVITIES.RECRUIT_TO_DATE,
            ACTIVITIES.RECRUIT_TO_TIME,
            ACTIVITIES.RECRUIT_FROM_DATE,
            ACTIVITIES.RECRUIT_FROM_TIME,
            ACTIVITIES.CLOSED_AT,
            RecruitmentConditions.referenceDate,
        )
            .from(ACTIVITIES)
            .join(PROGRAMS).on(PROGRAMS.ID.eq(ACTIVITIES.PROGRAM_ID))
            .leftJoin(PROGRAM_REGISTRATIONS).on(PROGRAM_REGISTRATIONS.PROGRAM_ID.eq(PROGRAMS.ID))
            .leftJoin(ORGANIZATIONS).on(ORGANIZATIONS.ID.eq(PROGRAMS.ORGANIZATION_ID))
            .leftJoin(registered).on(registered.ID.eq(PROGRAM_REGISTRATIONS.ORGANIZATION_ID))
            .where(condition)
            .fetch()
        val tags = tagsOf(rows.map { it.value2()!! }.distinct())
        return rows.map { it.toFacts(tags) }
    }

    private fun tagsOf(programIds: List<ProgramId>): Map<ProgramId, List<Tag>> {
        if (programIds.isEmpty()) return emptyMap()
        return dslContext.select(PROGRAM_TAGS.PROGRAM_ID, TAGS.ID, TAGS.NAME)
            .from(PROGRAM_TAGS)
            .join(TAGS).on(TAGS.ID.eq(PROGRAM_TAGS.TAG_ID))
            .where(PROGRAM_TAGS.PROGRAM_ID.`in`(programIds))
            .orderBy(PROGRAM_TAGS.POSITION)
            .fetchGroups({ it.value1()!! }, { Tag(it.value2()!!, it.value3()!!) })
    }

    private fun Record.toFacts(tags: Map<ProgramId, List<Tag>>): ActivityFacts {
        val programId = get(ACTIVITIES.PROGRAM_ID)!!
        val text = ContentText(
            activityName = get(ACTIVITIES.NAME)!!,
            activityDescription = get(ACTIVITIES.DESCRIPTION),
            programDescription = get(PROGRAMS.DESCRIPTION),
            organizationNames = listOfNotNull(
                get(ORGANIZATION_NAME_INDEX, String::class.java),
                get(REGISTERED_NAME_INDEX, String::class.java),
            ).distinct(),
        )
        return ActivityFacts(
            activityId = get(ACTIVITIES.ID)!!,
            programId = programId,
            programName = get(PROGRAMS.NAME)!!,
            kind = ProgramKind.valueOf(get(PROGRAMS.KIND)!!),
            organizationId = get(PROGRAMS.ORGANIZATION_ID),
            registeredOrganizationId = get(PROGRAM_REGISTRATIONS.ORGANIZATION_ID),
            tags = tags[programId].orEmpty(),
            recruitEnd = get(ACTIVITIES.RECRUIT_TO_DATE)?.atTime(
                get(ACTIVITIES.RECRUIT_TO_TIME) ?: RecruitmentStatus.UNKNOWN_END,
            ),
            text = text,
            recruitStart = get(ACTIVITIES.RECRUIT_FROM_DATE)?.atTime(
                get(ACTIVITIES.RECRUIT_FROM_TIME) ?: RecruitmentStatus.UNKNOWN_START,
            ),
            closed = get(ACTIVITIES.CLOSED_AT) != null,
            referenceDate = get(RecruitmentConditions.referenceDate),
        )
    }

    private companion object {
        // facts()의 select에서 여는 조직 · 등록된 조직 이름의 자리(같은 표를 두 번 읽어 이름 대신 자리로 꺼낸다)
        const val ORGANIZATION_NAME_INDEX = 6
        const val REGISTERED_NAME_INDEX = 7
        const val USER_FOREIGN_KEY = "recommendation_signals_user_id_fkey"
        const val ACTIVITY_FOREIGN_KEY = "recommendation_signals_activity_id_fkey"
    }
}
