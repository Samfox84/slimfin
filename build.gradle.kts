plugins {
    id("com.android.application") version "9.3.3" apply false
    /* Pins the Kotlin compiler AGP uses (no Compose is used). */
    id("org.jetbrains.kotlin.plugin.compose") version "2.4.21" apply false
}
