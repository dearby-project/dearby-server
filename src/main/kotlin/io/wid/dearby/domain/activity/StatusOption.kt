package io.wid.dearby.domain.activity

// 선발 단계의 상태 선택지 하나(시안 ㉖): 종류와 관리자가 정하는 표시 이름("통과", "합격", "예비 합격").
// 화면의 통과·탈락 버튼은 이름이 아니라 종류로 찾는다. id는 활동을 고쳐도 그대로다(뒤 이슈의 내 활동 단계 기록이 가리킨다)
data class StatusOption(val id: StatusOptionId, val kind: StatusKind, val label: String) {
    init {
        requireValid(isOneLine(label, LABEL_MAX_LENGTH), "schedules.statusOptions.label")
    }

    companion object {
        // 요청 DTO의 형식 검사도 이 값을 쓴다(인가보다 먼저 400)
        const val LABEL_MAX_LENGTH = 20 // activity_schedule_status_options.label

        // 표시 이름을 정리한 선택지(NFC, 앞뒤 공백). id는 application이 정한다(Schedule.create와 같다)
        fun create(id: StatusOptionId, kind: StatusKind, label: String) = StatusOption(id, kind, cleaned(label))
    }
}

// 상태 선택지의 종류. DB(activity_schedule_status_options.kind)·JSON에 이름 그대로 쓴다
enum class StatusKind {
    PASSED, // 통과: 다음 단계로 간다
    FAILED, // 탈락: 끝난 활동이 된다
    OTHER, // 그 밖에 관리자가 더한 상태(예비 합격 등)
}
