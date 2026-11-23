package io.wid.dearby.adaptor.web.v1.collection

import io.wid.dearby.application.profile.ProfileService
import org.springframework.stereotype.Component
import java.util.UUID

// 운영자 화면 응답의 "사람"(결정 · 라벨 · 적용 · 요청한 운영자)을 지금 프로필의 핸들 · 닉네임으로 채운다. 프로필이 없거나 탈퇴했으면 빠진다(People.of가 null 칸으로 돌려준다)
@Component
class CollectionPeople(private val profileService: ProfileService) {

    fun of(ids: Iterable<UUID?>): People = People(
        ids.filterNotNull().distinct().mapNotNull { id ->
            profileService.findProfile(id)?.let { id to PersonResponse(id, it.handle, it.name) }
        }.toMap(),
    )
}
