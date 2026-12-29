plugins {
    alias(libs.plugins.kotlin.jvm)
    application
}

kotlin { jvmToolchain(17) }

application { mainClass.set("io.github.danix29.piggybank.tools.SignReleaseKt") }

dependencies { implementation(project(":core")) }
