package io.wid.dearby.domain.organizationrank

import io.wid.dearby.domain.organization.OrganizationAttributes
import io.wid.dearby.domain.organization.OrganizationKind
import io.wid.dearby.domain.organization.SchoolCategory

// 직급 묶음의 기본값을 두는 조직 종류(docs/api/rank-category.md "조직에서 쓸 직급", #231). 조직 종류(OrganizationKind)에서 학교를
// 학교 갈래(SchoolCategory)로 대학교 갈래와 그 밖의 학교로 나눈 다섯이다. 순서는 처음 값 갈래의 순서(정부기관 · 회사 · 대학교 · 학교 · 동아리)다
enum class RankDefaultKind {
    GOVERNMENT,
    COMPANY,
    HIGHER_EDUCATION,
    SCHOOL,
    CLUB,
    ;

    companion object {
        // 조직의 종류로 고른 기본값 종류. 종류를 모르면 null(기본값 없음)
        fun of(attributes: OrganizationAttributes): RankDefaultKind? = when (attributes.kind) {
            null -> null

            OrganizationKind.GOVERNMENT -> GOVERNMENT

            OrganizationKind.COMPANY -> COMPANY

            OrganizationKind.CLUB -> CLUB

            OrganizationKind.SCHOOL ->
                if (SchoolCategory.of(attributes.school) ==
                    SchoolCategory.HIGHER_EDUCATION
                ) {
                    HIGHER_EDUCATION
                } else {
                    SCHOOL
                }
        }
    }
}
