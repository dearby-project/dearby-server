package io.wid.dearby.adaptor.persistence

import io.wid.dearby.adaptor.persistence.jooq.tables.references.PROFILES
import io.wid.dearby.adaptor.persistence.jooq.tables.references.PROGRAMS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.USERS
import io.wid.dearby.application.program.ProgramHostType
import io.wid.dearby.application.program.ProgramListFilter
import io.wid.dearby.domain.program.ProgramVisibility
import org.jooq.Condition
import org.jooq.impl.DSL.exists
import org.jooq.impl.DSL.noCondition
import org.jooq.impl.DSL.selectOne

// 공개 조회의 조건(#117, docs/api/program.md "공개 범위와 숨김"). 프로그램 저장소(목록 · 개수)와 활동 저장소(공개 목록)가 함께 쓴다.
// 규칙의 기준은 ProgramView.viewable(Kotlin)이고 이 파일은 같은 규칙을 programs 표의 조건으로 옮긴 것이다. 바꿀 때는 둘을 함께 바꾼다
internal object ProgramListing {

    // 여는 쪽이 살아 있다: 조직이 여는 프로그램이거나, 연 사람이 탈퇴하지 않았고 프로필이 있다(ProgramHost를 찾을 수 있다)
    private fun hostActive(): Condition = PROGRAMS.ORGANIZATION_ID.isNotNull.or(
        exists(
            selectOne().from(PROFILES).join(USERS).on(USERS.ID.eq(PROFILES.USER_ID))
                .where(PROFILES.USER_ID.eq(PROGRAMS.OPENED_BY))
                .and(PROFILES.DELETED_AT.isNull)
                .and(USERS.DELETED_AT.isNull),
        ),
    )

    // 링크(id)로 열리는 것: 숨기지 않았고 여는 쪽이 살아 있다
    fun viewable(): Condition = PROGRAMS.HIDDEN_AT.isNull.and(hostActive())

    // 목록 · 개수에 나오는 것: 열리고 공개(PUBLIC)다
    fun listed(): Condition = viewable().and(PROGRAMS.VISIBILITY.eq(ProgramVisibility.PUBLIC.name))

    // 운영자용 목록(#182): 기본 조건(filter가 비면 listed()와 같다)에서 includeHidden · includeLinkOnly로 조건을 푼 뒤 여는 쪽 · 이름으로 거른다
    fun filtered(filter: ProgramListFilter): Condition = listOfNotNull(
        PROGRAMS.HIDDEN_AT.isNull.and(hostActive()).takeUnless { filter.includeHidden },
        PROGRAMS.VISIBILITY.eq(ProgramVisibility.PUBLIC.name).takeUnless { filter.includeLinkOnly },
        when (filter.host) {
            ProgramHostType.ORGANIZATION -> PROGRAMS.ORGANIZATION_ID.isNotNull
            ProgramHostType.USER -> PROGRAMS.ORGANIZATION_ID.isNull
            null -> null
        },
        filter.query?.let(PROGRAMS.NAME::containsIgnoreCase),
    ).fold(noCondition(), Condition::and)
}
