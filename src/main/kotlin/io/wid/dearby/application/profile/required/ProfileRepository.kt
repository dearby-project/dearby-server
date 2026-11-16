package io.wid.dearby.application.profile.required

import io.wid.dearby.domain.AuthenticationFailedException
import io.wid.dearby.domain.ConflictException
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.profile.Profile
import java.time.OffsetDateTime

// 프로필 집합(profiles와 소셜 링크 profile_social_links·링크 profile_links·연락처 profile_contacts) 저장소. 구현은 adaptor/persistence.
// 불러올 때 디스코드 연락처는 연결된 디스코드 계정(user_identities)의 사용자 이름을 읽어 채운다(#49). user의 행은 읽기만 하고 바꾸지 않는다
interface ProfileRepository {

    // 내 프로필. 탈퇴한 계정의 프로필과 내용을 파기한 프로필은 찾지 않는다(아래 찾기 모두 같다, #22)
    fun find(userId: UserId): Profile?

    // 고치기 전에 프로필 행을 잠그고(select for update) 소셜 링크·링크·연락처와 함께 읽는다. 트랜잭션이 끝날 때까지 같은 프로필의 다른 고치기는 기다린다
    fun findForUpdate(userId: UserId): Profile?

    // 지금 그 핸들을 쓰는 프로필. 핸들은 소문자로 바꾼 값을 넘긴다
    fun findByHandle(handle: String): Profile?

    // 지금 그 핸들을 쓰는 사용자(핸들 사용 중 확인). 핸들은 소문자로 바꾼 값을 넘긴다. 탈퇴한 계정의 프로필도 2년 동안 핸들을 쥔다
    fun findUserIdByHandle(handle: String): UserId?

    /**
     * 프로필과 소셜 링크·링크·연락처를 만든다. 만든 시각·고친 시각은 profile.createdAt.
     * @throws ConflictException 이미 프로필이 있을 때(PROFILE_ALREADY_EXISTS), 다른 사람이 그 핸들을 쓰고 있을 때(HANDLE_TAKEN)
     * @throws AuthenticationFailedException 계정이 지워졌을 때(사용자 FK 위반)
     */
    @Throws(ConflictException::class, AuthenticationFailedException::class)
    fun create(profile: Profile)

    /**
     * 프로필 행을 바꾸고 소셜 링크·링크·연락처는 지우고 다시 넣는다. findForUpdate로 잠근 프로필을 넘기고 고친 시각은 application이 넘긴다.
     * @throws ConflictException 다른 사람이 그 사이 같은 핸들을 가져갔을 때(HANDLE_TAKEN)
     */
    @Throws(ConflictException::class)
    fun update(profile: Profile, updatedAt: OffsetDateTime)

    // 아직 내용을 파기하지 않은 프로필 가운데 before 전에 탈퇴한 계정의 사진 키(destroyWithdrawnBefore가 비울 키)
    fun findWithdrawnImageKeys(before: OffsetDateTime): List<String>

    // before 전에 탈퇴한 계정의 프로필 내용(이름·실명·직업·소개·사진 키·소셜 링크·링크·연락처)을 파기하고 파기 시각(at)을 찍는다. 행은 핸들을 쥔 채 남는다.
    // 파기한 프로필 수를 돌려준다(이미 파기한 프로필은 빠진다)
    fun destroyWithdrawnBefore(before: OffsetDateTime, at: OffsetDateTime): Int
}
