package io.wid.dearby.application.card

import io.wid.dearby.application.activity.ActivityView
import io.wid.dearby.application.participation.PersonalRecordView
import io.wid.dearby.application.profile.PublicProfileView
import io.wid.dearby.domain.card.CardGrant
import io.wid.dearby.domain.card.CardGrantId
import io.wid.dearby.domain.card.CardId
import io.wid.dearby.domain.card.ExchangeCodeStatus
import io.wid.dearby.domain.participation.Completion
import io.wid.dearby.domain.profile.Contact
import io.wid.dearby.domain.profile.Profile
import io.wid.dearby.domain.project.Project
import java.time.OffsetDateTime

// 방금 만든 교환 코드. code는 이 응답에만 나간다(서버에는 해시만 남는다)
data class IssuedExchangeCode(val code: String, val expiresAt: OffsetDateTime)

// 만든 사람이 보는 가장 최근 코드의 상태. NONE이면 expiresAt은 null.
// USED면 누가 찍었는지도 준다(만든 사람에게만): 찍은 사람의 프로필(핸들 · 닉네임 · 사진만 쓴다. 탈퇴했으면 null)과, 그 사람과의
// 지금 건넨 기록 둘의 id(내가 그 사람에게 건넨 것: 그 사람이 뺐으면 null. 내가 그 사람에게서 받은 것: 그 사람이 "나도 명함 주기"를
// 하기 전이면 null)
data class ExchangeCodeState(
    val status: ExchangeCodeStatus,
    val expiresAt: OffsetDateTime?,
    val redeemedBy: Profile? = null,
    val redeemedByGuest: Boolean = false, // 가입하지 않은 사람(게스트)이 받았다. 이때 redeemedBy · receivedCardId는 null이다
    val receivedCardId: CardGrantId? = null,
    val givenCardId: CardGrantId? = null,
)

// 받은 사람에게 보이는 활동 기록 하나: 그 활동과, 주최 측이 승인한 신청이 아니라 본인이 남긴 기록인지, 수료 표시(없으면 null.
// 호스트가 표시했는지 본인 기록인지는 completion.source)
// 개인 기록(목록에 없는 지난 활동, docs/api/participation.md "지난 활동 추가")이면 activity가 null이고 personal이 있다
data class SharedActivity(
    val activity: ActivityView?,
    val selfRecorded: Boolean,
    val completion: Completion? = null,
    val personal: PersonalRecordView? = null,
)

// 명함을 받은 사람에게 보이는 프로필을 그릴 값(SharedProfile에 조직 사슬 · 분류 이름, 활동, 프로젝트를 붙인 것).
// 받지 못한 항목은 없는 것과 같은 값이다. 목록에 쓰는 가벼운 모양은 활동 기록과 프로젝트를 읽지 않아 빈 목록이다
data class SharedProfileView(
    val profile: PublicProfileView,
    val realName: String?,
    val participatingActivities: List<SharedActivity>,
    val pastActivities: List<SharedActivity>,
    val projects: List<Project>,
)

// 받은 명함 하나: 건넨 기록(받은 사람의 메모 · 만난 활동 포함), 건넨 사람의 지금 프로필에서 만든 보이는 모습, 만난 활동(없거나
// 받은 사람에게 열리지 않으면 null). 건넨 사람의 명함 id · 이름은 grant.cardId로만 있고 응답에 싣지 않는다.
// given은 반대 방향이다: 받은 사람(보는 사람)이 그 건넨 사람에게 지금 건넨 자기 명함. 건네지 않았거나 거뒀으면 null
data class ReceivedCardView(
    val grant: CardGrant,
    val profile: SharedProfileView,
    val metActivity: ActivityView?,
    val given: MyGivenCard? = null,
)

// 보는 사람에게 보이는 한 회원의 연락처(공개 + 건넨 명함에 담은 것)와 보는 사람이 받은 명함의 기록 id(없거나 거뒀으면 null)
data class SeenContacts(val contacts: List<Contact>, val receivedCardId: CardGrantId?)

// 내가 상대에게 지금 건넨 명함:건넨 기록(id로 바꾸고 거둔다)과 그 명함의 이름. 나에게만 나간다
data class MyGivenCard(val grant: CardGrant, val cardId: CardId, val cardName: String)

// 건넨 기록 하나(건넨 사람이 본다): 받은 사람의 프로필(핸들 · 닉네임 · 사진만 쓴다. 게스트가 받았으면 null)과 건넬 때의 활동
data class GivenCardView(val grant: CardGrant, val receiver: Profile?, val activity: ActivityView?)

// 게스트가 코드를 써서 받은 결과: 방금 받은 명함과, 이번에 세션을 새로 만들었으면 그 값(이 응답에만 나간다. 이미 있던 세션이면 null)
data class GuestRedeemed(val received: ReceivedCardView, val newSession: String?)
