package io.wid.dearby.adaptor.geocoding

import java.time.Duration

// 바깥 장소 API 결과를 잠시 들고 있는 작은 LRU 캐시(Nominatim 이용 정책의 "결과를 캐시할 것", 도로명주소 호출 수 줄이기).
// 못 찾은 결과(null)도 담는다. 서버 메모리에만 있다
internal class ExpiringCache<K : Any, V>(private val ttl: Duration, private val maxSize: Int) {
    private class Entry<V>(val value: V, val at: Long)

    private val entries = object : LinkedHashMap<K, Entry<V>>(INITIAL_CAPACITY, LOAD_FACTOR, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, Entry<V>>?) = size > maxSize
    }

    // 들고 있으면 그 값, 없거나 낡았으면 load를 불러 담은 값. load가 예외를 던지면 담지 않는다
    fun get(key: K, load: () -> V): V {
        val now = System.currentTimeMillis()
        synchronized(entries) {
            entries[key]?.takeIf { now - it.at < ttl.toMillis() }?.let { return it.value }
        }
        val value = load()
        synchronized(entries) { entries[key] = Entry(value, now) }
        return value
    }

    private companion object {
        const val INITIAL_CAPACITY = 64
        const val LOAD_FACTOR = 0.75f
    }
}
