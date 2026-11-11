package io.wid.dearby.application.organization.logo

import io.wid.dearby.application.organization.required.LogoFinder
import io.wid.dearby.application.organization.required.OrganizationLogoStore
import io.wid.dearby.application.upload.UploadService
import io.wid.dearby.application.upload.required.ObjectStorage
import io.wid.dearby.domain.ServiceUnavailableException
import io.wid.dearby.domain.UpstreamFailedException
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionTemplate
import java.security.MessageDigest
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.HexFormat
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

// 로고 자동 받기(#176, docs/api/organization.md "로고 자동 받기"). 받을 조직마다 홈페이지에서 로고를 찾고(LogoFinder),
// 내용 해시로 같은 이미지가 SHARED_THRESHOLD곳 이상에서 나오는지 본 뒤 저장소에 올리고 기록한다. 끝에 한 번 쓸어 이번에 그 수를 넘은
// 해시(앞서 쓰던 조직 포함)를 자동 로고에서 뺀다. 조직 사이는 parallelism만큼 함께 돌고(사이트마다 간격은 LogoFinder가 지킨다)
// 조직마다 트랜잭션 하나다. skipUpload면 올리지 않고 찾은 것과 해시만 기록한다(NOT_UPLOADED, 저장소 없이 확인할 때)
@Service
class OrganizationLogoService(
    private val organizationLogoStore: OrganizationLogoStore,
    private val logoFinder: LogoFinder,
    private val objectStorage: ObjectStorage,
    private val uploadService: UploadService,
    private val transactionTemplate: TransactionTemplate,
) {

    private val log = LoggerFactory.getLogger(javaClass)

    fun run(options: LogoFetchOptions): Map<LogoOutcome, Int> {
        val now = OffsetDateTime.now(ZoneOffset.UTC)
        val retryBefore = options.retryAfterDays?.let { now.minusDays(it) }
        val targets = organizationLogoStore.findTargets(options.limit, options.kind, !options.skipUpload, retryBefore)
        log.info("Logo fetch: {} organizations", targets.size)
        val outcomes = ConcurrentHashMap<LogoOutcome, Int>()
        val discarded = ConcurrentHashMap.newKeySet<String>()
        Executors.newFixedThreadPool(options.parallelism).use { pool ->
            targets.map { target ->
                pool.submit {
                    val outcome = fetchOne(target, options.skipUpload, discarded)
                    outcomes.merge(outcome, 1, Int::plus)
                }
            }.forEach { it.get() }
        }
        val dropped = transactionTemplate.execute {
            organizationLogoStore.dropShared(SHARED_THRESHOLD).also { uploadService.discard(it) }
        }.orEmpty()
        transactionTemplate.executeWithoutResult { uploadService.discard(discarded) }
        uploadService.deleteDiscarded(discarded + dropped)
        log.info("Logo fetch done: {}, dropped {} shared images", outcomes.toSortedMap(), dropped.size)
        return outcomes
    }

    private fun fetchOne(target: LogoTarget, skipUpload: Boolean, discarded: MutableSet<String>): LogoOutcome {
        val result = logoFinder.find(target)
        // 저장소에 올리다 실패하면(설정 없음 · 저장소 오류) 그 조직은 ERROR로 남기고 다음 실행이 다시 받는다
        val prepared = try {
            result.icon?.let { prepare(target, it, skipUpload) } to result.wide?.let { prepare(target, it, skipUpload) }
        } catch (e: ServiceUnavailableException) {
            log.warn("Logo upload failed {}: {}", target.id, e.message)
            null
        } catch (e: UpstreamFailedException) {
            log.warn("Logo upload failed {}: {}", target.id, e.message)
            null
        }
        val (icon, wide) = prepared ?: (null to null)
        val outcome = when {
            prepared == null -> LogoOutcome.ERROR
            result.outcome != LogoOutcome.FOUND -> result.outcome
            icon?.url == null && wide?.url == null && !skipUpload -> LogoOutcome.SHARED
            skipUpload -> LogoOutcome.NOT_UPLOADED
            else -> LogoOutcome.FOUND
        }
        transactionTemplate.executeWithoutResult {
            discarded +=
                organizationLogoStore.record(target.id, OffsetDateTime.now(ZoneOffset.UTC), outcome, icon, wide)
        }
        log.info("Logo fetch {} {}: {}", target.homepageDomain, target.id, outcome)
        return outcome
    }

    // 이미 다른 조직 SHARED_THRESHOLD - 1곳에서 나온 이미지는 올리지 않는다(이 조직까지 세면 공유 이미지다). 올린 키는
    // organization-logos/auto/ 아래에 조직 · 모양 · 해시로 둔다(운영자가 올린 로고와 접두어가 다르다)
    private fun prepare(target: LogoTarget, found: FoundLogo, skipUpload: Boolean): RecordedLogo {
        val hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(found.bytes))
        val shared = organizationLogoStore.countOthersWithHash(hash, target.id) >= SHARED_THRESHOLD - 1
        if (shared || skipUpload) return RecordedLogo(hash, null, null, found.sourceUrl, found.method)
        val key =
            "public/organization-logos/auto/${target.id}-${found.shape.name.lowercase()}-${hash.take(HASH_IN_KEY)}" +
                ".${found.extension}"
        objectStorage.put(key, found.bytes, found.contentType)
        return RecordedLogo(hash, key, objectStorage.publicUrl(key), found.sourceUrl, found.method)
    }

    companion object {
        // 같은 이미지가 이만큼의 조직에서 나오면 그 조직을 알아보게 하지 못한다(정부 상징, 교육청 틀의 같은 아이콘, 호스팅 기본 아이콘)
        const val SHARED_THRESHOLD = 3
        private const val HASH_IN_KEY = 8
    }
}
