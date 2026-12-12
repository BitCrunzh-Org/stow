package app.stow.buildlogic

import org.gradle.api.Project

/** Android SDK levels for the app and the shared libraries (slice 003 AC-2). */
const val ANDROID_COMPILE_SDK = 36
const val ANDROID_MIN_SDK = 26

/** Reads the [AndroidSwitch] inputs through Gradle providers (configuration-cache safe). */
fun Project.isAndroidEnabled(): Boolean {
    val localProperties = rootProject.layout.projectDirectory.file("local.properties")
    return AndroidSwitch.isEnabled(
        stowAndroid = providers.gradleProperty(AndroidSwitch.PROPERTY).orNull,
        environment =
            AndroidSwitch.SDK_VARIABLES
                .mapNotNull { name -> providers.environmentVariable(name).orNull?.let { name to it } }
                .toMap(),
        localProperties =
            if (localProperties.asFile.isFile) {
                providers.fileContents(localProperties).asText.get()
            } else {
                null
            },
    )
}
