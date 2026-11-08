package io.wid.dearby.application.profile

import io.wid.dearby.application.profile.required.HandleHistoryRepository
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
import java.time.ZoneOffset

// 프로필(docs/api/profile.md): 내 프로필 만들기·고치기·핸들 바꾸기, 핸들 사용 가능 확인, 핸들로 다른 사람 프로필 찾기.
// user와 따로 둔 도메인이다. user는 이 클래스를 모르고, 여기서는 계정이 있는지와 가입 시각만 UserService로 읽는다(한 방향).
// 처음에는 프로필이 없다. 가입할 때 만들지 않고 사용자가 핸들과 이름을 넣어 만든다(2026-11-09 사용자 결정)
@Service
class ProfileService(
    private val profileRepository: ProfileRepository,
    private val handleHistoryRepository: HandleHistoryRepository,
    private val userService: UserService,
) {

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
     * @throws ConflictException 이미 프로필이 있을 때(PROFILE_ALREADY_EXISTS), 그 핸들을 쓸 수 없을 때(HANDLE_TAKEN):
     *   다른 사람의 지금 핸들이거나 다른 사람이 30일 안에 놓은 옛 핸들
     * @throws InvalidInputException 핸들 형식이 틀렸거나(HANDLE_INVALID) 예약어일 때(HANDLE_RESERVED), 항목이 규칙에 맞지 않을 때
     */
    @Throws(AuthenticationFailedException::class, ConflictException::class, InvalidInputException::class)
    @Transactional
    fun create(userId: UserId, handle: String, fields: ProfileFields): MyProfile {
        val joinedAt = joinedAt(userId)
        if (profileRepository.find(userId) != null) throw ProfileErrors.alreadyExists(userId)
        val profile = Profile(userId, usableHandle(handle), fields.normalized())
        profileRepository.create(profile)
        checkHistoryAfterWrite(userId, profile.handle)
        return MyProfile(profile, joinedAt)
    }

    /**
     * 핸들 밖의 항목을 통째로 저장한다. 보내지 않은 선택 항목은 지운다.
     * @throws AuthenticationFailedException 계정이 지워졌을 때
     * @throws NotFoundException 아직 프로필을 만들지 않았을 때(PROFILE_NOT_FOUND)
     * @throws InvalidInputException 항목이 규칙에 맞지 않을 때
     */
    @Throws(AuthenticationFailedException::class, NotFoundException::class, InvalidInputException::class)
    @Transactional
    fun update(userId: UserId, fields: ProfileFields): MyProfile {
        val joinedAt = joinedAt(userId)
        if (!profileRepository.updateFields(userId, fields.normalized())) {
            throw ProfileErrors.notFound("No profile for user $userId")
        }
        return MyProfile(load(userId), joinedAt)
    }

    /**
     * 핸들을 바꾼다. 지금 핸들과 같으면 그대로 둔다. 놓은 핸들은 30일 동안 기록에 남아 그 핸들로 찾으면 새 프로필을 주고
     * 다른 사람은 쓰지 못한다. 프로필 행을 잠가 같은 사용자의 바꾸기가 겹치지 않게 한다.
     * @throws AuthenticationFailedException 계정이 지워졌을 때
     * @throws NotFoundException 아직 프로필을 만들지 않았을 때(PROFILE_NOT_FOUND)
     * @throws InvalidInputException 핸들 형식이 틀렸거나(HANDLE_INVALID) 예약어일 때(HANDLE_RESERVED)
     * @throws ConflictException 그 핸들을 쓸 수 없을 때(HANDLE_TAKEN)
     */
    @Throws(
        AuthenticationFailedException::class,
        NotFoundException::class,
        InvalidInputException::class,
        ConflictException::class,
    )
    @Transactional
    fun changeHandle(userId: UserId, handle: String): MyProfile {
        val joinedAt = joinedAt(userId)
        val newHandle = usableHandle(handle)
        val current =
            profileRepository.lockHandle(userId) ?: throw ProfileErrors.notFound("No profile for user $userId")
        if (newHandle != current) {
            handleHistoryRepository.save(current, userId, now())
            profileRepository.updateHandle(userId, newHandle)
            checkHistoryAfterWrite(userId, newHandle)
        }
        return MyProfile(load(userId), joinedAt)
    }

    // 핸들을 쓸 수 있으면 null. 형식·예약어를 먼저 보고, 다른 사람의 지금 핸들이거나 다른 사람이 30일 안에 놓은 옛 핸들이면 TAKEN.
    // 내 지금 핸들과 내가 30일 안에 놓은 옛 핸들은 쓸 수 있다. 프로필이 없어도 부를 수 있다(만들기 화면)
    @Transactional(readOnly = true)
    fun checkHandle(userId: UserId, handle: String): HandleProblem? {
        val normalized = HandleRules.normalize(handle)
        HandleRules.problemOf(normalized)?.let { return it }
        val owner = profileRepository.findByHandle(normalized)?.userId
            ?: handleHistoryRepository.findOwner(normalized, blockStart())
        return HandleProblem.TAKEN.takeIf { owner != null && owner != userId }
    }

    /**
     * 핸들로 찾은 프로필. 30일 안에 놓인 옛 핸들이면 주인의 지금 프로필을 준다(돌려준 핸들이 요청과 다르다).
     * @throws NotFoundException 그 핸들의 프로필이 없을 때(PROFILE_NOT_FOUND): 프로필을 만들지 않았거나 계정을 지웠거나
     *   놓은 지 30일이 지난 옛 핸들
     */
    @Throws(NotFoundException::class)
    @Transactional(readOnly = true)
    fun findByHandle(handle: String): Profile {
        val normalized = HandleRules.normalize(handle)
        return profileRepository.findByHandle(normalized)
            ?: handleHistoryRepository.findOwner(normalized, blockStart())?.let(profileRepository::find)
            ?: throw ProfileErrors.notFound("No profile for handle $normalized")
    }

    // 가입 시각은 user가 공개한 기능으로 읽는다. 계정이 지워졌으면 AuthenticationFailedException(401)
    private fun joinedAt(userId: UserId): OffsetDateTime = userService.summary(userId).createdAt

    // 형식·예약어를 확인한 소문자 핸들
    private fun usableHandle(raw: String): String {
        val handle = HandleRules.normalize(raw)
        HandleRules.problemOf(handle)?.let { throw ProfileErrors.handle(it, handle) }
        return handle
    }

    // 핸들을 쓴(insert·update) 뒤에 그 핸들이 다른 사람이 30일 안에 놓은 옛 핸들인지 본다. 쓰기 전에 보면 옛 주인이 막 놓는 중일 때
    // 그 기록이 아직 커밋되지 않아 지나칠 수 있다. 쓰기는 유일 키에서 옛 주인의 트랜잭션이 끝나기를 기다리므로 그 뒤에 도는 이 조회에는
    // 커밋된 기록이 보인다(READ COMMITTED). 걸리면 예외로 트랜잭션을 되돌린다. 내가 놓았던 핸들을 되찾은 것이면 기록을 지운다
    private fun checkHistoryAfterWrite(userId: UserId, handle: String) {
        when (handleHistoryRepository.findOwner(handle, blockStart())) {
            null -> Unit
            userId -> handleHistoryRepository.delete(handle, userId)
            else -> throw ProfileErrors.handle(HandleProblem.TAKEN, handle)
        }
    }

    // 같은 트랜잭션에서 방금 쓰고 잠근 행이라 없을 수 없다
    private fun load(userId: UserId): Profile = checkNotNull(profileRepository.find(userId)) { "No profile: $userId" }

    private fun now(): OffsetDateTime = OffsetDateTime.now(ZoneOffset.UTC)

    // 이 시각 뒤에 놓인 옛 핸들은 아직 막혀 있다
    private fun blockStart(): OffsetDateTime = now().minus(HandleRules.REUSE_BLOCK)
}
