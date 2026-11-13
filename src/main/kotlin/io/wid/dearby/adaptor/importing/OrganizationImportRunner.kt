package io.wid.dearby.adaptor.importing

import io.wid.dearby.application.organization.importing.ImportedOrganization
import io.wid.dearby.application.organization.importing.OrganizationImportService
import io.wid.dearby.application.organization.importing.OrganizationPruneService
import io.wid.dearby.application.organization.importing.PruneTarget
import io.wid.dearby.domain.organization.Establishment
import io.wid.dearby.domain.organization.OrganizationIdentifier
import io.wid.dearby.domain.organization.OrganizationIdentifierSource
import io.wid.dearby.domain.organization.OrganizationKind
import io.wid.dearby.domain.organization.SchoolKind
import org.slf4j.LoggerFactory
import org.springframework.boot.ApplicationArguments
import org.springframework.boot.ApplicationRunner
import org.springframework.boot.SpringApplication
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.ConfigurableApplicationContext
import org.springframework.stereotype.Component
import java.nio.file.Path
import java.time.LocalDate
import java.time.ZoneId
import kotlin.system.exitProcess

// 조직 가져오기 작업(#176, docs/api/organization.md "가져오기", README "조직 가져오기"). dearby.import.source가 있을 때만 켜지고
// 한 출처를 가져온 뒤 서버를 끈다(종료 코드 0, 실패면 1). 웹 서버는 임의 포트로 뜬다(--server.port=0, 웹 없이 띄우면 보안 설정이 뜨지 않는다).
// 출처: universities · departments-api · schools · companies · business-groups · agencies · seed · legacy. 읽을 파일은 file(과 출처별 보조 파일)로 받고
// (file · affiliates-file은 쉼표로 여러 파일, API 응답을 쪽마다 저장한 것),
// 파일이 없으면 키로 API를 부르는 출처는 schools(NEIS) · companies(OpenDART)뿐이다.
// prune이면 가져오는 대신 정리 모드다(agencies만, #216): 지금 규칙으로 빼는 행을 이미 넣은 조직에서 찾아 지울 목록을 남기고, prune-apply면 지운다.
// legacy(옛 Dearby의 조직 · 프로그램 · 활동, #238)는 LegacyImport가 맡는다
@Component
@ConditionalOnProperty("dearby.import.source")
@EnableConfigurationProperties(OrganizationImportProperties::class)
class OrganizationImportRunner(
    private val properties: OrganizationImportProperties,
    private val organizationImportService: OrganizationImportService,
    private val organizationPruneService: OrganizationPruneService,
    private val openApiClients: OpenApiClients,
    private val legacyImport: LegacyImport,
    private val context: ConfigurableApplicationContext,
) : ApplicationRunner {

    private val log = LoggerFactory.getLogger(javaClass)

    override fun run(args: ApplicationArguments) {
        val code = try {
            require(properties.prune || !properties.pruneApply) {
                "dearby.import.prune-apply needs dearby.import.prune=true"
            }
            when {
                properties.prune -> prune()
                properties.source == "legacy" -> legacy()
                else -> import()
            }
            0
        } catch (e: IllegalArgumentException) {
            log.error("Import {} failed: {}", properties.source, e.message)
            1
        } catch (e: IllegalStateException) {
            log.error("Import {} failed: {}", properties.source, e.message)
            1
        }
        exitProcess(SpringApplication.exit(context, { code }))
    }

    private fun import() {
        val rows = rows()
        log.info("Import {}: read {} organizations", properties.source, rows.size)
        val result = organizationImportService.import(rows.asSequence())
        log.info("Import {} done: {}", properties.source, result)
    }

    // 옛 Dearby 운영 DB에서 뽑은 조직 · 프로그램 · 활동(#238). 조직만 넣는 다른 출처와 달리 기본이 미리 보기이고 apply를 줘야 쓴다
    private fun legacy() = with(properties) {
        legacyImport.run(
            Path.of(required(file).single()),
            decisionsFile?.let(Path::of),
            reportFile?.let(Path::of),
            apply,
        )
    }

    // 정부기관 원본에 지금 규칙을 돌려 빼는 행을 고르고 하위부터 넘긴다(인수위처럼 위 기관과 아래가 함께 빠지면 아래를 먼저 지워야 하고,
    // 직위 아래 직위가 먼저 지워져야 직위의 하위를 올려 이을 수 있다). 직위는 아래 단위를 직위의 상위로 옮긴 뒤 지운다
    private fun prune() = with(properties) {
        require(source == "agencies") { "dearby.import.prune is only for agencies" }
        val (schoolCodes, schoolNames) = organizationImportService.existingSchools()
        val targets = OrganizationSources.agencyRows(read(required(file)), maxDepth, schoolCodes, schoolNames).excluded
            .distinctBy { (row) -> row.code } // 같은 쪽 파일을 두 번 주어도 한 번만
            .sortedByDescending { (row) -> row.depth }
            .map { (row, reason) ->
                PruneTarget(
                    OrganizationIdentifier.of(OrganizationIdentifierSource.AGENCY_CODE, row.code),
                    row.fullName,
                    reason.name,
                    liftChildren = reason == AgencyExclusions.Reason.POSITION,
                )
            }
        log.info("Prune agencies: {} rows left out by the rules", targets.size)
        val result = organizationPruneService.prune(targets, pruneApply)
        log.info(
            "Prune agencies {}: {}",
            if (pruneApply) "done, deleted" else "dry run (nothing deleted), would delete",
            result,
        )
    }

    private fun rows(): List<ImportedOrganization> = with(properties) {
        when (source) {
            "universities" -> OrganizationSources.universities(read(required(file)), departmentsFile?.let(::read))

            "departments-api" -> OrganizationSources.departmentsApi(
                read(required(file)),
                read(requireNotNull(universitiesFile) { "dearby.import.universities-file is required for $source" }),
            )

            "schools" -> OrganizationSources.schools(
                file.takeIf { it.isNotEmpty() }?.let(::read) ?: openApiClients.neisSchools(),
                locationsFile?.let(::read),
            )

            "companies" -> openApiClients.dartCompanies(file.singleOrNull(), companiesDir).mapNotNull {
                OrganizationSources.company(it, year())
            }

            "business-groups" -> OrganizationSources.businessGroups(
                read(required(file)),
                read(required(affiliatesFile, "dearby.import.affiliates-file")),
                year(),
            )

            "agencies" -> {
                val (schoolCodes, schoolNames) = organizationImportService.existingSchools()
                OrganizationSources.agencies(read(required(file)), maxDepth, schoolCodes, schoolNames)
            }

            "seed" -> seed()

            else -> throw IllegalArgumentException("Unknown import source: $source")
        }
    }

    // 손으로 쓴 시드(organization-import/seed.json). file을 주면 그 파일을 쓴다
    private fun seed(): List<ImportedOrganization> {
        val text = properties.file.singleOrNull()?.let { RecordFiles.text(Path.of(it)) }
            ?: javaClass.getResource("/organization-import/seed.json")!!.readText()
        return RecordFiles.tree(text)["organizations"].values().map { item ->
            fun text(name: String) = item[name]?.takeUnless { it.isNull }?.asString()
            ImportedOrganization(
                identifiers = listOf(
                    OrganizationIdentifier.of(OrganizationIdentifierSource.DEARBY_SEED, text("key")!!),
                ),
                name = text("name")!!,
                kind = OrganizationKind.valueOf(text("kind")!!),
                schoolKind = text("schoolKind")?.let(SchoolKind::valueOf),
                establishment = text("establishment")?.let(Establishment::valueOf),
                homepageDomain = homepageDomainOf(text("homepageDomain")),
            )
        }
    }

    private fun read(path: String) = RecordFiles.read(Path.of(path))

    private fun read(paths: List<String>) = RecordFiles.read(paths)

    private fun required(value: List<String>, name: String = "dearby.import.file") =
        value.also { require(it.isNotEmpty()) { "$name is required for ${properties.source}" } }

    private fun year() = properties.year ?: LocalDate.now(ZoneId.of("Asia/Seoul")).year
}

// 가져오기 실행 인자(--dearby.import.*). year는 연도별 표시의 기준 연도(없으면 서울 시각의 올해),
// maxDepth는 정부기관의 차수 한도(최상위가 1). prune은 정리 모드(지울 목록만 남긴다), pruneApply를 함께 줘야 지운다.
// legacy만: decisionsFile은 사람이 쓴 결정 파일, reportFile은 결과를 쓸 파일, apply가 없으면 미리 보기다
@ConfigurationProperties("dearby.import")
data class OrganizationImportProperties(
    val source: String,
    val file: List<String> = emptyList(),
    val departmentsFile: String? = null,
    val universitiesFile: String? = null,
    val locationsFile: String? = null,
    val affiliatesFile: List<String> = emptyList(),
    val companiesDir: String? = null,
    val year: Int? = null,
    val maxDepth: Int = 2,
    val prune: Boolean = false,
    val pruneApply: Boolean = false,
    val decisionsFile: String? = null,
    val reportFile: String? = null,
    val apply: Boolean = false,
)
