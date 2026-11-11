package io.wid.dearby.adaptor.logo

import io.wid.dearby.application.organization.logo.LogoFetchOptions
import io.wid.dearby.application.organization.logo.OrganizationLogoService
import io.wid.dearby.application.organization.required.LogoFinder
import io.wid.dearby.domain.organization.OrganizationKind
import org.slf4j.LoggerFactory
import org.springframework.boot.ApplicationArguments
import org.springframework.boot.ApplicationRunner
import org.springframework.boot.SpringApplication
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.ConfigurableApplicationContext
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.core.env.Environment
import kotlin.system.exitProcess

// 로고 자동 받기 작업(#176, README "로고 자동 받기"). dearby.logo-fetch.run=true일 때만 켜지고 한 번 돈 뒤 서버를 끈다(종료 코드 0, 실패면 1).
// 웹 서버는 임의 포트로 뜬다(--server.port=0). User-Agent에 넣을 연락처(contact)가 없으면 시작하지 않는다
@Configuration
@ConditionalOnProperty("dearby.logo-fetch.run", havingValue = "true")
@EnableConfigurationProperties(LogoFetchProperties::class)
class OrganizationLogoRunnerConfig {

    @Bean
    fun logoFinder(properties: LogoFetchProperties, environment: Environment): LogoFinder {
        require(properties.contact.isNotBlank()) { "dearby.logo-fetch.contact is required (User-Agent contact)" }
        val override = properties.originOverride?.takeIf { it.isNotBlank() }
        require(override == null || "local" in environment.activeProfiles) {
            "origin-override is for the local profile only"
        }
        return WebsiteLogoFinder(SafeHttp("$AGENT/1.0 (+${properties.contact})", override), AGENT)
    }

    @Bean
    fun organizationLogoRunner(
        properties: LogoFetchProperties,
        organizationLogoService: OrganizationLogoService,
        context: ConfigurableApplicationContext,
    ) = ApplicationRunner { _: ApplicationArguments ->
        val log = LoggerFactory.getLogger(OrganizationLogoRunnerConfig::class.java)
        val code = try {
            val options = LogoFetchOptions(
                limit = properties.limit,
                kind = properties.kind?.let(OrganizationKind::valueOf),
                retryAfterDays = properties.retryAfterDays,
                skipUpload = properties.skipUpload,
                parallelism = properties.parallelism,
            )
            log.info("Logo fetch result: {}", organizationLogoService.run(options))
            0
        } catch (e: IllegalArgumentException) {
            log.error("Logo fetch failed: {}", e.message)
            1
        }
        exitProcess(SpringApplication.exit(context, { code }))
    }

    private companion object {
        // robots.txt의 User-agent 이름이기도 하다
        const val AGENT = "DearbyLogoBot"
    }
}
