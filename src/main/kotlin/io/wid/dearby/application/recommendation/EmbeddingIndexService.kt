package io.wid.dearby.application.recommendation

import io.wid.dearby.application.job.JobCategoryNode
import io.wid.dearby.application.job.JobCategoryService
import io.wid.dearby.application.recommendation.required.EmbeddingRepository
import io.wid.dearby.application.recommendation.required.TextEmbedder
import io.wid.dearby.domain.activity.ActivityId
import io.wid.dearby.domain.job.JobCategory
import io.wid.dearby.domain.job.JobCategoryId
import io.wid.dearby.domain.recommendation.EmbeddingText
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.util.concurrent.ConcurrentHashMap

/**
 * 맞춤 대기열의 색인(docs/api/recommendation.md "임베딩 만들기", 포스터 RECOMMENDATION ①): 활동과 직무 분류의 글을 임베딩해 pgvector에 둔다.
 * refresh는 모든 활동 · 직무 분류의 글을 다시 짓고 해시(모델 + 글)가 저장한 것과 다른 것만 임베딩한다. 그래서 새 활동, 활동 · 프로그램 · 조직 · 태그
 * 이름이 바뀐 활동, 새 모델이 모두 같은 길로 채워진다. 서버가 뜬 뒤 처음 한 번은 비어 있는 것을 모두 채운다(EmbeddingScheduler가 주기적으로 부른다).
 * 바뀐 것이 없으면 모델을 읽지 않고, 임베딩한 뒤에는 모델을 내린다(그동안만 메모리를 쓴다). 모델을 쓸 수 없으면 아무것도 하지 않는다
 * (대기열은 그 활동을 내용 관심 BM25로 매긴다). 대기열이 읽는 활동 벡터는 메모리에 두고 refresh가 저장할 때 함께 고친다
 */
@Service
class EmbeddingIndexService(
    private val embedder: TextEmbedder,
    private val embeddingRepository: EmbeddingRepository,
    private val jobCategoryService: JobCategoryService,
) {

    private val log = LoggerFactory.getLogger(javaClass)

    @Volatile
    private var warned = false

    // 지금 모델의 활동 벡터(처음 읽을 때 한 번 모두 읽는다)
    @Volatile
    private var cache: ConcurrentHashMap<ActivityId, FloatArray>? = null

    // 캐시 읽기의 잠금. refresh(오래 걸릴 수 있다)와 따로 둬 대기열 요청이 기다리지 않는다
    private val cacheLock = Any()

    // 한 번 채운 결과: 활동 · 직무 분류 수, 새로 임베딩한 수, 실패한 수
    data class Report(val activities: Int, val jobCategories: Int, val embedded: Int, val failed: Int)

    @Synchronized
    fun refresh(): Report? {
        val problem = embedder.problem()
        if (problem != null) {
            if (!warned) log.warn("Embedding model not ready ({}); queue uses content BM25 only", problem)
            warned = true
            return null
        }
        val model = embedder.modelId
        val activities = embeddingRepository.activitySources().associate { it.activityId to EmbeddingText.of(it) }
        val jobs = jobPaths().associate { it.last().id to EmbeddingText.of(it) }
        val stale = changed(activities, embeddingRepository.activityHashes(model), model)
        val staleJobs = changed(jobs, embeddingRepository.jobCategoryHashes(model), model)
        if (stale.isEmpty() && staleJobs.isEmpty()) return Report(activities.size, jobs.size, 0, 0)
        val started = System.nanoTime()
        val outcome = try {
            embedAll(stale) { id, vector, hash ->
                embeddingRepository.saveActivity(id, model, vector, hash)
                cache?.put(id, vector)
            } + embedAll(staleJobs) { id, vector, hash -> embeddingRepository.saveJobCategory(id, model, vector, hash) }
        } finally {
            embedder.release()
        }
        if (outcome.failed == 0) embeddingRepository.deleteOtherModels(model)
        log.info(
            "Embedded {} activities and job categories with {} in {} s (failed {})",
            outcome.embedded,
            model,
            (System.nanoTime() - started) / NANOS_PER_SECOND,
            outcome.failed,
        )
        return Report(activities.size, jobs.size, outcome.embedded, outcome.failed)
    }

    // 지금 모델의 이름(벡터는 이 이름으로 저장하고 읽는다)
    val modelId: String get() = embedder.modelId

    // 지금 모델의 활동 벡터 가운데 ids에 든 것(아직 없는 활동은 빠진다)
    fun activityVectors(ids: Collection<ActivityId>): Map<ActivityId, FloatArray> {
        val vectors = cache ?: synchronized(cacheLock) {
            cache ?: ConcurrentHashMap(embeddingRepository.activityVectors(embedder.modelId)).also { cache = it }
        }
        return ids.mapNotNull { id -> vectors[id]?.let { id to it } }.toMap()
    }

    fun jobCategoryVectors(ids: Collection<JobCategoryId>): Map<JobCategoryId, FloatArray> =
        if (ids.isEmpty()) emptyMap() else embeddingRepository.jobCategoryVectors(ids, embedder.modelId)

    private class Item<K>(val id: K, val text: String, val hash: String)

    private data class Outcome(val embedded: Int, val failed: Int) {
        operator fun plus(other: Outcome) = Outcome(embedded + other.embedded, failed + other.failed)
    }

    private fun <K> changed(texts: Map<K, String>, stored: Map<K, String>, model: String): List<Item<K>> =
        texts.mapNotNull { (id, text) ->
            val hash = EmbeddingText.hash(model, text)
            Item(id, text, hash).takeIf { stored[id] != hash }
        }

    // 하나씩 임베딩해 저장한다. 첫 임베딩부터 실패하면(모델을 읽지 못함) 나머지를 건너뛰고 모두 실패로 센다
    private fun <K> embedAll(items: List<Item<K>>, save: (K, FloatArray, String) -> Unit): Outcome {
        var embedded = 0
        var failed = 0
        for (item in items) {
            val result = runCatching { save(item.id, embedder.embed(item.text), item.hash) }
            if (result.isSuccess) {
                embedded++
                continue
            }
            failed++
            log.warn("Embedding failed for {}", item.id, result.exceptionOrNull())
            if (embedded == 0) return Outcome(0, items.size)
        }
        return Outcome(embedded, failed)
    }

    // 직무 분류마다 맨 위부터 그 분류까지
    private fun jobPaths(): List<List<JobCategory>> {
        fun paths(nodes: List<JobCategoryNode>, above: List<JobCategory>): List<List<JobCategory>> = nodes.flatMap {
            val path = above + it.category
            listOf(path) + paths(it.children, path)
        }
        return paths(jobCategoryService.tree(), emptyList())
    }

    private companion object {
        const val NANOS_PER_SECOND = 1_000_000_000L
    }
}
