package io.wid.dearby.adaptor.web.v1.recommendationlab

import io.wid.dearby.application.recommendation.LabCatalog
import io.wid.dearby.application.recommendation.LabDefaults
import io.wid.dearby.application.recommendation.LabJobTerm
import io.wid.dearby.application.recommendation.LabLessField
import io.wid.dearby.application.recommendation.LabProfile
import io.wid.dearby.application.recommendation.LabRecord
import io.wid.dearby.application.recommendation.LabRecordKind
import io.wid.dearby.application.recommendation.LabRequest
import io.wid.dearby.application.recommendation.RecommendationLabService
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.recommendation.QueueWeights
import jakarta.annotation.security.PermitAll
import jakarta.servlet.http.HttpServletRequest
import jakarta.validation.Valid
import jakarta.validation.constraints.DecimalMax
import jakarta.validation.constraints.DecimalMin
import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.NotNull
import jakarta.validation.constraints.Size
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.time.LocalDateTime
import java.util.UUID

/**
 * 추천 실험실(docs/api/recommendation.md "추천 시뮬레이션", 계약 02 "추천 실험실의 시뮬레이션"). 모두 토큰 없이(@PermitAll) 부르는 읽기 전용이다.
 * 실험실 데모(GitHub Pages)가 브라우저에서 부르므로 CORS를 연다(RecommendationLabWebConfig). 횟수 · 본문 크기 한도는 RecommendationLabGuard ·
 * RecommendationLabBodyLimit, 목록 길이 한도는 요청 DTO의 검사다(넘으면 400)
 */
@RestController
@RequestMapping("/v1/lab/recommendation")
class RecommendationLabController(
    private val recommendationLabService: RecommendationLabService,
    private val guard: RecommendationLabGuard,
) {

    // 기본 가중치, 규칙 판, 임베딩 모델과 채워진 정도, 한도
    @PermitAll
    @GetMapping("/defaults")
    fun defaults(httpServletRequest: HttpServletRequest): LabDefaultsResponse {
        guard.read(httpServletRequest)
        return LabDefaultsResponse.from(recommendationLabService.defaults())
    }

    // 가상 프로필의 선택지: 추천 후보가 되는 공개 활동을 시리즈로 묶은 것과 그 조직. 분야는 GET /v1/fields, 직무 분류는 GET /v1/job-categories
    @PermitAll
    @GetMapping("/candidates")
    fun candidates(httpServletRequest: HttpServletRequest): LabCatalogResponse {
        guard.read(httpServletRequest)
        return LabCatalogResponse.from(recommendationLabService.catalog())
    }

    @PermitAll
    @PostMapping("/simulate")
    fun simulate(
        @Valid @RequestBody request: LabSimulationRequest,
        httpServletRequest: HttpServletRequest,
    ): LabSimulationResponse {
        guard.simulation(httpServletRequest)
        val simulation = recommendationLabService.simulate(request.toLabRequest())
        return LabSimulationResponse.from(simulation, request.rankLimit ?: DEFAULT_RANK_LIMIT)
    }

    private companion object {
        const val DEFAULT_RANK_LIMIT = 200
    }
}

// 시뮬레이션 요청. 빠진 칸은 빈 프로필 · 기본 가중치 · 10장 · 임베딩 씀 · 처음 묶음이다. weights는 바꿀 칸만 보내도 된다(나머지는 기본값)
data class LabSimulationRequest(
    @field:Valid val profile: LabProfileRequest? = null,
    val weights: QueueWeights? = null,
    @field:Min(1) @field:Max(MAX_SIZE) val size: Int? = null,
    val useEmbeddings: Boolean? = null,
    @field:Size(max = MAX_BATCHES) val received: List<List<UUID?>?>? = null,
    @field:Min(1) @field:Max(MAX_RANK_LIMIT) val rankLimit: Int? = null,
) {
    fun toLabRequest(): LabRequest {
        val batches = received.orEmpty().map { it.orEmpty().filterNotNull() }
        if (batches.any { it.size > MAX_SIZE }) throw InvalidInputException("요청 값이 올바르지 않습니다: received")
        return LabRequest(
            profile = profile?.toLabProfile() ?: LabProfile(),
            weights = weights ?: QueueWeights(),
            size = size ?: DEFAULT_SIZE,
            useEmbeddings = useEmbeddings ?: true,
            received = batches,
        )
    }

    companion object {
        const val MAX_SIZE = 30L
        const val DEFAULT_SIZE = 10
        const val MAX_BATCHES = 20
        const val MAX_RANK_LIMIT = 5000L
    }
}

