package io.wid.dearby.domain.recommendation

import io.wid.dearby.domain.activity.ActivityId
import kotlin.math.sqrt

// 직무 하나의 임베딩(기록이 없을 때의 취향): 나온 곳(희망 직무 · 현직업과 고른 분류의 이름), 그 분류 글의 벡터, 무게(희망 1.0 · 현직업 0.7)
class JobVector(val source: JobSource, val vector: FloatArray, val weight: Double)

// 취향 유사도의 재료(docs/api/recommendation.md "취향 유사도"): 후보 · 기록 활동의 임베딩(지금 모델의 것만, 아직 없는 활동은 빠진다)과
// 희망 직무 · 현직업의 직무 분류 임베딩. 비어 있으면 취향 유사도는 낱말(BM25)만으로 보고 MMR은 순서를 바꾸지 않는다
class EmbeddingInput(val activities: Map<ActivityId, FloatArray>, val jobs: List<JobVector>) {
    companion object {
        val NONE = EmbeddingInput(emptyMap(), emptyList())
    }
}

/**
 * 취향 유사도와 카드 사이의 유사도(docs/api/recommendation.md "취향 유사도" · "MMR"). 포스터 RECOMMENDATION ②의 식이다.
 *
 * 취향 벡터 = normalize(긍정 기록 벡터의 가중 평균 − 부정 기록 벡터의 가중 평균). 가중치는 활동마다 감쇠한 기록 가중치의 합이고(합이 0보다 크면
 * 긍정, 작으면 부정, 부정은 절댓값), 벡터가 없는 기록은 빠진다. 기록 벡터가 하나도 없으면 직무 벡터의 가중 평균(희망 1.0 · 현직업 0.7)이다.
 * history는 기록마다 (활동, 감쇠한 가중치), 부정은 음수다
 */
class TasteMatch(
    private val vectors: Map<ActivityId, FloatArray>,
    history: List<Pair<ActivityId, Double>>,
    private val jobs: List<JobVector>,
) {

    // 활동마다 감쇠한 가중치의 합(벡터가 있는 것만)
    private val weights: Map<ActivityId, Double> = HashMap<ActivityId, Double>().also { sums ->
        history.filter { it.first in vectors }.forEach { (id, weight) -> sums.merge(id, weight, Double::plus) }
    }

    private val fromHistory: FloatArray? = Vectors.difference(
        Vectors.weightedMean(weights.filterValues { it > 0 }.map { (id, w) -> vectors.getValue(id) to w }),
        Vectors.weightedMean(weights.filterValues { it < 0 }.map { (id, w) -> vectors.getValue(id) to -w }),
    )

    // 기록으로 만든 취향인지(아니면 직무로 만든 취향이거나 없음). 내용의 근거를 기록에서 찾을지 직무에서 찾을지 가른다
    val historyBased: Boolean get() = fromHistory != null

    val taste: FloatArray? =
        fromHistory ?: Vectors.weightedMean(jobs.map { it.vector to it.weight })?.let(Vectors::normalize)

    // 취향 유사도 cos(취향, 활동). 취향이 없거나 그 활동의 벡터가 없으면 null(그 활동은 낱말 BM25만으로 본다)
    fun score(activityId: ActivityId): Double? {
        val vector = vectors[activityId] ?: return null
        return taste?.let { Vectors.cosine(it, vector) }
    }

    fun similarity(a: ActivityId, b: ActivityId): Double? {
        val first = vectors[a] ?: return null
        val second = vectors[b] ?: return null
        return Vectors.cosine(first, second)
    }

    // 직무마다 cos(직무, 활동). 직무로 만든 취향일 때 내용의 근거를 고른다
    fun jobShares(activityId: ActivityId): List<Pair<JobSource, Double>> {
        val vector = vectors[activityId] ?: return emptyList()
        return jobs.map { it.source to Vectors.cosine(it.vector, vector) }
    }

    // 시리즈(카드)의 벡터: 그 시리즈 후보 활동 벡터의 평균(정규화). 벡터가 하나도 없으면 null
    fun seriesVector(activities: List<ActivityFacts>): FloatArray? =
        Vectors.weightedMean(activities.mapNotNull { facts -> vectors[facts.activityId]?.let { it to 1.0 } })
            ?.let(Vectors::normalize)
}

// 벡터 계산(후보 수백 개라 메모리에서 한다). 모든 벡터는 같은 모델의 것만 넘긴다. 예전 dearby-api의 Vectors를 옮겼다
object Vectors {

    fun cosine(a: FloatArray, b: FloatArray): Double {
        if (a.size != b.size) return 0.0
        var dot = 0.0
        var na = 0.0
        var nb = 0.0
        for (i in a.indices) {
            dot += a[i] * b[i]
            na += a[i] * a[i]
            nb += b[i] * b[i]
        }
        return if (na == 0.0 || nb == 0.0) 0.0 else dot / (sqrt(na) * sqrt(nb))
    }

    // 가중 평균. 비었거나 무게 합이 0 이하면 null
    fun weightedMean(items: List<Pair<FloatArray, Double>>): FloatArray? {
        val total = items.sumOf { it.second }
        if (items.isEmpty() || total <= 0) return null
        val result = FloatArray(items.first().first.size)
        items.forEach { (vector, weight) ->
            for (i in result.indices) result[i] += (vector[i] * weight / total).toFloat()
        }
        return result
    }

    // 긍정 평균 − 부정 평균을 단위 길이로. 둘 다 없거나 0 벡터면 null
    fun difference(positive: FloatArray?, negative: FloatArray?): FloatArray? {
        val base = positive ?: negative?.let { FloatArray(it.size) } ?: return null
        return normalize(FloatArray(base.size) { i -> base[i] - (negative?.get(i) ?: 0f) })
    }

    // 단위 길이로. 0 벡터면 null
    fun normalize(vector: FloatArray): FloatArray? {
        val norm = sqrt(vector.sumOf { (it * it).toDouble() })
        return if (norm == 0.0) null else FloatArray(vector.size) { (vector[it] / norm).toFloat() }
    }
}
