package io.wid.dearby.adaptor.web.v1.assignments

import io.wid.dearby.adaptor.web.v1.activities.MomentRangeResponse
import io.wid.dearby.adaptor.web.v1.activities.MomentRequest
import io.wid.dearby.adaptor.web.v1.activities.MomentResponse
import io.wid.dearby.application.assignment.AssignmentDraft
import io.wid.dearby.application.assignment.AssignmentList
import io.wid.dearby.application.assignment.AssignmentService
import io.wid.dearby.application.assignment.AssignmentView
import io.wid.dearby.application.assignment.ChapterDraft
import io.wid.dearby.application.assignment.ChapterView
import io.wid.dearby.application.assignment.SubmissionCounts
import io.wid.dearby.application.assignment.SubmissionList
import io.wid.dearby.domain.assignment.Assignment
import io.wid.dearby.domain.assignment.Chapter
import io.wid.dearby.domain.assignment.Submission
import io.wid.dearby.domain.assignment.SubmissionStatus
import io.wid.dearby.domain.user.User
import io.wid.dearby.domain.user.UserRole
import jakarta.annotation.security.PermitAll
import jakarta.annotation.security.RolesAllowed
import jakarta.validation.Valid
import jakarta.validation.constraints.Size
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.time.OffsetDateTime
import java.util.UUID

// 챕터와 과제(docs/api/assignment.md). 챕터 보기는 토큰 없이, 나머지는 로그인. 호스트 판정은 AssignmentService가 권한으로 한다
@RestController
@RequestMapping("/v1")
class AssignmentController(private val assignmentService: AssignmentService) {

    @PermitAll
    @GetMapping("/activities/{activityId}/chapters")
    fun chapters(@PathVariable activityId: UUID, user: User?) =
        ChaptersResponse(assignmentService.chapters(activityId, user).map(ChapterResponse::from))

    @RolesAllowed(UserRole.Name.USER, UserRole.Name.ADMIN)
    @PutMapping("/activities/{activityId}/chapters")
    fun replaceChapters(@PathVariable activityId: UUID, @Valid @RequestBody request: ChaptersRequest, user: User) =
        ChaptersResponse(
            assignmentService.replaceChapters(user, activityId, request.chapters.map { it.toDraft() })
                .map(ChapterResponse::from),
        )

    @RolesAllowed(UserRole.Name.USER, UserRole.Name.ADMIN)
    @GetMapping("/activities/{activityId}/assignments")
    fun list(@PathVariable activityId: UUID, user: User) =
        AssignmentListResponse.from(assignmentService.list(user, activityId))

    @RolesAllowed(UserRole.Name.USER, UserRole.Name.ADMIN)
    @PostMapping("/activities/{activityId}/assignments")
    @ResponseStatus(HttpStatus.CREATED)
    fun create(@PathVariable activityId: UUID, @Valid @RequestBody request: AssignmentRequest, user: User) =
        AssignmentResponse.from(assignmentService.create(user, activityId, request.toDraft()))

    @RolesAllowed(UserRole.Name.USER, UserRole.Name.ADMIN)
    @PutMapping("/assignments/{assignmentId}")
    fun update(@PathVariable assignmentId: UUID, @Valid @RequestBody request: AssignmentRequest, user: User) =
        AssignmentResponse.from(assignmentService.update(user, assignmentId, request.toDraft()))

