package io.wid.dearby.adaptor.web.v1.recommendationsignals

import io.wid.dearby.application.recommendation.RecommendationSignalService
import io.wid.dearby.domain.recommendation.SignalAction
import io.wid.dearby.domain.user.User
import io.wid.dearby.domain.user.UserRole
import jakarta.annotation.security.RolesAllowed
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

// 맞춤 대기열의 반응 신호(docs/api/recommendation.md "신호"). 로그인 필요. 토큰의 사용자 자신의 반응만 다룬다.
// 주소는 예전 dearby-api의 주소(/v1/me/recommendation-signals)를 그대로 두었다
@RestController
@RequestMapping("/v1/me/recommendation-signals")
class RecommendationSignalController(private val recommendationSignalService: RecommendationSignalService) {

    // 반응을 남긴다. 204(같은 반응이면 시각만 새로 한다). LESS_FIELD는 그 활동의 분야 tagId가 필요하다(아니면 400). 없는 활동 404.
    // kind=LIKE · UNLIKE는 옛 길이고 찜하기 · 찜 취소다(PUT · DELETE /v1/bookmarks/{activityId})
    @RolesAllowed(UserRole.Name.USER)
    @PostMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun record(@RequestBody request: RecommendationSignalRequest, user: User) =
        recommendationSignalService.record(user, request.activityId, request.kind, request.tagId)

    // 반응을 되돌린다. 204(없어도). REMOVE · UNLIKE는 400. kind=LIKE는 옛 길이고 찜 취소다(DELETE /v1/bookmarks/{activityId}와 같다)
    @RolesAllowed(UserRole.Name.USER)
    @DeleteMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun undo(@RequestParam("activityId") activityId: UUID, @RequestParam("kind") kind: SignalAction, user: User) =
        recommendationSignalService.undo(user.id, activityId, kind)
}

// 반응 본문: 활동, 반응 이름, 분야(LESS_FIELD에만). 빠진 activityId · kind와 모르는 kind는 읽을 수 없는 본문(400)
data class RecommendationSignalRequest(val activityId: UUID, val kind: SignalAction, val tagId: UUID? = null)
