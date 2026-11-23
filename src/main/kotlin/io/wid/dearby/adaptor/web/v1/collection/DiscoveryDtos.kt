package io.wid.dearby.adaptor.web.v1.collection

import io.wid.dearby.application.collection.CollectionCandidateService
import io.wid.dearby.application.collection.CollectionDiscoveryService
import io.wid.dearby.application.collection.required.CollectionDiscoveryRepository
import io.wid.dearby.domain.collection.CandidateEvidence
import io.wid.dearby.domain.collection.CandidateStatus
import io.wid.dearby.domain.collection.CollectionCandidate
import io.wid.dearby.domain.collection.DiscoveryRun
import io.wid.dearby.domain.collection.DiscoveryRunStatus
import io.wid.dearby.domain.collection.DiscoveryStatus
import io.wid.dearby.domain.collection.DiscoveryTrigger
import io.wid.dearby.domain.program.ProgramKind
import java.time.OffsetDateTime
import java.util.UUID

// 수집 대상 찾기의 요청 · 응답 모양(docs/api/collection.md "수집 대상 찾기")

data class DiscoveryKeywordsRequest(val keywords: List<String>)

data class DiscoveryKeywordsResponse(
    val keywords: List<String>,
    val updatedAt: OffsetDateTime,
    val updatedBy: UUID?,
    val updatedByUser: PersonResponse?,
) {
    companion object {
        fun from(keywords: CollectionDiscoveryRepository.Keywords, people: People) = DiscoveryKeywordsResponse(
            keywords.keywords,
            keywords.updatedAt,
            keywords.updatedBy,
            people.of(keywords.updatedBy),
        )
    }
}

data class DiscoveryOverviewResponse(
    val targetCount: Int,
    val searchedCount: Int,
    val excludedCount: Int,
    val statusCounts: Map<DiscoveryStatus, Int>,
    val candidateCounts: Map<CandidateStatus, Int>,
    val keywords: List<String>,
) {
    companion object {
        fun from(overview: CollectionDiscoveryService.Overview): DiscoveryOverviewResponse {
            val statuses = DiscoveryStatus.entries.associateWith { overview.statusCounts[it] ?: 0 }
            return DiscoveryOverviewResponse(
                targetCount = overview.targetCount,
                searchedCount = statuses.getValue(DiscoveryStatus.FOUND) + statuses.getValue(DiscoveryStatus.NONE),
                excludedCount = overview.excludedCount,
                statusCounts = statuses,
                candidateCounts = CandidateStatus.entries.associateWith { overview.candidateCounts[it] ?: 0 },
                keywords = overview.keywords.keywords,
            )
        }
    }
}

data class DiscoveryRunResponse(
    val id: UUID,
    val organizationId: UUID,
    val organizationName: String?,
    val trigger: DiscoveryTrigger,
    val status: DiscoveryRunStatus,
    val keywords: List<String>,
    val foundCount: Int,
    val candidateCount: Int,
    val linkedCount: Int,
    val knownCount: Int,
    val rejectedCount: Int,
    val model: String?,
    val stats: Map<String, Any?>?,
    val error: String?,
    val requestedBy: UUID?,
    val requestedByUser: PersonResponse?,
    val startedAt: OffsetDateTime,
    val finishedAt: OffsetDateTime?,
) {
    companion object {
        fun from(run: DiscoveryRun, organizationName: String?, people: People) = with(run) {
            DiscoveryRunResponse(
                id, organizationId, organizationName, trigger, status, keywords, foundCount, candidateCount,
                linkedCount, knownCount, rejectedCount, model, stats, error, requestedBy, people.of(requestedBy),
                startedAt, finishedAt,
            )
        }
    }
}

