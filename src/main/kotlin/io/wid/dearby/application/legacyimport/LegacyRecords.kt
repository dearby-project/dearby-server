package io.wid.dearby.application.legacyimport

import io.wid.dearby.domain.activity.ActivityId
import io.wid.dearby.domain.activity.TrackGroupLabel
import io.wid.dearby.domain.organization.OrganizationId
import io.wid.dearby.domain.organization.OrganizationKind
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.UUID

// 옛 Dearby 운영 DB에서 뽑은 입력(#238, docs/import-legacy.md). scripts/legacy_export.py가 만든 legacy.json의 모양 그대로다.
// id는 옛 DB의 숫자 id다. 옮기지 않는 칸(설명 · 훅 · 영어 이름 등)은 파일에만 있고 여기에는 두지 않는다
data class LegacyExport(
    val organizations: List<LegacyOrganization>,
    val programs: List<LegacyProgram>,
    val activities: List<LegacyActivity>,
)

data class LegacyOrganization(
    val id: Long,
    val parentId: Long?,
    val name: String,
    val brandColor: String?,
    val logoFile: String?,
)

data class LegacyProgram(
    val id: Long,
    val organizationId: Long,
    val name: String,
    val category: String?,
    val websiteUrl: String?,
    val tags: List<String>,
    val brandColor: String?,
    val coverEnabled: Boolean?,
    val logoFile: String?,
    val coverFile: String?,
)

data class LegacyActivity(
    val id: Long,
    val programId: Long,
    val name: String,
    val publicationStatus: String, // DRAFT(수집기가 넣은 미검수 초안)나 PUBLISHED
    val location: String?,
    val cost: String?,
    val audience: String?,
    val officialUrl: String?,
    val applicationUrl: String?,
    val schedules: List<LegacySchedule>,
)

// 옛 일정. slot이 APPLICATION이면 모집 기간, ACTIVITY면 활동 기간이고 없으면 세부 일정이다.
// startAt · endAt은 한국 시각의 벽시계(뽑을 때 바꾼다), 하루 종일 일정은 startDate부터 endDateExclusive 전날까지다.
// placeName · address는 옛 address_line1(장소 이름) · address_line2(주소)다
data class LegacySchedule(
    val slot: String?,
    val phase: String?,
    val kind: String,
    val title: String,
    val timeType: String?,
    val startAt: LocalDateTime?,
    val endAt: LocalDateTime?,
    val startDate: LocalDate?,
    val endDateExclusive: LocalDate?,
    val dateLabel: String?,
    val placeName: String?,
    val address: String?,
    val lat: Double?,
    val lng: Double?,
    val recurrence: String?,
    val curatedDeleted: Boolean,
    val sessionCount: Int,
)

// 사람이 정한 것(decisions.json). 규칙으로 정할 수 없는 판단을 코드가 아니라 이 파일에 둔다.
// noImages는 로고 · 커버를 가져오지 않는 옛 조직 · 프로그램 id다(상표 지침상 쓰지 않는 마크).
// publishEmptyPrograms가 false면 가져올 활동이 없는 프로그램은 숨김으로 만든다(옛 서비스에서 보이지 않던 것이 공개되지 않게)
data class LegacyDecisions(
    val organizations: List<OrganizationDecision> = emptyList(),
    val programs: List<ItemDecision> = emptyList(),
    val activities: List<ItemDecision> = emptyList(),
    val merges: List<MergeDecision> = emptyList(),
    val noImages: NoImages = NoImages(),
    val publishEmptyPrograms: Boolean = false,
)

// 옛 조직 하나에 대한 결정. group · organizationId는 둘 가운데 하나만 쓰고, kind · parentId는 새로 만들 때만 쓰인다.
// group: 묶음일 뿐인 옛 조직("연합동아리" · "대한민국")이라 만들지 않고, 그 아래에서 새로 만드는 조직의 종류로만 쓴다.
// organizationId: 이 조직으로 맞춘다(사람 확인 목록을 푼 결과. 새로 만들어야 하면 어드민에서 만든 뒤 그 id를 적는다).
// kind: 새로 만들 때의 종류(옛 DB에는 종류가 없다). parentId: 새로 만들 때 붙일 기존 상위 조직(옛 상위 대신. 센터는 대학 아래처럼)
data class OrganizationDecision(
    val legacyId: Long,
    val group: OrganizationKind? = null,
    val organizationId: OrganizationId? = null,
    val kind: OrganizationKind? = null,
    val parentId: OrganizationId? = null,
)

// 옛 프로그램 · 활동 하나에 대한 결정. exclude는 수집 기준에 어긋나 빼는 까닭, review는 사람이 확인할 까닭이다.
// include는 활동에만 쓴다: 게시하지 않은 초안이지만 사람이 보고 가져오기로 한 것
data class ItemDecision(
    val legacyId: Long,
    val exclude: String? = null,
    val review: String? = null,
    val include: Boolean = false,
)

