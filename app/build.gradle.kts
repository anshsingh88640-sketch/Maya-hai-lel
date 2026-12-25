import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.util.zip.CRC32
import java.util.zip.DeflaterOutputStream
import org.gradle.api.DefaultTask
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.TaskAction

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.kotlin.compose)
  alias(libs.plugins.google.devtools.ksp)
  alias(libs.plugins.secrets)
}

abstract class PrepareOffline3dStackTask : DefaultTask() {
  @get:OutputDirectory
  abstract val outputThreeDir: DirectoryProperty

  @TaskAction
  fun buildOffline3dAssets() {
    val dir = outputThreeDir.get().asFile
    dir.mkdirs()

    val downloads = mapOf(
      "three.min.js" to "https://cdn.jsdelivr.net/npm/three@0.169.0/build/three.module.min.js",
      "GLTFLoader.js" to "https://cdn.jsdelivr.net/npm/three@0.169.0/examples/jsm/loaders/GLTFLoader.js",
      "BufferGeometryUtils.js" to "https://cdn.jsdelivr.net/npm/three@0.169.0/examples/jsm/utils/BufferGeometryUtils.js",
      "RGBELoader.js" to "https://cdn.jsdelivr.net/npm/three@0.169.0/examples/jsm/loaders/RGBELoader.js",
      "three-vrm.min.js" to "https://cdn.jsdelivr.net/npm/@pixiv/three-vrm@3.2.0/lib/three-vrm.module.min.js"
    )

    for ((fileName, url) in downloads) {
      val dest = File(dir, fileName)
      if (!dest.exists() || dest.length() < 1_000L) {
        logger.lifecycle("Bundling offline 3D library $fileName from $url")
        downloadFile(url, dest)
        if (fileName == "GLTFLoader.js") {
          val patched = dest.readText(Charsets.UTF_8)
            .replace("../utils/BufferGeometryUtils.js", "./BufferGeometryUtils.js")
          dest.writeText(patched, Charsets.UTF_8)
        }
      }
    }

    // Generate authentic Radiance RGBE HDR environment lighting map (1024x512 studio neon IBL)
    val hdrFile = File(dir, "studio_neon.hdr")
    if (!hdrFile.exists() || hdrFile.length() < 500_000L) {
      generateStudioNeonHdr(hdrFile, width = 1024, height = 512)
    }

    // Generate high-res 1024x1024 procedural PBR textures (Albedo, Normal, Roughness, Emissive)
    val albedoFile = File(dir, "pbr_fabric_albedo.png")
    val normalFile = File(dir, "pbr_fabric_normal.png")
    val roughFile = File(dir, "pbr_fabric_roughness.png")
    val emissiveFile = File(dir, "pbr_cyber_emissive.png")
    if (!albedoFile.exists() || !normalFile.exists() || !roughFile.exists() || !emissiveFile.exists()) {
      generatePbrTextures(albedoFile, normalFile, roughFile, emissiveFile, size = 1024)
    }
  }

  private fun downloadFile(urlStr: String, dest: File) {
    var currentUrl = urlStr
    var redirects = 0
    while (redirects < 5) {
      val conn = URI(currentUrl).toURL().openConnection() as HttpURLConnection
      conn.instanceFollowRedirects = false
      conn.connectTimeout = 15_000
      conn.readTimeout = 45_000
      conn.setRequestProperty("User-Agent", "MayaAI-Gradle-Builder/1.0")
      val code = conn.responseCode
      if (code in 300..399) {
        val loc = conn.getHeaderField("Location") ?: error("Redirect missing Location: $currentUrl")
        currentUrl = URI(currentUrl).resolve(loc).toString()
        conn.disconnect()
        redirects++
      } else if (code == HttpURLConnection.HTTP_OK) {
        conn.inputStream.buffered().use { input ->
          FileOutputStream(dest).use { output -> input.copyTo(output) }
        }
        conn.disconnect()
        return
      } else {
        conn.disconnect()
        error("HTTP $code downloading $currentUrl")
      }
    }
    error("Too many redirects downloading $urlStr")
  }

