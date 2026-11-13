package io.wid.dearby.domain.organization

import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.region.Regions

// 조직의 종류 · 학교 세부 · 홈페이지 도메인 · 주소 · 좌표(#176). 공개 데이터 가져오기와 운영자가 채우고, 모두 비어 있어도 된다
// (기존 조직과 사용자가 더한 미확인 조직은 종류를 모른다). 학교 세부는 종류가 학교일 때만 둔다.
// 장소(place) 도메인은 설계에만 있고 표가 없어 주소 · 좌표를 조직에 둔다(docs/api/organization.md "저장")
data class OrganizationAttributes(
    val kind: OrganizationKind? = null,
    val school: SchoolDetails? = null,
    val homepageDomain: String? = null,
    val address: Address? = null,
    val coordinates: Coordinates? = null,
) {
    init {
        if (school != null && kind != OrganizationKind.SCHOOL) {
            throw InvalidInputException("학교 세부는 종류가 학교인 조직에만 둡니다: school")
        }
        requireValid(
            homepageDomain == null ||
                (homepageDomain.length <= DOMAIN_MAX_LENGTH && STORED_DOMAIN.matches(homepageDomain)),
            "homepageDomain",
        )
    }

    companion object {
        val NONE = OrganizationAttributes()

        const val DOMAIN_MAX_LENGTH = 253

        // 소문자 호스트 이름(점으로 나눈 두 조각 이상, 끝 조각은 글자로 시작). 스킴 · 경로 · 포트는 받지 않는다
        private val STORED_DOMAIN = Regex("^([a-z0-9]([a-z0-9-]*[a-z0-9])?\\.)+[a-z][a-z0-9-]*[a-z0-9]$")

        // 받은 도메인을 저장 모양으로: 앞뒤 공백 · 끝의 점을 지우고 소문자로 맞춘다. 비면 null
        fun normalizeDomain(domain: String?): String? =
            domain?.trim()?.trimEnd('.')?.lowercase()?.takeIf { it.isNotEmpty() }
    }
}

// SCHOOL은 학교, COMPANY는 회사, GOVERNMENT는 정부기관(공공기관 포함), CLUB은 연합동아리
enum class OrganizationKind { SCHOOL, COMPANY, GOVERNMENT, CLUB }

// 학교 세부 종류. 대학교는 일반 · 산업 · 교육 · 기술 · 방송통신 대학을 묶는다. 전문대학은 "2년제"가 아니다(수업 연한은 학과 속성)
enum class SchoolKind {
    ELEMENTARY,
    MIDDLE,
    HIGH,
    SPECIAL,
    UNIVERSITY,
    JUNIOR_COLLEGE,
    CYBER_UNIVERSITY,
    GRADUATE_SCHOOL,
    SCIENCE_TECH_INSTITUTE,
    MILITARY_POLICE_ACADEMY,
    OTHER,
}

// 학교 갈래(목록 조건 schoolCategory, #210): 세부 종류를 대학교 · 고 · 중 · 초 · 기타로 묶는다. 대학교 갈래는 SchoolKind.UNIVERSITY보다 넓어
// 이름을 HIGHER_EDUCATION으로 나눴다. 학교 안의 단위(단과대학 · 대학원 · 학과)는 세부 종류가 없고 대학에만 있어 대학교 갈래로,
// 세부 종류를 모르는 학교 본체는 기타로 센다(저장소가 조건을 만든다)
enum class SchoolCategory(val kinds: Set<SchoolKind>) {
    HIGHER_EDUCATION(
        setOf(
            SchoolKind.UNIVERSITY,
            SchoolKind.JUNIOR_COLLEGE,
            SchoolKind.CYBER_UNIVERSITY,
            SchoolKind.GRADUATE_SCHOOL,
            SchoolKind.SCIENCE_TECH_INSTITUTE,
            SchoolKind.MILITARY_POLICE_ACADEMY,
        ),
    ),
    HIGH(setOf(SchoolKind.HIGH)),
    MIDDLE(setOf(SchoolKind.MIDDLE)),
    ELEMENTARY(setOf(SchoolKind.ELEMENTARY)),
    OTHER(setOf(SchoolKind.SPECIAL, SchoolKind.OTHER)),
    ;

