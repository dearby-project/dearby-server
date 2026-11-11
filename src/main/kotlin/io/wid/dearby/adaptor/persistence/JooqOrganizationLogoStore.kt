package io.wid.dearby.adaptor.persistence

import io.wid.dearby.adaptor.persistence.jooq.tables.references.ORGANIZATIONS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ORGANIZATION_LOGO_FETCHES
import io.wid.dearby.application.organization.logo.LogoOutcome
import io.wid.dearby.application.organization.logo.LogoTarget
import io.wid.dearby.application.organization.logo.RecordedLogo
import io.wid.dearby.application.organization.required.OrganizationLogoStore
import io.wid.dearby.domain.organization.OrganizationId
import io.wid.dearby.domain.organization.OrganizationKind
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.impl.DSL.falseCondition
import org.jooq.impl.DSL.noCondition
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime

// 로고 자동 받기(#176)의 저장: organization_logo_fetches(V39)와 organizations의 자동 로고 칸. 막은 조직(auto_logo_blocked)의
// 자동 로고 칸은 쓰지 않는다(DB check도 막는다)
@Repository
class JooqOrganizationLogoStore(private val dslContext: DSLContext) : OrganizationLogoStore {

    private val f = ORGANIZATION_LOGO_FETCHES
    private val o = ORGANIZATIONS

    override fun findTargets(
        limit: Int,
        kind: OrganizationKind?,
        uploading: Boolean,
        retryBefore: OffsetDateTime?,
    ): List<LogoTarget> {
        val again = (if (uploading) f.OUTCOME.eq(LogoOutcome.NOT_UPLOADED.name) else falseCondition())
            .or(
                retryBefore?.let {
                    f.OUTCOME.`in`(RETRYABLE).and(f.ATTEMPTED_AT.lt(it))
                } ?: falseCondition(),
            )
        return dslContext.select(o.ID, o.NAME, o.KIND, o.HOMEPAGE_DOMAIN)
            .from(o)
            .leftJoin(f).on(f.ORGANIZATION_ID.eq(o.ID))
            .where(
                o.HOMEPAGE_DOMAIN.isNotNull,
                o.AUTO_LOGO_BLOCKED.isFalse,
                o.LOGO_URL.isNull,
                o.VERIFIED.isTrue,
                o.SCHOOL_UNIT.isNull.or(o.SCHOOL_UNIT.eq("INSTITUTION")),
                kind?.let { o.KIND.eq(it.name) } ?: noCondition(),
                f.ORGANIZATION_ID.isNull.or(again),
            )
            .orderBy(o.ID)
            .limit(limit)
            .fetch { row ->
                LogoTarget(
                    row[o.ID]!!,
                    row[o.NAME]!!,
                    row[o.KIND]?.let(OrganizationKind::valueOf),
                    row[o.HOMEPAGE_DOMAIN]!!,
                )
            }
    }

    override fun countOthersWithHash(hash: String, except: OrganizationId): Int =
        dslContext.fetchCount(f, f.ORGANIZATION_ID.ne(except).and(f.ICON_HASH.eq(hash).or(f.WIDE_HASH.eq(hash))))

    override fun record(
        id: OrganizationId,
        at: OffsetDateTime,
        outcome: LogoOutcome,
        icon: RecordedLogo?,
        wide: RecordedLogo?,
    ): List<String> {
        dslContext.insertInto(f)
            .set(f.ORGANIZATION_ID, id)
            .set(fetchValues(at, outcome, icon, wide))
            .onConflict(f.ORGANIZATION_ID)
            .doUpdate()
            .set(fetchValues(at, outcome, icon, wide))
            .execute()
        val current = dslContext.select(o.AUTO_ICON_URL, o.AUTO_WIDE_LOGO_URL)
            .from(o)
            .where(o.ID.eq(id), o.AUTO_LOGO_BLOCKED.isFalse)
            .forUpdate()
            .fetchOne() ?: return listOfNotNull(icon?.url, wide?.url) // 그사이 막혔으면 새로 올린 것도 쓰지 않는다
        val (oldIcon, oldWide) = current
        dslContext.update(o)
            .set(o.AUTO_ICON_URL, icon?.url)
            .set(o.AUTO_ICON_SOURCE_URL, icon?.url?.let { icon.sourceUrl })
            .set(o.AUTO_WIDE_LOGO_URL, wide?.url)
            .set(o.AUTO_WIDE_LOGO_SOURCE_URL, wide?.url?.let { wide.sourceUrl })
            .set(o.AUTO_LOGO_FETCHED_AT, if (icon?.url != null || wide?.url != null) at else null)
            .where(o.ID.eq(id))
            .execute()
        return listOfNotNull(oldIcon.takeIf { it != icon?.url }, oldWide.takeIf { it != wide?.url })
    }

