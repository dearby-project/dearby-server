package io.wid.dearby.application.project

import io.wid.dearby.application.project.required.AppLinkResolver
import io.wid.dearby.application.project.required.AppStoreConnectAppLister
import io.wid.dearby.application.project.required.AppStoreConnectApps
import io.wid.dearby.application.project.required.ConsoleItem
import io.wid.dearby.application.project.required.GooglePlayApp
import io.wid.dearby.application.project.required.GooglePlayAppLister
import io.wid.dearby.application.project.required.GooglePlayAuthorization
import io.wid.dearby.application.project.required.ProjectRepository
import io.wid.dearby.application.upload.AttachedFile
import io.wid.dearby.application.upload.FileChange
import io.wid.dearby.application.upload.UploadService
import io.wid.dearby.application.verification.VerifiedItemService
import io.wid.dearby.domain.AuthenticationFailedException
import io.wid.dearby.domain.ConflictException
import io.wid.dearby.domain.ForbiddenException
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.NotFoundException
import io.wid.dearby.domain.Retention
import io.wid.dearby.domain.ServiceUnavailableException
import io.wid.dearby.domain.TooManyRequestsException
import io.wid.dearby.domain.UnprocessableException
import io.wid.dearby.domain.UpstreamFailedException
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.project.AppLinkType
import io.wid.dearby.domain.project.AppSource
import io.wid.dearby.domain.project.GitHubRepository
import io.wid.dearby.domain.project.Project
import io.wid.dearby.domain.project.ProjectId
import io.wid.dearby.domain.project.RelatedApp
import io.wid.dearby.domain.upload.UploadId
import io.wid.dearby.domain.upload.UploadPurpose
import io.wid.dearby.domain.verification.VerifiedItem
import io.wid.dearby.domain.verification.VerifiedSource
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.net.URI
import java.net.URISyntaxException
import java.time.Duration
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

