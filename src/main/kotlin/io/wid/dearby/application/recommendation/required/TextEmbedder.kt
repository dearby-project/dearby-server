package io.wid.dearby.application.recommendation.required

// 글을 임베딩 벡터로 바꾼다(docs/api/recommendation.md "임베딩 만들기"). 구현은 adaptor/embedding(서버 JVM 안의 ONNX Runtime, 외부 API 없음).
// 벡터는 modelId와 함께 저장하고 같은 modelId끼리만 비교한다
interface TextEmbedder {

    val modelId: String

    // 모델을 쓸 수 없는 까닭(모델 파일이 없음 등). 쓸 수 있으면 null
    fun problem(): String?

    // L2 정규화한 벡터. 모델은 처음 부를 때 읽는다
    fun embed(text: String): FloatArray

    // 읽은 모델을 내린다(메모리를 돌려준다). 다음 embed가 다시 읽는다
    fun release()
}
