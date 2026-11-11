package io.wid.dearby.domain.organization

import io.wid.dearby.domain.InvalidInputException

// 출처별 식별 번호(#176): 다른 데이터와 잇는 열쇠이고 가져오기가 이것으로 같은 조직을 찾는다. 한 출처의 값은 한 조직만 가지고
// 한 조직은 출처마다 하나다(DB 유일 키). 값은 출처의 형식 그대로 저장한다(번호는 숫자만, 하이픈 없음)
data class OrganizationIdentifier(val source: OrganizationIdentifierSource, val value: String) {
    init {
        if (!source.format.matches(value)) throw InvalidInputException("요청 값이 올바르지 않습니다: identifiers")
    }

    companion object {
        // 앞뒤 공백을 지우고 번호 출처면 하이픈을 지운다(법인등록번호 110111-1234567처럼 받은 값)
        fun of(source: OrganizationIdentifierSource, value: String): OrganizationIdentifier =
            OrganizationIdentifier(source, if (source.digitsOnly) value.trim().replace("-", "") else value.trim())
    }
}

// 식별 번호의 출처. 같은 학교라도 출처마다 번호가 같은지 확인되지 않아(NEIS 코드 · 위치표준 학교ID · 교육부 학교코드) 따로 둔다.
// 늘릴 때 DB는 바꾸지 않는다(V37: 출처 이름 check 없음). 저장된 이름을 그대로 읽으므로 이름을 바꾸거나 지우지 않는다(늘리기만)
enum class OrganizationIdentifierSource(val format: Regex, val digitsOnly: Boolean) {
    DART_CORP_CODE(Regex("^\\d{8}$"), true), // OpenDART 고유번호
    CORPORATE_REGISTRATION_NUMBER(Regex("^\\d{13}$"), true), // 법인등록번호
    BUSINESS_REGISTRATION_NUMBER(Regex("^\\d{10}$"), true), // 사업자등록번호
    MOE_SCHOOL_CODE(Regex("^[0-9A-Za-z]{1,20}$"), false), // 교육부 대학 학교코드
    NEIS_SCHOOL_CODE(Regex("^\\d{7}$"), true), // NEIS 표준학교코드
    SCHOOL_LOCATION_ID(Regex("^[0-9A-Za-z]{1,20}$"), false), // 전국초중등학교위치표준데이터 학교ID
    AGENCY_CODE(Regex("^\\d{7}$"), true), // 행정표준코드 기관코드(명세: 7자리)
    FTC_BUSINESS_GROUP_CODE(Regex("^[0-9A-Za-z]{1,20}$"), false), // 공정위 기업집단 코드

    // 대학 안 단위: 학교코드:종류(단과대학 c · 학과 d):이름 해시. 가져오기가 만든다
    MOE_SCHOOL_UNIT(Regex("^[0-9A-Za-z]{1,20}:[cd]:[0-9a-f]{16}$"), false),
    DEARBY_SEED(Regex("^[a-z0-9]+(-[a-z0-9]+)*$"), false), // 손으로 쓴 시드 파일의 키(연합동아리 · 공시 제외 학교)
}

// 연도별 표시(#176): 그해 기준의 기록(대기업집단 소속 · 상장 시장 · 벤처 확인 · 유니콘 등)이고 영구 딱지가 아니다.
// 조직 · 종류 · 연도마다 하나다. sourceUrl은 그 기록을 확인할 수 있는 공식 페이지(https)다
data class OrganizationDesignation(val kind: OrganizationDesignationKind, val year: Int, val sourceUrl: String?) {
    init {
        val validUrl = sourceUrl == null || (sourceUrl.length <= SOURCE_URL_MAX_LENGTH && SOURCE_URL.matches(sourceUrl))
        if (year !in YEARS || !validUrl) throw InvalidInputException("요청 값이 올바르지 않습니다: designations")
    }

    private companion object {
        const val SOURCE_URL_MAX_LENGTH = 500
        val SOURCE_URL = Regex("^https://\\S+$")
        val YEARS = 1900..2100
    }
}

// 연도별 표시의 종류. 중견 · 중소는 공식 명단이 없어 두지 않는다. 늘릴 때 DB는 바꾸지 않는다(V37). 출처와 같이 늘리기만 한다
enum class OrganizationDesignationKind {
    CROSS_SHAREHOLDING_RESTRICTED_GROUP, // 상호출자제한기업집단(기업집단 조직에)
    DISCLOSURE_GROUP, // 공시대상기업집단(기업집단 조직에)
    BUSINESS_GROUP_AFFILIATE, // 공시대상기업집단 소속회사
    LISTED_KOSPI, // 유가증권시장 상장
    LISTED_KOSDAQ, // 코스닥 상장
    LISTED_KONEX, // 코넥스 상장
    VENTURE, // 벤처기업 확인
    UNICORN, // 유니콘
    PRE_UNICORN, // 예비유니콘
    BABY_UNICORN, // 아기유니콘
}
