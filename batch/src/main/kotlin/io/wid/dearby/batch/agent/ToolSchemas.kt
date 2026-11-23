package io.wid.dearby.batch.agent

// submit_activity 입력 스키마: 업로드 API 본문(docs/api/collection.md "결과 올리기")의 roundKey · sourceUrl · evidenceQuote와
// 수집한 활동(같은 문서 "수집한 활동")의 칸을 그대로 받는다. 값 규칙은 서버가 확인하고 거절 이유를 돌려준다
object ToolSchemas {

    private fun string(description: String? = null): Map<String, Any> = buildMap {
        put("type", "string")
        description?.let { put("description", it) }
    }

    private fun nullableString(description: String? = null): Map<String, Any> = buildMap {
        put("type", listOf("string", "null"))
        description?.let { put("description", it) }
    }

    private fun strings(description: String) =
        mapOf("type" to "array", "items" to string(), "description" to description)

    private val MOMENT: Map<String, Any> = mapOf(
        "type" to listOf("object", "null"),
        "properties" to mapOf(
            "date" to string("yyyy-MM-dd(한국 날짜)"),
            "time" to nullableString("HH:mm. 본문에 시각이 있을 때만"),
        ),
        "required" to listOf("date"),
    )

    private val RANGE: Map<String, Any> = mapOf(
        "type" to "object",
        "properties" to mapOf("from" to MOMENT, "to" to MOMENT),
    )

    private val SCHEDULE: Map<String, Any> = mapOf(
        "type" to "object",
        "properties" to mapOf(
            "phase" to mapOf("type" to "string", "enum" to listOf("SELECTION", "ACTIVITY")),
            "title" to string(),
            "from" to MOMENT,
            "to" to MOMENT,
            "dateLabel" to nullableString("날짜가 정해지지 않았을 때만(\"12월 중\")"),
            "sourceUrl" to nullableString("그 항목만의 원문 페이지"),
        ),
        "required" to listOf("phase", "title"),
    )

    // 시각까지 있는 순간(시간표 항목의 시작 · 끝)
    private val TIMED_MOMENT: Map<String, Any> = mapOf(
        "type" to "object",
        "properties" to mapOf(
            "date" to string("yyyy-MM-dd(한국 날짜)"),
            "time" to string("HH:mm"),
        ),
        "required" to listOf("date", "time"),
    )

    // 시간표 항목 하나(docs/api/collection.md "수집한 시간표"). 블록 · 시각 · 겹침 규칙은 서버가 보고 거절 이유를 돌려준다
    private val TIMETABLE_ITEM: Map<String, Any> = mapOf(
        "type" to "object",
        "properties" to mapOf(
            "schedule" to nullableString("딸린 블록의 schedules[].title 그대로. 활동 기간 전체에 딸리면 null"),
            "title" to string(),
            "kind" to mapOf(
                "type" to "string",
                "enum" to listOf("ITEM", "BREAK"),
                "description" to "점심 · 쉬는 시간은 BREAK",
            ),
            "start" to TIMED_MOMENT,
            "end" to TIMED_MOMENT,
            "place" to nullableString("홀 · 방 이름"),
            "track" to nullableString("같은 시간에 따로 열리는 갈래 이름. 모든 트랙에 걸친 항목은 null"),
            "speakers" to mapOf(
                "type" to "array",
                "items" to mapOf(
                    "type" to "object",
                    "properties" to mapOf("name" to string(), "affiliation" to nullableString("소속 · 직함")),
                    "required" to listOf("name"),
                ),
            ),
            "description" to nullableString(),
            "sourceUrl" to nullableString("그 항목만의 원문 페이지(세션 상세)"),
        ),
        "required" to listOf("title", "start", "end"),
    )

    private val ACTIVITY: Map<String, Any> = mapOf(
        "type" to "object",
        "properties" to mapOf(
            "name" to string("기수 이름(예: \"SSAFY 15기\")"),
            "recruitment" to RANGE,
            "period" to RANGE,
            "place" to mapOf(
                "type" to listOf("object", "null"),
                "properties" to mapOf(
                    "name" to nullableString(),
                    "address" to nullableString(),
                    "short" to nullableString("\"서울\", \"온라인\"처럼 짧게"),
                ),
            ),
            "applyUrl" to nullableString(),
            "officialUrl" to nullableString(),
            "description" to nullableString(),
            "descriptionSourceUrl" to nullableString(),
            "eligibility" to strings("필수 자격, 한 줄씩"),
            "preferredEligibility" to strings("우대 조건, 한 줄씩"),
            "fee" to nullableString(),
            "benefits" to strings("혜택 낱말"),
            "schedules" to mapOf("type" to "array", "items" to SCHEDULE),
            "timetable" to mapOf(
                "type" to "array",
                "items" to TIMETABLE_ITEM,
                "description" to "블록 안의 세부 순서. 원문에 시각이 붙은 세부 순서가 없으면 빈 목록",
            ),
        ),
        "required" to listOf("name"),
    )

    val SUBMIT: Map<String, Any> = mapOf(
        "type" to "object",
        "properties" to mapOf(
            "roundKey" to string("같은 기수면 다른 날에도 같은 식별자(\"15기\", \"2026\")"),
            "sourceUrl" to string("근거가 있는 페이지. 이번에 받은 주소 그대로"),
            "evidenceQuote" to string("본문에서 그대로 복사한 10~200자 구절"),
            "activity" to ACTIVITY,
        ),
        "required" to listOf("roundKey", "sourceUrl", "evidenceQuote", "activity"),
    )
}
