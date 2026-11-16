package io.wid.dearby.application.user.required

import io.wid.dearby.domain.UserId
import io.wid.dearby.domain.user.IdentityProvider

// 끊은 외부 계정을 가리키는 다른 도메인의 기록(지금은 명함에 담은 디스코드 연락처, docs/api/card.md "프로필에서 없어진 항목")을
// 연결 해제와 같은 트랜잭션에서 지우는 포트. 디스코드 연락처는 프로필 행이 아니라 연결된 디스코드 계정에서 나오므로(#49) 연결을 끊으면
// 프로필을 고치지 않아도 항목이 없어진다. 표시가 남으면 다시 연결했을 때(다른 계정이어도) 주인이 고르지 않았는데 명함에 되살아난다.
// card의 저장소가 구현한다(user는 card · profile을 모른다, profile의 ProfileItemReferences와 같은 방식)
interface UnlinkedIdentityReferences {

    // 그 사용자가 끊은 provider 계정에서 나오던 항목을 가리키는 표시를 지운다
    fun forgetUnlinked(userId: UserId, provider: IdentityProvider)
}
