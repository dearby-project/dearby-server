package io.wid.dearby.domain.activity

/**
 * 접속 링크를 보는 사람(계약 "장소와 온라인"): 링크는 기본적으로 확정된 참가자에게만 보이고, 다른 방문자에게는 "온라인"이라고만 보인다.
 * - all: 대상과 상관없이 모두 본다. 그 활동을 고칠 수 있는 사람(호스트 · 운영자, activity.edit)과 "모두에게 공개"로 바꾼 활동의 누구나.
 *   고칠 수 있는 사람이 늘 보므로 편집 화면이 받은 응답을 그대로 다시 저장해도 링크가 지워지지 않는다
 * - tracks: 확정된 참가자가 속한 구분 항목(확정된 참가자가 아니면 null). 대상 트랙이 있는 일정 · 항목은 그 대상에 드는 참가자만 본다
 * - applicantTracks: 선발이 남은 지원자가 고른 구분 항목(아니면 null). 선발 일정(온라인 시험 · 화상 면접)의 링크만 본다
 *   (캘린더 구독 주소가 지원자의 선발 일정에 링크를 싣는 것과 같다, docs/api/calendar-feed.md)
 */
data class LinkViewer(val all: Boolean, val tracks: Set<TrackId>?, val applicantTracks: Set<TrackId>? = null) {
    companion object {
        // 고칠 수 있는 사람(만들기 · 고치기 응답은 이 사람만 받는다)
        val EDITOR = LinkViewer(true, null)

        // editor는 그 활동의 activity.edit이 있는지, participantTracks는 확정된 참가자의 구분 항목(확정되지 않았으면 null),
        // applicantTracks는 선발이 남은 지원자의 구분 항목(아니면 null)
        fun of(
            activity: Activity,
            editor: Boolean,
            participantTracks: Collection<TrackId>?,
            applicantTracks: Collection<TrackId>? = null,
        ) = LinkViewer(editor || activity.onlineLinksPublic, participantTracks?.toSet(), applicantTracks?.toSet())
    }
}

/**
 * 대상(target)이 붙은 일정 · 시간표 항목의 접속 링크가 그 사람에게 보이는지. 대상이 여럿이면 모두에 드는 참가자만 본다(TrackTarget.matches).
 * 골라 담기 구분의 항목은 속한 사람이 없으므로 보지 않는다(확정된 참가자 모두). 호스트가 배정하는 구분에서 아직 배정받지 않은 참가자는
 * 그 구분의 항목을 붙인 링크를 보지 못한다. selection이면 선발 일정이라 선발이 남은 지원자도 본다
 */
fun Activity.showsLink(target: TrackTarget, viewer: LinkViewer, selection: Boolean = false): Boolean {
    if (viewer.all) return true
    val mine = viewer.tracks ?: viewer.applicantTracks?.takeIf { selection } ?: return false
    val pick = trackGroups.filter { it.mode == TrackMode.PICK }.flatMap { group -> group.tracks.map { it.id } }.toSet()
    return TrackTarget(target.trackIds.filter { it !in pick }).matches(mine, groupOfTrack())
}

// 그 사람에게 접속 링크가 보이는 일정의 id(일정의 대상은 그 일정이 든 일정그룹의 대상이다)
fun Activity.linkVisibleSchedules(viewer: LinkViewer): Set<ScheduleId> = scheduleGroups.flatMap { group ->
    group.schedules.filter { showsLink(group.target, viewer, it.phase == SchedulePhase.SELECTION) }.map { it.id }
}.toSet()
