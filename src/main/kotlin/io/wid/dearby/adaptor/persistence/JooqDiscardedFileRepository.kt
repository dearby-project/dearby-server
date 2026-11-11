package io.wid.dearby.adaptor.persistence

import io.wid.dearby.adaptor.persistence.jooq.tables.references.DISCARDED_FILES
import io.wid.dearby.adaptor.persistence.jooq.tables.references.ORGANIZATIONS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.PROFILES
import io.wid.dearby.adaptor.persistence.jooq.tables.references.PROGRAMS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.PROJECT_RELATED_APPS
import io.wid.dearby.application.upload.required.DiscardedFileRepository
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime

// 지울 공개 파일의 대기열(discarded_files). 아직 가리키는 행이 있는지는 파일을 받는 칸을 모두 본다(upload 애플리케이션은 그 도메인들을 모른다)
@Repository
class JooqDiscardedFileRepository(private val dslContext: DSLContext) : DiscardedFileRepository {

    override fun add(keys: Collection<String>, at: OffsetDateTime) {
        if (keys.isEmpty()) return
        dslContext.insertInto(DISCARDED_FILES, DISCARDED_FILES.FILE_KEY, DISCARDED_FILES.DISCARDED_AT)
            .apply { keys.forEach { values(it, at) } }
            .onConflictDoNothing()
            .execute()
    }

    override fun findAll(): List<String> = dslContext.select(DISCARDED_FILES.FILE_KEY).from(DISCARDED_FILES)
        .orderBy(DISCARDED_FILES.DISCARDED_AT, DISCARDED_FILES.FILE_KEY)
        .fetch(DISCARDED_FILES.FILE_KEY)
        .filterNotNull()

    override fun remove(key: String) {
        dslContext.deleteFrom(DISCARDED_FILES).where(DISCARDED_FILES.FILE_KEY.eq(key)).execute()
    }

    // 칸마다 한 번씩 본다(색인은 없다. 하루에 지우는 파일 수만큼만 부르고 표가 작다)
    override fun isReferenced(key: String, url: String?): Boolean {
        if (dslContext.fetchExists(PROFILES, PROFILES.IMAGE_KEY.eq(key))) return true
        if (url == null) return false
        return dslContext.fetchExists(PROGRAMS, PROGRAMS.COVER_URL.eq(url).or(PROGRAMS.LOGO_URL.eq(url))) ||
            dslContext.fetchExists(
                ORGANIZATIONS,
                ORGANIZATIONS.LOGO_URL.eq(
                    url,
                ).or(ORGANIZATIONS.AUTO_ICON_URL.eq(url)).or(ORGANIZATIONS.AUTO_WIDE_LOGO_URL.eq(url)),
            ) ||
            dslContext.fetchExists(PROJECT_RELATED_APPS, PROJECT_RELATED_APPS.ICON_URL.eq(url))
    }
}
