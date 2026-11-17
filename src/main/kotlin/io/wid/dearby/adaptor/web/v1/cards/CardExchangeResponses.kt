package io.wid.dearby.adaptor.web.v1.cards

import com.fasterxml.jackson.annotation.JsonUnwrapped
import io.wid.dearby.adaptor.web.v1.activities.ActivitySummaryResponse
import io.wid.dearby.adaptor.web.v1.myactivities.CompletionResponse
import io.wid.dearby.adaptor.web.v1.myactivities.PersonalRecordResponse
import io.wid.dearby.adaptor.web.v1.myactivities.RecordKind
import io.wid.dearby.adaptor.web.v1.profiles.CurrentJobResponse
import io.wid.dearby.adaptor.web.v1.profiles.PublicProfileResponse
import io.wid.dearby.adaptor.web.v1.projects.ProjectResponse
import io.wid.dearby.application.card.ExchangeCodeState
import io.wid.dearby.application.card.GivenCardView
import io.wid.dearby.application.card.IssuedExchangeCode
import io.wid.dearby.application.card.MyGivenCard
import io.wid.dearby.application.card.ReceivedCardView
import io.wid.dearby.application.card.SharedActivity
import io.wid.dearby.application.card.SharedProfileView
import io.wid.dearby.application.upload.UploadService
import io.wid.dearby.domain.Language
import io.wid.dearby.domain.card.ExchangeCodeStatus
import io.wid.dearby.domain.card.GrantSource
import io.wid.dearby.domain.profile.EmploymentStatus
import java.time.OffsetDateTime
import java.util.UUID

// 명함 건네기의 응답(docs/api/card-exchange.md). 받은 사람에게 가는 응답에는 명함 id · 이름을 싣지 않는다

// 방금 만든 교환 코드. code는 이 응답에만 나온다
data class ExchangeCodeResponse(val code: String, val expiresAt: OffsetDateTime) {
    companion object {
        fun from(issued: IssuedExchangeCode) = ExchangeCodeResponse(issued.code, issued.expiresAt)
    }
}

// 내 가장 최근 코드의 상태. NONE이면 expiresAt은 null. USED면 redeemedBy(찍은 사람의 핸들 · 닉네임 · 사진, 탈퇴했으면 null)와
// 그 사람과의 건넨 기록 id 둘이 온다: givenCardId(그 사람이 받아 간 내 명함, DELETE /v1/given-cards/{id}로 그 자리에서 거둘 수 있다)와
// receivedCardId(그 사람이 "나도 명함 주기"로 건넨 명함, GET /v1/received-cards/{id}. 아직 주지 않았으면 null).
// 그 밖의 상태에서는 셋 다 null이다. 상대의 명함 id · 이름은 없다.
// redeemedByGuest가 true면 가입하지 않은 사람(게스트)이 받은 것이다: redeemedBy · receivedCardId는 null이고 givenCardId로 거둔다
data class ExchangeCodeStateResponse(
    val status: ExchangeCodeStatus,
    val expiresAt: OffsetDateTime?,
    val redeemedBy: CardReceiverResponse?,
    val redeemedByGuest: Boolean,
    val receivedCardId: UUID?,
    val givenCardId: UUID?,
) {
    companion object {
        fun from(state: ExchangeCodeState, uploadService: UploadService) = ExchangeCodeStateResponse(
            status = state.status,
            expiresAt = state.expiresAt,
            redeemedBy = state.redeemedBy?.let {
                CardReceiverResponse(it.handle, it.name, uploadService.publicUrl(it.imageKey))
            },
            redeemedByGuest = state.redeemedByGuest,
            receivedCardId = state.receivedCardId,
            givenCardId = state.givenCardId,
        )
    }
}

// 받은 사람에게 보이는 활동 기록 하나: 활동의 요약(내 활동 응답의 activity와 같은 모양)과 본인이 남긴 기록인지
// completion은 수료 표시(2026-11-17 더함, 내 활동의 completion과 같은 모양). 수료가 아니면 null이고, recordedBy가 SELF면 "본인이 기록함"이다
// 개인 기록(지난 활동 추가)이면 kind가 PERSONAL이고 activity가 null, personal에 적은 값이 있다(내 활동의 personal과 같은 모양)
data class SharedActivityResponse(
    val activity: ActivitySummaryResponse?,
    val selfRecorded: Boolean,
    val completion: CompletionResponse?,
    val kind: RecordKind = RecordKind.ACTIVITY,
    val personal: PersonalRecordResponse? = null,
) {
    companion object {
        fun from(shared: SharedActivity) = SharedActivityResponse(
            shared.activity?.let { ActivitySummaryResponse.from(it) },
            shared.selfRecorded,
            shared.completion?.let { CompletionResponse(it.completedAt, it.source) },
            if (shared.personal == null) RecordKind.ACTIVITY else RecordKind.PERSONAL,
            shared.personal?.let { PersonalRecordResponse.from(it) },
        )
    }
}