    override fun dropShared(threshold: Int): List<String> {
        // 아이콘 · 가로 로고의 해시를 합쳐 조직 수를 센다(한 조직의 두 모양이 같은 이미지면 한 곳으로 센다)
        val hashes = dslContext.fetch(
            """
            select hash from (
                select organization_id, icon_hash as hash from organization_logo_fetches where icon_hash is not null
                union
                select organization_id, wide_hash from organization_logo_fetches where wide_hash is not null
            ) shapes group by hash having count(distinct organization_id) >= ?
            """.trimIndent(),
            threshold,
        ).getValues(0, String::class.java)
        if (hashes.isEmpty()) return emptyList()
        val dropped = dropShape(f.ICON_HASH.`in`(hashes), Shape.ICON) + dropShape(f.WIDE_HASH.`in`(hashes), Shape.WIDE)
        // 남은 모양이 없으면 SHARED(올리지 않은 기록도 공유 이미지면 다시 받지 않는다)
        dslContext.update(f)
            .set(f.OUTCOME, LogoOutcome.SHARED.name)
            .where(
                f.OUTCOME.`in`(LogoOutcome.FOUND.name, LogoOutcome.NOT_UPLOADED.name),
                f.ICON_HASH.isNull.or(f.ICON_HASH.`in`(hashes)),
                f.WIDE_HASH.isNull.or(f.WIDE_HASH.`in`(hashes)),
            )
            .execute()
        return dropped
    }

    private enum class Shape { ICON, WIDE }

    // 그 해시의 모양을 쓰던 조직의 자동 로고 칸을 비우고 기록의 저장 키를 지운다(해시는 남긴다). 비운 공개 주소
    private fun dropShape(condition: Condition, shape: Shape): List<String> {
        val ids = dslContext.select(f.ORGANIZATION_ID).from(f).where(condition).fetch(f.ORGANIZATION_ID).filterNotNull()
        if (ids.isEmpty()) return emptyList()
        val (url, source, key) = when (shape) {
            Shape.ICON -> Triple(o.AUTO_ICON_URL, o.AUTO_ICON_SOURCE_URL, f.ICON_KEY)
            Shape.WIDE -> Triple(o.AUTO_WIDE_LOGO_URL, o.AUTO_WIDE_LOGO_SOURCE_URL, f.WIDE_KEY)
        }
        val urls = dslContext.select(url).from(o).where(o.ID.`in`(ids), url.isNotNull).fetch(url).filterNotNull()
        dslContext.update(o).setNull(url).setNull(source).where(o.ID.`in`(ids)).execute()
        dslContext.update(o).setNull(o.AUTO_LOGO_FETCHED_AT)
            .where(o.ID.`in`(ids), o.AUTO_ICON_URL.isNull, o.AUTO_WIDE_LOGO_URL.isNull)
            .execute()
        dslContext.update(f).setNull(key).where(condition).execute()
        return urls
    }

    private fun fetchValues(at: OffsetDateTime, outcome: LogoOutcome, icon: RecordedLogo?, wide: RecordedLogo?) = mapOf(
        f.ATTEMPTED_AT to at,
        f.OUTCOME to outcome.name,
        f.ICON_HASH to icon?.hash,
        f.ICON_KEY to icon?.key,
        f.ICON_SOURCE_URL to icon?.sourceUrl,
        f.ICON_METHOD to icon?.method?.name,
        f.WIDE_HASH to wide?.hash,
        f.WIDE_KEY to wide?.key,
        f.WIDE_SOURCE_URL to wide?.sourceUrl,
        f.WIDE_METHOD to wide?.method?.name,
    )

    private companion object {
        val RETRYABLE = listOf(LogoOutcome.NONE, LogoOutcome.ROBOTS, LogoOutcome.MOVED, LogoOutcome.ERROR).map {
            it.name
        }
    }
}