  private fun generateStudioNeonHdr(outFile: File, width: Int, height: Int) {
    // Uncompressed Radiance RGBE (.hdr) format natively parsed by Three.js RGBELoader
    FileOutputStream(outFile).buffered().use { out ->
      val header = "#?RADIANCE\nFORMAT=32-bit_rle_rgbe\nEXPOSURE=1.0\n\n-Y $height +X $width\n"
      out.write(header.toByteArray(Charsets.US_ASCII))
      val rowBuf = ByteArray(width * 4)
      for (y in 0 until height) {
        val v = y.toDouble() / height.toDouble()
        val phi = v * Math.PI // 0 = zenith, PI = nadir
        val sinPhi = Math.sin(phi)
        val cosPhi = Math.cos(phi)
        for (x in 0 until width) {
          val u = x.toDouble() / width.toDouble()
          val theta = u * 2.0 * Math.PI
          val dx = sinPhi * Math.cos(theta)
          val dy = cosPhi
          val dz = sinPhi * Math.sin(theta)

          // Deep midnight-indigo base gradient
          var r = 0.08 + 0.14 * Math.max(0.0, dy)
          var g = 0.10 + 0.18 * Math.max(0.0, dy)
          var b = 0.22 + 0.30 * Math.max(0.0, dy)

          // Overhead warm-white studio softbox
          val keyDot = Math.max(0.0, dx * 0.35 + dy * 0.80 + dz * 0.48)
          val keyGlow = Math.pow(keyDot, 12.0) * 3.8
          r += keyGlow * 1.00
          g += keyGlow * 0.97
          b += keyGlow * 0.94

          // Neon cyan studio rim softbox (-X, -Z)
          val cyanDot = Math.max(0.0, -dx * 0.72 + dy * 0.35 - dz * 0.60)
          val cyanGlow = Math.pow(cyanDot, 10.0) * 4.2
          r += cyanGlow * 0.05
          g += cyanGlow * 0.92
          b += cyanGlow * 1.15

          // Neon purple studio rim softbox (+X, -Z)
          val purpDot = Math.max(0.0, dx * 0.74 + dy * 0.30 - dz * 0.60)
          val purpGlow = Math.pow(purpDot, 10.0) * 3.6
          r += purpGlow * 0.58
          g += purpGlow * 0.28
          b += purpGlow * 1.12

          encodeRgbe(r, g, b, rowBuf, x * 4)
        }
        out.write(rowBuf)
      }
    }
  }

  private fun encodeRgbe(r: Double, g: Double, b: Double, buf: ByteArray, offset: Int) {
    val maxVal = maxOf(r, g, b)
    if (maxVal < 1e-32) {
      buf[offset] = 0; buf[offset + 1] = 0; buf[offset + 2] = 0; buf[offset + 3] = 0
      return
    }
    val exp = Math.floor(Math.log(maxVal) / Math.log(2.0)).toInt() + 1
    val scale = Math.pow(2.0, -exp.toDouble()) * 256.0
    buf[offset] = (r * scale).toInt().coerceIn(0, 255).toByte()
    buf[offset + 1] = (g * scale).toInt().coerceIn(0, 255).toByte()
    buf[offset + 2] = (b * scale).toInt().coerceIn(0, 255).toByte()
    buf[offset + 3] = (exp + 128).coerceIn(0, 255).toByte()
  }

