package io.wid.dearby.adaptor.applink

import io.wid.dearby.application.project.AppListing
import io.wid.dearby.application.project.required.AppLinkResolver
import io.wid.dearby.domain.project.AppLinkType
import org.springframework.stereotype.Component
import java.net.URI

// 웹 서비스 링크: App Store·Google Play가 아닌 https 주소. 받은 주소 그대로 두고 조회하지 않는다(이름은 사용자가 넣는다)
@Component
class WebLinkResolver : AppLinkResolver {

    override val appLinkType = AppLinkType.WEB

    override fun normalize(uri: URI): String = uri.toString()

    override fun lookup(url: String): AppListing? = null
}
