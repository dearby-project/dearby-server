package io.wid.dearby.adaptor.persistence

import io.wid.dearby.adaptor.persistence.jooq.tables.records.ProjectGithubRepositoriesRecord
import io.wid.dearby.adaptor.persistence.jooq.tables.records.ProjectRelatedAppsRecord
import io.wid.dearby.adaptor.persistence.jooq.tables.records.ProjectsRecord
import io.wid.dearby.adaptor.persistence.jooq.tables.references.PROJECTS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.PROJECT_GITHUB_REPOSITORIES
import io.wid.dearby.adaptor.persistence.jooq.tables.references.PROJECT_RELATED_APPS
import io.wid.dearby.adaptor.persistence.jooq.tables.references.USERS
import io.wid.dearby.application.project.required.ProjectRepository
import io.wid.dearby.domain.AuthenticationFailedException
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.project.AppLinkType
import io.wid.dearby.domain.project.AppPlatform
import io.wid.dearby.domain.project.AppSource
import io.wid.dearby.domain.project.GitHubRepository
import io.wid.dearby.domain.project.Project
import io.wid.dearby.domain.project.ProjectId
import io.wid.dearby.domain.project.RelatedApp
import io.wid.dearby.domain.project.RepositoryRole
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.Result
import org.jooq.impl.DSL
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Transactional
import java.time.OffsetDateTime
import java.time.YearMonth
import java.time.ZoneOffset

// 프로젝트와 딸린 관련 앱·GitHub 저장소(projects·project_related_apps·project_github_repositories). 연·월은 그달 1일의 date로 둔다.
// create·replace는 여러 테이블에 쓰므로 여기서 한 트랜잭션으로 묶는다. 넘겨 주기만 하는 application 컴포넌트를 따로 두지 않으려는 것이고,
// App Store 조회(네트워크)는 ProjectService가 트랜잭션 밖에서 끝낸 뒤 부른다.
// 지운 프로젝트(deleted_at)는 찾기·고치기에서 빼고 30일 뒤 행을 지운다(#22). 프로젝트는 주인만 보므로 탈퇴한 주인은 따로 거르지 않는다
// (탈퇴한 계정의 토큰은 USER 역할이 없어 부르지 못한다)
@Repository
class JooqProjectRepository(private val dslContext: DSLContext) : ProjectRepository {

    override fun findAllByUser(userId: UserId): List<Project> = projects(
        dslContext.selectFrom(PROJECTS)
            .where(PROJECTS.USER_ID.eq(userId), LIVE)
            .orderBy(PROJECTS.POSITION, PROJECTS.CREATED_AT)
            .fetch(),
    )

    override fun find(projectId: ProjectId): Project? =
        projects(dslContext.selectFrom(PROJECTS).where(PROJECTS.ID.eq(projectId), LIVE).fetch()).singleOrNull()

    // 목록 맨 뒤(그 사용자의 가장 큰 순서 + 1)에 둔다. 사용자 FK 위반은 계정이 지워진 것이다(토큰은 1분 동안 남는다).
    // 그 사용자 키의 트랜잭션 단위 advisory lock을 잡고 센 뒤 쓴다: 동시에 만들어도 상한을 넘지 않고 순서도 겹치지 않는다(#27).
    // 다른 사용자의 만들기와 고치기·지우기는 기다리지 않는다
    @Transactional
    override fun create(project: Project, maxCount: Int): Boolean {
        dslContext.fetch("select pg_advisory_xact_lock(hashtext(?))", CREATE_LOCK + project.userId)
        val count = dslContext.fetchCount(PROJECTS, PROJECTS.USER_ID.eq(project.userId).and(LIVE))
        if (count >= maxCount) return false
        val now = now()
        val position = dslContext.select(DSL.coalesce(DSL.max(PROJECTS.POSITION).plus(1), 0))
            .from(PROJECTS)
            .where(PROJECTS.USER_ID.eq(project.userId))
            .fetchSingle()
            .value1()
        try {
            dslContext.insertInto(PROJECTS)
                .set(PROJECTS.ID, project.id)
                .set(PROJECTS.USER_ID, project.userId)
                .set(PROJECTS.NAME, project.name)
                .set(PROJECTS.PERIOD_FROM, project.from.atDay(1))
                .set(PROJECTS.PERIOD_TO, project.to?.atDay(1))
                .set(PROJECTS.POSITION, position)
                .set(PROJECTS.CREATED_AT, now)
                .set(PROJECTS.UPDATED_AT, now)
                .execute()
        } catch (e: DataIntegrityViolationException) {
            if (constraintOf(e) != USER_FOREIGN_KEY) throw e
            throw AuthenticationFailedException("계정을 찾을 수 없습니다", "User not found: ${project.userId}", e)
        }
        insertItems(project)
        return true
    }