// 가상 프로필: 실제 대기열이 회원에게서 읽는 재료와 같은 칸(희망 직무 · 현직업의 직무 분류, 소속, 팔로우, 기록과 반응, 분야 덜 보기)과
// 실험실만의 글 직무 낱말(jobTerms)
data class LabProfileRequest(
    @field:Size(max = MAX_JOBS) val desiredJobs: List<UUID?>? = null,
    @field:Size(max = MAX_JOBS) val currentJobs: List<UUID?>? = null,
    @field:Size(max = MAX_JOB_TERMS) @field:Valid val jobTerms: List<LabJobTermRequest>? = null,
    @field:Size(max = MAX_ORGANIZATIONS) val memberOrganizations: List<UUID?>? = null,
    @field:Size(max = MAX_ORGANIZATIONS) val followedOrganizations: List<UUID?>? = null,
    @field:Size(max = MAX_PROGRAMS) val followedPrograms: List<UUID?>? = null,
    @field:Size(max = MAX_HISTORY) @field:Valid val history: List<LabRecordRequest>? = null,
    @field:Size(max = MAX_LESS_FIELDS) @field:Valid val lessFields: List<LabLessFieldRequest>? = null,
) {
    fun toLabProfile() = LabProfile(
        desiredJobs = desiredJobs.orEmpty().filterNotNull(),
        currentJobs = currentJobs.orEmpty().filterNotNull(),
        jobTerms = jobTerms.orEmpty().map { LabJobTerm(it.text!!, it.weight ?: 1.0, it.desired ?: true, it.name) },
        memberOrganizations = memberOrganizations.orEmpty().filterNotNull(),
        followedOrganizations = followedOrganizations.orEmpty().filterNotNull(),
        followedPrograms = followedPrograms.orEmpty().filterNotNull(),
        history = history.orEmpty().map { LabRecord(it.activityId!!, it.kind!!, it.daysAgo ?: 0) },
        lessFields = lessFields.orEmpty().map { LabLessField(it.tagId!!, it.daysAgo ?: 0) },
    )

    companion object {
        const val MAX_JOBS = 10
        const val MAX_JOB_TERMS = 30
        const val MAX_ORGANIZATIONS = 50
        const val MAX_PROGRAMS = 100
        const val MAX_HISTORY = 200
        const val MAX_LESS_FIELDS = 50
    }
}

// 글 직무 낱말: 낱말, 무게(0~1, 기본 1.0), 희망 직무인지(기본 true, 아니면 현직업), 이유에 쓸 이름(없으면 낱말)
data class LabJobTermRequest(
    @field:NotBlank @field:Size(max = MAX_TEXT) val text: String? = null,
    @field:DecimalMin("0.0") @field:DecimalMax("1.0") val weight: Double? = null,
    val desired: Boolean? = null,
    @field:Size(max = MAX_TEXT) val name: String? = null,
) {
    companion object {
        const val MAX_TEXT = 50
    }
}

// 기록 · 반응 하나: 공개 활동 id, 종류, 며칠 전(0~3650, 기본 0)
data class LabRecordRequest(
    @field:NotNull val activityId: UUID? = null,
    @field:NotNull val kind: LabRecordKind? = null,
    @field:Min(0) @field:Max(MAX_DAYS_AGO) val daysAgo: Int? = null,
) {
    companion object {
        const val MAX_DAYS_AGO = 3650L
    }
}

// 분야 덜 보기 하나: 분야(태그) id, 며칠 전
data class LabLessFieldRequest(
    @field:NotNull val tagId: UUID? = null,
    @field:Min(0) @field:Max(LabRecordRequest.MAX_DAYS_AGO) val daysAgo: Int? = null,
)

// 한도(데모가 미리 막을 수 있게 알린다)
data class LabLimitsResponse(
    val maxBodyBytes: Long = RecommendationLabBodyLimit.MAX_BODY_BYTES,
    val maxSize: Long = LabSimulationRequest.MAX_SIZE,
    val maxReceivedBatches: Int = LabSimulationRequest.MAX_BATCHES,
    val maxRankLimit: Long = LabSimulationRequest.MAX_RANK_LIMIT,
    val maxJobs: Int = LabProfileRequest.MAX_JOBS,
    val maxJobTerms: Int = LabProfileRequest.MAX_JOB_TERMS,
    val maxOrganizations: Int = LabProfileRequest.MAX_ORGANIZATIONS,
    val maxPrograms: Int = LabProfileRequest.MAX_PROGRAMS,
    val maxHistory: Int = LabProfileRequest.MAX_HISTORY,
    val maxLessFields: Int = LabProfileRequest.MAX_LESS_FIELDS,
    val maxDaysAgo: Long = LabRecordRequest.MAX_DAYS_AGO,
)

data class LabDefaultsResponse(
    val rulesVersion: String,
    val weights: QueueWeights,
    val embedding: LabEmbeddingResponse,
    val limits: LabLimitsResponse,
    val recordKinds: List<LabRecordKind>,
) {
    companion object {
        fun from(defaults: LabDefaults) = LabDefaultsResponse(
            defaults.version,
            defaults.weights,
            LabEmbeddingResponse.from(defaults.embedding),
            LabLimitsResponse(),
            LabRecordKind.entries,
        )
    }
}

data class LabCatalogResponse(
    val computedAt: LocalDateTime,
    val series: List<LabSeriesCatalogResponse>,
    val organizations: List<LabOrganizationResponse>,
) {
    companion object {
        fun from(catalog: LabCatalog) = LabCatalogResponse(
            catalog.seoulNow,
            catalog.activities.groupBy { it.programId }.values.map { activities ->
                LabSeriesCatalogResponse(
                    LabSeriesResponse.from(activities.first()),
                    activities.map { LabActivityResponse.from(it, catalog.seoulNow) },
                )
            }.sortedBy { it.series.name },
            catalog.organizations.values.map { LabOrganizationResponse(it.id, it.name, it.parentId) }
                .sortedBy { it.name },
        )
    }
}

data class LabSeriesCatalogResponse(val series: LabSeriesResponse, val activities: List<LabActivityResponse>)

data class LabOrganizationResponse(val id: UUID, val name: String, val parentId: UUID?)