// 프로젝트(docs/api/project.md): 내 목록·만들기·하나 보기·고치기(통째)·지우기와 관련 앱 미리 보기.
// 2026-11-09 사용자 결정: 프로젝트는 user·profile과 별개 도메인이고 주인 사용자만 참조한다. 다른 사람에게 보이기는 명함 도메인 뒤에 붙인다.
// 관련 앱 링크는 종류(주소의 호스트)마다 AppLinkResolver 구현 하나가 맡고, 종류로 고르는 곳은 AppLinkResolvers 하나다.
// 만들기·고치기에는 @Transactional을 붙이지 않는다: App Store 조회는 네트워크라 트랜잭션 밖에서 끝내고,
// 프로젝트와 딸린 행은 저장소(ProjectRepository.create·replace)가 한 트랜잭션으로 쓴다. 올린 앱 아이콘(#130)은
// UploadService.attachAndSave가 트랜잭션 밖에서 붙이고 저장소 쓰기를 감싼다(조회와 기록 남기기는 그 밖에서 한 번만 한다).
// 확인 값(관련 앱의 appSource, 저장소의 verified)은 서버가 바깥에서 받아 돌려준 목록의 기록(VerifiedItemService, #82)으로만 정한다.
// 본문에 실려 온 값은 읽지 않는다. 저장소의 역할과 기여 수(#84)도 서버가 GitHub에서 받은 기록으로만 정한다
// (GitHubRepository.decidedBy·countedBy)
@Service
class ProjectService(
    private val projectRepository: ProjectRepository,
    private val appLinkResolvers: AppLinkResolvers,
    private val googlePlayAppLister: GooglePlayAppLister,
    private val appStoreConnectAppLister: AppStoreConnectAppLister,
    private val verifiedItemService: VerifiedItemService,
    private val uploadService: UploadService,
) {

    private val log = LoggerFactory.getLogger(javaClass)
    private val googlePlayImports = ConcurrentHashMap<UserId, ImportWindow>()
    private val appStoreConnectImports = ConcurrentHashMap<UserId, ImportWindow>()

    // 내 프로젝트(목록 순서는 만든 순서)
    @Transactional(readOnly = true)
    fun list(userId: UserId): List<Project> = projectRepository.findAllByUser(userId)

    /**
     * 프로젝트 하나. 주인, 또는 주인이 허용한 경우만 볼 수 있다(authorized, 허용은 아직 없어 지금은 주인만).
     * @throws NotFoundException 없는 프로젝트일 때
     * @throws ForbiddenException 다른 사용자의 프로젝트일 때
     */
    @Throws(NotFoundException::class, ForbiddenException::class)
    @Transactional(readOnly = true)
    fun get(userId: UserId, projectId: ProjectId): Project = authorized(userId, projectId)

    /**
     * 만들어 내 프로젝트 목록 맨 뒤에 둔다. 지우지 않은 프로젝트가 이미 Project.MAX_COUNT_PER_USER개면 만들지 않는다(#27).
     * @throws InvalidInputException 작업 기간의 끝이 시작보다 앞일 때, 관련 앱 주소가 틀렸을 때,
     * Google Play·웹 앱이나 App Store에서 찾지 못한 앱에 이름이 없을 때, 같은 앱·저장소가 두 번 들어 있을 때,
     * 두 앱에 같은 아이콘 업로드 id를 넣었을 때, 아이콘을 붙이지 못했을 때(UPLOAD_NOT_FOUND·UPLOAD_MISMATCH)
     * @throws ConflictException 프로젝트가 이미 상한만큼 있을 때(PROJECT_LIMIT_REACHED)
     * @throws UpstreamFailedException App Store 조회가 시간 초과·실패했을 때, 아이콘을 붙이다 저장소 호출이 실패했을 때
     * @throws AuthenticationFailedException 계정이 지워졌을 때
     * @throws ServiceUnavailableException 아이콘 업로드 id를 보냈는데 파일 저장소 설정이 없을 때(STORAGE_DISABLED)
     */
    @Throws(
        InvalidInputException::class,
        ConflictException::class,
        UpstreamFailedException::class,
        AuthenticationFailedException::class,
        ServiceUnavailableException::class,
    )
    fun create(userId: UserId, projectDraft: ProjectDraft): Project {
        val project = project(UUID.randomUUID(), userId, projectDraft, null)
        return uploadService.attachAndSave(userId, iconUploads(projectDraft)) { attached ->
            val withIcons = project.withUploadedIcons(projectDraft, attached)
            if (!projectRepository.create(withIcons, Project.MAX_COUNT_PER_USER)) {
                throw ConflictException(
                    "프로젝트는 ${Project.MAX_COUNT_PER_USER}개까지 만들 수 있습니다",
                    "Project limit reached: $userId",
                    PROJECT_LIMIT_REACHED,
                )
            }
            withIcons
        }
    }

    /**
     * 통째로 바꾼다(폼에서 빠진 관련 앱·저장소는 지운다). 이미 저장한 주소의 App Store 앱은 다시 조회하지 않는다:
     * 공개 조회로 채운 앱은 저장한 정보를 쓰고, 찾지 못해 이름만 넣은 앱은 Google Play·웹처럼 보낸 이름을 쓴다.
     * 스토어에서 내려간 앱이나 Apple 장애가 다른 칸을 고치는 일을 막지 않게 하려는 것이다.
     * 이미 확인 값으로 저장한 앱이 본문에 그대로 있으면 확인 값을 그대로 둔다. 저장소의 역할과 확인 여부는 기록으로
     * 정해지면 바꾸고(센 커밋과 PR이 둘 다 0이면 없앤다) 알 수 없으면 저장한 값을 그대로 둔다.
     * 저장소의 기여 수는 새로 센 기록에 숫자가 있는 칸만 바꾸고 나머지는 저장한 숫자를 그대로 둔다.
     * 관련 앱의 아이콘은 icon이 없으면 저장한 아이콘을 그대로 두고, 지우기면 떼고, 올린 아이콘이면 붙여 바꾼다(#130).
     * 아이콘은 주인 확인(authorized) 뒤에만 붙인다. 바꾸거나 떼거나 관련 앱째 뺀 올린 아이콘은 커밋 뒤 저장소에서 지운다(UploadService.discard).
     * @throws NotFoundException 없는 프로젝트일 때
     * @throws ForbiddenException 다른 사용자의 프로젝트일 때
     * @throws InvalidInputException 만들기와 같다
     * @throws UpstreamFailedException 새로 넣은 App Store 앱의 조회가 시간 초과·실패했을 때, 아이콘을 붙이다 저장소 호출이 실패했을 때
     * @throws ServiceUnavailableException 아이콘 업로드 id를 보냈는데 파일 저장소 설정이 없을 때(STORAGE_DISABLED)
     */
    @Throws(
        NotFoundException::class,
        ForbiddenException::class,
        InvalidInputException::class,
        UpstreamFailedException::class,
        ServiceUnavailableException::class,
    )
    fun update(userId: UserId, projectId: ProjectId, projectDraft: ProjectDraft): Project {
        val savedProject = authorized(userId, projectId)
        val project = project(projectId, userId, projectDraft, savedProject)
        var discarded = emptyList<String>()
        val saved = uploadService.attachAndSave(userId, iconUploads(projectDraft)) { attached ->
            val withIcons = project.withUploadedIcons(projectDraft, attached)
            // 인가 뒤에 다른 요청이 지웠으면 false
            if (!projectRepository.replace(withIcons)) throw notFound(projectId)
            discarded = uploadService.discard(savedProject.iconUrls(), withIcons.iconUrls())
            withIcons
        }
        uploadService.deleteDiscarded(discarded)
        return saved
    }

    /**
     * 지운다. 지운 프로젝트는 보이지 않고 30일 뒤 딸린 관련 앱·저장소와 함께 파기한다(#22).
     * @throws NotFoundException 없거나 이미 지운 프로젝트일 때
     * @throws ForbiddenException 다른 사용자의 프로젝트일 때
     */
    @Throws(NotFoundException::class, ForbiddenException::class)
    @Transactional
    fun delete(userId: UserId, projectId: ProjectId) {
        authorized(userId, projectId)
        if (!projectRepository.delete(userId, projectId, now())) throw notFound(projectId)
    }

    // 하루 한 번 파기(#22): 지운 지 30일 지난 프로젝트와 탈퇴한 지 30일 지난 계정의 프로젝트.
    // 관련 앱의 올린 아이콘은 지울 대기열에 넣는다(#167, 하루 작업의 끝에서 저장소에서 지운다)
    @Transactional
    fun destroyDeleted(at: OffsetDateTime) {
        val deletedBefore = at - Retention.DELETED_ITEM
        val withdrawnBefore = at - Retention.WITHDRAWN_CONTENT
        uploadService.discard(projectRepository.findIconUrlsToDestroy(deletedBefore, withdrawnBefore))
        val destroyed = projectRepository.destroy(deletedBefore, withdrawnBefore)
        log.info("Retention projects: destroyed {} projects", destroyed)
    }

    /**
     * 저장 전에 관련 앱 링크를 읽어 본다: 종류·저장할 주소와 App Store의 공개 정보(이름·아이콘·개발자, 조회되면 출시).
     * Google Play·웹과 App Store에서 찾지 못한 앱은 공개 정보 없이 종류와 주소만 준다(이름을 넣으면 저장할 수 있다).
     * @throws InvalidInputException 주소가 틀렸을 때
     * @throws UpstreamFailedException App Store 조회가 시간 초과·실패했을 때
     */
    @Throws(InvalidInputException::class, UpstreamFailedException::class)
    fun previewRelatedApp(url: String): RelatedAppPreview {
        val appLink = appLink(url)
        return RelatedAppPreview(appLink.appLinkType, appLink.url, appLink.appLinkResolver.lookup(appLink.url))
    }

    /**
     * 폼의 앱 추가에서 Play Console의 내 앱을 불러온다(#39): 구글 인가 code로 그 사용자가 접근할 수 있는 앱의 패키지 이름·이름·저장할 주소.
     * 목록은 저장하지 않고, 돌려주는 앱의 패키지 이름만 확인 기록으로 남긴다(#82). 고른 앱은 다른 Google Play 앱처럼 주소와 이름으로
     * 프로젝트에 넣고, 저장할 때 이 기록과 맞으면 Play Console로 불러온 앱이 된다.
     * @throws ServiceUnavailableException 설정이 비어 꺼져 있을 때(PROVIDER_DISABLED)
     * @throws InvalidInputException 허용하지 않은 redirectUri, 틀린 code(GOOGLE_PLAY_CODE_INVALID), 허용하지 않은 범위(GOOGLE_PLAY_SCOPE_MISSING)
     * @throws ForbiddenException 그 구글 계정에 Play Console 접근 권한이 없을 때(GOOGLE_PLAY_ACCESS_DENIED)
     * @throws TooManyRequestsException 한 사용자가 짧은 시간에 너무 자주 불렀을 때, 구글의 호출 한도에 걸렸을 때(GOOGLE_PLAY_RATE_LIMITED)
     * @throws UpstreamFailedException 구글이 응답하지 않거나 예상하지 못한 오류를 냈을 때
     */
    @Throws(
        ServiceUnavailableException::class,
        InvalidInputException::class,
        ForbiddenException::class,
        TooManyRequestsException::class,
        UpstreamFailedException::class,
    )
    fun listGooglePlayApps(userId: UserId, googlePlayAuthorization: GooglePlayAuthorization): List<GooglePlayApp> {
        countImport(googlePlayImports, userId) {
            TooManyRequestsException(
                "Play Console 불러오기를 너무 자주 시도했습니다. 잠시 뒤 다시 시도해 주세요",
                "Google Play import rate limited: $userId",
                GooglePlayAppLister.RATE_LIMITED,
            )
        }
        return googlePlayAppLister.list(googlePlayAuthorization).also { googlePlayApps ->
            verifiedItemService.record(
                userId,
                VerifiedSource.PLAY_CONSOLE,
                googlePlayApps.map { VerifiedItem(it.packageName) },
            )
        }
    }

    /**
     * 폼의 앱 추가에서 App Store Connect의 내 앱을 불러온다(#80): 사용자의 브라우저·기기가 .p8 키로 서명한 JWT로 그 키가 볼 수 있는 앱의
     * 번호·번들 ID·이름·저장할 주소(첫 쪽만). 목록은 저장하지 않고, 돌려주는 앱의 번호만 확인 기록으로 남긴다(#82).
     * 고른 앱은 다른 App Store 앱처럼 주소와 이름으로 프로젝트에 넣고, 저장할 때 이 기록과 맞으면 App Store Connect로 불러온 앱이 된다.
     * @throws InvalidInputException JWT가 받는 모양이 아닐 때(APP_STORE_CONNECT_TOKEN_INVALID)
     * @throws UnprocessableException Apple이 그 JWT를 받지 않았을 때(APP_STORE_CONNECT_TOKEN_REJECTED)
     * @throws TooManyRequestsException 한 사용자가 짧은 시간에 너무 자주 불렀을 때, Apple의 호출 한도에 걸렸을 때(APP_STORE_CONNECT_RATE_LIMITED)
     * @throws UpstreamFailedException Apple이 응답하지 않거나 예상하지 못한 오류를 냈을 때
     */
    @Throws(
        InvalidInputException::class,
        UnprocessableException::class,
        TooManyRequestsException::class,
        UpstreamFailedException::class,
    )
    fun listAppStoreConnectApps(userId: UserId, token: String): AppStoreConnectApps {
        countImport(appStoreConnectImports, userId) {
            TooManyRequestsException(
                "App Store Connect 불러오기를 너무 자주 시도했습니다. 잠시 뒤 다시 시도해 주세요",
                "App Store Connect import rate limited: $userId",
                AppStoreConnectAppLister.RATE_LIMITED,
            )
        }
        return appStoreConnectAppLister.list(token).also { appStoreConnectApps ->
            verifiedItemService.record(
                userId,
                VerifiedSource.APP_STORE_CONNECT,
                appStoreConnectApps.items.map { VerifiedItem(it.appId) },
            )
        }
    }

    // 호출마다 바깥(구글 토큰 엔드포인트, Apple)을 치므로 불러오기 종류마다 사용자별 횟수를 센다(틀린 code·JWT로 반복 호출하는 것을 막는다).
    // 메모리에만 세어 서버를 다시 띄우면 비워지고 인스턴스가 여럿이면 인스턴스마다 따로 센다(지금은 하나다). 지난 창은 맵이 커졌을 때만 치운다
    private fun countImport(
        imports: ConcurrentHashMap<UserId, ImportWindow>,
        userId: UserId,
        tooManyRequests: () -> TooManyRequestsException,
    ) {
        val now = Instant.now()
        if (imports.size > IMPORT_WINDOWS_TO_KEEP) {
            imports.values.removeIf { it.startedAt + IMPORT_WINDOW <= now }
        }
        var count = 1
        imports.compute(userId) { _, current ->
            if (current == null || current.startedAt + IMPORT_WINDOW <= now) {
                ImportWindow(now, 1)
            } else {
                count = current.count + 1
                current.copy(count = count)
            }
        }
        if (count > IMPORT_LIMIT) throw tooManyRequests()
    }

    // savedProject: 고치기에서 이미 저장한 프로젝트(만들기는 null). 관련 앱은 저장할 모양의 주소, 저장소는 소문자 이름으로 맞춰 본다.
    // 확인 기록은 항목마다 묻지 않고 출처마다 한 번씩(콘솔 둘, GitHub 목록, GitHub 기여 수) 모아 찾는다
    private fun project(
        projectId: ProjectId,
        userId: UserId,
        projectDraft: ProjectDraft,
        savedProject: Project?,
    ): Project {
        val savedApps = savedProject?.relatedApps.orEmpty().associateBy { it.url }
        val savedRepositories = savedProject?.gitHubRepositories.orEmpty().associateBy { it.fullName.lowercase() }
        val appLinks = projectDraft.relatedAppLinks.map { it to appLink(it.url) }
        val verifiedConsoleItems = verifiedConsoleItems(userId, appLinks.mapNotNull { it.second.consoleItem })
        val fullNames = projectDraft.gitHubRepositories.map { it.fullName }
        val verifiedRepositories = verifiedItemService.find(userId, VerifiedSource.GITHUB, fullNames)
        val countedRepositories = verifiedItemService.find(userId, VerifiedSource.GITHUB_CONTRIBUTION, fullNames)
        return Project(
            id = projectId,
            userId = userId,
            name = projectDraft.name,
            from = projectDraft.from,
            to = projectDraft.to,
            relatedApps = appLinks.map { (relatedAppLink, appLink) ->
                relatedApp(relatedAppLink, appLink, savedApps[appLink.url], verifiedConsoleItems)
            },
            gitHubRepositories = projectDraft.gitHubRepositories.map {
                val savedRepository = savedRepositories[it.fullName.lowercase()]
                val counted = countedRepositories[it.fullName]
                it.decidedBy(verifiedRepositories[it.fullName], counted, savedRepository)
                    .countedBy(counted, savedRepository)
            },
        )
    }

    // 공개 정보를 찾으면(App Store) 그 정보로, 아니면(Google Play·웹, App Store에서 찾지 못한 앱) 사용자가 넣은 이름으로 만든다(RelatedApp).
    // 이미 저장한 주소는 다시 조회하지 않는다. 공개 정보로 채운 앱(released가 있다)은 그 뒤 스토어에서 바뀌거나 내려가도 저장한 값 그대로이고,
    // 찾지 못해 이름만 넣은 앱은 그 뒤 출시돼도 공개 정보 없이 보낸 이름만 쓴다(저장한 정보 새로고침은 2단계, #26).
    // 넣은 방법: 이미 콘솔 값으로 저장한 앱은 그대로 두고, 아니면 이 사용자가 콘솔에서 받은 목록에 그 앱이 있었을 때(확인 기록)만 그 콘솔,
    // 없으면 직접 입력이다. 직접 입력으로 저장한 앱도 그 뒤 목록에서 받았으면 고칠 때 콘솔 값이 된다
    private fun relatedApp(
        relatedAppLink: RelatedAppLink,
        appLink: AppLink,
        savedApp: RelatedApp?,
        verifiedConsoleItems: Set<ConsoleItem>,
    ): RelatedApp {
        val appSource = savedApp?.appSource?.takeIf { it != AppSource.LINK }
            ?: appLink.consoleItem?.takeIf { it in verifiedConsoleItems }?.appSource
            ?: AppSource.LINK
        val relatedApp = savedApp?.takeIf { it.released != null }?.copy(appSource = appSource) ?: run {
            val appListing = if (savedApp == null) appLink.appLinkResolver.lookup(appLink.url) else null
            if (appListing != null) {
                RelatedApp.fromListing(appLink.appLinkType, appLink.url, appListing, appSource)
            } else {
                RelatedApp.fromName(appLink.appLinkType, appLink.url, relatedAppLink.name, appSource)
            }
        }
        // 아이콘(#130): 지우기면 없음, 이미 저장한 앱이면 저장한 아이콘(올린 아이콘, App Store 아이콘, 없음 그대로), 새 앱이면 조회한 아이콘.
        // 올린 아이콘은 붙인 뒤 withUploadedIcons가 넣는다
        return when {
            relatedAppLink.icon == FileChange.Remove -> relatedApp.withIcon(null)
            savedApp != null -> relatedApp.withIcon(savedApp.iconUrl)
            else -> relatedApp
        }
    }

    private fun Project.iconUrls() = relatedApps.map { it.iconUrl }

    // 관련 앱마다 올린 아이콘(APP_ICON)의 업로드 id. 같은 id가 두 앱에 있으면 attachAndSave가 400으로 막는다
    private fun iconUploads(projectDraft: ProjectDraft) = projectDraft.relatedAppLinks.mapNotNull { link ->
        (link.icon as? FileChange.Attach)?.let { it.uploadId to UploadPurpose.APP_ICON }
    }

    // 관련 앱(본문과 같은 순서)에 붙인 아이콘의 공개 주소를 넣는다. App Store 아이콘보다 먼저다
    private fun Project.withUploadedIcons(projectDraft: ProjectDraft, attached: Map<UploadId, AttachedFile>) = copy(
        relatedApps = relatedApps.zip(projectDraft.relatedAppLinks) { relatedApp, link ->
            (link.icon as? FileChange.Attach)?.let { relatedApp.withIcon(attached.getValue(it.uploadId).url) }
                ?: relatedApp
        },
    )

    // 본문의 콘솔 항목 가운데 이 사용자의 확인 기록에 있는 것. 콘솔마다 조회 한 번이다
    private fun verifiedConsoleItems(userId: UserId, consoleItems: List<ConsoleItem>): Set<ConsoleItem> = consoleItems
        .groupBy { it.appSource }
        .flatMap { (appSource, items) ->
            val verifiedItems = appSource.verifiedSource
                ?.let { verifiedItemService.find(userId, it, items.map(ConsoleItem::itemKey)) }
                .orEmpty()
            items.filter { it.itemKey in verifiedItems }
        }
        .toSet()

    // 사용자가 넣은 주소 → 종류(호스트)·저장할 주소·처리 구현. https만 받고 앞에 https://가 없으면 붙여 읽는다(moa.app → https://moa.app).
    // 사용자 정보가 든 주소(https://apps.apple.com@다른.호스트)는 보이는 곳과 실제 호스트가 달라 받지 않는다
    private fun appLink(url: String): AppLink {
        val text = url.trim().let { if ("://" in it) it else "https://$it" }
        val uri = try {
            URI(text)
        } catch (e: URISyntaxException) {
            throw InvalidInputException(INVALID_URL + url, "App link is not a URI", cause = e)
        }
        val host = uri.host
        val acceptable = uri.scheme.equals("https", ignoreCase = true) && uri.userInfo == null &&
            text.length <= RelatedApp.MAX_URL_LENGTH
        if (!acceptable || host.isNullOrBlank()) throw InvalidInputException(INVALID_URL + url)
        val appLinkType = AppLinkType.of(host)
        val appLinkResolver = appLinkResolvers[appLinkType]
        val normalized = appLinkResolver.normalize(uri)
        return AppLink(appLinkType, normalized, appLinkResolver, appLinkResolver.consoleItem(normalized))
    }

    // 프로젝트 하나를 누가 다룰 수 있는지는 여기서만 정한다(docs/api/project.md "공통", 2026-11-09 사용자 결정).
    // 보기는 주인, 또는 주인이 허용한 경우(폼에 입력, 조건에 입력, 받은 명함에 포함됨)만 되고 고치기·지우기는 주인만 된다.
    // 허용을 만드는 기능이 아직 없어 지금은 셋 다 주인만 된다. 허용을 붙일 때 보기만 여기서 넓힌다. 없는 프로젝트는 404, 아니면 403
    private fun authorized(userId: UserId, projectId: ProjectId): Project {
        val project = projectRepository.find(projectId) ?: throw notFound(projectId)
        if (project.userId != userId) {
            throw ForbiddenException("이 프로젝트를 다룰 수 없습니다", "Project $projectId is not owned by user $userId")
        }
        return project
    }

    private fun now() = OffsetDateTime.now(ZoneOffset.UTC)

    private fun notFound(projectId: ProjectId) = NotFoundException("프로젝트를 찾을 수 없습니다", "Project not found: $projectId")

    // 종류를 정하고 저장할 모양으로 바꾼 링크와 그 종류의 처리 구현
    // 한 사용자의 불러오기(Play Console·App Store Connect 따로) 횟수 창: 시작 시각과 그 뒤 부른 횟수
    private data class ImportWindow(val startedAt: Instant, val count: Int)

    private class AppLink(
        val appLinkType: AppLinkType,
        val url: String,
        val appLinkResolver: AppLinkResolver,
        val consoleItem: ConsoleItem?, // 콘솔 목록에서 이 앱을 가리키는 값(콘솔이 없는 종류는 null)
    )

    private companion object {
        const val INVALID_URL = "올바른 https 주소가 아닙니다: "
        const val PROJECT_LIMIT_REACHED = "PROJECT_LIMIT_REACHED"

        // Play Console·App Store Connect 불러오기: 종류마다 한 사용자가 10분에 10번까지
        val IMPORT_WINDOW: Duration = Duration.ofMinutes(10)
        const val IMPORT_LIMIT = 10
        const val IMPORT_WINDOWS_TO_KEEP = 10_000
    }
}
