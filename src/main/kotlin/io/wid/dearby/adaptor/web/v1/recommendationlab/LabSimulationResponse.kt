package io.wid.dearby.adaptor.web.v1.recommendationlab

import io.wid.dearby.application.recommendation.LabEmbedding
import io.wid.dearby.application.recommendation.LabIgnored
import io.wid.dearby.application.recommendation.LabSimulation
import io.wid.dearby.application.recommendation.QueueExclusion
import io.wid.dearby.domain.activity.RecruitmentStatus
import io.wid.dearby.domain.program.ProgramKind
import io.wid.dearby.domain.recommendation.ActivityFacts
import io.wid.dearby.domain.recommendation.MmrStep
import io.wid.dearby.domain.recommendation.QueueWeights
import io.wid.dearby.domain.recommendation.ScoreBreakdown
import io.wid.dearby.domain.recommendation.TasteSource
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.UUID

// 시뮬레이션 결과(docs/api/recommendation.md "추천 시뮬레이션" › "응답"). 공개 활동의 공개 정보와 계산 내역만 싣는다
data class LabSimulationResponse(
    val computedAt: LocalDateTime,
    val rules: LabRulesResponse,
    val embedding: LabEmbeddingResponse,
    val tasteSource: TasteSource,
    val personalized: Boolean,
    val counts: LabCountsResponse,
    val batch: List<LabPickResponse>,
    val ranking: List<LabRankedResponse>,
    val excluded: List<LabExcludedResponse>,
    val ignored: LabIgnored,
) {
    companion object {
        fun from(simulation: LabSimulation, rankLimit: Int): LabSimulationResponse {
            val now = simulation.seoulNow
            val positions = simulation.batch.withIndex().associate { (index, pick) -> pick.pick.programId to index + 1 }
            val lambda = simulation.weights.points.mmrLambda
            val similar = { mmr: MmrStep? ->
                mmr?.let { LabMmrResponse.from(it, lambda, it.similarTo?.let(simulation.programNames::get)) }
            }
            return LabSimulationResponse(
                computedAt = now,
                rules = LabRulesResponse(simulation.version, simulation.weights, QueueWeights()),
                embedding = LabEmbeddingResponse.from(simulation.embedding),
                tasteSource = simulation.tasteSource,
                personalized = simulation.personalized,
                counts = LabCountsResponse(
                    listedActivities = simulation.listedActivities,
                    candidateActivities = simulation.candidates,
                    candidateSeries = simulation.ranked.size,
                    excludedActivities = simulation.excluded.size,
                ),
                batch = simulation.batch.mapIndexed { index, labPick ->
                    val pick = labPick.pick
                    LabPickResponse(
                        position = index + 1,
                        series = LabSeriesResponse.from(pick.facts),
                        representative = LabActivityResponse.from(pick.facts, now),
                        activityCount = pick.activityCount,
                        reasons = labPick.reasons,
                        reinserted = labPick.reinserted,
                        score = pick.score?.let(LabScoreResponse::from),
                        mmr = similar(pick.mmr),
                    )
                },
                ranking = simulation.ranked.take(rankLimit).mapIndexed { index, ranked ->
                    LabRankedResponse(
                        rank = index + 1,
                        series = LabSeriesResponse.from(ranked.representative),
                        representative = LabActivityResponse.from(ranked.representative, now),
                        score = LabScoreResponse.from(ranked.score),
                        reasons = ranked.reasons,
                        activities = ranked.activities.map { (facts, points) ->
                            LabScoredActivityResponse(LabActivityResponse.from(facts, now), points)
                        },
                        position = positions[ranked.programId],
                        received = ranked.programId in simulation.received,
                    )
                },
                excluded = simulation.excluded.map { (facts, reason) ->
                    LabExcludedResponse(LabSeriesResponse.from(facts), LabActivityResponse.from(facts, now), reason)
                },
                ignored = simulation.ignored,
            )
        }
    }
}

data class LabRulesResponse(val version: String, val weights: QueueWeights, val defaultWeights: QueueWeights)

data class LabEmbeddingResponse(
    val model: String,
    val used: Boolean,
    val activities: Int,
    val activitiesWithEmbedding: Int,
    val jobCategories: Int,
    val jobCategoriesWithEmbedding: Int,
) {
    companion object {
        fun from(embedding: LabEmbedding) = LabEmbeddingResponse(
            embedding.model,
            embedding.used,
            embedding.activities,
            embedding.activitiesWithEmbedding,
            embedding.jobCategories,
            embedding.jobCategoriesWithEmbedding,
        )
    }
}

// 공개 활동 수(후보가 되는 모든 공개 활동), 거른 뒤의 후보 활동 · 시리즈 수, 거른 활동 수
data class LabCountsResponse(
    val listedActivities: Int,
    val candidateActivities: Int,
    val candidateSeries: Int,
    val excludedActivities: Int,
)