// 여러 옛 활동을 한 활동의 구분 항목으로 합치는 결정(#240). 옛 DB에는 구분이 없어 트랙마다 활동이 따로 있었다.
// name은 합친 활동의 이름, trackGroup은 묶음의 종류와 이름("트랙" · "과정"), tracks는 구성원(옛 활동)과 그 항목 이름이다(적은 순서가 항목 순서).
// officialUrl · applyUrl은 합친 활동의 링크다(링크는 항목이 덮어쓸 수 없다). 없으면 구성원의 값이 모두 같을 때만 그 값을 쓴다
data class MergeDecision(
    val name: String,
    val trackGroup: MergeTrackGroup,
    val tracks: List<MergeTrack>,
    val officialUrl: String? = null,
    val applyUrl: String? = null,
)

data class MergeTrackGroup(val label: TrackGroupLabel, val name: String)

// importedActivityId: 이전 실행이 이 옛 활동을 따로 만든 활동의 id(적용 결과 파일의 id). 그 활동이 그대로 있으면 지우고 합친다.
// 가져오기는 만든 활동에 표시를 남기지 않으므로 이 id 없이는 지우지 않는다
data class MergeTrack(val legacyId: Long, val name: String, val importedActivityId: ActivityId? = null)

data class NoImages(val organizations: Set<Long> = emptySet(), val programs: Set<Long> = emptySet())

// 입력 폴더의 이미지 파일 하나. 크기와 종류는 읽는 쪽(adaptor)이 파일 머리에서 잰다
class LegacyImage(val bytes: ByteArray, val contentType: String, val extension: String, val width: Int, val height: Int)

enum class LegacyOutcome {
    CREATED, // 새로 만든다(미리 보기에서는 만들 것)
    EXISTING, // 이미 있어 그대로 둔다(조직은 기존 조직에 맞춤, 다시 돌린 프로그램 · 활동)
    EXCLUDED, // 수집 기준에 어긋나 뺀다
    REVIEW, // 사람 확인
    SKIPPED, // 가져오지 않는다(초안, 묶음 조직, 프로그램이 없는 조직, 위쪽이 빠진 항목)
    MERGED, // 다른 옛 활동과 합쳐 한 활동의 구분 항목이 된다(id는 합친 활동)
    DELETED, // 이전 실행이 따로 만든 활동을 지운다(합친 활동으로 옮김, 미리 보기는 지울 것)
}

// 옛 항목 하나의 결과. id는 새 서버의 id이고 미리 보기에서 만들 것은 null이다(적용 결과 파일이 옛 id → 새 id 대응표다).
// detail은 그렇게 된 까닭(맞춘 규칙, 뺀 까닭), notes는 옮기지 못한 칸이다
data class LegacyLine(
    val legacyId: Long,
    val name: String,
    val outcome: LegacyOutcome,
    val id: UUID?,
    val detail: String?,
    val notes: List<String> = emptyList(),
)

// 합치기 하나의 결과(#240). outcome은 CREATED(합친 활동을 만듦) · EXISTING(이미 있음) · REVIEW · SKIPPED이고
// id는 합친 활동이다. detail은 만든 구분의 요약이나 까닭, notes는 옮기지 못한 칸이다(구성원의 것은 항목 이름을 앞에 붙인다)
data class LegacyMergeLine(
    val name: String,
    val legacyIds: List<Long>,
    val outcome: LegacyOutcome,
    val id: UUID?,
    val detail: String?,
    val notes: List<String> = emptyList(),
)

// 한 번 돌린 결과. 미리 보기와 적용이 같은 모양이다. merges는 합치기, deleted는 합치며 지운(미리 보기는 지울) 따로 들어가 있던 활동,
// schedules는 만든 활동의 일정 수, tags는 새로 만든 태그 이름, images는 올린(미리 보기는 올릴) 파일의 저장소 키다
data class LegacyImportReport(
    val applied: Boolean,
    val organizations: List<LegacyLine>,
    val programs: List<LegacyLine>,
    val activities: List<LegacyLine>,
    val merges: List<LegacyMergeLine>,
    val deleted: List<LegacyLine>,
    val schedules: Int,
    val tags: List<String>,
    val images: List<String>,
) {
    // 로그 한 줄: 종류마다 결과별 개수
    fun summary(): String = listOf("organizations" to organizations, "programs" to programs, "activities" to activities)
        .joinToString(" · ") { (name, lines) ->
            val counts = lines.groupingBy { it.outcome }.eachCount().toSortedMap()
            "$name ${counts.entries.joinToString(" ") { "${it.key.name.lowercase()}=${it.value}" }}"
        } + " · merges created=${merges.count { it.outcome == LegacyOutcome.CREATED }}" +
        " · deleted=${deleted.size} · schedules=$schedules · tags created=${tags.size} · images=${images.size}"
}
