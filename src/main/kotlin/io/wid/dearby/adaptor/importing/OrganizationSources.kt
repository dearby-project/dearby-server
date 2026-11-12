package io.wid.dearby.adaptor.importing

import io.wid.dearby.application.organization.importing.ImportedOrganization
import io.wid.dearby.domain.organization.Establishment
import io.wid.dearby.domain.organization.OrganizationDesignation
import io.wid.dearby.domain.organization.OrganizationDesignationKind
import io.wid.dearby.domain.organization.OrganizationIdentifier
import io.wid.dearby.domain.organization.OrganizationIdentifierSource
import io.wid.dearby.domain.organization.OrganizationKind
import io.wid.dearby.domain.organization.SchoolKind
import io.wid.dearby.domain.organization.SchoolUnit
import org.slf4j.LoggerFactory

// 출처 행 → ImportedOrganization(#176, docs/api/organization.md "가져오기"). 바깥 호출은 하지 않는다(읽기는 RecordFiles ·
// OpenApiClients). 형식이 틀린 번호 · 이름 같은 행은 식별 번호를 만들 때 InvalidInputException이 나므로 건너뛰고 센다
object OrganizationSources {

    private val log = LoggerFactory.getLogger(javaClass)

    // 대학: 교육부 좌표 파일 한 행이 학교 하나. 학교상태가 폐교 · 폐지면 넣지 않는다. 같은 학교코드가 다시 나오면 첫 행만 쓴다(본체 찾기도).
    // 학교구분이 "대학원"인 행(대학교의 일반 · 전문 · 특수대학원)은 그 대학교 본체의 하위 단위(대학원)로 둔다(#210). 이름 "<본체 이름> <대학원 이름>"의
    // 앞을 같은 파일의 본체(UniversityBodies)에서 찾아 상위로 잇고 이름은 대학원 이름만 쓴다(목록이 ancestorNames로 "부산대학교 › 간호과학대학원"을
    // 그린다). 본체를 못 찾은 대학원 행은 본체로 두고 세부 종류는 대학원대학과 같은 GRADUATE_SCHOOL이다(수를 로그에 남긴다).
    // departments(대학알리미 학과정보)가 있으면 본체의 학과 가운데 대계열 "의약"이 있는지로 의학 계열 꼬리표를 단다
    fun universities(
        rows: List<Map<String, String>>,
        departments: List<Map<String, String>>?,
    ): List<ImportedOrganization> {
        val c = ImportColumns.University
        requireColumns("universities", rows, c.CODE, c.NAME, c.TYPE, c.BRANCH)
        val medical = departments?.let(::medicalSchools)
        val open = rows.filter {
            it.first(c.CODE) != null && it.first(c.NAME) != null && it.first(c.STATUS)?.contains("폐") != true
        }
        val live = open.distinctBy { it.first(c.CODE) }
        val bodies = UniversityBodies(live.filter { it.first(c.TYPE) != c.GRADUATE_SCHOOL })
        var graduateUnits = 0
        var graduateBodies = 0
        val result = live.mapNotNull { row ->
            val code = row.first(c.CODE)!!
            val name = row.first(c.NAME)!!
            val graduate = row.first(c.TYPE) == c.GRADUATE_SCHOOL
            val body = if (graduate) bodies.find(name, row.first(c.BRANCH)) else null
            guarded(code) {
                val organization = ImportedOrganization(
                    identifiers = listOf(OrganizationIdentifier.of(OrganizationIdentifierSource.MOE_SCHOOL_CODE, code)),
                    name = name,
                    kind = OrganizationKind.SCHOOL,
                    homepageDomain = homepageDomainOf(row.first(c.HOMEPAGE)),
                    roadAddress = row.first(c.ROAD_ADDRESS),
                    lotAddress = row.first(c.LOT_ADDRESS),
                    coordinates = coordinatesOf(row.first(c.LATITUDE), row.first(c.LONGITUDE)),
                )
                when {
                    body != null -> organization.copy(
                        name = body.unitName,
                        schoolUnit = SchoolUnit.GRADUATE_SCHOOL,
                        parent = OrganizationIdentifier.of(OrganizationIdentifierSource.MOE_SCHOOL_CODE, body.code),
                    ).also { graduateUnits++ }

                    else -> organization.copy(
                        schoolUnit = SchoolUnit.INSTITUTION,
                        schoolKind = if (graduate) {
                            SchoolKind.GRADUATE_SCHOOL.also { graduateBodies++ }
                        } else {
                            universityKind(name, row.first(c.TYPE), row.first(c.SYSTEM))
                        },
                        establishment = establishmentOf(row.first(c.ESTABLISHMENT)),
                        hasMedicalSchool = medical?.of(code, name),
                    )
                }
            }
        }
        val repeated = open.size - live.size
        if (repeated > 0) log.info("Import universities: skipped {} rows with a repeated school code", repeated)
        log.info(
            "Import universities: {} graduate schools matched a university, {} without one (kept as schools)",
            graduateUnits,
            graduateBodies,
        )
        return result
    }

