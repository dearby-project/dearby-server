import org.jlleitschuh.gradle.ktlint.tasks.BaseKtLintCheckTask

// 수집 배치(docs/api/collection.md "배치"). DB 없이 API 서버의 /v1/collector/**만 부르므로 jOOQ · Flyway가 없고 코드 생성 DB 없이 빌드된다.
// 플러그인 버전은 루트 build.gradle.kts가 정한다
plugins {
    kotlin("jvm")
    kotlin("plugin.spring")
    id("org.springframework.boot")
    id("io.spring.dependency-management")
    id("org.jlleitschuh.gradle.ktlint")
    id("dev.detekt")
}

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(25)
    }
}

repositories {
    mavenCentral()
}

dependencies {
    implementation("org.springframework.boot:spring-boot-starter")
    implementation("org.springframework.boot:spring-boot-starter-jackson") // 도구 입력 · API 본문 JSON(JsonMapper)
    implementation("tools.jackson.module:jackson-module-kotlin")
    implementation("org.jetbrains.kotlin:kotlin-reflect")
    // fetch_page: 공개 페이지 HTML을 글과 링크로(1세대 JsoupPageFetcher와 같다)
    implementation("org.jsoup:jsoup:1.24.1")
}

kotlin {
    compilerOptions {
        freeCompilerArgs.addAll("-Xjsr305=strict")
    }
}

// 운영 이미지(batch/Dockerfile)가 담는 실행 jar. 루트의 bootJar(scripts/deploy-prod.sh)가 이것도 함께 만든다
tasks.bootJar {
    archiveFileName.set("collector.jar")
}

ktlint {
    version = "1.8.0" // 루트와 같은 버전
    verbose = true
}

detekt {
    buildUponDefaultConfig = true
    config.setFrom(rootProject.file("config/detekt/detekt.yml"))
    basePath = rootProject.layout.projectDirectory
}

// 루트 build.gradle.kts와 같은 까닭: ktlint 작업이 지난 지적을 기억하지 않게 늘 새로 돌리고, 린트 도구는 자기 Kotlin으로 돌린다
tasks.withType<BaseKtLintCheckTask>().configureEach { outputs.upToDateWhen { false } }

configurations.matching { it.name.startsWith("ktlint") || it.name.startsWith("detekt") }.configureEach {
    resolutionStrategy.eachDependency {
        if (requested.group == "org.jetbrains.kotlin") requested.version?.let(::useVersion)
    }
}

tasks.register("lint") {
    group = LifecycleBasePlugin.VERIFICATION_GROUP
    description = "수집 배치의 ktlint 검사와 detekt"
    dependsOn(tasks.ktlintCheck, tasks.detekt)
}

tasks.register("format") {
    group = "formatting"
    description = "수집 배치의 서식을 ktlint로 고친다"
    dependsOn(tasks.ktlintFormat)
}
