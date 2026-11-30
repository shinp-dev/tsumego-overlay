import java.security.MessageDigest
plugins { id("com.android.application") }
android {
    namespace = "com.shinpstudio.tsumego"
    compileSdk = 36
    defaultConfig {
        applicationId = "com.shinpstudio.tsumego"
        minSdk = 34
        targetSdk = 36
        versionCode = 2
        versionName = "0.2.0"
        ndk { abiFilters += "arm64-v8a" }
    }
    packaging {
        jniLibs.useLegacyPackaging = true
        jniLibs.keepDebugSymbols += setOf("**/libkatago.so","**/libkatago_opencl.so")
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
dependencies { testImplementation("junit:junit:4.13.2") }
val verifyKataGo = tasks.register("verifyKataGo") {
    doLast {
        val model = file("src/main/assets/katago/model.bin.gz.asset")
        val lib = file("src/main/jniLibs/arm64-v8a/libkatago.so")
        fun hash(f: java.io.File): String {
            val d=MessageDigest.getInstance("SHA-256")
            f.inputStream().use { input ->
                val b=ByteArray(65536)
                while(true){val n=input.read(b);if(n<0)break;d.update(b,0,n)}
            }
            return d.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
        }
        check(model.isFile && lib.isFile) {"Run prepare-model.ps1 to copy KataGo from the local igo-review-overlay checkout."}
        check(hash(model)=="f57fddf4672364d385d6ab177364ab819810d1123e229cb2649c4f337a2160b1") {"KataGo model checksum mismatch"}
        check(hash(lib)=="4b3be7761136c6f753e8175f304885b6d5b819296830582972dce35d56ef4dc6") {"KataGo CPU binary checksum mismatch"}
        check(!file("src/main/assets/dcnn.js").exists()) {"Remove the old dcnn.js via prepare-model.ps1"}
        val lion=file("src/main/assets/katago/lionffen.bin.gz.asset")
        val lionSha=file("src/main/assets/katago/lionffen.sha256")
        check(lion.isFile && lionSha.isFile) {"Run prepare-model.ps1 to bundle Lionffen."}
        check(hash(lion)==lionSha.readText().trim()) {"Lionffen checksum mismatch"}
        val gpu=file("src/main/jniLibs/arm64-v8a/libkatago_opencl.so")
        if(gpu.isFile)check(hash(gpu)==rootProject.file(".personal-engine/opencl.sha256").readText().trim()) {"GPU binary checksum mismatch"}
    }
}
tasks.configureEach {
    if(name=="preBuild" || (name.startsWith("merge")&&(name.endsWith("Assets")||name.endsWith("JniLibFolders")||name.endsWith("NativeLibs")))) dependsOn(verifyKataGo)
}
