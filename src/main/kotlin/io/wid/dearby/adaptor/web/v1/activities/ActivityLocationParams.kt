package io.wid.dearby.adaptor.web.v1.activities

import io.wid.dearby.application.activity.ActivityLocationFilter
import io.wid.dearby.application.activity.GeoPoint
import io.wid.dearby.application.organization.OrganizationService
import io.wid.dearby.domain.InvalidInputException
import io.wid.dearby.domain.NotFoundException
import org.springframework.stereotype.Component
import java.util.UUID

// 활동 목록의 위치 쿼리(지역 색인, docs/api/region-field.md "지역 색인"): near(기기 위치) · nearOrganizationId(조직 좌표) · radiusKm ·
// region · online · sort를 ActivityLocationFilter로 바꾼다. 공개 목록(GET /v1/activities)과 발견 목록(GET /v1/discover/activities)이 함께 쓴다.
// 조직의 좌표는 organization이 주고(activity는 organization을 모른다, README "구조") 여기서 기준점으로 넘긴다.
// 기기 위치는 이 요청에서만 쓰고 저장 · 로그에 남기지 않는다(오류 메시지에도 칸 이름만 싣는다)
@Component
class ActivityLocationParams(private val organizationService: OrganizationService) {

    /**
     * 지역 색인 조건(region에 값이 있거나 online=true)이 있으면 좌표 · 반경 · 거리 순(near · nearOrganizationId · radiusKm · sort=distance)은
     * 보지 않고 버린다(2026-11-24 계약 "조건이 겹쳐 들어오면 지역 색인이 앞섭니다"). 버린 값은 모양이 틀려도(near=abc, 범위 밖 radiusKm,
     * near와 nearOrganizationId를 함께, 좌표 없는 · 없는 조직) 오류를 내지 않는다. 그 밖의 sort 값과 region 값은 그대로 검사한다.
     * @throws InvalidInputException near를 읽을 수 없을 때, near와 nearOrganizationId를 함께 보냈을 때, 좌표가 없는 조직
     *   (ORGANIZATION_LOCATION_UNKNOWN), 그 밖의 ActivityLocationFilter.of 오류
     * @throws NotFoundException 없는 조직 · 미확인 조직
     */
    @Throws(InvalidInputException::class, NotFoundException::class)
    fun filter(
        near: String?,
        nearOrganizationId: UUID?,
        radiusKm: Double?,
        region: List<String>?,
        online: Boolean?,
        sort: String?,
    ): ActivityLocationFilter {
        if (ActivityLocationFilter.hasRegionCondition(region, online)) {
            val kept = sort.takeUnless { it == ActivityLocationFilter.SORT_DISTANCE }
            return ActivityLocationFilter.of(null, null, region, online, kept)
        }
        if (near != null && nearOrganizationId != null) throw ActivityLocationFilter.invalid("near, nearOrganizationId")
        val center = when {
            near != null -> GeoPoint.parse(near) ?: throw ActivityLocationFilter.invalid("near")

            // 공개 조회(GET /v1/organizations/{id})와 같이 없거나 미확인 조직이면 404
            nearOrganizationId != null -> organizationService.get(nearOrganizationId)
                .organization.organization.attributes.coordinates
                ?.let { GeoPoint(it.latitude, it.longitude) }
                ?: throw InvalidInputException(
                    "이 조직은 위치를 몰라 주변 활동을 찾을 수 없습니다",
                    "Organization has no coordinates: $nearOrganizationId",
                    "ORGANIZATION_LOCATION_UNKNOWN",
                )

            else -> null
        }
        return ActivityLocationFilter.of(center, radiusKm, region, online, sort)
    }
}
