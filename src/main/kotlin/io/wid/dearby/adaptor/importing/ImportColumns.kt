package io.wid.dearby.adaptor.importing

// 출처별 열 이름(#176). 실제 파일 · 응답을 아직 보지 않았다(2026-11-11, 바깥 호출 없이 만듦).
// NEIS 학교기본정보와 OpenDART는 공개 문서의 출력 이름이라 하나만 둔다. "확인 필요"는 데이터 설명에서 본 항목 이름으로 짐작한 것이라
// 후보를 여럿 두었다. 실제 파일을 받으면 이 표만 고친다(읽기 코드는 이 이름만 본다)
object ImportColumns {

    // 교육부_대학교 주소기반 좌표정보(data.go.kr 15138981, CSV): 확인 필요
    object University {
        val CODE = listOf("학교코드", "학교 코드")
        val NAME = listOf("학교명", "학교 명")
        val TYPE = listOf("학교구분", "학교 구분", "학교종류")
        val BRANCH = listOf("본분교", "본분교구분", "본교/분교")
        val SYSTEM = listOf("학제", "학제구분")
        val ESTABLISHMENT = listOf("설립구분", "설립형태", "설립 구분")
        val HOMEPAGE = listOf("홈페이지", "홈페이지주소", "홈페이지 주소")
        val ROAD_ADDRESS = listOf("도로명주소", "도로명 주소", "소재지도로명주소")
        val LOT_ADDRESS = listOf("지번주소", "지번 주소", "소재지지번주소")
        val LATITUDE = listOf("위도")
        val LONGITUDE = listOf("경도")
    }

    // 대학알리미 표준분류 학과정보(data.go.kr 15119005, CSV): 확인 필요. 대계열 "의약"이 있으면 의학 계열 꼬리표
    object Department {
        val SCHOOL_CODE = listOf("학교코드", "학교 코드")
        val SCHOOL_NAME = listOf("학교명", "학교 명")
        val FIELD = listOf("대계열명", "대계열", "표준분류대계열")
    }

    // NEIS 학교기본정보(open.neis.go.kr schoolInfo): 공개 문서의 출력 이름
    object Neis {
        val CODE = listOf("SD_SCHUL_CODE")
        val NAME = listOf("SCHUL_NM")
        val KIND = listOf("SCHUL_KND_SC_NM")
        val ESTABLISHMENT = listOf("FOND_SC_NM")
        val ROAD_ADDRESS = listOf("ORG_RDNMA")
        val ROAD_ADDRESS_DETAIL = listOf("ORG_RDNDA")
        val HOMEPAGE = listOf("HMPG_ADRES")
    }

    // 전국초중등학교위치표준데이터(data.go.kr 15021148, CSV): 확인 필요
    object SchoolLocation {
        val ID = listOf("학교ID", "학교아이디")
        val LOT_ADDRESS = listOf("소재지지번주소")
        val LATITUDE = listOf("위도")
        val LONGITUDE = listOf("경도")
    }

    // OpenDART 기업개황(company.json): 공개 문서의 출력 이름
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

    // 공정위 대규모기업집단 지정 현황(data.go.kr 15091886, API 응답 JSON 또는 CSV): 확인 필요
    object BusinessGroup {
        val CODE = listOf("unityGrupCode", "grupCode", "unityGrupCd", "기업집단코드", "집단코드")
        val NAME = listOf("unityGrupNm", "grupNm", "기업집단명", "집단명")
        val TYPE = listOf("appnTyNm", "grupTyNm", "지정유형", "지정유형명")
    }

    // 공정위 기업집단 소속회사 현황(data.go.kr 15091891): 확인 필요
    object Affiliate {
        val GROUP_CODE = BusinessGroup.CODE
        val NAME = listOf("entrprsNm", "cmpnyNm", "소속회사명", "회사명")
        val CORPORATE_NUMBER = listOf("jurirno", "crno", "corpRegNo", "법인등록번호")
    }

    // 행정표준코드 기관코드 전체자료(data.go.kr 15092039, CSV): 확인 필요. 차수는 최상위 기관이 1이다
    object Agency {
        val CODE = listOf("기관코드", "org_cd", "orgCd")
        val NAME = listOf("최하위기관명", "기관명", "org_nm", "orgNm")
        val DEPTH = listOf("차수", "기관차수", "ord")
        val PARENT_CODE = listOf("상위기관코드", "high_cd", "highCd")
        val STATUS = listOf("존폐구분", "폐지구분", "폐지여부")
    }
}
