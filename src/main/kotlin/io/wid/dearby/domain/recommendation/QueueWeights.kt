package io.wid.dearby.domain.recommendation

/**
 * 맞춤 대기열의 가중치 묶음(docs/api/recommendation.md "점수" · "정한 기본값"). 기본값이 곧 실제 대기열의 값이다: 실제 대기열은 언제나 기본값
 * (`QueueWeights()`)으로 계산하고, 추천 실험실의 시뮬레이션(docs/api/recommendation.md "추천 시뮬레이션")만 바꾼 값을 넣는다.
 * 가중치를 바꿀 때는 이 파일과 문서를 함께 바꾼다. 값의 범위는 problems가 본다(실험실 요청의 검사)
 */
data class QueueWeights(
    val points: Points = Points(),
    val history: History = History(),
    val affinity: Affinity = Affinity(),
    val content: Content = Content(),
    val reasons: Reasons = Reasons(),
) {

    /**
     * 점수(규칙 합이 100 근처). 예전의 분야 40 · 종류 30 · 마감 5에 조직 · 시리즈 20(예전 대기열의 조직 친화도 0.15 대신)과
     * 취향 유사도 25(포스터 RECOMMENDATION ③의 0.25 × 규칙 100점)를 더했다.
     * lexicalShare는 취향 유사도에서 낱말(BM25 내용 관심)의 몫 β다. 나머지 1 − β가 임베딩 코사인이다. 운영 공개 활동 복사본으로 0.2 · 0.35 · 0.5를
     * 견주어 정한 시작값이다(임베딩을 주로 두되 낱말이 이름 · 기술 이름 일치로 순서를 바꿀 수 있는 크기).
     * 모집 상태의 가산(2026-11-23 계약: 점수가 비슷하면 모집 중 → 모집 예정 → 모집 마감 · 끝남), 마감 임박은 모집 중이고 마감이 deadlineDays일 안일 때.
     * mmrLambda는 MMR(포스터 RECOMMENDATION ④)의 λ: λ × 점수/100 − (1 − λ) × 이미 고른 카드와의 최대 유사도
     */
    data class Points(
        val field: Double = 40.0,
        val kind: Double = 30.0,
        val organization: Double = 20.0,
        val taste: Double = 25.0,
        val lexicalShare: Double = 0.3,
        val deadline: Double = 5.0,
        val deadlineDays: Int = 14,
        val lessField: Double = 50.0,
        val open: Double = 15.0,
        val upcoming: Double = 8.0,
        val closed: Double = 0.0,
        val mmrLambda: Double = 0.7,
    )

    /**
     * 기록의 가중치(계약 02 "맞춤 대기열의 추천"의 재료만, docs/api/recommendation.md "기록의 가중치")와 반감기.
     * 확정된 신청 · 신청(대기 · 선발 중 · 탈락, 본인 기록 포함) · 찜(2026-11-17: 예전 관심 있어요와 하나) · 끝까지 봄 · 자세히 봄 · 일찍 넘김 ·
     * 관심 없어요 · 신청 취소(REMOVE 신호)
     */
    @Suppress("MagicNumber") // 음수 기본값도 이 자리가 곧 이름 붙인 값이다(양수 기본값과 같다)
    data class History(
        val confirmed: Double = 1.0,
        val applied: Double = 0.7,
        val bookmark: Double = 0.4,
        val complete: Double = 0.1,
        val openDetail: Double = 0.1,
        val skipEarly: Double = -0.05,
        val dismiss: Double = -0.3,
        val cancelled: Double = -0.2,
        val halfLifeDays: Double = 90.0,
    )

    /**
     * 프로필의 관심: 직무 낱말의 무게(희망 직무 > 현직업, 고른 분류 > 그 조상. 희망 · 현직업 무게는 기록이 없을 때 직무 임베딩의 무게이기도 하다),
     * 소속(같은 조직 1, 위 · 아래 조직 0.6), 팔로우(docs/api/follow.md "추천": 시리즈는 시리즈 관심 1, 조직은 소속과 같은 1),
     * 기록이 조직 · 바로 위 조직에 더하는 몫, 넓은 상위 조직(바로 아래 조직이 이보다 많으면 관심을 올리지 않는다)
     */
    data class Affinity(
        val desiredJob: Double = 1.0,
        val desiredJobAncestor: Double = 0.6,
        val currentJob: Double = 0.7,
        val currentJobAncestor: Double = 0.4,
        val memberSelf: Double = 1.0,
        val memberRelated: Double = 0.6,
        val followedProgram: Double = 1.0,
        val followedOrganization: Double = 1.0,
        val organizationShare: Double = 0.6,
        val parentShare: Double = 0.3,
        val broadChildren: Int = 10,
    )

    /**
     * 내용 관심(취향 유사도의 낱말 쪽, ContentMatch): BM25의 k1 · b, 부정 기록에 곱하는 γ(그 가중치 −0.3 · −0.2가 이미 작다),
     * L2로 정규화한 프로필 낱말 벡터의 무게(기록 문서 벡터 하나와 같은 크기)
     */
    data class Content(
        val k1: Double = 1.2,
        val b: Double = 0.75,
        val negativeScale: Double = 1.0,
        val profileWeight: Double = 1.0,
    )

    /**
     * 이유의 문턱. interest는 분야 · 종류 · 조직 관심을 이유로 쓰는 하한, taste는 근거형 취향 이유를 찾는 합친 취향 유사도의 하한,
     * similar · job은 그 근거(기록한 활동 · 직무)와 후보의 코사인 하한(KURE-v1로 운영 공개 활동을 재어 정한 시작값: 시리즈 사이 0.44~0.78,
     * 직무 글은 짧아 가장 맞는 활동도 0.55~0.57), content는 낱말 쪽 근거를 쓰는 내용 관심의 하한
     */
    data class Reasons(
        val interest: Double = 0.3,
        val taste: Double = 0.1,
        val similar: Double = 0.75,
        val job: Double = 0.55,
        val content: Double = 0.3,
    )

    // 범위 밖인 값의 이름(실험실 요청을 400으로 막는다). 실제 대기열은 기본값만 쓴다
    fun problems(): List<String> {
        val checks = listOf(
            "points.field" to points.field.within(0.0, MAX_POINTS),
            "points.kind" to points.kind.within(0.0, MAX_POINTS),
            "points.organization" to points.organization.within(0.0, MAX_POINTS),
            "points.taste" to points.taste.within(0.0, MAX_POINTS),
            "points.lexicalShare" to points.lexicalShare.within(0.0, 1.0),
            "points.deadline" to points.deadline.within(0.0, MAX_POINTS),
            "points.deadlineDays" to (points.deadlineDays in 0..MAX_DAYS),
            "points.lessField" to points.lessField.within(0.0, MAX_POINTS),
            "points.open" to points.open.within(-MAX_POINTS, MAX_POINTS),
            "points.upcoming" to points.upcoming.within(-MAX_POINTS, MAX_POINTS),
            "points.closed" to points.closed.within(-MAX_POINTS, MAX_POINTS),
            "points.mmrLambda" to points.mmrLambda.within(0.0, 1.0),
            "history.confirmed" to history.confirmed.within(-MAX_WEIGHT, MAX_WEIGHT),
            "history.applied" to history.applied.within(-MAX_WEIGHT, MAX_WEIGHT),
            "history.bookmark" to history.bookmark.within(-MAX_WEIGHT, MAX_WEIGHT),
            "history.complete" to history.complete.within(-MAX_WEIGHT, MAX_WEIGHT),
            "history.openDetail" to history.openDetail.within(-MAX_WEIGHT, MAX_WEIGHT),
            "history.skipEarly" to history.skipEarly.within(-MAX_WEIGHT, MAX_WEIGHT),
            "history.dismiss" to history.dismiss.within(-MAX_WEIGHT, MAX_WEIGHT),
            "history.cancelled" to history.cancelled.within(-MAX_WEIGHT, MAX_WEIGHT),
            "history.halfLifeDays" to history.halfLifeDays.within(1.0, MAX_DAYS.toDouble()),
            "affinity.desiredJob" to affinity.desiredJob.within(0.0, 1.0),
            "affinity.desiredJobAncestor" to affinity.desiredJobAncestor.within(0.0, 1.0),
            "affinity.currentJob" to affinity.currentJob.within(0.0, 1.0),
            "affinity.currentJobAncestor" to affinity.currentJobAncestor.within(0.0, 1.0),
            "affinity.memberSelf" to affinity.memberSelf.within(0.0, 1.0),
            "affinity.memberRelated" to affinity.memberRelated.within(0.0, 1.0),
            "affinity.followedProgram" to affinity.followedProgram.within(0.0, 1.0),
            "affinity.followedOrganization" to affinity.followedOrganization.within(0.0, 1.0),
            "affinity.organizationShare" to affinity.organizationShare.within(0.0, 1.0),
            "affinity.parentShare" to affinity.parentShare.within(0.0, 1.0),
            "affinity.broadChildren" to (affinity.broadChildren in 0..MAX_CHILDREN),
            "content.k1" to content.k1.within(0.0, MAX_K1),
            "content.b" to content.b.within(0.0, 1.0),
            "content.negativeScale" to content.negativeScale.within(0.0, MAX_WEIGHT),
            "content.profileWeight" to content.profileWeight.within(0.0, MAX_WEIGHT),
            "reasons.interest" to reasons.interest.within(0.0, 1.0),
            "reasons.taste" to reasons.taste.within(-1.0, 1.0),
            "reasons.similar" to reasons.similar.within(-1.0, 1.0),
            "reasons.job" to reasons.job.within(-1.0, 1.0),
            "reasons.content" to reasons.content.within(0.0, 1.0),
        )
        return checks.filterNot { it.second }.map { it.first }
    }

    private fun Double.within(min: Double, max: Double) = isFinite() && this in min..max

    private companion object {
        const val MAX_POINTS = 200.0
        const val MAX_WEIGHT = 2.0
        const val MAX_DAYS = 3650
        const val MAX_CHILDREN = 1000
        const val MAX_K1 = 10.0
    }
}
