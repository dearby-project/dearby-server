package io.wid.dearby.domain.program

// 프로그램 종류(시안 ⑭·⑭-b 필터 시트의 두 목록). DB(programs.kind)·JSON에 이름 그대로 쓴다. 늘릴 때는 테이블의 check도 함께 바꾼다.
// 어느 목록인지(mode)는 종류가 정하므로 따로 저장하지 않는다. 화면의 표시 이름·순서·아이콘은 필터 구성이 가진다(뒤 이슈)
enum class ProgramKind(val mode: ProgramMode) {
    BOOTCAMP(ProgramMode.PROGRAM), // 부트캠프
    CLUB(ProgramMode.PROGRAM), // 동아리
    CONTEST(ProgramMode.PROGRAM), // 공모전
    HACKATHON(ProgramMode.PROGRAM), // 해커톤
    STUDY(ProgramMode.PROGRAM), // 스터디
    OTHER(ProgramMode.PROGRAM), // 기타
    CONFERENCE(ProgramMode.EVENT), // 컨퍼런스
    MEETUP(ProgramMode.EVENT), // 밋업
    LECTURE(ProgramMode.EVENT), // 강연
    WORKSHOP(ProgramMode.EVENT), // 워크숍
}

// 발견의 프로그램 | 이벤트 전환(시안 ⑬·⑬-b)이 나누는 두 목록
enum class ProgramMode {
    PROGRAM,
    EVENT,
}
