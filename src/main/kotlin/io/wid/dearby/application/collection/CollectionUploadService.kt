package io.wid.dearby.application.collection

import io.wid.dearby.application.activity.ActivityService
import io.wid.dearby.application.collection.required.CollectionRepository
import io.wid.dearby.domain.ConflictException
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.NotFoundException
import io.wid.dearby.domain.activity.Activity
import io.wid.dearby.domain.activity.ActivityId
import io.wid.dearby.domain.collection.CollectedActivity
import io.wid.dearby.domain.collection.CollectedField
import io.wid.dearby.domain.collection.CollectionItem
import io.wid.dearby.domain.collection.CollectionRun
import io.wid.dearby.domain.collection.CollectionSettings
import io.wid.dearby.domain.collection.ItemKind
import io.wid.dearby.domain.collection.ItemStatus
import io.wid.dearby.domain.collection.LabelVerdict
import io.wid.dearby.domain.collection.RunStatus
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionTemplate
import java.time.OffsetDateTime
import java.util.UUID

// 수집 결과 올리기(docs/api/collection.md "결과 올리기"). 배치가 기수 하나를 찾을 때마다 부른다(Claude의 제출 도구가 곧 이 호출이라
// 거절 이유가 Claude에게 돌아가 고쳐 다시 낸다). 서버가 검증 · 같은 실수 보정 · 중복 판정을 하고, 시리즈가 "확인 없이 공개"면 바로 반영한다.
// 반영(활동 만들기 · 고치기)은 활동 서비스의 트랜잭션에서 하고 실패해도 결과는 확인 대기로 남기므로, 이 서비스는 한 트랜잭션으로 감싸지 않는다
@Service
class CollectionUploadService(
    private val repository: CollectionRepository,
    private val activityService: ActivityService,
    private val applier: CollectionApplier,
    private val transactions: TransactionTemplate,
) {

    private val log = LoggerFactory.getLogger(javaClass)

    data class Upload(
        val roundKey: String?,
        val sourceUrl: String,
        val evidenceQuote: String?,
        val collectedAt: OffsetDateTime?,
        val activity: CollectedActivity,
        val evidenceVerified: Boolean? = null,
    )

    /**
     * 기수 하나를 올린다.
     * @return 저장한 결과(상태가 PENDING · APPLIED · UNCHANGED)
     * @throws NotFoundException 없는 실행일 때
     * @throws ConflictException 이미 닫힌 실행일 때(RUN_FINISHED)
     * @throws InvalidInputException 값이 활동 규칙에 맞지 않을 때(칸 이름을 단다)
     */
    @Throws(NotFoundException::class, ConflictException::class, InvalidInputException::class)
    fun submit(runId: UUID, upload: Upload): CollectionItem {
        val run = openRun(runId)
        val sourceUrl = upload.sourceUrl.trim()
        if (!URL.matches(sourceUrl) || sourceUrl.length > URL_MAX_LENGTH) {
            throw InvalidInputException("요청 값이 올바르지 않습니다: sourceUrl")
        }
        CollectedConversion.values(upload.activity, run.programId)
        val roundKey = CollectedActivity.key(upload.roundKey)?.take(KEY_MAX_LENGTH)
        val nameKey = CollectedActivity.key(upload.activity.name)!!
        val (effective, corrected) = sameMistakesCorrected(run, nameKey, roundKey, upload.activity)
        val activityId = repository.findLinkedActivity(run.programId, nameKey, roundKey)
            ?.takeIf { exists(run, it) }
            ?: activityNamed(run, effective.name)?.id
        requireDatedIfNew(activityId, effective)
        val now = CollectionActors.now()
        val item = CollectionItem(
            id = UUID.randomUUID(),
            runId = run.id,
            programId = run.programId,
            activityId = activityId,
            kind = if (activityId == null) ItemKind.NEW else ItemKind.UPDATE,
            status = ItemStatus.PENDING,
            roundKey = roundKey,
            nameKey = nameKey,
            name = upload.activity.name.trim(),
            sourceUrl = sourceUrl,
            evidenceQuote = upload.evidenceQuote?.trim()?.take(QUOTE_MAX_LENGTH)?.ifEmpty { null },
            collected = upload.activity,
            effective = filled(effective, sourceUrl, activityId == null),
            autoCorrectedFields = corrected,
            error = null,
            collectedAt = upload.collectedAt ?: now,
            createdAt = now,
            decidedAt = null,
            decidedBy = null,
            evidenceVerified = upload.evidenceVerified,
        )
        val unchanged = activityId != null && applier.unchanged(item, activityById(run, activityId))
        val stored = if (unchanged) item.copy(status = ItemStatus.UNCHANGED) else item
        transactions.executeWithoutResult {
            repository.findPendingByKeys(run.programId, nameKey, roundKey).forEach {
                repository.updateItem(it.copy(status = ItemStatus.SUPERSEDED, decidedAt = now))
            }
            repository.createItem(stored)
        }
        val autoPublish = (
            repository.findSettings(
                run.programId,
            ) ?: CollectionSettings.default(run.programId)
            ).autoPublish
        if (unchanged) applier.recordSource(stored, stored.effective)
        // 근거를 확인하지 못한 결과는 확인 없이 공개여도 운영자 확인을 기다린다
        return if (unchanged || !autoPublish || upload.evidenceVerified == false) stored else autoPublished(stored)
    }

    // 새 기수는 날짜가 하나라도 있어야 한다: 모집 · 활동 기간의 시작이나 끝, 일정의 시작(글자 날짜만 있는 일정은 세지 않는다).
    // 2026-11-23 첫 실제 수집에서 기간 · 일정이 모두 빈 기수가 확인 대기로 올라왔다
    private fun requireDatedIfNew(activityId: ActivityId?, activity: CollectedActivity) {
        if (activityId != null) return
        val dated = listOf(activity.recruitment, activity.period).any { it.from != null || it.to != null } ||
            activity.schedules.any { it.from != null }
        if (dated) return
        throw InvalidInputException(
            "날짜가 하나도 없는 새 기수는 받지 않습니다: 모집 기간 · 활동 기간 · 일정의 날짜 가운데 하나는 있어야 합니다",
            "New round without any date",
            "UNDATED_ROUND",
        )
    }

    private fun openRun(runId: UUID): CollectionRun {
        val run = repository.findRun(runId)
            ?: throw NotFoundException("수집 실행을 찾을 수 없습니다", "Collection run not found: $runId", "RUN_NOT_FOUND")
        if (run.status != RunStatus.RUNNING) {
            throw ConflictException("이미 닫힌 수집 실행입니다", "Run finished: $runId", "RUN_FINISHED")
        }
        return run
    }

    // 확인 없이 공개: 반영하지 못하면 확인 대기로 남기고 이유를 적는다(운영자가 고쳐 반영한다)
    @Suppress("TooGenericExceptionCaught") // 반영이 왜 실패하든 올린 결과는 남긴다
    private fun autoPublished(item: CollectionItem): CollectionItem = try {
        applier.apply(item, CollectionActors.COLLECTOR, null)
    } catch (e: RuntimeException) {
        log.info("Auto publish failed for collection item {}: {}", item.id, e.message)
        item.copy(error = applier.reason(e)).also { repository.updateItem(it) }
    }

    // 같은 기수에 정답 라벨이 있으면, 지난번과 같은 틀린 값이 다시 온 칸을 정답으로 바꾼다(운영자가 고친 값이 되돌아가지 않게)
    private fun sameMistakesCorrected(
        run: CollectionRun,
        nameKey: String,
        roundKey: String?,
        collected: CollectedActivity,
    ): Pair<CollectedActivity, List<CollectedField>> {
        var effective = collected
        val corrected = mutableListOf<CollectedField>()
        repository.findLabelsByKeys(run.programId, nameKey, roundKey)
            .filter { it.verdict == LabelVerdict.CORRECTED }
            .sortedByDescending { it.updatedAt }
            .forEach { label ->
                label.correctedFields.filter { field ->
                    field !in corrected &&
                        effective.normalized(field) == label.original.normalized(field) &&
                        effective.normalized(field) != label.correct.normalized(field)
                }.forEach { field ->
                    effective = effective.overlay(label.correct, listOf(field))
                    corrected += field
                }
            }
        return effective to corrected
    }

    // 새 활동은 공식 안내가 없으면 출처를, 소개의 원문 주소가 없으면 출처를 넣는다(활동 페이지의 출처 링크)
    private fun filled(activity: CollectedActivity, sourceUrl: String, new: Boolean): CollectedActivity {
        val described = if (activity.description != null && activity.descriptionSourceUrl == null) {
            activity.copy(descriptionSourceUrl = sourceUrl)
        } else {
            activity
        }
        return if (new && described.officialUrl.isNullOrBlank()) described.copy(officialUrl = sourceUrl) else described
    }

    private fun programActivities(run: CollectionRun): List<Activity> =
        activityService.listByProgram(run.programId, 0, MAX_ACTIVITIES, CollectionActors.COLLECTOR).activities.map {
            it.activity
        }

    private fun activityNamed(run: CollectionRun, name: String): Activity? {
        val key = CollectedActivity.key(name)
        return programActivities(run).firstOrNull { CollectedActivity.key(it.name) == key }
    }

    private fun exists(run: CollectionRun, id: ActivityId) = programActivities(run).any { it.id == id }

    private fun activityById(run: CollectionRun, id: ActivityId): Activity = programActivities(run).first {
        it.id == id
    }

    private companion object {
        const val MAX_ACTIVITIES = 100
        const val URL_MAX_LENGTH = 500
        const val KEY_MAX_LENGTH = 100
        const val QUOTE_MAX_LENGTH = 500
        val URL = Regex(Activity.URL_PATTERN)
    }
}