    companion object {
        // 학교 조직의 갈래(조직에서 쓸 직급의 종류 기본값이 쓴다, docs/api/rank-category.md "조직에서 쓸 직급").
        // 저장소의 목록 조건(JooqOrganizationRepository.schoolCategoryOf, 학교 안의 단위는 본체가 아닌 단위 모두)과 같은 규칙이라 둘을 함께 고친다
        fun of(school: SchoolDetails?): SchoolCategory = when {
            school?.kind != null -> entries.first { school.kind in it.kinds }
            school?.unit != null && school.unit != SchoolUnit.INSTITUTION -> HIGHER_EDUCATION
            else -> OTHER
        }
    }
}

// 학교 안의 단위: 학교 본체, 단과대학, 대학원, 학과 · 학부. 본체가 아닌 단위는 학교(또는 단과대학 · 대학원)의 하위 조직이다
enum class SchoolUnit { INSTITUTION, COLLEGE, GRADUATE_SCHOOL, DEPARTMENT }

// 설립 구분: 국립 · 공립 · 사립
enum class Establishment { NATIONAL, PUBLIC, PRIVATE }

// 학교 세부. 칸마다 모를 수 있지만 모두 비울 수는 없다(SchoolDetails.of가 null로 접는다). hasMedicalSchool은 의학 계열(대학알리미 대계열 "의약")이
// 있는지의 꼬리표다. unit은 학교 안의 단위이고(null이면 모름, 기존 학교는 본체로 본다) 세부 종류 · 설립 구분 · 의학 계열은 학교 본체에만 둔다
data class SchoolDetails(
    val kind: SchoolKind? = null,
    val establishment: Establishment? = null,
    val hasMedicalSchool: Boolean? = null,
    val unit: SchoolUnit? = null,
) {
    init {
        requireValid(listOf(kind, establishment, hasMedicalSchool, unit).any { it != null }, "school")
        val institution = unit == null || unit == SchoolUnit.INSTITUTION
        requireValid(institution || (kind == null && establishment == null && hasMedicalSchool == null), "school")
    }

    companion object {
        // 세 칸이 모두 비면 학교 세부 없음(null). 저장소가 읽을 때와 같은 모양이 되게 한다
        fun of(
            kind: SchoolKind?,
            establishment: Establishment?,
            hasMedicalSchool: Boolean?,
            unit: SchoolUnit? = null,
        ): SchoolDetails? = if (listOf(kind, establishment, hasMedicalSchool, unit).all { it == null }) {
            null
        } else {
            SchoolDetails(kind, establishment, hasMedicalSchool, unit)
        }
    }
}

// 주소: 도로명 · 지번 가운데 하나 이상. 앞뒤 공백을 지우고 비운 칸은 null이다
data class Address(val road: String?, val lot: String?) {
    init {
        requireValid(road != null || lot != null, "address")
        listOf(road, lot).forEach {
            requireValid(it == null || (it.isNotEmpty() && it == it.trim() && it.length <= MAX_LENGTH), "address")
        }
    }

    // 응답의 지역(#212): 도로명에서 읽고, 못 읽으면 지번에서 읽는다(Regions)
    val region: String? get() = Regions.of(road, lot)?.label

    companion object {
        const val MAX_LENGTH = 200

        // 받은 주소를 저장 모양으로. 둘 다 비면 주소 없음(null)
        fun of(road: String?, lot: String?): Address? {
            val trimmedRoad = road?.trim()?.takeIf { it.isNotEmpty() }
            val trimmedLot = lot?.trim()?.takeIf { it.isNotEmpty() }
            return if (trimmedRoad == null && trimmedLot == null) null else Address(trimmedRoad, trimmedLot)
        }
    }
}

// WGS84 위도 · 경도
data class Coordinates(val latitude: Double, val longitude: Double) {
    init {
        requireValid(latitude in LATITUDES && longitude in LONGITUDES, "coordinates")
    }

    private companion object {
        val LATITUDES = -90.0..90.0
        val LONGITUDES = -180.0..180.0
    }
}

private fun requireValid(valid: Boolean, field: String) {
    if (!valid) throw InvalidInputException("요청 값이 올바르지 않습니다: $field")
}
