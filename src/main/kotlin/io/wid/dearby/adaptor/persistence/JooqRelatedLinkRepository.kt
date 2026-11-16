package io.wid.dearby.adaptor.persistence

import io.wid.dearby.adaptor.persistence.jooq.tables.records.ActivityRelatedLinksRecord
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ACTIVITY_RELATED_LINKS
import io.wid.dearby.application.relatedactivity.required.RelatedLinkRepository
import io.wid.dearby.domain.NotFoundException
import io.wid.dearby.domain.activity.ActivityId
import io.wid.dearby.domain.program.ProgramId
import io.wid.dearby.domain.relatedactivity.RelatedEligibility
import io.wid.dearby.domain.relatedactivity.RelatedLink
import io.wid.dearby.domain.relatedactivity.RelatedTarget
import org.jooq.DSLContext
import org.jooq.impl.DSL.noCondition
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Repository

// 관련 활동(activity_related_links). 활동마다 한 행
@Repository
class JooqRelatedLinkRepository(private val dslContext: DSLContext) : RelatedLinkRepository {

    override fun find(activityId: ActivityId): RelatedLink? = dslContext.selectFrom(ACTIVITY_RELATED_LINKS)
        .where(ACTIVITY_RELATED_LINKS.ACTIVITY_ID.eq(activityId))
        .fetchOne()
        ?.let(::toLink)

    override fun save(link: RelatedLink) {
        val (activityId, programId) = when (val target = link.target) {
            is RelatedTarget.OfActivity -> target.activityId to null
            is RelatedTarget.OfSeries -> null to target.programId
        }
        try {
            dslContext.insertInto(ACTIVITY_RELATED_LINKS)
                .set(ACTIVITY_RELATED_LINKS.ACTIVITY_ID, link.activityId)
                .set(ACTIVITY_RELATED_LINKS.TARGET_ACTIVITY_ID, activityId)
                .set(ACTIVITY_RELATED_LINKS.TARGET_PROGRAM_ID, programId)
                .set(ACTIVITY_RELATED_LINKS.ELIGIBILITY, link.eligibility.name)
                .set(ACTIVITY_RELATED_LINKS.CREATED_BY, link.createdBy)
                .set(ACTIVITY_RELATED_LINKS.CREATED_AT, link.createdAt)
                .onConflict(ACTIVITY_RELATED_LINKS.ACTIVITY_ID)
                .doUpdate()
                .set(ACTIVITY_RELATED_LINKS.TARGET_ACTIVITY_ID, activityId)
                .set(ACTIVITY_RELATED_LINKS.TARGET_PROGRAM_ID, programId)
                .set(ACTIVITY_RELATED_LINKS.ELIGIBILITY, link.eligibility.name)
                .set(ACTIVITY_RELATED_LINKS.CREATED_BY, link.createdBy)
                .set(ACTIVITY_RELATED_LINKS.CREATED_AT, link.createdAt)
                .execute()
        } catch (e: DataIntegrityViolationException) {
            when (constraintOf(e)) {
                ACTIVITY_FOREIGN_KEY ->
                    throw NotFoundException("활동을 찾을 수 없습니다", "Activity not found: ${link.activityId}")

                TARGET_ACTIVITY_FOREIGN_KEY ->
                    throw NotFoundException("활동을 찾을 수 없습니다", "Activity not found: $activityId")

                TARGET_PROGRAM_FOREIGN_KEY ->
                    throw NotFoundException("프로그램을 찾을 수 없습니다", "Program not found: $programId")

                else -> throw e
            }
        }
    }

    override fun delete(activityId: ActivityId): Boolean = dslContext.deleteFrom(ACTIVITY_RELATED_LINKS)
        .where(ACTIVITY_RELATED_LINKS.ACTIVITY_ID.eq(activityId))
        .execute() == 1

    override fun findPointingTo(targetActivityId: ActivityId?, targetProgramId: ProgramId?): List<RelatedLink> {
        if (targetActivityId == null && targetProgramId == null) return emptyList()
        val byActivity = targetActivityId?.let { ACTIVITY_RELATED_LINKS.TARGET_ACTIVITY_ID.eq(it) } ?: noCondition()
        val byProgram = targetProgramId?.let { ACTIVITY_RELATED_LINKS.TARGET_PROGRAM_ID.eq(it) } ?: noCondition()
        val condition = when {
            targetActivityId == null -> byProgram
            targetProgramId == null -> byActivity
            else -> byActivity.or(byProgram)
        }
        return dslContext.selectFrom(ACTIVITY_RELATED_LINKS)
            .where(condition)
            .orderBy(ACTIVITY_RELATED_LINKS.CREATED_AT, ACTIVITY_RELATED_LINKS.ACTIVITY_ID)
            .fetch(::toLink)
    }

    private fun toLink(record: ActivityRelatedLinksRecord) = RelatedLink(
        activityId = record.activityId!!,
        target = record.targetActivityId?.let { RelatedTarget.OfActivity(it) }
            ?: RelatedTarget.OfSeries(record.targetProgramId!!),
        eligibility = RelatedEligibility.valueOf(record.eligibility!!),
        createdBy = record.createdBy,
        createdAt = record.createdAt!!,
    )

    private companion object {
        const val ACTIVITY_FOREIGN_KEY = "activity_related_links_activity_id_fkey"
        const val TARGET_ACTIVITY_FOREIGN_KEY = "activity_related_links_target_activity_id_fkey"
        const val TARGET_PROGRAM_FOREIGN_KEY = "activity_related_links_target_program_id_fkey"
    }
}
