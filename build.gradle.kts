import org.jlleitschuh.gradle.ktlint.tasks.BaseKtLintCheckTask

// Flyway Gradle 플러그인은 DB 지원 모듈을 빌드 스크립트 클래스패스에서만 찾는다
buildscript {
    dependencies {
        classpath("org.flywaydb:flyway-database-postgresql:13.13.0")
    }
}

plugins {
    kotlin("jvm") version "2.4.21"
    kotlin("plugin.spring") version "2.4.21"
    id("org.springframework.boot") version "4.2.0"
    id("io.spring.dependency-management") version "1.1.7"
    id("org.flywaydb.flyway") version "13.13.0"
    id("org.jooq.jooq-codegen-gradle") version "3.21.10"
    id("org.jlleitschuh.gradle.ktlint") version "14.2.0"
    id("dev.detekt") version "2.0.0-alpha.6"
}

group = "io.wid"
version = "0.0.1-SNAPSHOT"

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(25)
    }
}

repositories {
    mavenCentral()
}

val flywayMigration: Configuration = configurations.create("flywayMigration")

dependencies {
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    implementation("org.springframework.boot:spring-boot-starter-validation") // 요청 DTO의 @Valid
    implementation("org.springframework.boot:spring-boot-starter-security")
    // 서비스 access token(RS256 JWT) 서명·검증. 애플·구글 ID 토큰 검증에도 같은 Nimbus 라이브러리를 쓴다
    implementation("org.springframework.boot:spring-boot-starter-security-oauth2-resource-server")
    // 외부 로그인 제공자 호출(공개키·토큰 교환·사용자 조회). 시간 제한은 spring.http.clients
    implementation("org.springframework.boot:spring-boot-starter-restclient")
    // FCM 보내기(adaptor/push/fcm)의 OAuth access token. 서비스 계정 키로 받고 만료 전까지 다시 쓴다(Google 공식 라이브러리)
    implementation("com.google.auth:google-auth-library-oauth2-http:1.58.0")
    implementation("org.springframework.boot:spring-boot-starter-flyway")
    implementation("org.springframework.boot:spring-boot-starter-jooq")
    implementation("org.flywaydb:flyway-database-postgresql")
    implementation("org.jetbrains.kotlin:kotlin-reflect")
    implementation("tools.jackson.module:jackson-module-kotlin")
    // 저장소 구현이 유일 키 충돌의 제약 이름(PSQLException)을 읽어 도메인 충돌로 바꾼다
    implementation("org.postgresql:postgresql")
    // 파일 저장소(S3 호환, docs/api/uploads.md): 업로드 주소 서명(S3Presigner)과 올린 파일 확인·옮기기(S3Client)
    implementation(platform("software.amazon.awssdk:bom:2.59.7"))
    implementation("software.amazon.awssdk:s3")
    // 로고 자동 받기(#176)의 홈페이지 HTML 읽기: 글자 코드 판별(학교 사이트는 EUC-KR이 많다)과 header · nav 안 img 찾기
    implementation("org.jsoup:jsoup:1.24.1")
    // 맞춤 대기열의 취향 유사도(docs/api/recommendation.md "임베딩 만들기"): 서버 JVM 안에서 ONNX 모델(KURE-v1)을 돌린다(외부 API 없음).
    // 토크나이저는 HF tokenizer.json을 DJL로 읽는다. 예전 dearby-api batch와 같은 판이고 모델 파일은 Dockerfile이 받는다
    implementation("com.microsoft.onnxruntime:onnxruntime:1.32.0")
    implementation("ai.djl.huggingface:tokenizers:0.40.0")
    // 자동 테스트는 권한 판정 · 부여 규칙만 둔다(#136, 2026-11-11 사용자 합의). 그 밖의 테스트는 쓰지 않는다
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
    flywayMigration("org.postgresql:postgresql")
    jooqCodegen("org.postgresql:postgresql")
}

