package io.wid.dearby.adaptor.importing

// 출처별 열 이름(#176). 실제 파일 · 응답을 아직 보지 않았다(2026-11-11, 바깥 호출 없이 만듦).
// NEIS 학교기본정보와 OpenDART는 공개 문서의 출력 이름이라 하나만 둔다. "확인 필요"는 데이터 설명에서 본 항목 이름으로 짐작한 것이라
// 후보를 여럿 두었다. 실제 파일을 받으면 이 표만 고친다(읽기 코드는 이 이름만 본다)
object ImportColumns {

    // 교육부_대학교 주소기반 좌표정보(data.go.kr 15138981, XLSX). 열 이름은 데이터 설명의 "제공데이터" 목록으로 확인했다(파일 머리 줄은 못 봄)
    object University {
        val CODE = listOf("학교코드")
        val NAME = listOf("학교명")
        val TYPE = listOf("학교구분")
        val BRANCH = listOf("본분교")
        val SYSTEM = listOf("학제")
        val ESTABLISHMENT = listOf("설립구분")
        val STATUS = listOf("학교상태")
        val HOMEPAGE = listOf("학교홈페이지", "홈페이지")
        val ROAD_ADDRESS = listOf("도로명주소", "도로명 주소") // 2025-11-26 파일은 "도로명 주소"
        val LOT_ADDRESS = listOf("지번주소", "지번 주소")
        val LATITUDE = listOf("위도")
        val LONGITUDE = listOf("경도")
        const val GRADUATE_SCHOOL = "대학원" // 학교구분: 대학교의 대학원(대학원대학은 "대학원대학"). 2026-11-12 파일로 확인
    }

    // 대학알리미 표준분류체계별 학과정보(data.go.kr 15119005, XLSX): 확인 필요(명세에 열 목록이 없다). universities의 의학 계열 계산에만 쓴다
    // (대계열 "의약"이면 의학 계열). 학과는 대교협 학과정보(KcueDepartment)로 넣는다(#214)
    object Department {
        val SCHOOL_CODE = listOf("학교코드", "학교 코드")
        val SCHOOL_NAME = listOf("학교명", "대학명")
        val FIELD = listOf("대계열명", "대계열", "표준분류대계열", "대분류")
    }

    // 대교협 대학별 학과정보(data.go.kr 15158666, API getSchoolMajorInfo 응답 XML): 2026-11-12 연세대학교 응답(676행)으로 확인했다.
    // 학교코드 칸이 없어 학교명(대학 파일 학교명과 같다)으로 학교를 찾는다. kediMjrId는 학교별 id가 아니라 전국 공통 학과명 코드라
    // (캠퍼스 · 단과대학이 달라도 같다) 쓰지 않는다. 대학원 행의 단과대학은 늘 "단과대구분없음"이고 대학원 이름은 학교명에 있다
    object KcueDepartment {
        val SCHOOL_NAME = listOf("schlNm")
        val COLLEGE = listOf("clgNm")
        val NAME = listOf("korMjrNm")
        val STATUS = listOf("schlMjrStatNm") // 기존 · 신설 · 변경 · 폐과
        val DISTRICT = listOf("mjrAreaSignguNm") // 학과 소재 시군구(캠퍼스 고르기)
        val REGION = listOf("mjrAreaNm") // 학과 소재 시도. 옛 이름(강원도)이라 주소(강원특별자치도)와 다를 수 있다
        val ADMISSION_QUOTA = listOf("eschlPscpNum") // 입학정원
        val GRADUATES = listOf("grdtNum")
        const val NO_COLLEGE = "단과대구분없음"
        const val CLOSED = "폐과"

        // 소속 학과가 아닌 자리표시 행(연세대 응답에서 본 것, 띄어쓰기 · 문장부호를 빼고 견준다)
        val PLACEHOLDER_NAMES = setOf("기타(소속학과없음)", "기타모집단위", "교양과")
    }

    // NEIS 학교기본정보(open.neis.go.kr schoolInfo): 공식 명세 페이지는 출력값이 스크립트로 그려져 못 봤고, 공개 라이브러리 예시 출력의 이름이다
    object Neis {
        val CODE = listOf("SD_SCHUL_CODE")
        val NAME = listOf("SCHUL_NM")
        val KIND = listOf("SCHUL_KND_SC_NM")
        val ESTABLISHMENT = listOf("FOND_SC_NM")
        val ROAD_ADDRESS = listOf("ORG_RDNMA")
        val ROAD_ADDRESS_DETAIL = listOf("ORG_RDNDA")
        val HOMEPAGE = listOf("HMPG_ADRES")
    }

