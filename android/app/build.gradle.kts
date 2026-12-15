plugins { id("com.android.application") }

android {
    namespace = "ch.plum.acrecomp"
    compileSdk = 35
    ndkVersion = "27.3.13750724"   // the NDK tools/build_android_so.sh uses; AGP strips libacrecomp.so with it
    buildToolsVersion = "35.0.0"
    defaultConfig {
        applicationId = "ch.plum.acrecomp"
        minSdk = 29
        targetSdk = 35
        versionCode = 30
        versionName = "0.5.8"
        ndk { abiFilters += "arm64-v8a" }
    }
    // libacrecomp.so (runtime + lifted game code) is prebuilt locally with the
    // NDK from the user's own AssassinsCreed_Dx9.exe; see port/RECOMP_STATUS.md.
    packaging {
        jniLibs {
            useLegacyPackaging = true
            /* Preserve patchelf-patched .dynstr PT_LOAD alignment on prebuilt Turnip on Android 15/16. */
            keepDebugSymbols += "**/libvulkan_turnip.so"
        }
    }
    buildTypes {
        getByName("debug") { isDebuggable = true }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
