import org.gradle.api.GradleException
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.ksp)
}

fun String.asBuildConfigLiteral(): String =
    "\"" + replace("\\", "\\\\").replace("\"", "\\\"") + "\""

val candidateApplicationId = "id.co.berkahtigaputeri.btp"
val configuredApplicationId = providers.gradleProperty("btpApplicationId")
    .orNull
    ?.trim()
    ?.takeIf(String::isNotBlank)
val applicationIdValue = configuredApplicationId ?: candidateApplicationId

if (applicationIdValue != candidateApplicationId) {
    throw GradleException(
        "BTP_APPLICATION_ID must match the domain-derived permanent ID: $candidateApplicationId"
    )
}
val saasUrl = providers.gradleProperty("btpSaasUrl").orElse("").get().trim()
val supportEmail = providers.gradleProperty("btpSupportEmail")
    .orNull
    ?.trim()
    ?.takeIf { it.isNotBlank() }
    ?: "admin@berkahtigaputeri.co.id"
val supportPhone = "+6288298980621"
val officialWebsiteUrl = "https://berkahtigaputeri.co.id/"
val privacyPolicyUrl = "https://berkahtigaputeri.co.id/kebijakan-privasi/"

require(applicationIdValue.matches(Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+"))) {
    "btpApplicationId must be a valid multi-segment Android application ID."
}
require(saasUrl.isEmpty() || saasUrl.startsWith("https://", ignoreCase = true)) {
    "btpSaasUrl must be an HTTPS URL."
}
require(supportEmail.isEmpty() || (supportEmail.contains("@") && supportEmail.none(Char::isWhitespace))) {
    "btpSupportEmail must be a valid email address."
}

val uploadKeystorePath = providers.environmentVariable("ANDROID_UPLOAD_KEYSTORE_PATH").orNull
val uploadStorePassword = providers.environmentVariable("ANDROID_UPLOAD_STORE_PASSWORD").orNull
val uploadKeyAlias = providers.environmentVariable("ANDROID_UPLOAD_KEY_ALIAS").orNull
val uploadKeyPassword = providers.environmentVariable("ANDROID_UPLOAD_KEY_PASSWORD").orNull
val signingValues = listOf(uploadKeystorePath, uploadStorePassword, uploadKeyAlias, uploadKeyPassword)
val hasAnySigningValue = signingValues.any { !it.isNullOrBlank() }
val hasCompleteSigningValues = signingValues.all { !it.isNullOrBlank() }

val qaKeystorePath = providers.environmentVariable("ANDROID_QA_KEYSTORE_PATH").orNull
val qaStorePassword = providers.environmentVariable("ANDROID_QA_STORE_PASSWORD").orNull
val qaKeyAlias = providers.environmentVariable("ANDROID_QA_KEY_ALIAS").orNull
val qaKeyPassword = providers.environmentVariable("ANDROID_QA_KEY_PASSWORD").orNull
val qaSigningValues = listOf(qaKeystorePath, qaStorePassword, qaKeyAlias, qaKeyPassword)
val hasAnyQaSigningValue = qaSigningValues.any { !it.isNullOrBlank() }
val hasCompleteQaSigningValues = qaSigningValues.all { !it.isNullOrBlank() }

if (hasAnySigningValue && !hasCompleteSigningValues) {
    throw GradleException("Release signing is partially configured. Supply all four ANDROID_UPLOAD_* environment variables.")
}
if (hasAnyQaSigningValue && !hasCompleteQaSigningValues) {
    throw GradleException("QA signing is partially configured. Supply all four ANDROID_QA_* environment variables.")
}

val requestedTaskNames = gradle.startParameter.taskNames.map { it.substringAfterLast(':') }
val productionReleaseTaskRequested = requestedTaskNames.any {
    it in setOf("bundleRelease", "assembleRelease")
}
val productionApkTaskRequested = requestedTaskNames.any {
    it in setOf("assembleRelease", "packageRelease", "installRelease")
}
val qaApkTaskRequested = requestedTaskNames.any {
    it in setOf("assembleQa", "packageQa", "installQa")
}
val debugApkTaskRequested = requestedTaskNames.any {
    it in setOf(
        "assemble",
        "build",
        "assembleDebug",
        "packageDebug",
        "installDebug",
        "assembleDebugAndroidTest",
        "packageDebugAndroidTest",
        "installDebugAndroidTest"
    )
}

val qaPreviewConfigFile = rootProject.file("release/qa-preview.properties")
if (!qaPreviewConfigFile.isFile) {
    throw GradleException("The QA clean-install configuration release/qa-preview.properties is required.")
}
val qaPreviewConfig = Properties().apply {
    qaPreviewConfigFile.inputStream().use { load(it) }
}
val qaPreviewVersionCode = qaPreviewConfig.getProperty("version_code")?.toIntOrNull()
    ?: throw GradleException("QA Preview config must define a numeric version_code.")
val qaPreviewApplicationId = qaPreviewConfig.getProperty("application_id")
val qaPreviewVersionNameSuffix = qaPreviewConfig.getProperty("version_name_suffix")
if (qaPreviewConfig.getProperty("qa_preview_format_version") != "1" ||
    qaPreviewApplicationId != candidateApplicationId ||
    qaPreviewVersionCode !in 1..2_100_000_000 ||
    qaPreviewVersionNameSuffix != "-qa-preview" ||
    qaPreviewConfig.getProperty("install_mode") != "clean_install_only" ||
    qaPreviewConfig.getProperty("signing_environment") != "android-qa" ||
    qaPreviewConfig.getProperty("production_version_ledger") != "not_used"
) {
    throw GradleException("QA Preview config must define the approved clean-install-only channel without Production ledger coupling.")
}

val ciValidationVersionCode = if (qaApkTaskRequested) {
    // QA clean-install builds use only the QA-specific config; they do not load the Production ledger.
    qaPreviewVersionCode
} else {
    val versionLedgerFile = rootProject.file("release/version-ledger.properties")
    if (!versionLedgerFile.isFile) {
        throw GradleException("The internal release/version-ledger.properties file is required.")
    }
    val versionLedger = Properties().apply {
        versionLedgerFile.inputStream().use { load(it) }
    }
    versionLedger.getProperty("ci_validation_version_code")?.toIntOrNull()
        ?: throw GradleException("The internal ledger must define ci_validation_version_code.")
}.also {
    if (it !in 1..2_100_000_000) {
        throw GradleException("ci_validation_version_code is outside the Android versionCode range.")
    }
}

val configuredVersionCodeValue = providers.gradleProperty("btpVersionCode").orNull
val configuredVersionCode = configuredVersionCodeValue?.toIntOrNull()
val ciValidationOnlyValue = providers.gradleProperty("btpCiValidationOnly").orNull
val ciValidationOnly = when (ciValidationOnlyValue) {
    null, "false" -> false
    "true" -> true
    else -> throw GradleException("btpCiValidationOnly must be true or false.")
}
if (configuredVersionCodeValue != null && configuredVersionCode == null) {
    throw GradleException("btpVersionCode must be a positive integer supplied by the build workflow.")
}
val qaCleanInstallOnlyValue = providers.gradleProperty("btpQaCleanInstallOnly").orNull
val qaCleanInstallOnly = when (qaCleanInstallOnlyValue) {
    null, "false" -> false
    "true" -> true
    else -> throw GradleException("btpQaCleanInstallOnly must be true or false.")
}

if (ciValidationOnly) {
    if (!productionReleaseTaskRequested || productionApkTaskRequested || qaApkTaskRequested) {
        throw GradleException("CI validation-only mode may build only an unsigned release-bundle quality candidate.")
    }
    if (hasAnySigningValue || hasAnyQaSigningValue) {
        throw GradleException("CI validation-only mode must not have Production or QA signing material configured.")
    }
    if (configuredVersionCode != ciValidationVersionCode) {
        throw GradleException("CI validation-only versionCode must match ci_validation_version_code in the internal ledger.")
    }
}
if (productionReleaseTaskRequested && hasAnyQaSigningValue) {
    throw GradleException("Production release must never use the separate QA signing credentials.")
}
if (productionReleaseTaskRequested && configuredVersionCode == null) {
    throw GradleException(
        "Production release requires an explicit -PbtpVersionCode value approved in the internal release version ledger."
    )
}
if (productionReleaseTaskRequested && !ciValidationOnly && !hasCompleteSigningValues) {
    throw GradleException("Production release requires the established company-controlled ANDROID_UPLOAD_* signing identity.")
}
if (debugApkTaskRequested) {
    throw GradleException(
        "DEBUG APK generation is disabled. Use the approved QA Preview or Production Signed APK workflow."
    )
}
if (qaApkTaskRequested && ciValidationOnly) {
    throw GradleException("QA Preview cannot use CI validation-only mode.")
}
if (qaApkTaskRequested && !qaCleanInstallOnly) {
    throw GradleException("QA Preview is restricted to the explicit clean-install-only workflow.")
}
if (qaApkTaskRequested && hasAnySigningValue) {
    throw GradleException("QA Preview must not receive or use Production ANDROID_UPLOAD_* signing material.")
}
if (qaApkTaskRequested && !hasCompleteQaSigningValues) {
    throw GradleException("QA Preview requires the separate android-qa signing identity through ANDROID_QA_*.")
}
if (qaApkTaskRequested && configuredVersionCode != qaPreviewVersionCode) {
    throw GradleException("QA Preview versionCode must match release/qa-preview.properties and must not use the Production release ledger.")
}
if (productionApkTaskRequested && !hasCompleteSigningValues) {
    throw GradleException("Production APK assembly requires the established production ANDROID_UPLOAD_* signing identity.")
}
val resolvedVersionCode = configuredVersionCode ?: ciValidationVersionCode

require(resolvedVersionCode in 1..2_100_000_000) {
    "btpVersionCode must be between 1 and 2,100,000,000."
}


android {
    namespace = "id.berkahtigaputeri.basicpos"
    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }

    defaultConfig {
        // Debug defaults to the candidate. Signed release requires BTP_APPLICATION_ID to be configured.
        applicationId = applicationIdValue
        minSdk = 24
        targetSdk = 36
        versionCode = resolvedVersionCode
        versionName = "0.1.0"
        testInstrumentationRunner = "id.berkahtigaputeri.basicpos.BerkahPosTestRunner"
        buildConfigField("String", "SAAS_URL", saasUrl.asBuildConfigLiteral())
        buildConfigField("String", "SUPPORT_EMAIL", supportEmail.asBuildConfigLiteral())
        buildConfigField("String", "SUPPORT_PHONE", supportPhone.asBuildConfigLiteral())
        buildConfigField("String", "WEBSITE_URL", officialWebsiteUrl.asBuildConfigLiteral())
        buildConfigField("String", "PRIVACY_POLICY_URL", privacyPolicyUrl.asBuildConfigLiteral())
        // Experimental personal QRIS transfer remains disabled unless a build type opts in.
        buildConfigField("boolean", "PERSONAL_QRIS_TRANSFER_TEST_ENABLED", "false")
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    signingConfigs {
        if (hasCompleteSigningValues) {
            create("release") {
                storeType = "JKS"
                storeFile = file(uploadKeystorePath!!)
                storePassword = uploadStorePassword
                keyAlias = uploadKeyAlias
                keyPassword = uploadKeyPassword
            }
        }
        if (hasCompleteQaSigningValues) {
            create("qa") {
                storeType = "JKS"
                storeFile = file(qaKeystorePath!!)
                storePassword = qaStorePassword
                keyAlias = qaKeyAlias
                keyPassword = qaKeyPassword
            }
        }
    }

    buildTypes {
        debug {
            versionNameSuffix = "-debug"
            buildConfigField("boolean", "PERSONAL_QRIS_TRANSFER_TEST_ENABLED", "true")
        }
        release {
            buildConfigField("boolean", "PERSONAL_QRIS_TRANSFER_TEST_ENABLED", "false")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            if (hasCompleteSigningValues) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
        // QA Preview retains the permanent package ID but uses the separate android-qa signer.
        // It is a clean-install-only test build and cannot update or be updated by Production.
        create("qa") {
            initWith(getByName("debug"))
            applicationIdSuffix = null
            versionNameSuffix = qaPreviewVersionNameSuffix
            matchingFallbacks += listOf("debug")
            isDebuggable = true
            resValue("string", "app_name", "BERKAH POS QA PREVIEW")
            buildConfigField("boolean", "PERSONAL_QRIS_TRANSFER_TEST_ENABLED", "true")
            isMinifyEnabled = false
            isShrinkResources = false
            if (hasCompleteQaSigningValues) {
                signingConfig = signingConfigs.getByName("qa")
            }
        }
    }

    sourceSets {
        // Migration tests use a historical SQLite fixture and Room's real migration validation.
        getByName("androidTest").assets.srcDir("$projectDir/schemas")
    }

    lint {
        abortOnError = true
        checkReleaseBuilds = true
    }

    testOptions {
        unitTests.isReturnDefaultValues = false
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

/*
 * Room KSP exports one schema JSON file to a shared directory for all build variants.
 * Ensure debug KSP owns the first write before the release variant reads/updates that
 * same versioned schema; otherwise parallel KSP workers can observe a zero-byte file.
 */
tasks.configureEach {
    when (name) {
        "kspReleaseKotlin" -> mustRunAfter("kspDebugKotlin")
        "kspQaKotlin" -> mustRunAfter("kspDebugKotlin", "kspReleaseKotlin")
    }
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.core.splashscreen)
    implementation(libs.androidx.core)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)

    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    implementation(libs.androidx.datastore.preferences)
    implementation(libs.bouncycastle.provider)
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.coroutines.android)

    // CameraX provides the live preview; ZXing decodes barcode frames entirely on-device.
    implementation(libs.androidx.camera.core)
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.camera.view)
    implementation(libs.zxing.core)

    testImplementation(libs.junit)

    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)

    debugImplementation(libs.androidx.compose.ui.tooling)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}
