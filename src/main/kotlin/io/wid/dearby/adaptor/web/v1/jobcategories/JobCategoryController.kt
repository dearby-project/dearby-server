package io.wid.dearby.adaptor.web.v1.jobcategories

import io.wid.dearby.application.job.JobCategoryNode
import io.wid.dearby.application.job.JobCategoryService
import io.wid.dearby.domain.job.JobCategory
import io.wid.dearby.domain.job.JobCategoryPath
import io.wid.dearby.domain.user.UserRole
import jakarta.annotation.security.PermitAll
import jakarta.annotation.security.RolesAllowed
import jakarta.validation.Valid
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.PositiveOrZero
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
import java.util.UUID

// 직무 분류(docs/api/job-category.md, #139). 나무는 토큰 없이(@PermitAll), 만들기·고치기·지우기는 관리자만(@RolesAllowed ADMIN).
// 나무는 맨 위 단계부터 아래 분류를 담아 한 번에 준다(고르기 화면이 한 번에 그린다). 형식이 틀린 본문은 인가보다 먼저 400이다(@Valid)
@RestController
@RequestMapping("/v1/job-categories")
class JobCategoryController(private val jobCategoryService: JobCategoryService) {

    @PermitAll
    @GetMapping
    fun tree() = JobCategoryTreeResponse(jobCategoryService.tree().map(JobCategoryNodeResponse::from))

    // 201과 만든 분류. 없는 부모 400, 같은 부모 아래 같은 이름(대소문자 무시)이 있으면 409 JOB_CATEGORY_NAME_TAKEN
    @RolesAllowed(UserRole.Name.ADMIN)
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    fun create(@Valid @RequestBody request: JobCategoryRequest) =
        JobCategoryResponse.from(jobCategoryService.create(request.parentId, request.name, request.position))

    // 전체 바꾸기(부모·이름·순서). 없는 분류 404, 자기 자신이나 그 아래 분류를 부모로 고르면 400
    @RolesAllowed(UserRole.Name.ADMIN)
    @PutMapping("/{id}")
    fun update(@PathVariable("id") id: UUID, @Valid @RequestBody request: JobCategoryRequest) =
        JobCategoryResponse.from(jobCategoryService.update(id, request.parentId, request.name, request.position))

    // 없는 분류 404, 아래 분류가 있으면 409 HAS_CHILDREN, 현직업이나 희망 직무로 고른 사람이 있으면 409 JOB_CATEGORY_IN_USE
    @RolesAllowed(UserRole.Name.ADMIN)
    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun delete(@PathVariable("id") id: UUID) = jobCategoryService.delete(id)
}

// 만들기·고치기 본문. parentId가 null이면 맨 위 단계, 이름은 앞뒤 공백을 지운 30자까지, position은 0 이상(작을수록 앞)
data class JobCategoryRequest(
    val parentId: UUID? = null,
    @field:NotBlank @field:Size(max = JobCategory.NAME_MAX_LENGTH) val name: String,
    @field:PositiveOrZero val position: Int,
)

// 조상 사슬의 항목과 프로필의 고른 분류가 함께 쓰는 요약
data class JobCategorySummaryResponse(val id: UUID, val name: String) {
    companion object {
        fun from(category: JobCategory) = JobCategorySummaryResponse(category.id, category.name)
    }
}

// 만들기·고치기 응답: 분류 하나와 조상 사슬(맨 위부터 바로 위 부모까지, 맨 위 단계면 빈 목록)
data class JobCategoryResponse(
    val id: UUID,
    val parentId: UUID?,
    val name: String,
    val position: Int,
    val ancestors: List<JobCategorySummaryResponse>,
) {
    companion object {
        fun from(path: JobCategoryPath) = with(path.category) {
            JobCategoryResponse(id, parentId, name, position, path.ancestors.map(JobCategorySummaryResponse::from))
        }
    }
}

// 나무의 분류 하나와 아래 분류(position 순, 같으면 이름 순, 없으면 빈 목록)
data class JobCategoryNodeResponse(
    val id: UUID,
    val name: String,
    val position: Int,
    val children: List<JobCategoryNodeResponse>,
) {
    companion object {
        fun from(node: JobCategoryNode): JobCategoryNodeResponse = with(node.category) {
            JobCategoryNodeResponse(id, name, position, node.children.map(::from))
        }
    }
}

data class JobCategoryTreeResponse(val items: List<JobCategoryNodeResponse>)
