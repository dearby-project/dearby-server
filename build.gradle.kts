// Flyway Gradle 플러그인은 DB 지원 모듈을 빌드 스크립트 클래스패스에서만 찾는다
buildscript {
    dependencies {
        classpath("org.flywaydb:flyway-database-postgresql:12.4.0")
    }
}

plugins {
    kotlin("jvm") version "2.3.21"
    kotlin("plugin.spring") version "2.3.21"
    id("org.springframework.boot") version "4.1.1"
    id("io.spring.dependency-management") version "1.1.7"
    id("org.flywaydb.flyway") version "12.4.0"
    id("org.jooq.jooq-codegen-gradle") version "3.21.7"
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
    implementation("org.springframework.boot:spring-boot-starter-flyway")
    implementation("org.springframework.boot:spring-boot-starter-jooq")
    implementation("org.flywaydb:flyway-database-postgresql")
    implementation("org.jetbrains.kotlin:kotlin-reflect")
    implementation("tools.jackson.module:jackson-module-kotlin")
    // 저장소 구현이 유일 키 충돌의 제약 이름(PSQLException)을 읽어 도메인 충돌로 바꾼다
    implementation("org.postgresql:postgresql")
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

// jOOQ 코드 생성용 DB 접속 정보: -P 속성 > 환경 변수 > 로컬 compose의 postgres-test(이 DB 전용 계정이라 비밀이 아니다).
// 앱이 쓰는 DB_* 변수는 읽지 않는다. 빌드마다 이 DB를 비우므로 이름이 _test로 끝나는 DB만 받는다
fun testDbSetting(property: String, env: String, default: String): String =
    providers.gradleProperty(property).orElse(providers.environmentVariable(env)).getOrElse(default)

val testDbUrl = testDbSetting("testDbUrl", "TEST_DB_URL", "jdbc:postgresql://localhost:${System.getenv("TEST_DB_PORT") ?: "5435"}/dearby_server_test")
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

// 생성 코드를 소스로 등록한다. 태스크를 넘기므로 compileKotlin이 jooqCodegen에 의존한다
sourceSets.main {
    kotlin.srcDir(tasks.jooqCodegen)
}
