package io.wid.dearby.application.recommendation.required

import io.wid.dearby.domain.activity.ActivityId
import io.wid.dearby.domain.job.JobCategoryId
import io.wid.dearby.domain.recommendation.EmbeddingSource

// 활동 · 직무 분류 임베딩(activity_embeddings · job_category_embeddings, pgvector halfvec). 구현은 adaptor/persistence
interface EmbeddingRepository {

    // 모든 활동의 임베딩 글 재료(공개 범위와 관계없이. 기록의 활동이 링크 전용일 수 있다)
    fun activitySources(): List<EmbeddingSource>

    // 그 모델로 저장한 활동마다 글의 해시
    fun activityHashes(model: String): Map<ActivityId, String>

    // 활동 하나의 벡터를 넣거나 바꾼다
    fun saveActivity(activityId: ActivityId, model: String, vector: FloatArray, hash: String)

    // 그 모델로 저장한 활동의 벡터 모두
    fun activityVectors(model: String): Map<ActivityId, FloatArray>

    fun jobCategoryHashes(model: String): Map<JobCategoryId, String>

    fun saveJobCategory(jobCategoryId: JobCategoryId, model: String, vector: FloatArray, hash: String)

    // ids 가운데 그 모델 벡터가 있는 직무 분류의 벡터
    fun jobCategoryVectors(ids: Collection<JobCategoryId>, model: String): Map<JobCategoryId, FloatArray>

    // 다른 모델의 벡터를 지운다(지금 모델로 모두 만든 뒤에만 부른다)
    fun deleteOtherModels(model: String)
}