  private fun generatePbrTextures(
    albedoFile: File,
    normalFile: File,
    roughFile: File,
    emissiveFile: File,
    size: Int
  ) {
    val stride = 1 + size * 3
    val albedoRaw = ByteArray(size * stride)
    val normalRaw = ByteArray(size * stride)
    val roughRaw = ByteArray(size * stride)
    val emissiveRaw = ByteArray(size * stride)

    val half = size / 2.0
    for (y in 0 until size) {
      val rowStart = y * stride
      albedoRaw[rowStart] = 0
      normalRaw[rowStart] = 0
      roughRaw[rowStart] = 0
      emissiveRaw[rowStart] = 0
      for (x in 0 until size) {
        val px = rowStart + 1 + x * 3
        val weave = Math.sin((x + y) * 0.45) * 0.35 +
          Math.sin((x - y) * 0.45) * 0.35 +
          Math.sin(x * 0.12) * Math.cos(y * 0.12) * 0.30
        val gradX = Math.cos((x + y) * 0.45) * 0.4 + Math.cos((x - y) * 0.45) * 0.4
        val gradY = Math.cos((x + y) * 0.45) * 0.4 - Math.cos((x - y) * 0.45) * 0.4

        // Albedo: deep midnight-indigo metallic weave
        albedoRaw[px] = (24 + (weave + 1.0) * 14).toInt().coerceIn(0, 255).toByte()
        albedoRaw[px + 1] = (30 + (weave + 1.0) * 18).toInt().coerceIn(0, 255).toByte()
        albedoRaw[px + 2] = (68 + (weave + 1.0) * 28).toInt().coerceIn(0, 255).toByte()

        // Tangent-space Normal map
        normalRaw[px] = ((-gradX * 0.5 + 0.5) * 255.0).toInt().coerceIn(0, 255).toByte()
        normalRaw[px + 1] = ((-gradY * 0.5 + 0.5) * 255.0).toInt().coerceIn(0, 255).toByte()
        normalRaw[px + 2] = 242.toByte()

        // Roughness map
        val rv = (92 + (weave + 1.0) * 42).toInt().coerceIn(30, 225).toByte()
        roughRaw[px] = rv; roughRaw[px + 1] = rv; roughRaw[px + 2] = rv

        // Emissive cyber-halo & hexagonal circuit pattern
        val dx = (x - half) / half
        val dy = (y - half) / half
        val dist = Math.sqrt(dx * dx + dy * dy)
        val ring1 = Math.exp(-Math.pow((dist - 0.72) * 18.0, 2.0))
        val ring2 = Math.exp(-Math.pow((dist - 0.44) * 22.0, 2.0)) * 0.75
        val gridLine = if (x % 64 < 2 || y % 64 < 2) 0.25 * Math.max(0.0, 1.0 - dist) else 0.0
        emissiveRaw[px] = (ring2 * 124 + gridLine * 80).toInt().coerceIn(0, 255).toByte()
        emissiveRaw[px + 1] = (ring1 * 229 + ring2 * 77 + gridLine * 190).toInt().coerceIn(0, 255).toByte()
        emissiveRaw[px + 2] = (ring1 * 255 + ring2 * 255 + gridLine * 255).toInt().coerceIn(0, 255).toByte()
      }
    }

    writeRgbPng(albedoFile, size, size, albedoRaw)
    writeRgbPng(normalFile, size, size, normalRaw)
    writeRgbPng(roughFile, size, size, roughRaw)
    writeRgbPng(emissiveFile, size, size, emissiveRaw)
  }

  private fun writeRgbPng(outFile: File, width: Int, height: Int, rawScanlines: ByteArray) {
    val compressed = ByteArrayOutputStream()
    DeflaterOutputStream(compressed).use { it.write(rawScanlines) }

    DataOutputStream(FileOutputStream(outFile).buffered()).use { dos ->
      // PNG signature
      dos.write(byteArrayOf(137.toByte(), 80, 78, 71, 13, 10, 26, 10))
      val ihdr = ByteArrayOutputStream()
      DataOutputStream(ihdr).use { h ->
        h.writeInt(width)
        h.writeInt(height)
        h.writeByte(8) // bit depth
        h.writeByte(2) // color type RGB
        h.writeByte(0) // compression
        h.writeByte(0) // filter
        h.writeByte(0) // interlace
      }
      writePngChunk(dos, "IHDR", ihdr.toByteArray())
      writePngChunk(dos, "IDAT", compressed.toByteArray())
      writePngChunk(dos, "IEND", ByteArray(0))
    }
  }

  private fun writePngChunk(dos: DataOutputStream, type: String, data: ByteArray) {
    val typeBytes = type.toByteArray(Charsets.US_ASCII)
    dos.writeInt(data.size)
    dos.write(typeBytes)
    dos.write(data)
    val crc = CRC32()
    crc.update(typeBytes)
    crc.update(data)
    dos.writeInt(crc.value.toInt())
  }
}

