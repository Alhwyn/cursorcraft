plugins {
    java
    id("com.gradleup.shadow") version "9.4.1"
    id("xyz.jpenilla.run-paper") version "3.0.2"
}

group = "com.cursorcraft"
version = "0.1.0"
description = "Cursorcraft Paper bridge GUI"

java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(25))
    }
}

repositories {
    mavenCentral()
    maven("https://repo.papermc.io/repository/maven-public/")
    maven("https://repo.xenondevs.xyz/releases")
}

dependencies {
    compileOnly("io.papermc.paper:paper-api:26.1.2.build.19-alpha")
    compileOnly("org.jetbrains:annotations:26.1.0")
    implementation("xyz.xenondevs.invui:invui:2.0.0")
    implementation("com.google.code.gson:gson:2.13.2")
}

tasks {
    shadowJar {
        archiveClassifier.set("")
        mergeServiceFiles()
    }
    build {
        dependsOn(shadowJar)
    }
    runServer {
        minecraftVersion("26.1.2")
    }
    processResources {
        val props =
            mapOf(
                "version" to version,
            )
        inputs.properties(props)
        filteringCharset = "UTF-8"
        filesMatching("plugin.yml") {
            expand(props)
        }
    }
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.release.set(25)
}
