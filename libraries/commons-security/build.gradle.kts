plugins {
    `java-library`
}

group = "com.commons"
version = "1.0.0"

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(25)
    }
}

repositories {
    mavenCentral()
}

dependencies {
    api(platform("org.springframework.boot:spring-boot-dependencies:4.2.0"))
    api("org.springframework.security:spring-security-config")
    api("org.springframework.security:spring-security-oauth2-resource-server")
    api("org.springframework.security:spring-security-oauth2-jose")
    compileOnly("jakarta.servlet:jakarta.servlet-api")
    compileOnly(platform("org.springframework.cloud:spring-cloud-dependencies:2026.0.0"))
    compileOnly("io.github.openfeign:feign-core")
}