    @RolesAllowed(UserRole.Name.USER, UserRole.Name.ADMIN)
    @DeleteMapping("/assignments/{assignmentId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun delete(@PathVariable assignmentId: UUID, user: User) = assignmentService.delete(user, assignmentId)

    // 제출 현황(호스트만)
    @RolesAllowed(UserRole.Name.USER, UserRole.Name.ADMIN)
    @GetMapping("/assignments/{assignmentId}/submissions")
    fun submissions(@PathVariable assignmentId: UUID, user: User) =
        SubmissionListResponse.from(assignmentService.submissions(user, assignmentId))

    // 내 제출(과제 id로 가리키는 자기 자원). 200과 그 과제(내 상태 · 낸 것)
    @RolesAllowed(UserRole.Name.USER)
    @PutMapping("/assignment-submissions/{assignmentId}")
    fun submit(@PathVariable assignmentId: UUID, @Valid @RequestBody request: SubmissionRequest, user: User) =
        AssignmentResponse.from(assignmentService.submit(user, assignmentId, request.links, request.memo))

    @RolesAllowed(UserRole.Name.USER)
    @DeleteMapping("/assignment-submissions/{assignmentId}")
    fun cancel(@PathVariable assignmentId: UUID, user: User) =
        AssignmentResponse.from(assignmentService.cancel(user, assignmentId))
}

data class ChaptersRequest(@field:Size(max = Chapter.MAX_COUNT) @field:Valid val chapters: List<ChapterRequest>)

data class ChapterRequest(
    val id: UUID? = null,
    @field:Size(max = Chapter.NAME_MAX_LENGTH) val name: String,
    @field:Size(max = 500) val scheduleIds: List<UUID> = emptyList(),
) {
    fun toDraft() = ChapterDraft(id, name, scheduleIds)
}

data class ChaptersResponse(val chapters: List<ChapterResponse>)

// period는 속한 일정과 과제로 정한 기간(모르면 두 칸이 null)
data class ChapterResponse(
    val id: UUID,
    val name: String,
    val scheduleIds: List<UUID>,
    val assignmentIds: List<UUID>,
    val period: MomentRangeResponse,
) {
    companion object {
        fun from(view: ChapterView) = ChapterResponse(
            view.chapter.id,
            view.chapter.name,
            view.chapter.scheduleIds,
            view.assignmentIds,
            MomentRangeResponse.from(view.period),
        )
    }
}

data class AssignmentRequest(
    val chapterId: UUID? = null,
    @field:Size(max = Assignment.TITLE_MAX_LENGTH) val title: String,
    @field:Size(max = Assignment.DESCRIPTION_MAX_LENGTH) val description: String? = null,
    @field:Size(max = Assignment.HOW_TO_SUBMIT_MAX_LENGTH) val howToSubmit: String? = null,
    @field:Valid val opensAt: MomentRequest? = null,
    @field:Valid val dueAt: MomentRequest,
    val acceptLate: Boolean = false,
    @field:Size(max = 15) val trackIds: List<UUID> = emptyList(),
) {
    fun toDraft() = AssignmentDraft(
        chapterId,
        title,
        description,
        howToSubmit,
        opensAt?.toMoment(),
        dueAt.toMoment(),
        acceptLate,
        trackIds,
    )
}

data class SubmissionRequest(
    @field:Size(max = Assignment.MAX_LINK_COUNT) val links: List<String> = emptyList(),
    @field:Size(max = Assignment.MEMO_MAX_LENGTH) val memo: String? = null,
)

// host: 부른 사람이 호스트로 본 목록인지(모든 과제와 counts) 참가자로 본 목록인지(내가 대상인 과제와 status · submission)
data class AssignmentListResponse(val host: Boolean, val items: List<AssignmentResponse>) {
    companion object {
        fun from(list: AssignmentList) = AssignmentListResponse(list.host, list.items.map(AssignmentResponse::from))
    }
}

data class AssignmentResponse(
    val id: UUID,
    val activityId: UUID,
    val chapterId: UUID?,
    val title: String,
    val description: String?,
    val howToSubmit: String?,
    val opensAt: MomentResponse?,
    val dueAt: MomentResponse,
    val acceptLate: Boolean,
    val trackIds: List<UUID>,
    val status: SubmissionStatus?,
    val submission: SubmissionResponse?,
    val counts: SubmissionCounts?,
) {
    companion object {
        fun from(view: AssignmentView) = with(view.assignment) {
            AssignmentResponse(
                id,
                activityId,
                chapterId,
                title,
                description,
                howToSubmit,
                opensAt?.let(MomentResponse::from),
                MomentResponse.from(dueAt),
                acceptLate,
                target.trackIds,
                view.status,
                view.submission?.let(SubmissionResponse::from),
                view.counts,
            )
        }
    }
}

data class SubmissionResponse(
    val links: List<String>,
    val memo: String?,
    val submittedAt: OffsetDateTime,
    val late: Boolean,
) {
    companion object {
        fun from(submission: Submission) =
            SubmissionResponse(submission.links, submission.memo, submission.submittedAt, submission.late)
    }
}

data class SubmissionListResponse(val assignmentId: UUID, val items: List<SubmissionRowResponse>, val totalCount: Int) {
    companion object {
        fun from(list: SubmissionList): SubmissionListResponse {
            val items = list.rows.map {
                val applicant = it.participant.applicant
                SubmissionRowResponse(
                    applicant.applicant.userId,
                    applicant.applicant.handle,
                    applicant.applicant.name,
                    applicant.imageUrl,
                    it.participant.trackIds,
                    it.status,
                    it.submission?.let(SubmissionResponse::from),
                )
            }
            return SubmissionListResponse(list.assignment.id, items, items.size)
        }
    }
}

data class SubmissionRowResponse(
    val userId: UUID,
    val handle: String?,
    val name: String?,
    val imageUrl: String?,
    val trackIds: List<UUID>,
    val status: SubmissionStatus,
    val submission: SubmissionResponse?,
)