    // 대학원 행의 상위 본체 찾기: 대학원 이름이 "<본체 이름> "으로 시작하는 가장 긴 본체 이름을 고른다. 본체 이름 끝의 캠퍼스 괄호를 뗀 이름도
    // 본다("가야대학교 행정대학원(김해)"의 본체는 "가야대학교(김해)"). 그 이름의 본체가 여럿(본교 · 제2캠퍼스)이면 본분교가 같은 것을 고르고,
    // 못 고르면 못 찾은 것이다. 대학원 이름은 본체 이름을 뗀 나머지다
    private class UniversityBodies(rows: List<Map<String, String>>) {
        private val c = ImportColumns.University
        private val byName = rows.flatMap { row ->
            val name = row.first(c.NAME)!!
            setOf(name, name.replace(TRAILING_PAREN, "")).map { it to row }
        }.groupBy({ it.first }, { it.second })

        class Found(val code: String, val unitName: String)

        fun find(name: String, branch: String?): Found? {
            val bodyName = byName.keys.filter { name.startsWith("$it ") }.maxByOrNull { it.length } ?: return null
            val candidates = byName.getValue(bodyName)
            val body =
                candidates.singleOrNull() ?: candidates.singleOrNull { it.first(c.BRANCH) == branch } ?: return null
            return Found(body.first(c.CODE)!!, name.removePrefix(bodyName).trim())
        }

        private companion object {
            val TRAILING_PAREN = Regex("\\([^)]*\\)$")
        }
    }

    // 학과 파일에 나오는 학교(학교코드, 없으면 이름)와 그 가운데 대계열 "의약" 학과가 있는 학교. 파일에 없는 학교는 모름(null)
    private class MedicalSchools(val listed: Set<String>, val medical: Set<String>) {
        fun of(code: String, name: String): Boolean? = when {
            code in medical || name in medical -> true
            code in listed || name in listed -> false
            else -> null
        }
    }

    private fun medicalSchools(rows: List<Map<String, String>>): MedicalSchools {
        val c = ImportColumns.Department
        requireColumns("departments-file", rows, c.SCHOOL_CODE, c.FIELD)
        fun keys(rows: List<Map<String, String>>) =
            rows.flatMap { listOfNotNull(it.first(c.SCHOOL_CODE), it.first(c.SCHOOL_NAME)) }.toSet()
        return MedicalSchools(keys(rows), keys(rows.filter { it.first(c.FIELD)?.contains("의약") == true }))
    }

    // 초중고: NEIS 학교기본정보 + 위치표준 좌표. 위치표준의 학교ID(B000008365 꼴)는 NEIS 표준학교코드(7자리)와 다른 체계라(2026-11-12 실제 파일로 확인)
    // 먼저 ID로, 안 맞으면 학교명 + 도로명 주소(띄어쓰기 · 문장부호 무시)로, 그래도 안 맞으면 학교명이 위치 파일과 NEIS 양쪽에 하나뿐일 때만 잇는다
    // (NEIS에 같은 이름의 학교가 여러 곳이면 먼저 나온 학교가 다른 지역 학교의 좌표를 가져간다). 맞은 수를 로그에 남긴다
    fun schools(rows: List<Map<String, String>>, locations: List<Map<String, String>>?): List<ImportedOrganization> {
        val c = ImportColumns.Neis
        val l = ImportColumns.SchoolLocation
        requireColumns("schools", rows, c.CODE, c.NAME)
        locations?.let { requireColumns("locations-file", it, l.ID, l.LATITUDE, l.LONGITUDE) }
        val located = SchoolLocations(locations.orEmpty())
        val nameCounts = rows.groupingBy { row -> row.first(c.NAME)?.let(::compactName) }.eachCount()
        var matched = 0
        val result = rows.mapNotNull { row ->
            val code = row.first(c.CODE) ?: return@mapNotNull null
            val name = row.first(c.NAME) ?: return@mapNotNull null
            val uniqueName = nameCounts[compactName(name)] == 1
            val location = located.find(code, name, row.first(c.ROAD_ADDRESS), uniqueName)?.also { matched++ }
            guarded(code) {
                ImportedOrganization(
                    identifiers = listOfNotNull(
                        OrganizationIdentifier.of(OrganizationIdentifierSource.NEIS_SCHOOL_CODE, code),
                        location?.first(l.ID)?.let {
                            OrganizationIdentifier.of(OrganizationIdentifierSource.SCHOOL_LOCATION_ID, it)
                        },
                    ),
                    name = name,
                    kind = OrganizationKind.SCHOOL,
                    schoolUnit = SchoolUnit.INSTITUTION,
                    schoolKind = neisSchoolKind(row.first(c.KIND), name),
                    establishment = establishmentOf(row.first(c.ESTABLISHMENT)),
                    homepageDomain = homepageDomainOf(row.first(c.HOMEPAGE)),
                    roadAddress = listOfNotNull(row.first(c.ROAD_ADDRESS), row.first(c.ROAD_ADDRESS_DETAIL))
                        .joinToString(" ")
                        .takeIf { it.isNotBlank() },
                    lotAddress = location?.first(l.LOT_ADDRESS),
                    coordinates = location?.let { coordinatesOf(it.first(l.LATITUDE), it.first(l.LONGITUDE)) },
                )
            }
        }
        log.info("Import schools: {} of {} rows matched a location row", matched, rows.size)
        return result
    }

