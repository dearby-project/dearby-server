package io.wid.dearby.application.collection

import io.wid.dearby.application.activity.ActivityService
import io.wid.dearby.application.collection.required.CollectionRepository
import io.wid.dearby.domain.ConflictException
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.NotFoundException
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.activity.Activity
import io.wid.dearby.domain.activity.CollectionSource
import io.wid.dearby.domain.collection.CollectedActivity
import io.wid.dearby.domain.collection.CollectedField
import io.wid.dearby.domain.collection.CollectionItem
import io.wid.dearby.domain.collection.ItemStatus
import io.wid.dearby.domain.user.User
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component

// 수집 결과를 활동에 반영한다(docs/api/collection.md "반영"). 새 기수는 활동을 만들고(바깥 신청), 이미 있는 활동은 값이 있는 칸만 바꾼다
// (수집이 비운 칸으로 운영자가 넣은 값을 지우지 않는다). 일정은 제목으로 맞춰 날짜를 고치고 새 일정을 더한다.
// 운영자가 공개하기를 누르거나(operator) 시리즈가 확인 없이 공개면 배치 행위자(CollectionActors.COLLECTOR)로 부른다
@Component
class CollectionApplier(private val repository: CollectionRepository, private val activityService: ActivityService) {

    private val log = LoggerFactory.getLogger(javaClass)

    /**
     * 반영하고 결과를 APPLIED로 남긴다.
     * @throws InvalidInputException 값이 활동 규칙에 맞지 않을 때
     * @throws ConflictException 같은 이름의 다른 활동, 고른 일정을 지움 등
     * @throws NotFoundException 이어진 활동이 그새 지워졌을 때
     */
    @Throws(InvalidInputException::class, ConflictException::class, NotFoundException::class)
    fun apply(item: CollectionItem, actor: User, decidedBy: UserId?): CollectionItem {
        val values = CollectedConversion.values(item.effective, item.programId)
        val activityId = if (item.activityId == null) {
            activityService.create(actor, CollectedConversion.draft(values, item.programId)).activity.id
        } else {
            val fields = CollectedField.entries.filter { item.effective.present(it) }.toSet()
            activityService.applyCollected(actor, item.activityId, values, fields, replaceSchedules = false).activity.id
        }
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
     */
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
        activityService.applyCollected(actor, activityId, values, fields.toSet(), replaceSchedules = true)
        if (CollectedField.SCHEDULES in fields) recordSource(item, correct)
    }

    // 이미 있는 활동과 견줘 할 일이 없는지: 값이 있는 칸이 모두 같고, 수집한 일정이 모두 활동의 기본 일정에 있다
    fun unchanged(item: CollectionItem, activity: Activity): Boolean {
        val current = CollectedConversion.of(activity)
        return CollectedField.entries.filter { item.effective.present(it) }.all { field ->
            if (field == CollectedField.SCHEDULES) {
                val existing = current.schedules.map { it.normalized() }.toSet()
                item.effective.schedules.all { it.normalized() in existing }
            } else {
                item.effective.normalized(field) == current.normalized(field)
            }
        }
    }

    // 결과에 남길 반영 실패 이유(사용자에게 보여도 되는 문장)
    fun reason(e: RuntimeException): String = when (e) {
        is InvalidInputException -> e.detail
        is ConflictException -> e.detail
        is NotFoundException -> e.detail
        else -> "반영하지 못했습니다"
    }
}
