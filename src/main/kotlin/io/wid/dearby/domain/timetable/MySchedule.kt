package io.wid.dearby.domain.timetable

import io.wid.dearby.domain.activity.Activity
import io.wid.dearby.domain.activity.TrackId

// "내 일정"의 한 줄(계약 "활동의 시간표"의 내 일정, "내 시간표"): 내 항목이거나, 아직 고르지 않은 시간대다
sealed interface MyEntry {
    val start: DayTime
    val end: DayTime
}

// 내 항목: 공통 항목, 내가 속한 구분 항목의 항목, 내가 담은 항목. picked는 담은 항목인지, overlapping은 내 다른 항목과 시간이 겹치는지
// (계약 "같은 시간에 여러 항목을 담았으면 나란히 보여 주고 겹친다고 표시")
data class MyItem(val item: TimetableItem, val picked: Boolean, val overlapping: Boolean) : MyEntry {
    override val start: DayTime get() = item.start
    override val end: DayTime get() = item.end
}

// 아직 고르지 않은 시간대: 같은 시간에 나란히 열리는 골라 담는 항목이 count개 있고 그 가운데 아무것도 담지 않았다.
// 고르는 화면("전체")이 아닌 곳에는 그 항목들의 제목 · 대상 · 발표자를 내주지 않는다(계약): 몇 개인지와 시간만 든다
data class MyChoice(override val start: DayTime, override val end: DayTime, val count: Int) : MyEntry

object MySchedule {

    /**
     * 한 전체 시간(일정 하나나 활동)의 항목(items)에서 그 사람의 "내 일정"을 만든다. mine은 그 사람이 속한 구분 항목, picked는 담은 항목의 id다.
     *  · 그 사람이 대상인 항목(TimetableItem.appliesTo) 가운데 골라 담지 않는 항목(공통, 내 구분의 항목, 쉬는 시간)은 늘 내 항목이다.
     *  · 골라 담는 항목은 담은 것만 내 항목이다. 시간이 이어 겹치는 골라 담는 항목들을 한 시간대로 묶고, 그 시간대에서 아무것도 담지 않았으면
     *    고를 것이 남은 시간대(MyChoice)로 낸다.
     * 시작 순서로 돌려준다
     */
    fun of(
        activity: Activity,
        items: List<TimetableItem>,
        mine: Collection<TrackId>,
        picked: Set<TimetableItemId>,
    ): List<MyEntry> {
        val (pickable, fixed) = items.filter { it.appliesTo(activity, mine) }.partition { it.pickable(activity) }
        val own = fixed + pickable.filter { it.id in picked }
        val talks = own.filter { it.kind == TimetableItemKind.ITEM }
        val entries = own.map { item ->
            val overlapping = item.kind == TimetableItemKind.ITEM &&
                talks.any { it.id != item.id && it.start < item.end && item.start < it.end }
            MyItem(item, item.id in picked, overlapping)
        }
        val choices = slots(pickable).filter { slot -> slot.none { it.id in picked } }
            .map { slot -> MyChoice(slot.minOf { it.start }, slot.maxOf { it.end }, slot.size) }
        return (entries + choices).sortedBy { it.start }
    }

    // 시간이 이어 겹치는 항목끼리 묶은 시간대(시작 순서)
    private fun slots(items: List<TimetableItem>): List<List<TimetableItem>> {
        val slots = mutableListOf<MutableList<TimetableItem>>()
        var end: DayTime? = null
        items.sortedBy { it.start }.forEach { item ->
            val open = end?.takeIf { item.start < it }
            if (open == null) slots += mutableListOf(item) else slots.last() += item
            end = if (open == null || item.end > open) item.end else open
        }
        return slots
    }
}
