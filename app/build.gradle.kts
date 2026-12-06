import org.gradle.api.GradleException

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
val ocdeIssuerPublicJwk = providers.gradleProperty("btpOcdeIssuerPublicJwk").orElse("").get().trim()
val ocdeIssuerKeyId = providers.gradleProperty("btpOcdeIssuerKeyId")
    .orNull
    ?.trim()
    ?.takeIf(String::isNotBlank)
    ?: "ocde-issuer-1"

require(applicationIdValue.matches(Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+"))) {
    "btpApplicationId must be a valid multi-segment Android application ID."
}
require(saasUrl.isEmpty() || saasUrl.startsWith("https://", ignoreCase = true)) {
    "btpSaasUrl must be an HTTPS URL."
}
require(supportEmail.isEmpty() || (supportEmail.contains("@") && supportEmail.none(Char::isWhitespace))) {
    "btpSupportEmail must be a valid email address."
}
require(ocdeIssuerKeyId.matches(Regex("[A-Za-z0-9._-]{1,64}"))) {
    "btpOcdeIssuerKeyId must be a valid key identifier."
}
require(ocdeIssuerPublicJwk.isEmpty() || ocdeIssuerPublicJwk.startsWith("{")) {
    "btpOcdeIssuerPublicJwk must be a public EC JWK JSON object."
}

val uploadKeystorePath = providers.environmentVariable("ANDROID_UPLOAD_KEYSTORE_PATH").orNull
val uploadStorePassword = providers.environmentVariable("ANDROID_UPLOAD_STORE_PASSWORD").orNull
val uploadKeyAlias = providers.environmentVariable("ANDROID_UPLOAD_KEY_ALIAS").orNull
val uploadKeyPassword = providers.environmentVariable("ANDROID_UPLOAD_KEY_PASSWORD").orNull
val signingValues = listOf(uploadKeystorePath, uploadStorePassword, uploadKeyAlias, uploadKeyPassword)
val hasAnySigningValue = signingValues.any { !it.isNullOrBlank() }
val hasCompleteSigningValues = signingValues.all { !it.isNullOrBlank() }

if (hasAnySigningValue && !hasCompleteSigningValues) {
    throw GradleException("Release signing is partially configured. Supply all four ANDROID_UPLOAD_* environment variables.")
}

val qaKeystorePath = providers.environmentVariable("ANDROID_QA_KEYSTORE_PATH").orNull
val qaStorePassword = providers.environmentVariable("ANDROID_QA_STORE_PASSWORD").orNull
val qaKeyAlias = providers.environmentVariable("ANDROID_QA_KEY_ALIAS").orNull
val qaKeyPassword = providers.environmentVariable("ANDROID_QA_KEY_PASSWORD").orNull
val qaSigningValues = listOf(qaKeystorePath, qaStorePassword, qaKeyAlias, qaKeyPassword)
val hasAnyQaSigningValue = qaSigningValues.any { !it.isNullOrBlank() }
val hasCompleteQaSigningValues = qaSigningValues.all { !it.isNullOrBlank() }
val requirePersistentQaSigning =
    providers.gradleProperty("btpRequirePersistentQaSigning").orNull == "true"
val configuredVersionCode = providers.gradleProperty("btpVersionCode")
    .orNull
    ?.toIntOrNull()
    ?: 1

if (hasAnyQaSigningValue && !hasCompleteQaSigningValues) {
    throw GradleException("QA signing is partially configured. Supply all four ANDROID_QA_* environment variables.")
}
if (requirePersistentQaSigning && !hasCompleteQaSigningValues) {
    throw GradleException("Persistent QA signing is required. Configure the android-qa Environment secrets before building the distributable QA APK.")
}
require(configuredVersionCode in 1..2_100_000_000) {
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
        versionCode = configuredVersionCode
        versionName = "0.1.0"
        testInstrumentationRunner = "id.berkahtigaputeri.basicpos.BerkahPosTestRunner"
        buildConfigField("String", "SAAS_URL", saasUrl.asBuildConfigLiteral())
        buildConfigField("String", "SUPPORT_EMAIL", supportEmail.asBuildConfigLiteral())
        buildConfigField("String", "SUPPORT_PHONE", supportPhone.asBuildConfigLiteral())
        buildConfigField("String", "WEBSITE_URL", officialWebsiteUrl.asBuildConfigLiteral())
        buildConfigField("String", "PRIVACY_POLICY_URL", privacyPolicyUrl.asBuildConfigLiteral())
        // Public verification key only; the matching private JWK stays in Cloudflare secrets.
        buildConfigField("String", "OCDE_ISSUER_PUBLIC_JWK", ocdeIssuerPublicJwk.asBuildConfigLiteral())
        buildConfigField("String", "OCDE_ISSUER_KEY_ID", ocdeIssuerKeyId.asBuildConfigLiteral())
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
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        release {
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
        // QA is a side-by-side install with its own persistent signing identity.
        // Local developers may build with the normal debug signer, but CI distribution
        // requires btpRequirePersistentQaSigning=true and the dedicated android-qa key.
        create("qa") {
            initWith(getByName("debug"))
            // Use a fresh application ID so this persistent-signed preview can coexist
            // with any earlier QA package already installed on a tester device.
            applicationIdSuffix = ".qa.preview"
            versionNameSuffix = "-qa-preview"
            matchingFallbacks += listOf("debug")
            isDebuggable = true
            isMinifyEnabled = false
            isShrinkResources = false
            signingConfig = if (hasCompleteQaSigningValues) {
                signingConfigs.getByName("qa")
            } else {
                signingConfigs.getByName("debug")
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
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)

    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    implementation(libs.androidx.datastore.preferences)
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
