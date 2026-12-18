dependencies {
    implementation(project(":protocol"))
    implementation("com.google.code.gson:gson:2.15.0")
    testImplementation(platform("org.junit:junit-bom:6.1.3"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}
tasks.jar {
    archiveFileName.set("binnacle-dashboard.jar")
    manifest { attributes("Main-Class" to "dev.binnacle.dashboard.Main") }
    from({ configurations.runtimeClasspath.get().map { if (it.isDirectory) it else zipTree(it) } })
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
}
