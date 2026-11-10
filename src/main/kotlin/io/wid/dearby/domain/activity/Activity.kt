package io.wid.dearby.domain.activity

import io.wid.dearby.domain.program.ProgramId

// 활동: 프로그램의 한 기수·회차(시안 ③·④ 활동 상세, docs/api/activity.md, #95). 프로그램은 id로만 가리키고(activity → program
// 한 방향) 종류·태그·커버는 그 프로그램의 것을 쓴다. 모집 중·모집 예정 같은 상태는 값으로 두지 않는다(기간과 지금 시각으로 정한다).
// 일정(schedules)은 보여 줄 순서대로 든다. 구분(캠퍼스·트랙)마다 다른 값은 뒤 이슈가 이 값들을 기본값으로 삼아 덮어쓴다.
// 불변이고 바꾸기는 메서드가 새 활동으로 돌려준다(#35). 칸 규칙은 init이 보므로 copy로도 어길 수 없다.
// 저장된 행을 읽을 때도 같은 init을 거친다: 규칙을 조일 때는 기존 행을 먼저 맞춘다(안 맞는 행은 조회가 400이 된다)
data class Activity(
    val id: ActivityId,
    val programId: ProgramId,
    val name: String, // "SSAFY 17기"
    val recruitment: MomentRange, // 모집 기간
    val period: MomentRange, // 활동 기간
    val place: Place?,
    val applyUrl: String?, // 신청 링크
    val officialUrl: String?, // 공식 안내
    val eligibility: List<String>, // 자격 카드의 줄들
    val fee: String?, // 참여비("무료", "30만 원")
    val benefits: List<String>, // 혜택 낱말들
    val schedules: List<Schedule>,
) {
    init {
        requireValid(isOneLine(name, NAME_MAX_LENGTH), "name")
        requireValid(!recruitment.endsBeforeStart(), "recruitment")
        requireValid(!period.endsBeforeStart(), "period")
        requireValid(applyUrl == null || isUrl(applyUrl), "applyUrl")
        requireValid(officialUrl == null || isUrl(officialUrl), "officialUrl")
        requireValid(
            eligibility.size <= MAX_ELIGIBILITY_COUNT && eligibility.all { isOneLine(it, ELIGIBILITY_MAX_LENGTH) },
            "eligibility",
        )
        requireValid(fee == null || isOneLine(fee, FEE_MAX_LENGTH), "fee")
        requireValid(
            benefits.size <= MAX_BENEFIT_COUNT && benefits.all { isOneLine(it, BENEFIT_MAX_LENGTH) },
            "benefits",
        )
        requireValid(schedules.size <= MAX_SCHEDULE_COUNT && isDistinct(schedules.map { it.id }), "schedules")
        requireValid(isDistinct(schedules.flatMap { schedule -> schedule.statusOptions.map { it.id } }), "schedules")
    }

    // 값을 모두 바꾼 활동(전체 바꾸기). 만들 때와 같은 규칙으로 정리한다. 다른 프로그램으로 옮기는 것도 된다.
    // schedules에서 이 활동의 일정과 id가 같은 것은 그 일정을 고친 것이고, 나머지는 새 일정이며, 빠진 일정은 지워진다
    fun edit(
        programId: ProgramId,
        name: String,
        recruitment: MomentRange,
        period: MomentRange,
        place: Place?,
        applyUrl: String?,
        officialUrl: String?,
        eligibility: List<String>,
        fee: String?,
        benefits: List<String>,
        schedules: List<Schedule>,
    ): Activity = create(
        id,
        programId,
        name,
        recruitment,
        period,
        place,
        applyUrl,
        officialUrl,
        eligibility,
        fee,
        benefits,
        schedules,
    )

    companion object {
        // 요청 DTO의 형식 검사도 이 값을 쓴다(인가보다 먼저 400)
        const val NAME_MAX_LENGTH = 100 // activities.name
        const val URL_MAX_LENGTH = 500 // activities.apply_url·official_url
        const val URL_PATTERN = "^https://[^\\s\\p{Cntrl}]+$" // 공백과 제어 문자(DB가 받지 않는 NUL 포함)가 없는 https 주소
        const val MAX_ELIGIBILITY_COUNT = 20
        const val ELIGIBILITY_MAX_LENGTH = 100 // activities.eligibility의 한 줄
        const val FEE_MAX_LENGTH = 50 // activities.fee
        const val MAX_BENEFIT_COUNT = 10
        const val BENEFIT_MAX_LENGTH = 30 // activities.benefits의 한 낱말
        const val MAX_SCHEDULE_COUNT = 50

        private val URL = Regex(URL_PATTERN)

        // 새 활동. 글 칸은 한글을 조합형(NFC)으로 맞추고 앞뒤 공백을 지운다(참여비가 비면 없는 것으로). id는 application이 정한다
        fun create(
            id: ActivityId,
            programId: ProgramId,
            name: String,
            recruitment: MomentRange,
            period: MomentRange,
            place: Place?,
            applyUrl: String?,
            officialUrl: String?,
            eligibility: List<String>,
            fee: String?,
            benefits: List<String>,
            schedules: List<Schedule>,
        ) = Activity(
            id = id,
            programId = programId,
            name = cleaned(name),
            recruitment = recruitment,
            period = period,
            place = place,
            applyUrl = applyUrl,
            officialUrl = officialUrl,
            eligibility = eligibility.map(::cleaned),
            fee = fee?.let(::cleaned)?.ifEmpty { null },
            benefits = benefits.map(::cleaned),
            schedules = schedules,
        )

        private fun isUrl(url: String) = url.length <= URL_MAX_LENGTH && URL.matches(url)

        private fun isDistinct(ids: List<Any>) = ids.distinct().size == ids.size
    }
}
