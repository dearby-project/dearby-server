package io.wid.dearby.domain.recommendation

import io.wid.dearby.domain.activity.ActivityId
import java.text.Normalizer
import kotlin.math.ln
import kotlin.math.sqrt

// 낱말 하나와 그것이 나온 원래 낱말(이유에 쓴다). 한글 두 글자 조각은 원래 낱말이 그 조각을 품은 낱말이다
data class ContentToken(val term: String, val word: String)

/**
 * 내용 관심의 낱말 나누기(docs/api/recommendation.md "내용 관심").
 * NFC로 맞추고, 글자 · 숫자가 아닌 것을 모두 띄어 쓴 뒤 공백으로 나눈 낱말(소문자)을 쓴다. 한 글자 낱말, 숫자만인 낱말(연도 · 기수 번호, 2026-11-24)과
 * 불용어는 버린다.
 * 세 글자 이상의 낱말에 든 한글은 이어진 두 글자 조각(bigram)도 더한다("데이터분석" → 데이 · 이터 · 터분 · 분석). 조각도 불용어면 버린다.
 */
object ContentTokenizer {

    // 불용어: 거의 모든 활동 글에 나와 가르는 힘이 없는 낱말(조각 포함). 시작값이고 데이터를 보며 고친다
    val STOP_WORDS = setOf(
        "모집", "기수", "참가자", "참가", "활동", "프로그램", "지원", "지원자", "신청", "참여", "대상", "운영", "진행", "예정",
        "과정", "교육생", "수료", "기간", "일정", "안내", "모집중", "있는", "있습", "합니", "니다", "습니", "됩니", "위한", "통해",
        "함께", "그리고", "the", "and", "for", "with", "of", "to", "in",
    )

    private const val MIN_WORD_LENGTH = 2
    private const val BIGRAM_FROM_LENGTH = 3
    private val SEPARATOR = Regex("[^\\p{L}\\p{N}]+")

    fun tokens(text: String): List<ContentToken> {
        val normalized = Normalizer.normalize(text, Normalizer.Form.NFC)
        return normalized.split(SEPARATOR).filter(::kept).flatMap { word ->
            val lower = word.lowercase()
            val whole = listOf(ContentToken(lower, word)).filter { it.term !in STOP_WORDS }
            if (lower in STOP_WORDS || lower.length < BIGRAM_FROM_LENGTH) return@flatMap whole
            whole + bigrams(lower).filter { it !in STOP_WORDS }.map { ContentToken(it, word) }
        }
    }

    // 두 글자 이상이고 숫자만이 아닌 낱말(연도 · 기수 번호는 버린다)
    private fun kept(word: String) = word.length >= MIN_WORD_LENGTH && !word.all(Char::isDigit)

    // 이어진 한글 두 글자 조각
    private fun bigrams(word: String): List<String> = word.windowed(2).filter { pair -> pair.all(::isHangul) }

    private fun isHangul(c: Char) = c in '가'..'힣'
}

/**
 * 내용 관심(docs/api/recommendation.md "내용 관심"), 취향 유사도의 낱말 쪽. 말뭉치는 그 요청의 후보와 기록에 쓰인 활동 전체다.
 * 문서마다 낱말 무게 `IDF × tf(k1+1) / (tf + k1(1 − b + b·|d|/평균 |d|))`를 L2로 정규화한 벡터 d를 만들고,
 * 사용자 벡터 u(기록 문서 벡터의 감쇠 가중 합 − γ × 부정 기록 + 프로필 낱말 벡터, L2 정규화)와의 코사인을 0 아래에서 자른다.
 * IDF는 `ln(1 + (N − df + 0.5)/(df + 0.5))`
 *
 * history는 기록마다 (활동, 감쇠한 가중치)이고 부정 기록은 음수다. profile은 직무 낱말마다 무게(같은 낱말은 큰 값)다
 */
