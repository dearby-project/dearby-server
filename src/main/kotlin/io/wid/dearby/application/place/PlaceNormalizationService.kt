package io.wid.dearby.application.place

import io.wid.dearby.application.place.required.GeocodedPlace
import io.wid.dearby.application.place.required.PlaceFill
import io.wid.dearby.application.place.required.PlaceGeocoder
import io.wid.dearby.application.place.required.PlaceRows
import io.wid.dearby.application.place.required.PlaceSource
import io.wid.dearby.application.place.required.PlaceTable
import io.wid.dearby.application.place.required.UnlocatedPlace
import io.wid.dearby.domain.ConflictException
import io.wid.dearby.domain.activity.Place
import io.wid.dearby.domain.region.Regions
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.concurrent.atomic.AtomicInteger

// 기존 장소 채우기(docs/api/place.md "기존 장소 채우기", D-48): 예전에 좌표 없이 들어온 장소(수집 · 옛 DB 가져오기 · 글자로만 적은 주소)를
// 주소로 찾아 빈 좌표 · 짧은 꼴 · 시 · 도를 채우는 한 번짜리 작업. 운영자가 관리 API로 시작하고 상태를 본다.
// Nominatim은 초당 1회라 오래 걸릴 수 있어 뒤에서 돌리고(가상 스레드 하나), 한 번에 하나만 돈다. 상태는 메모리에만 있다(다시 뜨면 비워진다).
// 같은 주소는 한 번만 찾는다. 다시 돌려도 빈 칸만 보므로 같은 결과다(못 찾은 주소는 다시 찾아본다)
@Service
class PlaceNormalizationService(private val placeRows: PlaceRows, private val placeGeocoder: PlaceGeocoder) {

    private val log = LoggerFactory.getLogger(javaClass)

    @Volatile
    private var current: Run? = null

    /**
     * 채우기를 뒤에서 시작한다. dryRun이면 찾기만 하고 쓰지 않는다.
     * @throws ConflictException 이미 돌고 있을 때(PLACE_NORMALIZATION_RUNNING)
     */
    @Throws(ConflictException::class)
    @Synchronized
    fun start(dryRun: Boolean): PlaceNormalizationView {
        if (current?.let { it.finishedAt == null } == true) {
            throw ConflictException(
                "장소 채우기가 이미 돌고 있습니다",
                "Place normalization already running",
                "PLACE_NORMALIZATION_RUNNING",
            )
        }
        val run = Run(dryRun, now())
        current = run
        Thread.ofVirtual().name("place-normalization").start { execute(run) }
        return run.view()
    }

    // 마지막 채우기의 상태. 서버가 뜬 뒤 한 번도 돌리지 않았으면 null
    fun status(): PlaceNormalizationView? = current?.view()

    // 뒤 스레드라 어떤 실패든 상태에 남기고 끝낸다(그때까지 채운 행은 남는다)
    @Suppress("TooGenericExceptionCaught")
    private fun execute(run: Run) {
        val cache = HashMap<String, GeocodedPlace?>()
        try {
            PlaceTable.entries.forEach { table ->
                placeRows.findUnlocated(table).forEach { row -> normalize(run, table, row, cache) }
            }
        } catch (e: RuntimeException) {
            run.error = e.message ?: e.javaClass.simpleName
            log.error("Place normalization failed", e)
        } finally {
            run.finishedAt = now()
            log.info("Place normalization finished (dryRun={}): {}", run.dryRun, run.view().tables)
        }
    }

    // 짧은 꼴 · 시 · 도는 주소 글자에서 먼저 읽고(저장할 때의 PlaceLocator와 같다), 좌표가 비었거나 글자로 못 읽은 칸이 남을 때만 찾는다
    private fun normalize(run: Run, table: PlaceTable, row: UnlocatedPlace, cache: MutableMap<String, GeocodedPlace?>) {
        val progress = run.progress.getValue(table)
        progress.scanned.incrementAndGet()
        val read = readFill(table, row)
        val found = if (needsLookup(table, row, read)) {
            cache.getOrPut(row.address) { placeGeocoder.geocode(row.address) }
        } else {
            null
        }
        val fill = fillOf(table, row, read, found)
        if (fill == null || !(run.dryRun || placeRows.fill(table, row.key, fill))) {
            progress.notFound.incrementAndGet()
            return
        }
        progress.filled.incrementAndGet()
        val source = found?.source.takeIf { fill.lat != null }
        if (source != null) progress.located.incrementAndGet()
        if (source == PlaceSource.OSM) progress.fromOsm.incrementAndGet()
        run.sample(table, row.address, fill, source)
    }

    // 글자로 못 채운 칸이 남았는지: 좌표, 짧은 꼴, 시 · 도, 시 · 군 · 구(세종은 없다)
    private fun needsLookup(table: PlaceTable, row: UnlocatedPlace, read: PlaceFill): Boolean {
        val province = row.regionCode ?: read.regionCode
        val city = row.regionCity ?: read.regionCity
        return row.lat == null ||
            (table.hasShort && row.short == null && read.short == null) ||
            (table.hasRegion && (province == null || (city == null && Regions.hasCities(province))))
    }