// 명함을 받은 사람에게 보이는 프로필: 공개용 프로필(PublicProfileResponse)과 같은 칸에 건넨 명함의 항목을 합쳐 싣고, 그 뒤에 명함으로만
// 건네는 칸(실명, 활동 기록 두 묶음, 프로젝트)을 더한다. 받지 못한 항목은 비어 있는 것과 구분하지 않는다(null · 빈 배열 · false)
data class CardProfileResponse(
    @get:JsonUnwrapped val profile: PublicProfileResponse,
    val realName: String?,
    val participatingActivities: List<SharedActivityResponse>,
    val pastActivities: List<SharedActivityResponse>,
    val projects: List<ProjectResponse>,
) {
    companion object {
        fun from(view: SharedProfileView, uploadService: UploadService, language: Language?) = CardProfileResponse(
            profile = PublicProfileResponse.from(
                view.profile,
                uploadService.publicUrl(view.profile.profile.imageKey),
                language,
            ),
            realName = view.realName,
            participatingActivities = view.participatingActivities.map(SharedActivityResponse::from),
            pastActivities = view.pastActivities.map(SharedActivityResponse::from),
            projects = view.projects.map(ProjectResponse::from),
        )
    }
}

// 내가 그 사람에게 지금 건넨 명함(받은 명함 응답의 givenCard). id는 건넨 기록의 id(PATCH · DELETE /v1/given-cards/{id}로 바꾸고
// 거둔다), cardId · cardName은 내 명함의 id와 이름이다. 나에게만 나가고 상대의 응답에는 없다
data class MyGivenCardResponse(val id: UUID, val cardId: UUID, val cardName: String, val givenAt: OffsetDateTime) {
    companion object {
        fun from(given: MyGivenCard) =
            MyGivenCardResponse(given.grant.id, given.cardId, given.cardName, given.grant.givenAt)
    }
}

// 받은 명함 하나(하나 보기 · 찍기 · 나도 명함 주기 · 고치기의 응답). id는 건넨 기록의 id다(명함 id가 아니다). activity는 만난
// 활동(없으면 null), memo는 내 메모, profile은 건넨 사람의 지금 프로필에서 나에게 보이는 것이다.
// givenCard는 내가 그 사람에게 지금 건넨 내 명함이다(건네지 않았거나 거뒀으면 null: 화면이 "나도 명함 주기"를 보여 준다)
data class ReceivedCardResponse(
    val id: UUID,
    val metAt: OffsetDateTime,
    val source: GrantSource,
    val activity: ActivitySummaryResponse?,
    val memo: String?,
    val givenCard: MyGivenCardResponse?,
    val profile: CardProfileResponse,
) {
    companion object {
        fun from(view: ReceivedCardView, uploadService: UploadService, language: Language?) = ReceivedCardResponse(
            id = view.grant.id,
            metAt = view.grant.metAt,
            source = view.grant.source,
            activity = view.metActivity?.let(ActivitySummaryResponse::from),
            memo = view.grant.memo,
            givenCard = view.given?.let(MyGivenCardResponse::from),
            profile = CardProfileResponse.from(view.profile, uploadService, language),
        )
    }
}

// 받은 명함 목록의 한 줄에 쓰는 프로필: 하나 보기의 profile에서 알아보고 찾는 데 쓰는 칸만(이름이 같은 칸은 값도 같다)
data class ReceivedProfileSummaryResponse(
    val handle: String,
    val name: String,
    val imageUrl: String?,
    val realName: String?,
    val employmentStatus: EmploymentStatus?,
    val currentJobs: List<CurrentJobResponse>,
)