    // 회사: OpenDART 기업개황 한 건. 상장 시장(corp_cls Y · K · N)만 받고 그해 상장 표시를 단다. 그 밖(E 기타법인)과 펀드 · 특수목적회사
    // (리츠 · 스팩 등, FundOrganizations)는 null.
    // 이름은 종목명(stock_name, 예 삼성전자)을 먼저 쓴다. 정식 이름(corp_name)은 "삼성전자(주)"처럼 회사 형태가 붙는다
    fun company(json: Map<String, String>, year: Int): ImportedOrganization? {
        val c = ImportColumns.DartCompany
        val market = when (json[c.CLASS]) {
            "Y" -> OrganizationDesignationKind.LISTED_KOSPI
            "K" -> OrganizationDesignationKind.LISTED_KOSDAQ
            "N" -> OrganizationDesignationKind.LISTED_KONEX
            else -> return null
        }
        val code = json[c.CORP_CODE]?.takeIf(String::isNotBlank) ?: return null
        if (listOfNotNull(json[c.STOCK_NAME], json[c.NAME]).any { it.isNotBlank() && isFund(it) }) return null
        return guarded(code) {
            ImportedOrganization(
                identifiers = listOfNotNull(
                    OrganizationIdentifier.of(OrganizationIdentifierSource.DART_CORP_CODE, code),
                    numberOrNull(OrganizationIdentifierSource.CORPORATE_REGISTRATION_NUMBER, json[c.CORPORATE_NUMBER]),
                    numberOrNull(OrganizationIdentifierSource.BUSINESS_REGISTRATION_NUMBER, json[c.BUSINESS_NUMBER]),
                ),
                name = companyName(json[c.STOCK_NAME]?.takeIf(String::isNotBlank) ?: json[c.NAME].orEmpty()),
                kind = OrganizationKind.COMPANY,
                homepageDomain = homepageDomainOf(json[c.HOMEPAGE]),
                roadAddress = json[c.ADDRESS]?.takeIf(String::isNotBlank),
                designations = listOf(OrganizationDesignation(market, year, DART_URL)),
            )
        }
    }

    // 대기업집단: 집단마다 조직 하나(공정위 집단 코드)와 그해 지정 표시, 소속회사마다 법인등록번호로 회사를 찾아(없으면 만든다)
    // 집단 아래로 잇고 그해 소속 표시를 단다. 회사 가져오기를 먼저 돌려야 상장사가 DART 이름 · 주소로 남는다.
    // 펀드 · 특수목적회사(FundOrganizations)인 소속회사는 넣지 않고 센다
    fun businessGroups(
        groups: List<Map<String, String>>,
        affiliates: List<Map<String, String>>,
        year: Int,
    ): List<ImportedOrganization> {
        val g = ImportColumns.BusinessGroup
        val a = ImportColumns.Affiliate
        requireColumns("business-groups", groups, g.CODE, g.NAME, g.TYPE)
        requireColumns("affiliates-file", affiliates, a.GROUP_CODE, a.NAME, a.CORPORATE_NUMBER)
        val groupRows = groups.mapNotNull { row ->
            val code = row.first(g.CODE) ?: return@mapNotNull null
            val name = row.first(g.NAME) ?: return@mapNotNull null
            val type = row.first(g.TYPE).orEmpty()
            val designation = if ("상호출자" in type) {
                OrganizationDesignationKind.CROSS_SHAREHOLDING_RESTRICTED_GROUP
            } else {
                OrganizationDesignationKind.DISCLOSURE_GROUP
            }
            guarded(code) {
                ImportedOrganization(
                    identifiers = listOf(
                        OrganizationIdentifier.of(OrganizationIdentifierSource.FTC_BUSINESS_GROUP_CODE, code),
                    ),
                    name = name,
                    kind = OrganizationKind.COMPANY,
                    designations = listOf(OrganizationDesignation(designation, year, FTC_GROUP_URL)),
                )
            }
        }
        var funds = 0
        val affiliateRows = affiliates.mapNotNull { row ->
            val groupCode = row.first(a.GROUP_CODE) ?: return@mapNotNull null
            val name = row.first(a.NAME)?.let(::companyName) ?: return@mapNotNull null
            if (FundOrganizations.matches(name)) {
                funds++
                return@mapNotNull null
            }
            val number = row.first(a.CORPORATE_NUMBER) ?: return@mapNotNull null
            guarded(number) {
                ImportedOrganization(
                    identifiers = listOf(
                        OrganizationIdentifier.of(OrganizationIdentifierSource.CORPORATE_REGISTRATION_NUMBER, number),
                    ),
                    name = name,
                    kind = OrganizationKind.COMPANY,
                    parent = OrganizationIdentifier.of(OrganizationIdentifierSource.FTC_BUSINESS_GROUP_CODE, groupCode),
                    createOnly = true,
                    designations = listOf(
                        OrganizationDesignation(
                            OrganizationDesignationKind.BUSINESS_GROUP_AFFILIATE,
                            year,
                            FTC_AFFILIATE_URL,
                        ),
                    ),
                )
            }
        }
        if (funds > 0) log.info("Import business-groups: skipped {} fund or special purpose affiliates", funds)
        return groupRows + affiliateRows
    }