    // 주소 글자에서 읽은 짧은 꼴 · 시 · 도 · 시 · 군 · 구(그 표에 칸이 있고 비어 있을 때만). 시 · 군 · 구는 저장한 시 · 도와 같은 곳일 때만
    private fun readFill(table: PlaceTable, row: UnlocatedPlace): PlaceFill {
        val region = Regions.regionOfPlace(row.address, null, null)
        return PlaceFill(
            lat = null,
            lng = null,
            short = Regions.of(row.address)?.label?.take(Place.SHORT_MAX_LENGTH)?.takeIf {
                table.hasShort &&
                    row.short == null
            },
            regionCode = region?.province?.takeIf { table.hasRegion && row.regionCode == null },
            regionCity = region?.city?.takeIf {
                table.hasRegion && row.regionCity == null && (row.regionCode ?: region.province) == region.province
            },
        )
    }

    // 빈 칸에 넣을 값(글자에서 읽은 값이 먼저). 넣을 것이 없으면 null
    private fun fillOf(table: PlaceTable, row: UnlocatedPlace, read: PlaceFill, found: GeocodedPlace?): PlaceFill? {
        val regionCode = read.regionCode ?: found?.regionCode?.takeIf { table.hasRegion && row.regionCode == null }
        val province = row.regionCode ?: regionCode
        val fill = PlaceFill(
            lat = found?.lat?.takeIf { row.lat == null },
            lng = found?.lng?.takeIf { row.lat == null },
            short =
            read.short ?: found?.short?.take(Place.SHORT_MAX_LENGTH)?.takeIf {
                table.hasShort && row.short == null
            },
            regionCode = regionCode,
            regionCity = read.regionCity ?: found?.regionCity?.takeIf {
                table.hasRegion && row.regionCity == null && found.regionCode == province
            },
        )
        return fill.takeIf { it.lat != null || it.short != null || it.regionCode != null || it.regionCity != null }
    }

    private fun now() = OffsetDateTime.now(ZoneOffset.UTC)

    private class Progress {
        val scanned = AtomicInteger()
        val filled = AtomicInteger()
        val notFound = AtomicInteger()
        val located = AtomicInteger()
        val fromOsm = AtomicInteger()
    }

    private class Run(val dryRun: Boolean, val startedAt: OffsetDateTime) {
        val progress = PlaceTable.entries.associateWith { Progress() }
        private val samples = mutableListOf<PlaceNormalizationSample>()

        @Volatile
        var finishedAt: OffsetDateTime? = null

        @Volatile
        var error: String? = null

        fun sample(table: PlaceTable, address: String, fill: PlaceFill, source: PlaceSource?) = synchronized(samples) {
            if (samples.size < MAX_SAMPLES) {
                samples += PlaceNormalizationSample(
                    table,
                    address,
                    fill.lat,
                    fill.lng,
                    fill.short,
                    fill.regionCode,
                    source,
                    fill.regionCity,
                )
            }
        }

        fun view() = PlaceNormalizationView(
            dryRun = dryRun,
            startedAt = startedAt,
            finishedAt = finishedAt,
            error = error,
            tables = progress.map { (table, it) ->
                PlaceNormalizationTable(
                    table,
                    it.scanned.get(),
                    it.filled.get(),
                    it.notFound.get(),
                    it.located.get(),
                    it.fromOsm.get(),
                )
            },
            samples = synchronized(samples) { samples.toList() },
        )
    }

    private companion object {
        const val MAX_SAMPLES = 30
    }
}

// 채우기 상태. finishedAt이 null이면 도는 중이다. error는 중간에 멈춘 까닭(그때까지 채운 것은 남는다)
data class PlaceNormalizationView(
    val dryRun: Boolean,
    val startedAt: OffsetDateTime,
    val finishedAt: OffsetDateTime?,
    val error: String?,
    val tables: List<PlaceNormalizationTable>,
    val samples: List<PlaceNormalizationSample>,
)

// 표 하나: 살펴본 행, 한 칸이라도 채운 행, 아무것도 못 채운 행, 채운 것 가운데 좌표를 채운 행과 그 좌표를 OSM에서 받은 행(ODbL 출처 표시 대상)
data class PlaceNormalizationTable(
    val table: PlaceTable,
    val scanned: Int,
    val filled: Int,
    val notFound: Int,
    val located: Int,
    val fromOsm: Int,
)

// 채운 예(처음 MAX_SAMPLES개). 넣은 칸만 값이 있다
data class PlaceNormalizationSample(
    val table: PlaceTable,
    val address: String,
    val lat: Double?,
    val lng: Double?,
    val short: String?,
    val regionCode: String?,
    val source: PlaceSource?, // 좌표를 준 곳. 글자에서 짧은 꼴 · 시 · 도만 읽었으면 null
    val regionCity: String? = null, // 채운 시 · 군 · 구(지역 색인)
)