class ContentMatch(
    corpus: List<ActivityFacts>,
    history: List<Pair<ActivityId, Double>>,
    profile: Map<String, Double>,
) {

    private class Document(val counts: Map<String, Int>, val words: Map<String, Set<String>>)

    private val documents: Map<ActivityId, Document> = corpus.distinctBy { it.activityId }.associate { facts ->
        val tokens = ContentTokenizer.tokens(textOf(facts))
        facts.activityId to Document(
            tokens.groupingBy { it.term }.eachCount(),
            tokens.groupBy({ it.term }, { it.word }).mapValues { (_, words) -> words.toSet() },
        )
    }
    private val lengths: Map<ActivityId, Int> = documents.mapValues { (_, document) -> document.counts.values.sum() }
    private val averageLength = lengths.values.average().takeIf { it > 0 } ?: 1.0
    private val documentFrequency: Map<String, Int> =
        documents.values.flatMap { it.counts.keys }.groupingBy { it }.eachCount()

    private fun idf(term: String): Double {
        val df = documentFrequency[term] ?: 0
        return ln(1 + (documents.size - df + HALF) / (df + HALF))
    }

    // 문서 벡터(L2 정규화)
    private val vectors: Map<ActivityId, Map<String, Double>> = documents.mapValues { (id, document) ->
        val norm = K1 * (1 - B + B * lengths.getValue(id) / averageLength)
        normalize(document.counts.mapValues { (term, tf) -> idf(term) * tf * (K1 + 1) / (tf + norm) })
    }

    // 기록 활동마다 사용자 벡터에 더한 배수(감쇠한 가중치, 부정은 γ를 곱한 음수). 같은 활동의 기록은 더한다
    private val historyScales: Map<ActivityId, Double> = HashMap<ActivityId, Double>().also { scales ->
        history.forEach { (id, weight) ->
            scales.merge(id, if (weight < 0) NEGATIVE_SCALE * weight else weight, Double::plus)
        }
    }

    // 프로필 낱말 벡터(직무 무게 × IDF, L2 정규화, PROFILE_WEIGHT를 곱함)
    private val profileVector: Map<String, Double> =
        normalize(profile.mapValues { (term, weight) -> weight * idf(term) }).mapValues { (_, value) ->
            PROFILE_WEIGHT * value
        }

    // 사용자 벡터(L2 정규화). 비면 빈 벡터
    private val user: Map<String, Double> = run {
        val sum = HashMap<String, Double>()
        historyScales.forEach { (id, scale) ->
            vectors[id]?.forEach { (term, value) -> sum.merge(term, scale * value, Double::plus) }
        }
        profileVector.forEach { (term, value) -> sum.merge(term, value, Double::plus) }
        normalize(sum)
    }

    // 0~1의 내용 관심: max(0, cos(u, d)). 말뭉치에 없거나 사용자 벡터가 비면 0
    fun score(activityId: ActivityId): Double {
        val vector = vectors[activityId] ?: return 0.0
        return vector.entries.sumOf { (term, value) -> value * (user[term] ?: 0.0) }.coerceAtLeast(0.0)
    }

    // u_t · d_t가 큰 원래 낱말(큰 순). 같은 낱말 조각이 여러 원래 낱말에서 나왔으면 똑같이 나눈다. 소문자로 같은 낱말은 하나만
    fun topWords(activityId: ActivityId): List<String> {
        val vector = vectors[activityId] ?: return emptyList()
        val document = documents.getValue(activityId)
        val byWord = HashMap<String, Double>()
        vector.forEach { (term, value) ->
            val part = value * (user[term] ?: return@forEach)
            val words = document.words.getValue(term)
            words.forEach { byWord.merge(it, part / words.size, Double::plus) }
        }
        return byWord.entries.filter { it.value > 0 }.sortedByDescending { it.value }.map { it.key }
            .distinctBy { it.lowercase() }
    }

    // 이유의 근거: 기록 활동 하나가 이 후보의 내용 관심에 보탠 몫(정규화 전 사용자 벡터의 그 성분과 후보 벡터의 내적). 0 이하는 빠진다
    fun historyShares(activityId: ActivityId): Map<ActivityId, Double> {
        val vector = vectors[activityId] ?: return emptyMap()
        return historyScales.mapNotNull { (id, scale) ->
            val past = vectors[id] ?: return@mapNotNull null
            val dot = past.entries.sumOf { (term, value) -> value * (vector[term] ?: 0.0) }
            (id to scale * dot).takeIf { it.second > 0 }
        }.toMap()
    }

    // 이유의 근거: 프로필 낱말 벡터 가운데 terms(직무 하나의 낱말)만으로 이 후보의 내용 관심에 보탠 몫
    fun profileShare(activityId: ActivityId, terms: Set<String>): Double {
        val vector = vectors[activityId] ?: return 0.0
        return terms.sumOf { (profileVector[it] ?: 0.0) * (vector[it] ?: 0.0) }
    }

    companion object {
        const val K1 = 1.2
        const val B = 0.75

        // 부정 기록(관심 없어요 · 신청 취소)에 곱하는 γ. 그 가중치(−0.3 · −0.2)가 이미 작다
        const val NEGATIVE_SCALE = 1.0

        // L2로 정규화한 프로필 낱말 벡터의 무게(기록 문서 벡터 하나와 같은 크기)
        const val PROFILE_WEIGHT = 1.0
        private const val HALF = 0.5

        // 문서: 활동 이름, 시리즈 이름, 분야 이름, 활동 소개, 프로그램 소개, 조직 이름
        fun textOf(facts: ActivityFacts): String = listOfNotNull(
            facts.text.activityName,
            facts.programName,
            facts.tags.joinToString(" ") { it.name },
            facts.text.activityDescription,
            facts.text.programDescription,
            facts.text.organizationNames.joinToString(" "),
        ).joinToString("\n")

        private fun normalize(vector: Map<String, Double>): Map<String, Double> {
            val length = sqrt(vector.values.sumOf { it * it })
            return if (length > 0) vector.mapValues { (_, value) -> value / length } else emptyMap()
        }
    }
}