kotlin {
    compilerOptions {
        freeCompilerArgs.addAll("-Xjsr305=strict", "-Xannotation-default-target=param-property")
    }
}

// 로컬 실행은 local 프로필(application-local.yaml이 .env.local을 읽는다). SPRING_PROFILES_ACTIVE로 바꿀 수 있다
tasks.bootRun {
    environment("SPRING_PROFILES_ACTIVE", System.getenv("SPRING_PROFILES_ACTIVE") ?: "local")
}

// 운영 이미지(Dockerfile)가 담는 실행 jar. 이름을 고정해 Dockerfile이 버전과 무관하게 집는다
tasks.bootJar {
    archiveFileName.set("app.jar")
}

// jOOQ 코드 생성용 DB 접속 정보: -P 속성 > 환경 변수 > 로컬 compose의 postgres-test(이 DB 전용 계정이라 비밀이 아니다).
// 앱이 쓰는 DB_* 변수는 읽지 않는다. 빌드마다 이 DB를 비우므로 이름이 _test로 끝나는 DB만 받는다
fun testDbSetting(property: String, env: String, default: String): String =
    providers.gradleProperty(property).orElse(providers.environmentVariable(env)).getOrElse(default)

val testDbUrl =
    testDbSetting(
        "testDbUrl",
        "TEST_DB_URL",
        "jdbc:postgresql://localhost:${System.getenv("TEST_DB_PORT") ?: "5435"}/dearby_server_test",
    )
val testDbUser = testDbSetting("testDbUser", "TEST_DB_USER", "dearby_server_test")
val testDbPassword = testDbSetting("testDbPassword", "TEST_DB_PASSWORD", "dearby_server_test")
check(testDbUrl.substringAfterLast('/').substringBefore('?').endsWith("_test")) {
    "jOOQ 코드 생성용 DB는 빌드마다 비워지므로 이름이 _test로 끝나야 한다: $testDbUrl"
}

// 컴파일 전에 코드 생성용 DB를 비우고 마이그레이션을 모두 적용한 뒤 그 스키마로 jOOQ 코드를 생성한다.
// 결과는 build/ 아래에 두고 커밋하지 않는다. 그래서 컴파일(build·bootRun)마다 이 DB가 떠 있어야 한다
val migrations = layout.projectDirectory.dir("src/main/resources/db/migration")
val jooqOutput = layout.buildDirectory.dir("generated-sources/jooq")

flyway {
    url = testDbUrl
    user = testDbUser
    password = testDbPassword
    locations = arrayOf("filesystem:${migrations.asFile.absolutePath}")
    configurations = arrayOf(flywayMigration.name)
    cleanDisabled = false
}

jooq {
    configuration {
        jdbc {
            driver = "org.postgresql.Driver"
            url = testDbUrl
            user = testDbUser
            password = testDbPassword
        }
        generator {
            name = "org.jooq.codegen.KotlinGenerator"
            database {
                name = "org.jooq.meta.postgres.PostgresDatabase"
                inputSchema = "public"
                includes = ".*"
                excludes = "flyway_schema_history"
            }
            target {
                packageName = "io.wid.dearby.adaptor.persistence.jooq"
                directory = jooqOutput.get().asFile.absolutePath
            }
        }
    }
}

tasks.flywayMigrate {
    dependsOn(tasks.flywayClean) // 매번 빈 스키마에서 전체 마이그레이션
}

tasks.jooqCodegen {
    dependsOn(tasks.flywayMigrate)
}

// 권한 판정 테스트(#136) 가운데 DB가 필요한 것은 빌드가 방금 마이그레이션한 코드 생성용 DB에 붙어 트랜잭션 안에서 쓰고 되돌린다
tasks.test {
    useJUnitPlatform()
    systemProperty("testDbUrl", testDbUrl)
    systemProperty("testDbUser", testDbUser)
    systemProperty("testDbPassword", testDbPassword)
}