    // 정부기관: 행정표준코드에서 차수 maxDepth까지(과 · 팀까지 들어 있을 수 있어 차수로 거른다). 폐지된 기관(폐지구분 1)과 학교는 뺀다.
    // 학교는 기관 대분류(typebig_nm)로 가르고, 대분류가 정부기관인 학교(국립국악고 · 도립대 등)는 정식 학교 이름 끝말로 한 번 더 거른다
    // (소방학교 · 경찰학교 같은 교육훈련기관은 NEIS · 대학 출처에 없어 남긴다). 이름의 깨진 글자 "?"는 지운다.
    // 바로 위 기관(상위기관코드)으로 잇는다. 위 기관이 걸러졌으면(폐지 포함) 그 아래 기관도 넣지 않는다 (위 기관 없이 떠 있게 되므로).
    // 직위 행 · 끝난 기구 · 학교 출처와 겹치는 기관도 뺀다. 직위 아래 단위는 직위의 상위로 올려 잇고, 차수는 직위를 건너뛰고 센다
    // (AgencyExclusions, #216). 시도교육청은 시도 아래로 잇는다(underProvinces). schoolCodes · schoolNames는 DB에 이미 들어간 학교다
    fun agencies(
        rows: List<Map<String, String>>,
        maxDepth: Int,
        schoolCodes: Set<String>,
        schoolNames: Set<String>,
    ): List<ImportedOrganization> = agencyRows(rows, maxDepth, schoolCodes, schoolNames).kept.mapNotNull { row ->
        guarded(row.code) {
            ImportedOrganization(
                identifiers = listOf(OrganizationIdentifier.of(OrganizationIdentifierSource.AGENCY_CODE, row.code)),
                name = row.name,
                kind = OrganizationKind.GOVERNMENT,
                parent = row.parentCode?.let {
                    OrganizationIdentifier.of(OrganizationIdentifierSource.AGENCY_CODE, it)
                },
            )
        }
    }

    // 정부기관 행을 넣을 것과 이번 규칙으로 뺄 것으로 가른다. 정리 모드도 이것으로 지울 기관을 고른다
    fun agencyRows(
        rows: List<Map<String, String>>,
        maxDepth: Int,
        schoolCodes: Set<String>,
        schoolNames: Set<String>,
    ): AgencyRows {
        val c = ImportColumns.Agency
        // 차수 · 폐지구분을 못 찾으면 과 · 팀 · 폐지 기관까지, 분류를 못 찾으면 직위까지 공개 조직으로 들어가므로 꼭 있어야 한다
        requireColumns("agencies", rows, c.CODE, c.NAME, c.DEPTH, c.STATUS, c.TYPE, c.MIDDLE_TYPE, c.SMALL_TYPE)
        val candidates = rows.mapNotNull { row ->
            // 7자리 숫자가 아닌 기관코드(P147000 꼴 산하 법인 · B 코드 과학기술원)는 식별 번호가 될 수 없어 넣지 않는다
            val code = row.first(c.CODE)?.takeIf(OrganizationIdentifierSource.AGENCY_CODE.format::matches)
                ?: return@mapNotNull null
            val name = row.first(c.NAME)?.replace("?", "")?.trim()?.takeIf(String::isNotEmpty) ?: return@mapNotNull null
            val depth = row.first(c.DEPTH)?.toIntOrNull() ?: return@mapNotNull null
            val closed = row.first(c.STATUS) == c.CLOSED
            val school = row.first(c.TYPE) in c.SCHOOL_TYPES || FORMAL_SCHOOL_NAME.containsMatchIn(name)
            if (closed || school) return@mapNotNull null
            val parentCode = row.first(c.PARENT_CODE)?.takeIf { it != code && it != c.NO_PARENT }
            AgencyRow(code, name, row.first(c.FULL_NAME) ?: name, depth, parentCode, row)
        }
        // 차수는 직위를 건너뛴 상위 연결로 세므로 split이 거른다(직위 아래 단위는 원본 차수가 하나 더 깊다)
        // 학교를 먼저 가져오지 않았으면 겹침을 거르지 못하므로 견준 학교 수를 남긴다
        log.info(
            "Agencies: {} source rows, compared with {} NEIS school codes and {} school names",
            rows.size,
            schoolCodes.size,
            schoolNames.size,
        )
        val split = AgencyExclusions.split(rows, candidates, maxDepth, schoolCodes, schoolNames)
        log.info("Agencies: left out {}", split.excluded.groupingBy { it.second }.eachCount())
        return AgencyRows(underProvinces(split.kept), split.excluded)
    }