// 시리즈(카드 한 장)의 공개 정보: id · 이름 · 종류 · 분야, 여는 조직 · 등록된 조직의 id와 이름
data class LabSeriesResponse(
    val id: UUID,
    val name: String,
    val kind: ProgramKind,
    val fields: List<LabFieldResponse>,
    val organizationId: UUID?,
    val registeredOrganizationId: UUID?,
    val organizationNames: List<String>,
) {
    companion object {
        fun from(facts: ActivityFacts) = LabSeriesResponse(
            facts.programId,
            facts.programName,
            facts.kind,
            facts.tags.map { LabFieldResponse(it.id, it.name) },
            facts.organizationId,
            facts.registeredOrganizationId,
            facts.text.organizationNames,
        )
    }
}

data class LabFieldResponse(val id: UUID, val name: String)

// 활동(기수 · 회차)의 공개 정보: 이름, 지금의 모집 상태, 모집 시작 · 마감(서울, 시각을 모르면 00:00 · 23:59), 지난 활동의 기준일
data class LabActivityResponse(
    val id: UUID,
    val name: String,
    val status: RecruitmentStatus,
    val recruitStart: LocalDateTime?,
    val recruitEnd: LocalDateTime?,
    val referenceDate: LocalDate?,
) {
    companion object {
        fun from(facts: ActivityFacts, now: LocalDateTime) = LabActivityResponse(
            facts.activityId,
            facts.text.activityName,
            facts.recruitmentStatus(now),
            facts.recruitStart,
            facts.recruitEnd,
            facts.referenceDate,
        )
    }
}

// 점수 내역(ScoreBreakdown). 관심은 −1~1, 점은 무게를 곱한 값, total은 그 합
data class LabScoreResponse(
    val total: Double,
    val field: LabFieldResponse?,
    val fieldInterest: Double,
    val fieldPoints: Double,
    val kindInterest: Double,
    val kindPoints: Double,
    val organizationInterest: Double,
    val organizationPoints: Double,
    val taste: Double?,
    val tasteEmbedding: Double?,
    val tasteLexical: Double?,
    val tastePoints: Double,
    val deadline: Boolean,
    val deadlinePoints: Double,
    val status: RecruitmentStatus,
    val statusPoints: Double,
    val lessField: Double,
    val lessFieldPoints: Double,
) {
    companion object {
        fun from(score: ScoreBreakdown) = LabScoreResponse(
            total = score.total,
            field = score.field?.let { LabFieldResponse(it.id, it.name) },
            fieldInterest = score.fieldInterest,
            fieldPoints = score.fieldPoints,
            kindInterest = score.kindInterest,
            kindPoints = score.kindPoints,
            organizationInterest = score.organizationInterest,
            organizationPoints = score.organizationPoints,
            taste = score.taste,
            tasteEmbedding = score.tasteEmbedding,
            tasteLexical = score.tasteLexical,
            tastePoints = score.tastePoints,
            deadline = score.deadline,
            deadlinePoints = score.deadlinePoints,
            status = score.status,
            statusPoints = score.statusPoints,
            lessField = score.lessField,
            lessFieldPoints = score.lessFieldPoints,
        )
    }
}

// MMR로 고른 한 장: value = scoreTerm − (1 − lambda) × redundancy, similarTo는 가장 비슷했던 이미 고른 카드(바로 앞 묶음의 마지막 카드 포함)
data class LabMmrResponse(
    val value: Double,
    val lambda: Double,
    val scoreTerm: Double,
    val redundancy: Double,
    val similarTo: LabNamedResponse?,
    val scoreRank: Int,
) {
    companion object {
        fun from(step: MmrStep, lambda: Double, similarName: String?) = LabMmrResponse(
            step.value,
            lambda,
            step.scoreTerm,
            step.redundancy,
            step.similarTo?.let { LabNamedResponse(it, similarName) },
            step.scoreRank,
        )
    }
}

data class LabNamedResponse(val id: UUID, val name: String?)

// 고른 한 장(묶음의 자리 순)
data class LabPickResponse(
    val position: Int,
    val series: LabSeriesResponse,
    val representative: LabActivityResponse,
    val activityCount: Int,
    val reasons: List<String>,
    val reinserted: Boolean,
    val score: LabScoreResponse?,
    val mmr: LabMmrResponse?,
)

data class LabScoredActivityResponse(val activity: LabActivityResponse, val points: Double)

// 점수 순위의 시리즈 하나: position은 이번 묶음의 자리(고르지 않았으면 null), received는 앞 묶음에서 받았는지
data class LabRankedResponse(
    val rank: Int,
    val series: LabSeriesResponse,
    val representative: LabActivityResponse,
    val score: LabScoreResponse,
    val reasons: List<String>,
    val activities: List<LabScoredActivityResponse>,
    val position: Int?,
    val received: Boolean,
)

data class LabExcludedResponse(
    val series: LabSeriesResponse,
    val activity: LabActivityResponse,
    val reason: QueueExclusion,
)