val prepareOffline3dStack = tasks.register<PrepareOffline3dStackTask>("prepareOffline3dStack") {
  group = "maya"
  description = "Bundles offline Three.js, GLTFLoader, RGBELoader, three-vrm, HDR IBL map, and PBR textures in assets/three/"
  outputThreeDir.set(layout.projectDirectory.dir("src/main/assets/three"))
}

android {
  namespace = "com.example"
  compileSdk { version = release(36) { minorApiLevel = 1 } }

  defaultConfig {
    applicationId = "com.aistudio.mayaai.vrkpxm"
    minSdk = 26
    targetSdk = 35
    versionCode = 1
    versionName = "1.0"

    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

    ndk {
      abiFilters += listOf("arm64-v8a", "armeabi-v7a")
    }
  }

  // Do not remove or modify these signingConfigs. They are necessary for building, installing,
  // and updating Android apps in AI Studio.
  signingConfigs {
    create("release") {
      val keystorePath = System.getenv("KEYSTORE_PATH") ?: "${rootDir}/my-upload-key.jks"
      storeFile = file(keystorePath)
      storePassword = System.getenv("STORE_PASSWORD")
      keyAlias = "upload"
      keyPassword = System.getenv("KEY_PASSWORD")
    }
    create("debugConfig") {
      storeFile = file("${rootDir}/debug.keystore")
      storePassword = "android"
      keyAlias = "androiddebugkey"
      keyPassword = "android"
    }
  }

  buildTypes {
    release {
      isCrunchPngs = false
      isMinifyEnabled = false
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
      // Do not remove or modify this signingConfig assignment. It is necessary for Android apps in
      // AI Studio.
      signingConfig = signingConfigs.getByName("release")
    }
    debug {
      // Do not remove or modify this signingConfig assignment. It is necessary for Android apps in
      // AI Studio.
      signingConfig = signingConfigs.getByName("debugConfig")
    }
  }
  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
  }
  buildFeatures {
    compose = true
    buildConfig = true
  }
  packaging {
    jniLibs {
      useLegacyPackaging = true
    }
    resources {
      excludes += listOf(
        "META-INF/DEPENDENCIES",
        "META-INF/LICENSE*",
        "META-INF/NOTICE*",
        "META-INF/ASL2.0",
        "META-INF/INDEX.LIST",
        "META-INF/versions/9/OSGI-INF/MANIFEST.MF"
      )
      pickFirsts += listOf(
        "META-INF/services/javax.xml.stream.XMLInputFactory",
        "META-INF/services/javax.xml.stream.XMLOutputFactory",
        "META-INF/services/javax.xml.stream.XMLEventFactory"
      )
    }
  }
  androidResources {
    noCompress += listOf("tflite", "lite", "vrm", "glb", "hdr", "onnx", "gguf")
  }
  testOptions { unitTests { isIncludeAndroidResources = true } }
  dependenciesInfo {
    includeInApk = false
    includeInBundle = true
  }
}

tasks.named("preBuild").configure {
  dependsOn(prepareOffline3dStack)
}

// Configure the Secrets Gradle Plugin to use .env and .env.example files
// to match the convention used in Web projects.
secrets {
  propertiesFileName = ".env"
  defaultPropertiesFileName = ".env.example"
  ignoreList.add("FIREBASE_APPCHECK_DEBUG_TOKEN")
}

