package io.github.ptitjes.lava.core.foundation.storage

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import java.io.File
import java.util.Locale

private const val LIB_PATH_PROPERTY_NAME = "androidx.sqlite.driver.bundled.path"
private const val LIB_NAME_PROPERTY_NAME = "androidx.sqlite.driver.bundled.name"
private const val SQLITE_JNI_NAME = "sqliteJni"

private val hostNativeLibraryInit by lazy { configureHostNativeLibraryIfNeeded() }

internal actual suspend fun openDriverConnection(fileName: String): SQLiteConnection {
    hostNativeLibraryInit
    val driver = BundledSQLiteDriver()
    return driver.open(fileName)
}

private fun configureHostNativeLibraryIfNeeded() {
    if (isAndroidRuntime()) return
    if (
        System.getProperty(LIB_PATH_PROPERTY_NAME) != null &&
            System.getProperty(LIB_NAME_PROPERTY_NAME) != null
    ) {
        return
    }
    val [resourcePath, extension] = resolveHostLibraryResource() ?: return
    val classLoader = LavaDatabase::class.java.classLoader ?: return
    classLoader.getResourceAsStream(resourcePath)?.use { input ->
        val tempFile = File.createTempFile("androidx_${SQLITE_JNI_NAME}_", ".$extension").canonicalFile
        tempFile.deleteOnExit()
        tempFile.outputStream().use { output -> input.copyTo(output) }
        val parentDir = tempFile.parent ?: return
        System.setProperty(LIB_PATH_PROPERTY_NAME, parentDir)
        System.setProperty(LIB_NAME_PROPERTY_NAME, tempFile.name)
    }
}

private fun isAndroidRuntime(): Boolean {
    val vmName = System.getProperty("java.vm.name")
    val runtimeName = System.getProperty("java.runtime.name")
    return vmName.equals("Dalvik", ignoreCase = true) ||
        runtimeName?.contains("android", ignoreCase = true) == true
}

private fun resolveHostLibraryResource(): Pair<String, String>? {
    val osPrefix = resolveOsPrefix() ?: return null
    val archSuffix = resolveArchSuffix() ?: return null
    val [prefix, extension] =
        when (osPrefix) {
            "linux" -> "lib" to "so"
            "osx" -> "lib" to "dylib"
            "windows" -> "" to "dll"
            else -> return null
        }
    return "natives/${osPrefix}_$archSuffix/$prefix$SQLITE_JNI_NAME.$extension" to extension
}

private fun resolveOsPrefix(): String? {
    val osName = System.getProperty("os.name")?.lowercase(Locale.US) ?: return null
    return when {
        osName.contains("linux") -> "linux"
        osName.contains("mac") || osName.contains("osx") -> "osx"
        osName.contains("windows") -> "windows"
        else -> null
    }
}

private fun resolveArchSuffix(): String? {
    val osArch = System.getProperty("os.arch")?.lowercase(Locale.US) ?: return null
    return when {
        osArch == "aarch64" -> "arm64"
        osArch.contains("arm") -> if (osArch.contains("64")) "arm64" else "arm32"
        osArch.contains("64") -> "x64"
        osArch.contains("86") -> "x86"
        else -> null
    }
}
