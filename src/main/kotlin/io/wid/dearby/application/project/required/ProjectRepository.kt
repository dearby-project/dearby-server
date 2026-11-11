package io.wid.dearby.application.project.required

import io.wid.dearby.domain.AuthenticationFailedException
import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.project.Project
import io.wid.dearby.domain.project.ProjectId
import java.time.OffsetDateTime

// 프로젝트 저장소. 프로젝트와 딸린 관련 앱·GitHub 저장소를 한 묶음으로 읽고 쓴다. 구현은 adaptor/persistence.
// 지운 프로젝트는 찾지 않는다(#22). 하나 찾기는 id로만 찾고 누가 다룰 수 있는지(인가)는 ProjectService가 정한다. 고치기·지우기는 주인 사용자와 함께 쓴다(인가를 거친 뒤의 안전망)
interface ProjectRepository {

    // 그 사용자의 프로젝트(목록 순서대로)
    fun findAllByUser(userId: UserId): List<Project>

    // 주인과 관계없이 id로 찾는다. 없으면 null
    fun find(projectId: ProjectId): Project?

    /**
     * 그 사용자의 프로젝트 목록 맨 뒤에 만든다. 프로젝트와 딸린 행을 한 트랜잭션에 쓴다.
     * 그 사용자의 지우지 않은 프로젝트가 이미 maxCount개 이상이면 만들지 않고 false다.
     * 같은 사용자의 만들기는 차례로 세고 쓰므로 동시에 만들어도 넘지 않는다.
     * @throws AuthenticationFailedException 사용자가 없을 때(토큰은 맞지만 계정이 지워졌다)
     */
    @Throws(AuthenticationFailedException::class)
    fun create(project: Project, maxCount: Int): Boolean

    // 그 사용자의 프로젝트를 통째로 바꾼다(딸린 행은 지우고 다시 넣는다). 한 트랜잭션에 쓰고 동시에 고치면 차례로 쓴다.
    // 없거나 다른 사용자의 것이면 false
    fun replace(project: Project): Boolean

    // 지운 것으로 표시한다(at, 30일 뒤 destroy가 행을 지운다). 없거나 이미 지웠거나 다른 사용자의 것이면 false
    fun delete(userId: UserId, projectId: ProjectId, at: OffsetDateTime): Boolean

    // destroy가 지울 프로젝트의 관련 앱 아이콘 주소
    fun findIconUrlsToDestroy(deletedBefore: OffsetDateTime, withdrawnBefore: OffsetDateTime): List<String>

    // deletedBefore 전에 지운 프로젝트와 withdrawnBefore 전에 탈퇴한 계정의 프로젝트 행을 지우고(딸린 행은 FK cascade) 그 수를 돌려준다
    fun destroy(deletedBefore: OffsetDateTime, withdrawnBefore: OffsetDateTime): Int
}
