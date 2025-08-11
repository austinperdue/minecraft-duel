plugins {
    id("java")
    id("io.papermc.paperweight.userdev") version "2.0.0-beta.18"
}

group = "com.austinperdue"
version = "0.1.0"

repositories {
    mavenCentral()
    maven("https://repo.papermc.io/repository/maven-public/")
}

dependencies {
    // API + mappings
    paperweight.paperDevBundle("1.21.8-R0.1-SNAPSHOT")

    testImplementation(platform("org.junit:junit-bom:5.10.0"))
    testImplementation("org.junit.jupiter:junit-jupiter")
}

java { toolchain { languageVersion.set(JavaLanguageVersion.of(21)) } }

// produce server-ready jar
tasks.assemble { dependsOn(tasks.reobfJar) }

tasks.test { useJUnitPlatform() }