    // 시도교육청(중분류 "시,도교육청"인 최상위 기관)은 이름에서 "교육청"을 뗀 시도(중분류 광역자치단체인 최상위 기관) 아래로 잇는다
    // (2026-11-12 사용자 결정, 충청북도교육청 → 충청북도). 교육청 아래 기관은 그대로 교육청 아래에 두고 차수도 원본대로 센다(교육청이 차수 1).
    // 2026-11-12 원본의 16곳은 모두 이름으로 짝이 맞아 표를 두지 않았다. 짝이 없는 교육청은 최상위에 두고 로그에 남긴다
    private fun underProvinces(kept: List<AgencyRow>): List<AgencyRow> {
        val c = ImportColumns.Agency
        // 같은 이름의 최상위 광역자치단체가 둘이면(코드가 바뀌고 옛 행이 남은 경우) 짝짓지 않는다
        val provinces = kept.filter { it.parentCode == null && it.source.first(c.MIDDLE_TYPE) == c.PROVINCE }
            .groupBy({ it.name }, { it.code })
            .filterValues { it.size == 1 }
            .mapValues { it.value.single() }
        val unmatched = mutableListOf<String>()
        return kept.map { row ->
            if (row.parentCode != null || row.source.first(c.MIDDLE_TYPE) != c.EDUCATION_OFFICE) return@map row
            val province = provinces[row.name.removeSuffix(EDUCATION_OFFICE_SUFFIX)]
            if (province == null) unmatched += row.name
            row.copy(parentCode = province)
        }.also { if (unmatched.isNotEmpty()) log.warn("Agencies: education offices left top-level: {}", unmatched) }
    }

    // 학과(대교협 대학별 학과정보 API, 학교마다 받은 응답). 응답에 학교코드가 없어 학교명으로 대학 파일(universities 출처와 같은 파일)의
    // 살아 있는 행을 찾아 그 학교코드 아래 둔다(UniversityNames). 대학원도 대학 파일에 행이 따로 있어("연세대학교 교육대학원")
    // 그 조직 아래 둔다. 대학원 조직은 만들지 않는다. 학교를 못 찾은 행(폐교한 대학원 등)은 넣지 않고 이름과 수를 로그에 남긴다.
    // 학과 하나는 (학교, 학과명)이다: 주간 · 야간 · 학위가 다른 행을 묶고, 같은 이름이 여러 단과대학에 있으면(1학년 단과대학이 모집단위를 함께
    // 싣는다) 입학정원 + 졸업자가 가장 많은 행의 단과대학 아래 둔다. 단과대학을 옮겨도 같은 조직이고 상위만 바뀐다.
    // 폐과와 자리표시 이름(기타(소속학과없음) 등)은 넣지 않는다. 학과 · 단과대학은 상위 조직이 있을 때만 만든다(parentRequired)
    fun departmentsApi(
        rows: List<Map<String, String>>,
        universities: List<Map<String, String>>,
    ): List<ImportedOrganization> {
        val c = ImportColumns.KcueDepartment
        requireColumns("departments-api", rows, c.SCHOOL_NAME, c.NAME, c.STATUS)
        requireColumns("universities-file", universities, ImportColumns.University.CODE, ImportColumns.University.NAME)
        val colleges = linkedMapOf<OrganizationIdentifier, ImportedOrganization>()
        val departments = departmentRows(rows, UniversityNames(universities)).mapNotNull { (key, row) ->
            val (schoolCode, compact) = key
            val name = row.first(c.NAME)!!
            guarded(schoolCode) {
                val college = collegeName(row)?.let { college(schoolCode, it, colleges) }
                department(unitIdentifier(schoolCode, "d", compact), name, college ?: schoolIdentifier(schoolCode))
            }
        }
        // 단과대학과 이름이 같은 학과(전공을 품은 학부, 예 글로벌엘리트학부)는 그 단과대학 조직이 맡는다. 같은 이름이 학교 아래 둘 생기지 않게 뺀다
        val collegeNames = colleges.values.map { it.parent to compactName(it.name) }.toSet()
        val kept = departments.filter { (it.parent to compactName(it.name)) !in collegeNames }
        log.info("Import departments-api: {} colleges, {} departments", colleges.size, kept.size)
        return colleges.values + kept
    }

