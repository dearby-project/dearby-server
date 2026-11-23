package io.wid.dearby.application.collection

import io.wid.dearby.application.activity.ActivityService
import io.wid.dearby.application.activity.CollectedActivityService
import io.wid.dearby.application.activity.CollectedScheduleValue
import io.wid.dearby.application.collection.required.CollectionRepository
import io.wid.dearby.application.timetable.CollectedTimetablePlan
import io.wid.dearby.application.timetable.CollectedTimetableRules
import io.wid.dearby.application.timetable.CollectedTimetableValue
import io.wid.dearby.application.timetable.ReplacedSchedule
import io.wid.dearby.application.timetable.TimetableService
import io.wid.dearby.domain.ConflictException
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.NotFoundException
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.activity.Activity
import io.wid.dearby.domain.activity.ActivityId
import io.wid.dearby.domain.activity.CollectionSource
import io.wid.dearby.domain.activity.Schedule
import io.wid.dearby.domain.collection.CollectedActivity
import io.wid.dearby.domain.collection.CollectedField
import io.wid.dearby.domain.collection.CollectionItem
import io.wid.dearby.domain.collection.ItemStatus
import io.wid.dearby.domain.timetable.Timetable
import io.wid.dearby.domain.user.User
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional

// 수집 결과를 활동에 반영한다(docs/api/collection.md "반영"). 새 기수는 활동을 만들고(바깥 신청), 이미 있는 활동은 값이 있는 칸만 바꾼다
// (수집이 비운 칸으로 운영자가 넣은 값을 지우지 않는다). 일정은 제목으로 맞춰 날짜를 고치고 새 일정을 더하며, 블록이 대신하는 옛 조각 일정은 지운다.
// 시간표는 수집 항목만 수집값으로 맞추고 손으로 넣은 항목은 그대로 둔다(docs/api/collection.md "시간표 반영").
// 운영자가 공개하기를 누르거나(operator) 시리즈가 확인 없이 공개면 배치 행위자(CollectionActors.COLLECTOR)로 부른다
@Component
class CollectionApplier(
    private val repository: CollectionRepository,
    private val activityService: ActivityService,
    private val collectedActivities: CollectedActivityService,
    private val timetableService: TimetableService,
) {

    private val log = LoggerFactory.getLogger(javaClass)

    /**
     * 반영하고 결과를 APPLIED로 남긴다. 활동 · 트랙 · 시간표 · 결과를 한 트랜잭션에서 쓴다(시간표가 규칙에 맞지 않으면 활동 쓰기도 되돌아간다).
     * 이미 있는 활동이면 수집한 블록이 대신하는 옛 조각 일정을 지우고 그 내용을 블록의 시간표로 옮긴다(docs/api/collection.md "블록이 대신하는 옛 일정").
     * @throws InvalidInputException 값이 활동 · 시간표 규칙에 맞지 않을 때
     * @throws ConflictException 같은 이름의 다른 활동, 고른 일정을 지움 등
     * @throws NotFoundException 이어진 활동이 그새 지워졌을 때
     */
    @Throws(InvalidInputException::class, ConflictException::class, NotFoundException::class)
    @Transactional
    fun apply(item: CollectionItem, actor: User, decidedBy: UserId?): CollectionItem {
        val values = CollectedConversion.values(item.effective, item.programId)
        val timetable = CollectedConversion.timetable(item.effective, values)
        val (activityId, replaced, before) = if (item.activityId == null) {
            Triple(
                activityService.create(actor, CollectedConversion.draft(values, item.programId)).activity.id,
                emptyList(),
                null,
            )
        } else {
            activityService.lockForJoining(item.activityId)
            val current = collectedActivities.findForCollection(item.activityId)
                ?: throw NotFoundException("활동을 찾을 수 없습니다", "Activity not found: ${item.activityId}")
            val replacements = replacedSchedules(current, values.schedules)
            val before = timetableService.snapshot(item.activityId)
            val fields = CollectedField.entries.filter { item.effective.present(it) }.toSet()
            activityService.applyCollected(
                actor,
                item.activityId,
                values,
                fields,
                replaceSchedules = false,
                dropSchedules = replacements.map { it.schedule.id }.toSet(),
            )
            Triple(item.activityId, replacements, before)
        }
        applyTimetable(activityId, timetable, timetable.isNotEmpty(), replaced, before)
        val applied = item.copy(
            activityId = activityId,
            status = ItemStatus.APPLIED,
            error = null,
            decidedAt = CollectionActors.now(),
            decidedBy = decidedBy,
        )
        repository.updateItem(applied)
        recordSource(applied, item.effective)
        return applied
    }

    // 트랙을 잇고(없는 트랙은 골라 담기 구분에 더한다) 시간표를 반영한다. 넣을 것도 옮길 것도 없으면 아무것도 하지 않는다
    private fun applyTimetable(
        activityId: ActivityId,
        values: List<CollectedTimetableValue>,
        replaceCollected: Boolean,
        replaced: List<ReplacedSchedule>,
        before: Timetable?,
    ) {
        if (!replaceCollected && replaced.isEmpty()) return
        val tracks = values.mapNotNull { it.track }
        if (tracks.isNotEmpty()) collectedActivities.ensureCollectedTracks(activityId, tracks)
        val plan = timetableService.applyCollected(activityId, values, replaceCollected, replaced, before)
        log.info("Collected timetable applied to activity {}: {}", activityId, plan)
        // 전에 수집 항목만 쓰던 트랙 가운데 이제 아무 항목도 쓰지 않는 것은 지운다(다시 수집해 트랙 이름이 바뀐 경우: "메인홀" → "Track 1")
        val usedBefore = before?.items.orEmpty().filter { it.collected }.flatMap { it.trackIds }.toSet()
        if (usedBefore.isNotEmpty()) {
            val usedAfter = timetableService.snapshot(activityId).items.flatMap { it.trackIds }.toSet()
            (usedBefore - usedAfter).takeIf {
                it.isNotEmpty()
            }?.let { collectedActivities.removeUnusedPickTracks(activityId, it) }
        }
    }

    // 수집한 블록이 대신할 옛 조각 일정(블록 제목과 함께)
    private fun replacedSchedules(activity: Activity, schedules: List<CollectedScheduleValue>): List<ReplacedSchedule> =
        collectedActivities.blockReplacements(activity, schedules).flatMap { replacement ->
            replacement.schedules.map { ReplacedSchedule(replacement.block.title, it) }
        }

    /**
     * 반영하면 무엇이 바뀌는지(미리 보기, docs/api/collection.md "반영 미리 보기"). 확인 대기 결과에만 있다. 블록이 대신할 옛 조각 일정과
     * 시간표의 수(넣을 · 이어 쓸 · 지울 수집 항목, 그대로 둘 손 항목). 값이 규칙에 맞지 않거나 활동이 없으면 null이다
     */
    @Suppress("TooGenericExceptionCaught") // 미리 보기는 결과 응답에 곁들이는 것이라 무엇이 실패해도 응답은 낸다
    @Transactional(readOnly = true)
    fun preview(item: CollectionItem): ApplyPreview? {
        if (item.status != ItemStatus.PENDING) return null
        return try {
            val values = CollectedConversion.values(item.effective, item.programId)
            val timetable = CollectedConversion.timetable(item.effective, values)
            val activity = item.activityId?.let { collectedActivities.findForCollection(it) }
            if (activity == null) {
                ApplyPreview(emptyList(), CollectedTimetablePlan.NONE.copy(added = timetable.size))
            } else {
                val replacements = collectedActivities.blockReplacements(activity, values.schedules)
                val replaced = replacements.flatMap { r -> r.schedules.map { ReplacedSchedule(r.block.title, it) } }
                ApplyPreview(
                    replacements.map { r -> BlockPreview(r.block.title, r.schedules) },
                    timetableService.previewCollected(activity, timetable, timetable.isNotEmpty(), replaced),
                )
            }
        } catch (e: RuntimeException) {
            log.debug("Collection preview failed for item {}: {}", item.id, e.message)
            null
        }
    }

    // 반영 미리 보기: 블록마다 대신할 옛 일정, 시간표의 수
    data class ApplyPreview(val replacements: List<BlockPreview>, val timetable: CollectedTimetablePlan)

    data class BlockPreview(val block: String, val schedules: List<Schedule>)

    // 활동에 수집 출처(출처 링크 · 수집 시각)와 일정의 원문 링크를 적는다(docs/api/collection.md "활동에 싣는 수집 정보").
    // 칸 제약(https · 500자)에 맞지 않는 주소는 쓰지 않고(일정 링크는 CollectedConversion이 이미 거른다), 쓰기가 실패해도 반영은 그대로다:
    // 반영은 이미 끝났고 출처는 표시용이라 로그만 남긴다
    @Suppress("TooGenericExceptionCaught")
    fun recordSource(item: CollectionItem, values: CollectedActivity) {
        val activityId = item.activityId ?: return
        try {
            val schedules = CollectedConversion.values(values, item.programId).schedules
            val source = item.sourceUrl.trim().takeIf(CollectedConversion::storableUrl)
                ?.let { CollectionSource(it, item.collectedAt) }
            activityService.recordCollectionSource(activityId, source, schedules)
        } catch (e: RuntimeException) {
            log.warn("Collection source not recorded for item {}: {}", item.id, e.message)
        }
    }

    /**
     * 정답 라벨의 고친 칸을 이어진 활동에 반영한다(운영자 수정과 같은 경로). 고친 칸은 비운 값도 그대로 넣고 일정은 정답 목록으로 맞춘다.
     * 시간표(또는 일정)를 고쳤으면 수집 항목을 정답 시간표로 맞춘다(빈 시간표면 수집 항목을 모두 지운다. 손 항목은 그대로다).
     */
    @Transactional
    @Throws(InvalidInputException::class, ConflictException::class, NotFoundException::class)
    fun applyCorrections(
        item: CollectionItem,
        correct: CollectedActivity,
        fields: Collection<CollectedField>,
        actor: User,
    ) {
        val activityId = item.activityId ?: return
        if (fields.isEmpty()) return
        val values = CollectedConversion.values(correct, item.programId)
        val timetable = CollectedConversion.timetable(correct, values)
        val before = timetableService.snapshot(activityId)
        activityService.applyCollected(actor, activityId, values, fields.toSet(), replaceSchedules = true)
        // 일정을 고치면 블록이 바뀌어 수집 항목이 딸린 일정과 함께 지워졌을 수 있으므로 시간표도 정답으로 다시 맞춘다
        if (CollectedField.TIMETABLE in fields || CollectedField.SCHEDULES in fields) {
            applyTimetable(activityId, timetable, replaceCollected = true, replaced = emptyList(), before = before)
        }
        if (CollectedField.SCHEDULES in fields) recordSource(item, correct)
    }

    // 이미 있는 활동과 견줘 할 일이 없는지: 값이 있는 칸이 모두 같고, 수집한 일정이 모두 활동의 기본 일정에 있으며, 블록이 대신할 옛 일정이 없고,
    // 수집한 시간표가 있으면 이미 있는 수집 항목과 같다(넣을 · 지울 것이 없고 이어 쓰는 항목의 값도 같다)
    fun unchanged(item: CollectionItem, activity: Activity): Boolean {
        val current = CollectedConversion.of(activity)
        val sameFields = CollectedField.entries.filter { item.effective.present(it) }.all { field ->
            when (field) {
                CollectedField.SCHEDULES -> {
                    val existing = current.schedules.map { it.normalized() }.toSet()
                    item.effective.schedules.all { it.normalized() in existing }
                }

                CollectedField.TIMETABLE -> sameTimetable(item, activity)

                else -> item.effective.normalized(field) == current.normalized(field)
            }
        }
        if (!sameFields) return false
        val values = CollectedConversion.values(item.effective, item.programId)
        return collectedActivities.blockReplacements(activity, values.schedules).isEmpty()
    }

    // 수집한 시간표가 이미 있는 수집 항목과 같은지(블록 · 시작 · 끝 · 트랙 · 제목 · 종류 · 장소 · 발표자 · 소개 · 원문 링크)
    private fun sameTimetable(item: CollectionItem, activity: Activity): Boolean {
        val values = CollectedConversion.values(item.effective, item.programId)
        val wanted = CollectedConversion.timetable(item.effective, values).map { value ->
            CollectedTimetableRules.keyed(value) to
                listOf(value.kind, value.place?.name, value.speakers, value.description, value.sourceUrl)
        }.toSet()
        val existing = timetableService.snapshot(activity.id).items.filter { it.collected }.map {
            CollectedTimetableRules.keyed(it, activity) to
                listOf(
                    it.kind,
                    it.place?.name,
                    it.speakers.map { s ->
                        s.copy(bio = null, imageUrl = null)
                    },
                    it.description,
                    it.sourceUrl,
                )
        }.toSet()
        return wanted == existing
    }

    // 결과에 남길 반영 실패 이유(사용자에게 보여도 되는 문장)
    fun reason(e: RuntimeException): String = when (e) {
        is InvalidInputException -> e.detail
        is ConflictException -> e.detail
        is NotFoundException -> e.detail
        else -> "반영하지 못했습니다"
    }
}