    // 전국초중등학교위치표준데이터(data.go.kr 15021148, 표준데이터 CSV · XLS · JSON): 항목 이름은 표준 명세로 확인했다
    object SchoolLocation {
        val ID = listOf("학교ID")
        val NAME = listOf("학교명")
        val ROAD_ADDRESS = listOf("소재지도로명주소")
        val LOT_ADDRESS = listOf("소재지지번주소")
        val LATITUDE = listOf("위도")
        val LONGITUDE = listOf("경도")
    }

    // OpenDART 기업개황(company.json): 개발 가이드의 출력 이름. 응답에 corp_code는 없어 요청한 고유번호를 읽는 쪽이 넣는다
    object DartCompany {
        const val STATUS = "status"
        const val CORP_CODE = "corp_code"
        const val NAME = "corp_name"
        const val STOCK_NAME = "stock_name"
        const val CLASS = "corp_cls"
        const val CORPORATE_NUMBER = "jurir_no"
        const val BUSINESS_NUMBER = "bizr_no"
        const val ADDRESS = "adres"
        const val HOMEPAGE = "hm_url"
    }

    // 공정위 대규모기업집단 지정 현황(data.go.kr 15091886, API appnGroupSttusList 응답 XML): 응답 필드는 명세로 확인했다.
    // invstmntLmtt는 "상호출자제한집단" · "공시대상기업집단" 같은 한글 값이다
    object BusinessGroup {
        val CODE = listOf("unityGrupCode")
        val NAME = listOf("unityGrupNm")
        val TYPE = listOf("invstmntLmtt")
    }

    // 공정위 기업집단 소속회사 현황(data.go.kr 15091891, API appnGroupAffiList 응답 XML): 확인 필요(appnGroupAffi 아래 필드 이름이 명세에 없다)
    object Affiliate {
        val GROUP_CODE = listOf("unityGrupCode")
        val NAME = listOf("entrprsNm", "cmpnyNm", "affiNm", "소속회사명")
        val CORPORATE_NUMBER = listOf("jurirno", "crno", "jurirNo", "법인등록번호")
    }

    // 행정표준코드 기관코드(data.go.kr 15077870, API StanOrgCd2 응답 JSON · XML): 응답 필드는 명세로 확인했다. 기관코드는 7자리,
    // 차수(gap_no)는 최상위가 1, 최상위의 상위기관코드는 0000000, 폐지구분(stop_selt)은 0 사용 · 1 폐지.
    // 학교는 NEIS · 대학 출처로 따로 들어가므로 기관에서 뺀다. 평생교육기관은 학력인정 학교와 민간단체라 정부기관이 아니다.
    // 기관코드가 7자리 숫자가 아닌 행(P147000 꼴 산하 법인)은 식별 번호 형식에 걸려 건너뛴다
    // 전체자료 파일(15092039)은 모든 행정표준코드를 묶은 TXT라 쓰지 않는다
    object Agency {
        val CODE = listOf("org_cd")
        val NAME = listOf("low_nm", "full_nm")
        val FULL_NAME = listOf("full_nm", "low_nm") // 위 기관 이름까지 붙은 이름(행정안전부 대변인). 정리 모드 로그에만 쓴다
        val DEPTH = listOf("gap_no")
        val PARENT_CODE = listOf("high_cd")
        val STATUS = listOf("stop_selt")
        val TYPE = listOf("typebig_nm") // 기관 대분류. 학교 · 유치원 · 대학이 공립학교까지 기관으로 들어 있어 이 칸으로 가른다(2026-11-12 원본 확인)
        val MIDDLE_TYPE = listOf("typemid_nm") // 중분류(기관장 · 위원 · 본청(보조기관) 등). 직위를 가르고(AgencyExclusions) 시도 · 시도교육청을 짝짓는다
        val SMALL_TYPE = listOf("typesml_nm") // 소분류(부기관장 · 과 · 담당관 등)
        const val NO_PARENT = "0000000"
        const val CLOSED = "1"
        val SCHOOL_TYPES = setOf("유치원", "초등학교", "중학교", "고등학교", "특수학교", "고등교육기관", "평생교육기관")
        const val PROVINCE = "광역자치단체" // 시도의 중분류
        const val EDUCATION_OFFICE = "시,도교육청" // 시도교육청의 중분류(2026-11-12 원본 확인)
    }
}
