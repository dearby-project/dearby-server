package io.wid.dearby.domain.card

import io.wid.dearby.domain.profile.Profile
import io.wid.dearby.domain.profile.PublicProfile
import io.wid.dearby.domain.project.ProjectId
import java.util.UUID

// 명함을 받은 사람에게 보이는 프로필(docs/api/card-exchange.md "받은 사람에게 보이는 것"): 공개 프로필(Profile.publicView)에 건넨 명함의
// 항목을 더한 것. 사본이 아니라 볼 때마다 지금 프로필에서 만든다. profile은 공개 프로필과 같은 모양이고(공개로 켰거나 명함에 담은
// 항목만 든다), 그 밖은 명함으로만 건네는 것이다: 실명, 활동 기록 두 묶음을 보일지, 보일 프로젝트.
// 받지 못한 항목은 없는 것과 같은 값(null · 빈 목록 · false)이다. 어느 쪽에서 왔는지(공개인지 명함인지)는 남기지 않는다
data class SharedProfile(
    val profile: PublicProfile,
    val realName: String?,
    val participatingActivities: Boolean,
    val pastActivities: Boolean,
    val projectIds: Set<ProjectId>,
)

// 그 프로필에서 granted(건넨 명함에 담긴 항목, 거뒀으면 빈 집합)를 받은 사람에게 보이는 모습. 프로필에 더는 없는 항목은 저절로 빠진다
// (프로필에 있는 것 가운데 고른다). 직업은 공개 여부가 넷을 묶지만 명함은 하나씩 담으므로 하나씩 본다
fun Profile.sharedWith(granted: Set<CardItem>): SharedProfile {
    fun has(kind: CardItemKind) = CardItem(kind, null) in granted
    return SharedProfile(
        profile = PublicProfile(
            handle = handle,
            name = name,
            imageKey = imageKey,
            employmentStatus = employmentStatus.takeIf { jobPublic || has(CardItemKind.EMPLOYMENT_STATUS) },
            currentJobs = currentJobs.filter { jobPublic || CardItem.currentJob(it) in granted },
            desiredJobs = desiredJobs.takeIf { jobPublic || has(CardItemKind.DESIRED_JOBS) }.orEmpty(),
            jobSeeking = jobSeeking && (jobPublic || has(CardItemKind.JOB_SEEKING)),
            bio = bio.takeIf { bioPublic || has(CardItemKind.BIO) },
            socialLinks = socialLinks.filter { it.isPublic || CardItem.socialLink(it.type) in granted },
            links = links.filter { it.isPublic || CardItem.link(it.url) in granted },
            contacts = contacts.filter { it.isPublic || CardItem.contact(it.type) in granted },
        ),
        realName = realName.takeIf { has(CardItemKind.REAL_NAME) },
        participatingActivities = has(CardItemKind.PARTICIPATING_ACTIVITIES),
        pastActivities = has(CardItemKind.PAST_ACTIVITIES),
        projectIds = granted.filter { it.kind == CardItemKind.PROJECT }.mapNotNull { it.ref }
            .mapNotNull { runCatching { UUID.fromString(it) }.getOrNull() }.toSet(),
    )
}
