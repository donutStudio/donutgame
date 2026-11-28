plugins { java }

dependencies {
    compileOnly(project(":"))
    compileOnly("io.papermc.paper:paper-api:26.2.build.127-stable")
    testImplementation(project(":"))
    testImplementation("io.papermc.paper:paper-api:26.2.build.127-stable")
}

tasks.compileJava {
    dependsOn(":shadowJar")
    options.compilerArgs.add("-Xlint:deprecation")
}

val verifySurvival by tasks.registering(JavaExec::class) {
    group = "verification"
    dependsOn(tasks.testClasses)
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass.set("com.donutsforlife11.zombiesurvival.SurvivalBalanceChecks")
}

tasks.check { dependsOn(verifySurvival) }
tasks.test { failOnNoDiscoveredTests.set(false) }