// 생성 코드를 소스로 등록한다. 태스크를 넘기므로 compileKotlin이 jooqCodegen에 의존한다
sourceSets.main {
    kotlin.srcDir(tasks.jooqCodegen)
}

// 린트: ktlint(서식, 규칙은 .editorconfig)와 detekt(코드 냄새, 조정은 config/detekt/detekt.yml). 둘 다 check에 들어가 build·CI에서 돈다.
// ./gradlew lint는 검사만 하고 ./gradlew format은 ktlint로 고친다. 저장할 때는 ktlint CLI가 그 파일 하나만 고친다
ktlint {
    version = "1.8.0" // 저장할 때 도는 Homebrew ktlint CLI와 같은 버전
    verbose = true // 위반마다 규칙 이름을 붙인다(CLI 출력처럼)
}

detekt {
    buildUponDefaultConfig = true
    config.setFrom("config/detekt/detekt.yml")
    basePath = layout.projectDirectory
}

// main 소스 세트에는 jOOQ 생성 코드도 들어 있어 그대로 두면 ktlint가 생성 코드까지 보고, 코드 생성 DB를 비우고 다시 만드는
// 작업(flywayClean → jooqCodegen)을 먼저 돌린다. 직접 쓴 코드만 보게 해서 린트가 DB 없이 돈다. detekt 기본 작업은 원래 src/만 본다
listOf("runKtlintCheckOverMainSourceSet", "runKtlintFormatOverMainSourceSet").forEach {
    tasks.named<BaseKtLintCheckTask>(it) { setSource(file("src/main/kotlin")) }
}

// ktlint 작업은 위반이 있던 파일을 지운 뒤에도 그 지적을 기억하고 UP-TO-DATE로 넘겨 계속 실패한다(플러그인 14.2.0, #46).
// 검사는 몇 초라 늘 새로 돌린다
tasks.withType<BaseKtLintCheckTask>().configureEach { outputs.upToDateWhen { false } }

// 린트 도구는 자기가 빌드된 Kotlin 컴파일러로 돌아야 한다. Spring 의존성 관리가 모든 설정의 Kotlin을 프로젝트 버전으로 맞추므로
// 린트 도구 설정에서는 도구가 요청한 버전으로 되돌린다(ktlint-gradle FAQ, detekt 문서 "Gradle runtime dependencies")
configurations.matching { it.name.startsWith("ktlint") || it.name.startsWith("detekt") }.configureEach {
    resolutionStrategy.eachDependency {
        if (requested.group == "org.jetbrains.kotlin") requested.version?.let(::useVersion)
    }
}

tasks.register("lint") {
    group = LifecycleBasePlugin.VERIFICATION_GROUP
    description = "ktlint 검사와 detekt를 돌린다(커밋 전 검사·CI). 코드 생성 DB 없이 돈다"
    dependsOn(tasks.ktlintCheck, tasks.detekt)
}

tasks.register("format") {
    group = "formatting"
    description = "ktlint로 서식을 고친다. 고칠 수 없는 위반은 남겨 알린다"
    dependsOn(tasks.ktlintFormat)
}

// 커밋 전 검사(.githooks/pre-commit이 ./gradlew lint를 돌린다)를 git에 연결한다. 컴파일할 때마다 맞춰 두므로 손으로 설정하지 않는다.
// git 저장소가 아닌 곳과 CI(CI 환경 변수)에서는 건너뛴다
val installGitHooks = tasks.register<Exec>("installGitHooks") {
    description = "git core.hooksPath를 .githooks로 맞춘다"
    val gitDir = layout.projectDirectory.file(".git").asFile // worktree에서는 파일이다
    onlyIf { gitDir.exists() && System.getenv("CI") == null }
    commandLine("git", "config", "core.hooksPath", ".githooks")
}

tasks.compileKotlin {
    dependsOn(installGitHooks)
}