    // 주인 사용자의 프로젝트 행을 잠가(select for update) 동시에 고쳐도 차례로 쓴다. 딸린 행은 지우고 다시 넣는다
    @Transactional
    override fun replace(project: Project): Boolean {
        val locked = dslContext.selectOne()
            .from(PROJECTS)
            .where(PROJECTS.ID.eq(project.id), PROJECTS.USER_ID.eq(project.userId), LIVE)
            .forUpdate()
            .fetchOne() != null
        if (!locked) return false
        dslContext.update(PROJECTS)
            .set(PROJECTS.NAME, project.name)
            .set(PROJECTS.PERIOD_FROM, project.from.atDay(1))
            .set(PROJECTS.PERIOD_TO, project.to?.atDay(1))
            .set(PROJECTS.UPDATED_AT, now())
            .where(PROJECTS.ID.eq(project.id))
            .execute()
        dslContext.deleteFrom(PROJECT_RELATED_APPS).where(PROJECT_RELATED_APPS.PROJECT_ID.eq(project.id)).execute()
        dslContext.deleteFrom(PROJECT_GITHUB_REPOSITORIES)
            .where(PROJECT_GITHUB_REPOSITORIES.PROJECT_ID.eq(project.id))
            .execute()
        insertItems(project)
        return true
    }

    override fun delete(userId: UserId, projectId: ProjectId, at: OffsetDateTime): Boolean = dslContext.update(PROJECTS)
        .set(PROJECTS.DELETED_AT, at)
        .where(PROJECTS.ID.eq(projectId), PROJECTS.USER_ID.eq(userId), LIVE)
        .execute() == 1

    override fun findIconUrlsToDestroy(deletedBefore: OffsetDateTime, withdrawnBefore: OffsetDateTime): List<String> =
        dslContext.select(PROJECT_RELATED_APPS.ICON_URL).from(PROJECT_RELATED_APPS)
            .where(
                PROJECT_RELATED_APPS.ICON_URL.isNotNull,
                PROJECT_RELATED_APPS.PROJECT_ID.`in`(
                    DSL.select(PROJECTS.ID).from(PROJECTS).where(toDestroy(deletedBefore, withdrawnBefore)),
                ),
            )
            .fetch(PROJECT_RELATED_APPS.ICON_URL)
            .filterNotNull()

    override fun destroy(deletedBefore: OffsetDateTime, withdrawnBefore: OffsetDateTime): Int =
        dslContext.deleteFrom(PROJECTS).where(toDestroy(deletedBefore, withdrawnBefore)).execute()

    // 지운 지 오래된 프로젝트와 탈퇴한 지 오래된 계정의 프로젝트
    private fun toDestroy(deletedBefore: OffsetDateTime, withdrawnBefore: OffsetDateTime) =
        PROJECTS.DELETED_AT.lt(deletedBefore).or(
            PROJECTS.USER_ID.`in`(DSL.select(USERS.ID).from(USERS).where(USERS.DELETED_AT.lt(withdrawnBefore))),
        )

