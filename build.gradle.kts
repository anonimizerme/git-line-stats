import javax.xml.parsers.DocumentBuilderFactory

plugins {
    java
    id("org.jetbrains.intellij.platform") version "2.20.1"
}

group = "io.github.gitlinestats"
val pluginXml = DocumentBuilderFactory.newInstance().newDocumentBuilder()
    .parse(file("src/main/resources/META-INF/plugin.xml"))
version = pluginXml.getElementsByTagName("version").item(0).textContent

repositories {
    mavenCentral()
    intellijPlatform { defaultRepositories() }
}

dependencies {
    intellijPlatform {
        val idePath = providers.gradleProperty("idePath").orNull
        if (idePath != null) local(idePath)
        else webstorm(providers.gradleProperty("platformVersion").orElse("2025.3").get())
        bundledPlugin("Git4Idea")
    }
}

java { toolchain { languageVersion.set(JavaLanguageVersion.of(providers.gradleProperty("jdkVersion").orElse("21").get().toInt())) } }
tasks.withType<JavaCompile>().configureEach { options.release.set(21); options.encoding = "UTF-8" }

intellijPlatform {
    buildSearchableOptions = false
    instrumentCode = false
    pluginConfiguration {
        ideaVersion {
            sinceBuild = providers.gradleProperty("sinceBuild").orElse("253")
            untilBuild = providers.gradleProperty("untilBuild").orElse("253.*")
        }
    }
}

tasks.register<JavaExec>("coreTest") {
    dependsOn(tasks.testClasses)
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass.set("io.github.gitlinestats.GitStatsTest")
}