// Some unused dependencies are commented out below instead of being removed.
// This makes it easy to add them back in the future if needed.
dependencies {
  implementation(platform(libs.androidx.compose.bom))
  // implementation(platform(libs.firebase.bom))
  // implementation(libs.accompanist.permissions)
  implementation(libs.androidx.activity.compose)
  implementation(libs.androidx.camera.camera2)
  implementation(libs.androidx.camera.core)
  implementation(libs.androidx.camera.lifecycle)
  implementation(libs.androidx.camera.view)
  implementation(libs.androidx.compose.material.icons.core)
  implementation(libs.androidx.compose.material.icons.extended)
  implementation(libs.androidx.compose.material3)
  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.compose.ui.graphics)
  implementation(libs.androidx.compose.ui.tooling.preview)
  implementation(libs.androidx.core.ktx)
  implementation(libs.androidx.datastore.preferences)
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.lifecycle.runtime.ktx)
  implementation(libs.androidx.lifecycle.viewmodel.compose)
  // implementation(libs.androidx.navigation.compose)
  implementation(libs.androidx.room.ktx)
  implementation(libs.androidx.room.runtime)
  implementation(libs.androidx.work.runtime.ktx)
  // implementation(libs.coil.compose)
  implementation(libs.converter.moshi)
  // implementation(libs.firebase.ai)
  // implementation(libs.firebase.firestore)
  // implementation(libs.firebase.auth)
  // implementation(libs.androidx.credentials)
  // implementation(libs.androidx.credentials.play.services)
  // implementation(libs.googleid)
  // implementation(libs.firebase.appcheck.recaptcha)
  // implementation(libs.firebase.appcheck.debug)
  implementation(libs.kotlinx.coroutines.android)
  implementation(libs.kotlinx.coroutines.core)
  implementation(libs.logging.interceptor)
  implementation(libs.moshi.kotlin)
  implementation(libs.okhttp)
  implementation(libs.play.services.location)
  implementation(libs.play.services.auth)
  implementation(libs.retrofit)

  // Apache POI Full (.docx & .xlsx) + XMLBeans + Commons Compress + Android StAX
  implementation(libs.apache.poi) {
    exclude(group = "xml-apis", module = "xml-apis")
  }
  implementation(libs.apache.poi.ooxml) {
    exclude(group = "xml-apis", module = "xml-apis")
    exclude(group = "stax", module = "stax-api")
  }
  implementation(libs.apache.xmlbeans) {
    exclude(group = "xml-apis", module = "xml-apis")
  }
  implementation(libs.apache.commons.compress)
  implementation(libs.aalto.xml)

  // Apache PDFBox Android (Native multi-page PDF generation & text extraction)
  implementation(libs.pdfbox.android)

  // Google ML Kit Bundled On-Device Models (Full bundled models — NOT thin dynamic play-services)
  implementation(libs.mlkit.text.recognition)
  implementation(libs.mlkit.text.recognition.devanagari)
  implementation(libs.mlkit.obj.detection)
  implementation(libs.mlkit.barcode.scanning)
  implementation(libs.mlkit.translate)
  implementation(libs.mlkit.face.detection)

  // Removed heavy FFmpeg Kit dependency (Stage 4 cleanup: shrinks APK & speeds up GitHub Actions builds)
  // implementation(libs.ffmpeg.kit.android)

  // AndroidX Security Crypto for EncryptedSharedPreferences (Auto-Unlock PIN storage)
  implementation(libs.androidx.security.crypto)

  // Real embedded pure-JVM runtimes (Android 15 safe — zero external Termux required)
  implementation(libs.eclipse.jgit)
  implementation(libs.slf4j.nop)
  implementation(libs.mozilla.rhino)

  // Removed heavy Vosk & Sherpa-ONNX dependencies in favor of zero-download native Android SpeechRecognizer
  // implementation(libs.vosk.android) { exclude(group = "net.java.dev.jna", module = "jna") }
  // implementation("net.java.dev.jna:jna:5.13.0@aar")
  // implementation(files("libs/sherpa-onnx.aar"))

  testImplementation(libs.androidx.compose.ui.test.junit4)
  testImplementation(libs.androidx.core)
  testImplementation(libs.androidx.junit)
  testImplementation(libs.junit)
  testImplementation(libs.kotlinx.coroutines.test)
  testImplementation(libs.robolectric)
  androidTestImplementation(platform(libs.androidx.compose.bom))
  androidTestImplementation(libs.androidx.compose.ui.test.junit4)
  androidTestImplementation(libs.androidx.espresso.core)
  androidTestImplementation(libs.androidx.junit)
  androidTestImplementation(libs.androidx.runner)
  debugImplementation(libs.androidx.compose.ui.test.manifest)
  debugImplementation(libs.androidx.compose.ui.tooling)
  "ksp"(libs.androidx.room.compiler)
  // "ksp"(libs.moshi.kotlin.codegen)
}
