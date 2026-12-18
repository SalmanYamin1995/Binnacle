subprojects {
    apply(plugin = "java")
    group = "dev.binnacle"
    version = "0.1.1"
    repositories {
        mavenCentral()
        maven("https://repo.papermc.io/repository/maven-public/")
    }
    extensions.configure<JavaPluginExtension> {
        toolchain.languageVersion.set(JavaLanguageVersion.of(25))
    }
    tasks.withType<JavaCompile> { options.encoding = "UTF-8" }
    tasks.withType<Test> { useJUnitPlatform() }
}