    // 행의 단과대학명. "단과대구분없음"이거나 학과명과 같으면 없음(학교 바로 아래)
    private fun collegeName(row: Map<String, String>): String? {
        val c = ImportColumns.KcueDepartment
        return row.first(c.COLLEGE)?.takeIf { it != c.NO_COLLEGE && it != row.first(c.NAME) }
    }

    // (학교코드, 띄어쓰기 · 문장부호를 뺀 학과명) → 그 학과를 대표하는 행: 입학정원 + 졸업자가 가장 많은 행, 같으면 단과대학명(없음이 먼저),
    // 그다음 학과명이 앞서는 행. 응답의 행 순서가 바뀌어도 같은 행을 고르게 한다(순서로 고르면 다시 받을 때 상위 · 이름이 오간다)
    private fun departmentRows(
        rows: List<Map<String, String>>,
        schools: UniversityNames,
    ): Map<Pair<String, String>, Map<String, String>> {
        val c = ImportColumns.KcueDepartment
        val unmatched = sortedMapOf<String, Int>()
        val placeholders = c.PLACEHOLDER_NAMES.map(::compactName).toSet()
        val order = compareByDescending<Map<String, String>> { row ->
            listOf(c.ADMISSION_QUOTA, c.GRADUATES).sumOf { row.first(it)?.toIntOrNull() ?: 0 }
        }.thenBy { collegeName(it).orEmpty() }.thenBy { it.first(c.NAME).orEmpty() }
        val chosen = linkedMapOf<Pair<String, String>, Map<String, String>>()
        rows.forEach { row ->
            val schoolName = row.first(c.SCHOOL_NAME) ?: return@forEach
            val name = row.first(c.NAME) ?: return@forEach
            if (row.first(c.STATUS) == c.CLOSED || compactName(name) in placeholders) return@forEach
            val schoolCode = schools.find(schoolName, row.first(c.DISTRICT), row.first(c.REGION))
            if (schoolCode == null) {
                unmatched.merge(schoolName, 1, Int::plus)
                return@forEach
            }
            val key = schoolCode to compactName(name)
            if (chosen[key].let { it == null || order.compare(row, it) < 0 }) chosen[key] = row
        }
        log.info(
            "Import departments-api: {} rows not located to a campus (main or smallest code), skipped {} rows of unknown schools {}",
            schools.fallbacks,
            unmatched.values.sum(),
            unmatched,
        )
        return chosen
    }

    // 단과대학의 식별 번호(학교코드 · 이름으로 만든다). 처음 나오면 colleges에 더한다. 단과대학 · 학과는 상위 조직이 없으면 만들지 않는다.
    // 대학원 단위는 universities 출처가 대학원 행의 학교코드로 만들므로 여기서 만들지 않는다(#210)
    private fun college(
        schoolCode: String,
        name: String,
        colleges: MutableMap<OrganizationIdentifier, ImportedOrganization>,
    ): OrganizationIdentifier = unitIdentifier(schoolCode, "c", name).also { id ->
        colleges.getOrPut(id) {
            ImportedOrganization(
                identifiers = listOf(id),
                name = name,
                kind = OrganizationKind.SCHOOL,
                schoolUnit = SchoolUnit.COLLEGE,
                parent = schoolIdentifier(schoolCode),
                parentRequired = true,
            )
        }
    }

    private fun department(id: OrganizationIdentifier, name: String, parent: OrganizationIdentifier) =
        ImportedOrganization(
            identifiers = listOf(id),
            name = name,
            kind = OrganizationKind.SCHOOL,
            schoolUnit = SchoolUnit.DEPARTMENT,
            parent = parent,
            parentRequired = true,
        )

    private fun schoolIdentifier(schoolCode: String) =
        OrganizationIdentifier.of(OrganizationIdentifierSource.MOE_SCHOOL_CODE, schoolCode)

    // 대학 파일의 살아 있는(폐교 아닌) 행을 학교명(띄어쓰기 · 문장부호 무시)으로 찾는다. 같은 이름의 행이 여럿(캠퍼스: 강원대학교 춘천 · 삼척)이면
    // 학과 소재 시군구, 그다음 시도가 주소에 있는 행 하나를 고른다. 주소는 낱말과 이웃한 두 낱말을 붙인 것으로 견준다("천안시동남구"처럼 붙어
    // 와도 맞고 "서구"가 "강서구"에 맞지 않게). 못 고르면 본교, 본교가 없으면 학교코드가 가장 작은 행(fallbacks로 센다)
    private class UniversityNames(rows: List<Map<String, String>>) {
        private val u = ImportColumns.University
        private val byName = rows.filter { it.first(u.STATUS)?.contains("폐") != true && it.first(u.CODE) != null }
            .groupBy { row -> row.first(u.NAME)?.let(::compactName) }
        var fallbacks = 0
            private set

