plugins { id("com.android.application") }
android {
    namespace = "com.shinpstudio.tsumego"
    compileSdk = 36
    defaultConfig {
        applicationId = "com.shinpstudio.tsumego"
        minSdk = 34
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
val verifyPersonalModel = tasks.register("verifyPersonalModel") {
    doLast {
        val model = file("src/main/assets/dcnn.js")
        check(model.isFile && model.length() > 100000L) {
            "Run prepare-model.ps1 to bundle the personal-use DCNN before building."
        }
    }
}
tasks.named("preBuild") { dependsOn(verifyPersonalModel) }
