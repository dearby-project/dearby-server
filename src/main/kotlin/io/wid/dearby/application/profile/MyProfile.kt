package io.wid.dearby.application.profile

import io.wid.dearby.domain.profile.Profile
import java.time.OffsetDateTime

// 내 프로필과 가입 시각. 가입 시각은 user의 가입 시각이다(UserService.summary)
data class MyProfile(val profile: Profile, val joinedAt: OffsetDateTime)