        fun find(name: String, district: String?, region: String?): String? {
            val candidates = byName[compactName(name)] ?: return null
            val chosen = candidates.singleOrNull()
                ?: located(candidates, district)
                ?: located(candidates, region)
                ?: (candidates.firstOrNull { it.first(u.BRANCH) == "본교" } ?: candidates.minBy { it.first(u.CODE)!! })
                    .also { fallbacks++ }
            return chosen.first(u.CODE)
        }

        private fun located(candidates: List<Map<String, String>>, place: String?): Map<String, String>? {
            val key = place?.let(::compactName)?.takeIf(String::isNotEmpty) ?: return null
            return candidates.singleOrNull { key in addressKeys(it) }
        }

        private fun addressKeys(row: Map<String, String>) =
            listOfNotNull(row.first(u.ROAD_ADDRESS), row.first(u.LOT_ADDRESS)).flatMap { address ->
                val words = address.split(' ').map(::compactName).filter(String::isNotEmpty)
                words + words.zipWithNext { a, b -> a + b }
            }.toSet()
    }

    // 학교 안 단위의 식별 번호: 학교코드:종류:이름의 SHA-256 앞 16자(이름은 한글이라 값 길이 · 형식을 맞추려고 줄인다)
    private fun unitIdentifier(schoolCode: String, type: String, key: String): OrganizationIdentifier {
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest(key.toByteArray())
        val hash = java.util.HexFormat.of().formatHex(digest).take(UNIT_HASH_LENGTH)
        return OrganizationIdentifier.of(OrganizationIdentifierSource.MOE_SCHOOL_UNIT, "$schoolCode:$type:$hash")
    }

    // 꼭 있어야 하는 열(후보 가운데 하나)이 없거나 행이 없으면 멈춘다. 짐작한 열 이름이 틀려 모든 행을 건너뛰고 0건 성공으로 끝나지 않게
    // 위치표준 행 찾기: 학교ID → 학교명 + 도로명 주소 → 위치 파일과 NEIS 양쪽에 하나뿐인 학교명 순(위 schools 주석)
    private class SchoolLocations(rows: List<Map<String, String>>) {
        private val l = ImportColumns.SchoolLocation
        private val byId = rows.mapNotNull { row -> row.first(l.ID)?.let { it to row } }.toMap()
        private val byNameAndAddress = rows.mapNotNull { row ->
            val name = row.first(l.NAME) ?: return@mapNotNull null
            val address = row.first(l.ROAD_ADDRESS) ?: return@mapNotNull null
            (compact(name) to compact(address)) to row
        }.toMap()
        private val byUniqueName = rows.groupBy { row -> row.first(l.NAME)?.let(::compact) }
            .filterKeys { it != null }
            .filterValues { it.size == 1 }
            .mapValues { it.value.single() }

        fun find(code: String, name: String, roadAddress: String?, uniqueInSource: Boolean): Map<String, String>? =
            byId[code]
                ?: roadAddress?.let { byNameAndAddress[compact(name) to compact(it)] }
                ?: byUniqueName[compact(name)].takeIf { uniqueInSource }

        private fun compact(value: String) = compactName(value)
    }

    // 이름 · 주소를 견줄 때 띄어쓰기와 문장부호를 지운다
    private fun compactName(value: String) = value.filter(Char::isLetterOrDigit)

    private fun requireColumns(source: String, rows: List<Map<String, String>>, vararg columns: List<String>) {
        check(rows.isNotEmpty()) { "$source: no rows" }
        val present = rows.flatMap { it.keys }.toSet()
        val missing = columns.filter { names -> names.none { it in present } }
        check(missing.isEmpty()) { "$source: missing columns $missing (found $present)" }
    }

    // 대학 본체의 세부 종류: 과학기술원 · 사관학교 · 경찰대학은 이름으로, 사이버대학은 이름이나 학제로, 그 밖은 학교구분으로 고른다.
    // 학교구분 대학은 일반 · 교육 · 산업 · 기술 · 방송통신 대학에 사내대학(학제 기타대학) · 각종학교(대학)까지 대학교다.
    // #210 전에는 학교구분과 학제를 이은 글자에서 낱말을 찾아 "전문대학원"이 전문대학에, "일반대학원"이 대학교에 걸렸다
    private fun universityKind(name: String, type: String?, system: String?): SchoolKind = when {
        SCIENCE_TECH.any { it in name } -> SchoolKind.SCIENCE_TECH_INSTITUTE
        listOf("사관학교", "경찰대학", "국방대학교").any { it in name } -> SchoolKind.MILITARY_POLICE_ACADEMY
        "사이버" in name || listOf("사이버", "원격").any { system?.contains(it) == true } -> SchoolKind.CYBER_UNIVERSITY
        type == "대학원대학" -> SchoolKind.GRADUATE_SCHOOL
        type == "전문대학" -> SchoolKind.JUNIOR_COLLEGE
        type == "대학" -> SchoolKind.UNIVERSITY
        else -> SchoolKind.OTHER
    }