data class DiscoveryTargetResponse(
    val organizationId: UUID,
    val organizationName: String,
    val organizationKind: String?,
    val parentName: String?,
    val programCount: Int,
    val status: DiscoveryStatus,
    val statusLabel: String,
    val excluded: Boolean,
    val requestedAt: OffsetDateTime?,
    val requestedBy: UUID?,
    val requestedByUser: PersonResponse?,
    val failureCount: Int,
    val searchedAt: OffsetDateTime?,
    val updatedAt: OffsetDateTime?,
    val lastRun: DiscoveryRunResponse?,
    val candidateCounts: Map<CandidateStatus, Int>,
) {
    companion object {
        fun from(view: CollectionDiscoveryService.TargetView, people: People): DiscoveryTargetResponse {
            val target = view.target
            val discovery = target.discovery
            val status = discovery?.status ?: DiscoveryStatus.NOT_SEARCHED
            return DiscoveryTargetResponse(
                organizationId = target.organizationId,
                organizationName = target.name,
                organizationKind = target.kind,
                parentName = target.parentName,
                programCount = target.programCount,
                status = status,
                statusLabel = label(status, discovery?.excluded == true),
                excluded = discovery?.excluded == true,
                requestedAt = discovery?.requestedAt,
                requestedBy = discovery?.requestedBy,
                requestedByUser = people.of(discovery?.requestedBy),
                failureCount = discovery?.failureCount ?: 0,
                searchedAt = discovery?.searchedAt,
                updatedAt = discovery?.updatedAt,
                lastRun = view.lastRun?.let { DiscoveryRunResponse.from(it, target.name, people) },
                candidateCounts = CandidateStatus.entries.associateWith { view.candidateCounts[it] ?: 0 },
            )
        }

        // 화면 문구(docs/api/collection.md "조직의 찾기 상태")
        fun label(status: DiscoveryStatus, excluded: Boolean) = when (status) {
            DiscoveryStatus.NOT_SEARCHED -> "아직 안 찾음"
            DiscoveryStatus.QUEUED -> "찾기 대기"
            DiscoveryStatus.RUNNING -> "찾는 중"
            DiscoveryStatus.FOUND -> "후보 있음"
            DiscoveryStatus.NONE -> if (excluded) "찾아 봤지만 없음(제외)" else "찾아 봤지만 없음(제외 풀림)"
            DiscoveryStatus.FAILED -> "실패"
        }
    }
}

data class DiscoveryTargetPageResponse(val items: List<DiscoveryTargetResponse>, val totalCount: Int)

data class DiscoveryOrganizationResponse(
    val target: DiscoveryTargetResponse,
    val runs: List<DiscoveryRunResponse>,
    val candidates: List<CandidateResponse>,
) {
    companion object {
        fun from(view: CollectionDiscoveryService.OrganizationView, people: People) = DiscoveryOrganizationResponse(
            DiscoveryTargetResponse.from(view.target, people),
            view.runs.map { DiscoveryRunResponse.from(it, view.target.target.name, people) },
            view.candidates.map {
                CandidateResponse.from(it, view.target.target.name, it.programId?.let(view.programNames::get), people)
            },
        )
    }
}

data class CandidateResponse(
    val id: UUID,
    val organizationId: UUID,
    val organizationName: String?,
    val status: CandidateStatus,
    val name: String,
    val kind: ProgramKind,
    val websiteUrl: String,
    val description: String?,
    val recurring: Boolean?,
    val evidence: List<CandidateEvidence>,
    val evidenceVerified: Boolean,
    val programId: UUID?,
    val programName: String?,
    val runId: UUID?,
    val lastRunId: UUID?,
    val seenCount: Int,
    val createdAt: OffsetDateTime,
    val lastSeenAt: OffsetDateTime,
    val decidedAt: OffsetDateTime?,
    val decidedBy: UUID?,
    val decidedByUser: PersonResponse?,
) {
    companion object {
        fun from(candidate: CollectionCandidate, organizationName: String?, programName: String?, people: People) =
            with(candidate) {
                CandidateResponse(
                    id, organizationId, organizationName, status, name, kind, websiteUrl, description, recurring,
                    evidence, evidenceVerified, programId, programName, runId, lastRunId, seenCount, createdAt,
                    lastSeenAt, decidedAt, decidedBy, people.of(decidedBy),
                )
            }
    }
}

data class CandidatePageResponse(val items: List<CandidateResponse>, val totalCount: Int)

