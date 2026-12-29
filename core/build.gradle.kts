plugins {
    alias(libs.plugins.kotlin.jvm)
}

kotlin { jvmToolchain(17) }

dependencies {
    // Only its lightweight API: no provider is registered, so R8 keeps what is really used.
    implementation(libs.bouncycastle)
    testImplementation(libs.junit)
}
