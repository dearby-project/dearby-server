package io.wid.dearby.application.profile

import io.wid.dearby.application.profile.required.ProfileRepository
import io.wid.dearby.application.user.UserService
import io.wid.dearby.domain.AuthenticationFailedException
import io.wid.dearby.domain.ConflictException
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.NotFoundException
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.profile.HandleProblem
import io.wid.dearby.domain.profile.HandleRules
import io.wid.dearby.domain.profile.Profile
import io.wid.dearby.domain.profile.ProfileFields
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.OffsetDateTime

// 프로필(docs/api/profile.md): 내 프로필 만들기·고치기(보낸 칸만, 핸들 포함), 핸들 사용 가능 확인, 핸들로 다른 사람 프로필 찾기.
// user와 따로 둔 도메인이다. user는 이 클래스를 모르고, 여기서는 계정이 있는지와 가입 시각만 UserService로 읽는다(한 방향).
// 처음에는 프로필이 없다. 가입할 때 만들지 않고 사용자가 핸들과 이름을 넣어 만든다(2026-11-09 사용자 결정).
// 핸들을 바꾸면 옛 핸들은 바로 풀린다. 옛 핸들 기록은 두지 않는다(2026-11-09 사용자 결정)
@Service
class ProfileService(private val profileRepository: ProfileRepository, private val userService: UserService) {

    /**
     * 내 프로필과 가입 시각.
     * @throws AuthenticationFailedException 토큰은 맞지만 계정이 지워졌을 때
     * @throws NotFoundException 아직 프로필을 만들지 않았을 때(PROFILE_NOT_FOUND)
     */
    @Throws(AuthenticationFailedException::class, NotFoundException::class)
    @Transactional(readOnly = true)
    fun myProfile(userId: UserId): MyProfile {
        val joinedAt = joinedAt(userId)
        val profile = profileRepository.find(userId) ?: throw ProfileErrors.notFound("No profile for user $userId")
        return MyProfile(profile, joinedAt)
    }

    /**
     * 프로필을 처음 만든다. 핸들 규칙은 바꾸기와 같다.
     * @throws AuthenticationFailedException 계정이 지워졌을 때
     * @throws ConflictException 이미 프로필이 있을 때(PROFILE_ALREADY_EXISTS), 다른 사람이 그 핸들을 쓰고 있을 때(HANDLE_TAKEN)
     * @throws InvalidInputException 핸들 형식이 틀렸거나(HANDLE_INVALID) 예약어일 때(HANDLE_RESERVED), 항목이 규칙에 맞지 않을 때
     */
    @Throws(AuthenticationFailedException::class, ConflictException::class, InvalidInputException::class)
    @Transactional
    fun create(userId: UserId, handle: String, fields: ProfileFields): MyProfile {
        val joinedAt = joinedAt(userId)
        if (profileRepository.find(userId) != null) throw ProfileErrors.alreadyExists(userId)
        val profile = Profile(userId, usableHandle(handle), fields.normalized())
        profileRepository.create(profile)
        return MyProfile(profile, joinedAt)
    }

    /**
     * 보낸 칸만 바꾼다(ProfilePatch에서 null인 칸은 그대로). 항목 규칙은 지금 항목에 보낸 칸을 합친 결과에 적용한다.
     * 핸들을 보냈고 지금 핸들과 다르면 바꾼다. 옛 핸들은 바로 풀려 다른 사람이 쓸 수 있다.
     * 프로필 행을 잠가 같은 사용자의 고치기가 겹치지 않게 하고, 핸들과 다른 칸을 한 트랜잭션에서 바꾼다. 바뀐 것이 없으면 쓰지 않는다.
     * @throws AuthenticationFailedException 계정이 지워졌을 때
     * @throws NotFoundException 아직 프로필을 만들지 않았을 때(PROFILE_NOT_FOUND)
     * @throws InvalidInputException 핸들 형식이 틀렸거나(HANDLE_INVALID) 예약어일 때(HANDLE_RESERVED), 항목이 규칙에 맞지 않을 때
     * @throws ConflictException 다른 사람이 그 핸들을 쓰고 있을 때(HANDLE_TAKEN)
     */
    @Throws(
        AuthenticationFailedException::class,
        NotFoundException::class,
        InvalidInputException::class,
        ConflictException::class,
    )
    @Transactional
    fun patch(userId: UserId, profilePatch: ProfilePatch): MyProfile {
        val joinedAt = joinedAt(userId)
        val newHandle = profilePatch.handle?.let(::usableHandle)
        val currentHandle =
            profileRepository.lockHandle(userId) ?: throw ProfileErrors.notFound("No profile for user $userId")
        val currentFields = load(userId).fields
        val fields = profilePatch.applyTo(currentFields).normalized()
        if (newHandle != null && newHandle != currentHandle) profileRepository.updateHandle(userId, newHandle)
        if (fields != currentFields) profileRepository.updateFields(userId, fields)
        return MyProfile(load(userId), joinedAt)
    }

    // 핸들을 쓸 수 있으면 null. 형식·예약어를 먼저 보고, 다른 사람의 지금 핸들이면 TAKEN. 내 지금 핸들은 쓸 수 있다.
    // 프로필이 없어도 부를 수 있다(만들기 화면)
    @Transactional(readOnly = true)
    fun checkHandle(userId: UserId, handle: String): HandleProblem? {
        val normalized = HandleRules.normalize(handle)
        HandleRules.problemOf(normalized)?.let { return it }
        val owner = profileRepository.findByHandle(normalized)?.userId
        return HandleProblem.TAKEN.takeIf { owner != null && owner != userId }
    }

    /**
     * 지금 그 핸들을 쓰는 프로필.
     * @throws NotFoundException 그 핸들의 프로필이 없을 때(PROFILE_NOT_FOUND): 프로필을 만들지 않았거나 계정을 지웠거나
     *   바꾸기 전의 옛 핸들
     */
    @Throws(NotFoundException::class)
    @Transactional(readOnly = true)
    fun findByHandle(handle: String): Profile {
        val normalized = HandleRules.normalize(handle)
        return profileRepository.findByHandle(normalized)
            ?: throw ProfileErrors.notFound("No profile for handle $normalized")
    }

    // 가입 시각은 user가 공개한 기능으로 읽는다. 계정이 지워졌으면 AuthenticationFailedException(401)
    private fun joinedAt(userId: UserId): OffsetDateTime = userService.createdAt(userId)

    // 형식·예약어를 확인한 소문자 핸들
    private fun usableHandle(raw: String): String {
        val handle = HandleRules.normalize(raw)
        HandleRules.problemOf(handle)?.let { throw ProfileErrors.handle(it, handle) }
        return handle
    }

    // 같은 트랜잭션에서 방금 쓰고 잠근 행이라 없을 수 없다
    private fun load(userId: UserId): Profile = checkNotNull(profileRepository.find(userId)) { "No profile: $userId" }
}