data class DiscoveryRunPageResponse(val items: List<DiscoveryRunResponse>, val totalCount: Int)

data class ApproveCandidateRequest(
    val name: String? = null,
    val kind: ProgramKind? = null,
    val websiteUrl: String? = null,
    val description: String? = null,
    val enabled: Boolean? = null,
    val intervalDays: Int? = null,
    val sourceUrls: List<String>? = null,
    val autoPublish: Boolean? = null,
    val collectNow: Boolean? = null,
) {
    fun toApproval() = CollectionCandidateService.Approval(
        name, kind, websiteUrl, description, enabled, intervalDays, sourceUrls, autoPublish, collectNow,
    )
}

// 배치 API

data class DiscoveryTaskResponse(
    val discoveryId: UUID,
    val trigger: DiscoveryTrigger,
    val organization: Organization,
    val keywords: List<String>,
    val knownPrograms: List<Known>,
    val candidates: List<KnownCandidate>,
) {
    data class Organization(
        val id: UUID,
        val name: String,
        val kind: String?,
        val homepageDomain: String?,
        val parentName: String?,
        val childNames: List<String>,
    )

    // 이미 있는 시리즈: 그 조직 가족(그 조직 · 상위 · 하위 조직)의 시리즈와 숨긴 시리즈. roundNames는 그 시리즈의 활동(기수) 이름 몇 개
    data class Known(
        val id: UUID,
        val name: String,
        val kind: String,
        val websiteUrl: String?,
        val organizationId: UUID,
        val organizationName: String,
        val hidden: Boolean,
        val roundNames: List<String>,
    )

    data class KnownCandidate(
        val name: String,
        val status: CandidateStatus,
        val websiteUrl: String,
        val programId: UUID?,
    )

    companion object {
        fun from(task: CollectionDiscoveryService.Task) = with(task.organization) {
            DiscoveryTaskResponse(
                discoveryId = task.run.id,
                trigger = task.run.trigger,
                organization = Organization(id, name, kind, homepageDomain, parentName, childNames),
                keywords = task.run.keywords,
                knownPrograms = programs.map {
                    Known(
                        it.id,
                        it.name,
                        it.kind,
                        it.websiteUrl,
                        it.organizationId,
                        it.organizationName,
                        it.hidden,
                        it.roundNames,
                    )
                },
                candidates = task.candidates.filter { it.status != CandidateStatus.LINKED }
                    .map { KnownCandidate(it.name, it.status, it.websiteUrl, it.programId) },
            )
        }
    }
}

data class SubmitCandidateRequest(
    val name: String? = null,
    val kind: String? = null,
    val websiteUrl: String? = null,
    val description: String? = null,
    val recurring: Boolean? = null,
    val evidence: List<EvidenceRequest>? = null,
    val evidenceVerified: Boolean? = null,
    val existingProgramId: UUID? = null,
) {
    data class EvidenceRequest(val url: String = "", val quote: String = "", val verified: Boolean? = null)

    fun toSubmission() = CollectionDiscoveryService.Submission(
        name,
        kind,
        websiteUrl,
        description,
        recurring,
        evidence?.map { CandidateEvidence(it.url, it.quote, it.verified) },
        evidenceVerified,
        existingProgramId,
    )
}

data class SubmitCandidateResponse(
    val candidateId: UUID,
    val outcome: CollectionDiscoveryService.Outcome,
    val status: CandidateStatus,
    val programId: UUID?,
    val programName: String?,
) {
    companion object {
        fun from(submitted: CollectionDiscoveryService.Submitted) = SubmitCandidateResponse(
            submitted.candidate.id,
            submitted.outcome,
            submitted.candidate.status,
            submitted.candidate.programId,
            submitted.programName,
        )
    }
}

data class FinishDiscoveryRequest(
    val status: DiscoveryRunStatus = DiscoveryRunStatus.SUCCEEDED,
    val rejectedCount: Int = 0,
    val error: String? = null,
    val model: String? = null,
    val stats: Map<String, Any?>? = null,
)