// 받은 명함 목록의 한 줄: 하나 보기와 같은 칸이고 profile만 가볍다
data class ReceivedCardSummaryResponse(
    val id: UUID,
    val metAt: OffsetDateTime,
    val source: GrantSource,
    val activity: ActivitySummaryResponse?,
    val memo: String?,
    val givenCard: MyGivenCardResponse?,
    val profile: ReceivedProfileSummaryResponse,
) {
    companion object {
        fun from(view: ReceivedCardView, uploadService: UploadService, language: Language?) = with(view.profile) {
            ReceivedCardSummaryResponse(
                id = view.grant.id,
                metAt = view.grant.metAt,
                source = view.grant.source,
                activity = view.metActivity?.let(ActivitySummaryResponse::from),
                memo = view.grant.memo,
                givenCard = view.given?.let(MyGivenCardResponse::from),
                profile = ReceivedProfileSummaryResponse(
                    handle = profile.profile.handle,
                    name = profile.profile.name,
                    imageUrl = uploadService.publicUrl(profile.profile.imageKey),
                    realName = realName,
                    employmentStatus = profile.profile.employmentStatus,
                    currentJobs = profile.jobs.currentJobs.map { CurrentJobResponse.from(it, language) },
                ),
            )
        }
    }
}

data class ReceivedCardListResponse(val items: List<ReceivedCardSummaryResponse>)

// 건넨 기록 · 코드 상태에서 상대를 알아보는 칸(늘 보이는 것: 핸들 · 닉네임 · 사진)
data class CardReceiverResponse(val handle: String, val name: String, val imageUrl: String?)

// 내가 건넨 명함 하나. receiver는 받은 사람이고 가입하지 않은 사람(게스트)이 받았으면 null이다(guest가 true). id는 건넨 기록의 id, cardId는 지금 건넨 내 명함(거뒀으면 null), metAt은 처음 건넨(만난) 시각,
// givenAt은 마지막으로 건넨(교환한) 시각, activity는 마지막으로 건넬 때 QR을 띄운 활동이다.
// 받은 사람의 메모와 받은 사람이 고친 만난 활동은 싣지 않는다
data class GivenCardResponse(
    val id: UUID,
    val receiver: CardReceiverResponse?,
    val guest: Boolean,
    val cardId: UUID?,
    val metAt: OffsetDateTime,
    val source: GrantSource,
    val activity: ActivitySummaryResponse?,
    val givenAt: OffsetDateTime,
) {
    companion object {
        fun from(view: GivenCardView, uploadService: UploadService) = GivenCardResponse(
            id = view.grant.id,
            receiver = view.receiver?.let {
                CardReceiverResponse(it.handle, it.name, uploadService.publicUrl(it.imageKey))
            },
            guest = view.receiver == null,
            cardId = view.grant.cardId,
            metAt = view.grant.metAt,
            source = view.grant.source,
            activity = view.activity?.let(ActivitySummaryResponse::from),
            givenAt = view.grant.givenAt,
        )
    }
}

data class GivenCardListResponse(val items: List<GivenCardResponse>)

// 게스트가 받은 명함 하나: 회원의 받은 명함에서 회원만 갖는 칸(memo · givenCard)을 뺀 것이다
data class GuestReceivedCardResponse(
    val id: UUID,
    val metAt: OffsetDateTime,
    val source: GrantSource,
    val activity: ActivitySummaryResponse?,
    val profile: CardProfileResponse,
) {
    companion object {
        fun from(view: ReceivedCardView, uploadService: UploadService, language: Language?) =
            with(ReceivedCardResponse.from(view, uploadService, language)) {
                GuestReceivedCardResponse(id, metAt, source, activity, profile)
            }
    }
}

// 게스트의 받은 명함 목록의 한 줄
data class GuestReceivedCardSummaryResponse(
    val id: UUID,
    val metAt: OffsetDateTime,
    val source: GrantSource,
    val activity: ActivitySummaryResponse?,
    val profile: ReceivedProfileSummaryResponse,
) {
    companion object {
        fun from(view: ReceivedCardView, uploadService: UploadService, language: Language?) =
            with(ReceivedCardSummaryResponse.from(view, uploadService, language)) {
                GuestReceivedCardSummaryResponse(id, metAt, source, activity, profile)
            }
    }
}

data class GuestReceivedCardListResponse(val items: List<GuestReceivedCardSummaryResponse>)

// 게스트가 코드를 쓴 응답. session은 이번에 새로 만든 게스트 세션 값이다(이 응답에만 나온다. 웹이 보관해 X-Guest-Session으로 보낸다).
// 이미 있던 세션으로 받았으면 null이다
data class GuestRedeemedResponse(val session: String?, val receivedCard: GuestReceivedCardResponse)
