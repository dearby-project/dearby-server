package io.wid.dearby.domain.card

import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.profile.ContactType
import io.wid.dearby.domain.profile.CurrentJob
import io.wid.dearby.domain.profile.Profile
import io.wid.dearby.domain.profile.SocialLinkType
import io.wid.dearby.domain.project.ProjectId

// 명함에 담을 수 있는 항목의 종류(docs/api/card.md "항목"). 선언 순서가 응답의 항목 순서다.
// hasRef가 참인 종류는 프로필에 여러 개일 수 있어 ref로 어느 것인지 가리키고, 나머지는 하나뿐이라 ref가 없다.
// 늘릴 때는 profile_card_items의 kind · ref check와 함께 바꾼다
enum class CardItemKind(val hasRef: Boolean = false) {
    REAL_NAME, // 실명
    EMPLOYMENT_STATUS, // 지금 상태
    CURRENT_JOB(hasRef = true), // 현직업 하나(조직 · 직무의 짝)
    DESIRED_JOBS, // 희망 직무 모두
    JOB_SEEKING, // 구직 중
    BIO, // 소개
    SOCIAL_LINK(hasRef = true), // 소셜 링크 하나(연결한 GitHub 포함)
    LINK(hasRef = true), // 링크 하나
    CONTACT(hasRef = true), // 연락처 하나(연결한 디스코드 포함)
    PARTICIPATING_ACTIVITIES, // 참여 중인 활동
    PAST_ACTIVITIES, // 지난 활동
    PROJECT(hasRef = true), // 프로젝트 하나
}

// 명함 항목 하나: 값의 사본이 아니라 프로필 항목(과 프로젝트)을 가리키는 표시다. 프로필의 목록(소셜 링크 · 링크 · 연락처 · 현직업)은
// 고칠 때 지우고 다시 넣어 행이 바뀌므로 행이 아니라 바뀌지 않는 값으로 가리킨다:
// 현직업은 조직 id(직무가 있으면 "조직 id:직무 분류 id", Profile이 같은 현직업을 가르는 짝), 소셜 링크 · 연락처는 종류의 API 이름,
// 링크는 주소, 프로젝트는 프로젝트 id다. 불변이고 모양은 init이 본다
data class CardItem(val kind: CardItemKind, val ref: String?) {
    init {
        check((ref != null) == kind.hasRef) { "$kind card item with ref $ref" }
        check(ref == null || (ref.isNotEmpty() && ref.length <= REF_MAX)) { "$kind card item ref is not normalized" }
    }

    companion object {
        const val REF_MAX = 500 // profile_card_items.ref. 가장 긴 ref는 링크 주소(ProfileLink.URL_MAX)다

        private val UUID_KINDS = setOf(CardItemKind.CURRENT_JOB, CardItemKind.PROJECT)

        /**
         * 사용자가 보낸 항목: ref의 앞뒤 공백을 지우고 id로 가리키는 종류(현직업 · 프로젝트)는 소문자로 바꾼다.
         * 프로필에 그 항목이 있는지는 Card가 본다.
         * @throws InvalidInputException ref가 있어야 하는 종류에 없거나, 없어야 하는 종류에 있거나, 너무 길 때(CARD_ITEM_INVALID)
         */
        @Throws(InvalidInputException::class)
        fun entered(kind: CardItemKind, ref: String?): CardItem {
            val trimmed = ref?.trim()?.ifEmpty { null }
            if ((trimmed != null) != kind.hasRef || (trimmed != null && trimmed.length > REF_MAX)) {
                throw CardErrors.itemInvalid(kind)
            }
            return CardItem(kind, if (kind in UUID_KINDS) trimmed?.lowercase() else trimmed)
        }

        fun currentJob(currentJob: CurrentJob) = CardItem(
            CardItemKind.CURRENT_JOB,
            listOfNotNull(currentJob.organizationId, currentJob.jobCategoryId).joinToString(":"),
        )

        fun socialLink(type: SocialLinkType) = CardItem(CardItemKind.SOCIAL_LINK, type.apiName)

        fun link(url: String) = CardItem(CardItemKind.LINK, url)

        fun contact(type: ContactType) = CardItem(CardItemKind.CONTACT, type.apiName)

        fun project(projectId: ProjectId) = CardItem(CardItemKind.PROJECT, projectId.toString())

        // 지금 그 프로필에서 명함에 담을 수 있는 항목(프로젝트는 뺀다: 프로필이 아니라 project의 것이다). 응답 순서대로다: 종류 순서,
        // 같은 종류 안에서는 프로필의 순서. 값이 없는 항목(비운 실명 · 지금 상태 · 소개, 빈 희망 직무)은 담을 수 없다.
        // 구직 중은 켜고 끄는 값이라 늘 있고, 활동 기록 둘은 참가 기록에서 나오는 묶음이라 늘 있다
        fun of(profile: Profile): List<CardItem> = buildList {
            if (profile.realName != null) add(CardItem(CardItemKind.REAL_NAME, null))
            if (profile.employmentStatus != null) add(CardItem(CardItemKind.EMPLOYMENT_STATUS, null))
            profile.currentJobs.forEach { add(currentJob(it)) }
            if (profile.desiredJobs.isNotEmpty()) add(CardItem(CardItemKind.DESIRED_JOBS, null))
            add(CardItem(CardItemKind.JOB_SEEKING, null))
            if (profile.bio != null) add(CardItem(CardItemKind.BIO, null))
            profile.socialLinks.forEach { add(socialLink(it.type)) }
            profile.links.forEach { add(link(it.url)) }
            profile.contacts.forEach { add(contact(it.type)) }
            add(CardItem(CardItemKind.PARTICIPATING_ACTIVITIES, null))
            add(CardItem(CardItemKind.PAST_ACTIVITIES, null))
        }
    }
}