    // 관련 앱·저장소는 넣은 순서가 position(0부터)이다
    private fun insertItems(project: Project) {
        project.relatedApps.forEachIndexed { position, relatedApp ->
            dslContext.insertInto(PROJECT_RELATED_APPS)
                .set(PROJECT_RELATED_APPS.PROJECT_ID, project.id)
                .set(PROJECT_RELATED_APPS.POSITION, position)
                .set(PROJECT_RELATED_APPS.APP_LINK_TYPE, relatedApp.appLinkType.name)
                .set(PROJECT_RELATED_APPS.APP_PLATFORM, relatedApp.appPlatform.name)
                .set(PROJECT_RELATED_APPS.URL, relatedApp.url)
                .set(PROJECT_RELATED_APPS.NAME, relatedApp.name)
                .set(PROJECT_RELATED_APPS.ICON_URL, relatedApp.iconUrl)
                .set(PROJECT_RELATED_APPS.DEVELOPER, relatedApp.developer)
                .set(PROJECT_RELATED_APPS.RELEASED, relatedApp.released)
                .set(PROJECT_RELATED_APPS.APP_SOURCE, relatedApp.appSource.name)
                .execute()
        }
        project.gitHubRepositories.forEachIndexed { position, gitHubRepository ->
            dslContext.insertInto(PROJECT_GITHUB_REPOSITORIES)
                .set(PROJECT_GITHUB_REPOSITORIES.PROJECT_ID, project.id)
                .set(PROJECT_GITHUB_REPOSITORIES.POSITION, position)
                .set(PROJECT_GITHUB_REPOSITORIES.FULL_NAME, gitHubRepository.fullName)
                .set(PROJECT_GITHUB_REPOSITORIES.REPOSITORY_ROLE, gitHubRepository.repositoryRole?.name)
                .set(PROJECT_GITHUB_REPOSITORIES.VERIFIED, gitHubRepository.verified)
                .set(PROJECT_GITHUB_REPOSITORIES.COMMIT_COUNT, gitHubRepository.commitCount)
                .set(PROJECT_GITHUB_REPOSITORIES.ISSUE_COUNT, gitHubRepository.issueCount)
                .set(PROJECT_GITHUB_REPOSITORIES.PULL_REQUEST_COUNT, gitHubRepository.pullRequestCount)
                .set(PROJECT_GITHUB_REPOSITORIES.COUNTED_AT, gitHubRepository.countedAt)
                .execute()
        }
    }

    // 딸린 관련 앱·저장소는 프로젝트마다가 아니라 표마다 한 번씩 읽어 붙인다
    private fun projects(projectRecords: Result<ProjectsRecord>): List<Project> {
        if (projectRecords.isEmpty()) return emptyList()
        val projectIds = projectRecords.map { it.id!! }
        val relatedApps = dslContext.selectFrom(PROJECT_RELATED_APPS)
            .where(PROJECT_RELATED_APPS.PROJECT_ID.`in`(projectIds))
            .orderBy(PROJECT_RELATED_APPS.POSITION)
            .fetch()
            .groupBy({ it.projectId!! }, ::relatedApp)
        val gitHubRepositories = dslContext.selectFrom(PROJECT_GITHUB_REPOSITORIES)
            .where(PROJECT_GITHUB_REPOSITORIES.PROJECT_ID.`in`(projectIds))
            .orderBy(PROJECT_GITHUB_REPOSITORIES.POSITION)
            .fetch()
            .groupBy({ it.projectId!! }, ::gitHubRepository)
        return projectRecords.map {
            Project(
                id = it.id!!,
                userId = it.userId!!,
                name = it.name!!,
                from = YearMonth.from(it.periodFrom!!),
                to = it.periodTo?.let(YearMonth::from),
                relatedApps = relatedApps[it.id].orEmpty(),
                gitHubRepositories = gitHubRepositories[it.id].orEmpty(),
            )
        }
    }

    private fun relatedApp(record: ProjectRelatedAppsRecord) = RelatedApp(
        appLinkType = AppLinkType.valueOf(record.appLinkType!!),
        appPlatform = AppPlatform.valueOf(record.appPlatform!!),
        url = record.url!!,
        name = record.name!!,
        iconUrl = record.iconUrl,
        developer = record.developer,
        released = record.released,
        appSource = AppSource.valueOf(record.appSource!!),
    )

    private fun gitHubRepository(record: ProjectGithubRepositoriesRecord) = GitHubRepository(
        fullName = record.fullName!!,
        repositoryRole = record.repositoryRole?.let(RepositoryRole::valueOf),
        verified = record.verified!!,
        commitCount = record.commitCount,
        issueCount = record.issueCount,
        pullRequestCount = record.pullRequestCount,
        countedAt = record.countedAt,
    )

    private fun now() = OffsetDateTime.now(ZoneOffset.UTC)

    private companion object {
        const val USER_FOREIGN_KEY = "projects_user_id_fkey" // PostgreSQL 기본 이름
        const val CREATE_LOCK = "projects.create:" // 뒤에 사용자 id를 붙인 advisory lock 키. 이 용도로만 쓴다

        val LIVE: Condition = PROJECTS.DELETED_AT.isNull // 지우지 않은 프로젝트
    }
}