    // 초중고 세부 종류(#210): NEIS 학교종류가 초 · 중 · 고 · 특수면 그것, 재외한국학교 · 평생학교(학력인정)는 학교종류의 학교급((초) · (중) · (고)),
    // 그 밖(각종학교 · 방송통신고 · 외국인학교 · 국제학교 · 고등기술학교 등)은 이름 끝이 초등학교 · 중학교 · 고등학교면 그 학교급, 아니면 기타다.
    // 각종학교는 학교종류에 학교급이 있어도(각종학교(초)) 대안학교가 섞여 이름으로만 가른다(지구촌학교 · 충남다사랑학교는 기타)
    private fun neisSchoolKind(type: String?, name: String): SchoolKind = NEIS_KINDS[type]
        ?: LEVELED_NEIS_KIND.find(type.orEmpty())?.let { LEVELS.getValue(it.groupValues[1]) }
        ?: LEVEL_SUFFIXES.entries.firstOrNull { name.trim().endsWith(it.key) }?.value
        ?: SchoolKind.OTHER

    // 국립(국립대학법인 포함) · 공립 · 사립. 그 밖(특별법법인 등)은 모름
    private fun establishmentOf(text: String?): Establishment? = when {
        text == null -> null
        "국립" in text -> Establishment.NATIONAL
        "공립" in text -> Establishment.PUBLIC
        "사립" in text -> Establishment.PRIVATE
        else -> null
    }

    private fun numberOrNull(source: OrganizationIdentifierSource, value: String?): OrganizationIdentifier? =
        value?.replace("-", "")?.trim()?.takeIf {
            source.format.matches(it)
        }?.let { OrganizationIdentifier(source, it) }

    // 회사 표시 이름: 앞뒤 법인 표기((주) · ㈜ · 주식회사 · (유) · 유한회사 · (사) · (재))를 뗀다. OpenDART 이름과 맞추려는 것이고, 같은 회사를
    // 잇는 일은 법인등록번호가 맡는다. 농업 · 어업회사법인 바로 뒤의 표기도 뗀다("농업회사법인(주)익산" → "농업회사법인 익산").
    // 사모투자합자회사 같은 회사 종류 이름은 그대로 둔다. 다 떼면 빈 이름이 되는 경우는 원래 이름을 쓴다
    private fun companyName(raw: String): String {
        val name = raw.trim()
        var stripped = name.replace(AFTER_FARM_CORPORATION, "$1 ")
        do {
            val before = stripped
            stripped = stripped.replace(LEADING_FORM, "").replace(TRAILING_FORM, "").trim()
        } while (stripped != before)
        return stripped.replace(Regex("\\s+"), " ").ifEmpty { name }
    }

    private fun isFund(rawName: String) = FundOrganizations.matches(companyName(rawName))

    // 식별 번호 · 표시 규칙에 맞지 않는 행은 건너뛴다(로그에 남긴다)
    private fun <T> guarded(key: String, build: () -> T): T? = try {
        build()
    } catch (e: io.wid.dearby.domain.InvalidInputException) {
        log.warn("Import row skipped {}: {}", key, e.message)
        null
    }

    private const val FORM = "\\((?:주|유|사|재)\\)|㈜|주식회사|유한회사"
    private val LEADING_FORM = Regex("^\\s*(?:$FORM)\\s*")
    private val TRAILING_FORM = Regex("\\s*(?:$FORM)\\s*$")
    private val AFTER_FARM_CORPORATION = Regex("^((?:농업|어업)회사법인)\\s*(?:$FORM)\\s*")
    private val FORMAL_SCHOOL_NAME = Regex("(?:초등학교|중학교|고등학교|유치원|대학교)$")
    private val SCIENCE_TECH = listOf("한국과학기술원", "광주과학기술원", "대구경북과학기술원", "울산과학기술원", "한국에너지공과대학교")
    private val LEVEL_SUFFIXES = mapOf(
        "초등학교" to SchoolKind.ELEMENTARY,
        "중학교" to SchoolKind.MIDDLE,
        "고등학교" to SchoolKind.HIGH,
    )
    private val NEIS_KINDS = LEVEL_SUFFIXES + ("특수학교" to SchoolKind.SPECIAL)
    private val LEVELED_NEIS_KIND = Regex("^(?:재외한국학교|평생학교)\\((초|중|고)\\)")
    private val LEVELS = mapOf("초" to SchoolKind.ELEMENTARY, "중" to SchoolKind.MIDDLE, "고" to SchoolKind.HIGH)
    private const val UNIT_HASH_LENGTH = 16
    private const val EDUCATION_OFFICE_SUFFIX = "교육청"
    private const val DART_URL = "https://opendart.fss.or.kr/"
    private const val FTC_GROUP_URL = "https://www.data.go.kr/data/15091886/openapi.do"
    private const val FTC_AFFILIATE_URL = "https://www.data.go.kr/data/15091891/openapi.do"
}
