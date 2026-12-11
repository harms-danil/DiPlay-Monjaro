package com.shilapi.xcertplay

import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Build
import android.os.IBinder
import android.os.IInterface
import android.os.Looper
import com.shilapi.xcertplay.network.GeelyHeadUnit
import com.shilapi.xcertplay.setup.GeelyEcarxHeadUnit
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream
import java.lang.reflect.Modifier
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * Diagnostic only: what the Geely/ECARX head unit's own services offer other apps.
 *
 * The Monjaro's volume-knob press (2026-12-11) reaches DiPlay neither as a key, nor as a media button,
 * nor as a mute: the car's input service `ecarx.xsf.inputservice` handles it. That service is exported
 * without a permission, so its AIDL interfaces (methods and transaction codes) show whether DiPlay can
 * subscribe there, the way [GeelyWheelKeys] does on the FX11. The launcher and ECARX media packages are
 * listed the same way: the launcher's music card shows CarPlay artwork without the track title, and its
 * source may be a service DiPlay could publish to.
 *
 * It binds only to read the input service's interface name and unbinds at once. Classes are loaded
 * without running their code; only an AIDL Stub is initialized, to read its constants. Optimized system apps lose their
 * transaction codes and descriptors from the classes, so [codeArchive] also offers the input service's
 * files to a developer through the phone report page.
 */
internal object HeadUnitServiceProbe {
    const val INPUT_PACKAGE = "ecarx.xsf.inputservice"
    private const val INPUT_CLASS = "ecarx.xsf.inputservice.InputService"
    private const val BIND_WAIT_MILLIS = 2_000L
    private const val MAX_INTERFACES = 40
    private const val MAX_MEDIA_PACKAGES = 4
    /** `adb shell setprop debug.diplay.probe_packages a.b,c.d` lists more packages without a new build. */
    private const val EXTRA_PACKAGES_PROPERTY = "debug.diplay.probe_packages"
    /** `adb shell setprop debug.diplay.code_package a.b` zips another package's files instead (emulator tests). */
    private const val CODE_PACKAGE_PROPERTY = "debug.diplay.code_package"
    private const val MAX_ARCHIVE_BYTES = 40L * 1024 * 1024
    private val ISAS = listOf("arm64", "arm", "x86_64", "x86")
    private val IGNORED_PREFIXES = listOf("android.", "androidx.", "com.android.", "com.google.", "com.tencent.", "kotlin", "java")

    /** Off the main thread: it waits up to [BIND_WAIT_MILLIS] for the input service. */
    fun report(context: Context): String = buildString {
        appendLine("--- Head-unit services (volume knob, launcher music card) ---")
        if (!GeelyHeadUnit.detected && !GeelyEcarxHeadUnit.detected(context)) {
            appendLine("not a Geely/ECARX head unit")
            return@buildString
        }
        appendLine("$INPUT_PACKAGE binder: ${boundDescriptor(context, ComponentName(INPUT_PACKAGE, INPUT_CLASS))}")
        for (packageName in packages(context)) appendPackage(context, packageName)
    }.trimEnd()

    /**
     * The input service, the home launcher, up to [MAX_MEDIA_PACKAGES] ECARX media or music packages and any
     * named in [EXTRA_PACKAGES_PROPERTY].
     */
    private fun packages(context: Context): List<String> {
        val launcher = runCatching {
            context.packageManager.resolveActivity(
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), PackageManager.MATCH_DEFAULT_ONLY,
            )?.activityInfo?.packageName
        }.getOrNull()
        val media = runCatching {
            @Suppress("DEPRECATION")
            context.packageManager.getInstalledPackages(0).map { it.packageName }
                .filter { name -> (name.startsWith("ecarx.") || name.startsWith("com.ecarx.")) &&
                    listOf("media", "music").any { name.lowercase().contains(it) } }
                .sorted().take(MAX_MEDIA_PACKAGES)
        }.getOrDefault(emptyList())
        val extra = property(EXTRA_PACKAGES_PROPERTY).split(',').map(String::trim).filter(String::isNotEmpty)
        return (listOf(INPUT_PACKAGE) + listOfNotNull(launcher) + media + extra).distinct()
    }

    private fun property(name: String): String = runCatching {
        Class.forName("android.os.SystemProperties").getMethod("get", String::class.java).invoke(null, name)?.toString()
    }.getOrNull().orEmpty().trim()

    private fun codePackage(): String = property(CODE_PACKAGE_PROPERTY).ifEmpty { INPUT_PACKAGE }

    /** Whether this Geely/ECARX head unit has the button service whose files [codeArchive] zips. */
    fun codeAvailable(context: Context): Boolean =
        (GeelyHeadUnit.detected || GeelyEcarxHeadUnit.detected(context)) &&
            runCatching { context.packageManager.getApplicationInfo(codePackage(), 0) }.isSuccess

    /**
     * The button service's compiled code and APK, zipped with a manifest, for a developer to read its
     * interfaces. Files that would take the archive past [MAX_ARCHIVE_BYTES] are listed but left out.
     * The zip is written to the cache first, so memory holds only the finished archive, once, even while
     * CarPlay plays.
     */
    fun codeArchive(context: Context): ByteArray? {
        if (!codeAvailable(context)) return null
        val packageName = codePackage()
        val info = runCatching { context.packageManager.getPackageInfo(packageName, 0) }.getOrNull() ?: return null
        val app = info.applicationInfo ?: return null
        val manifest = StringBuilder()
        @Suppress("DEPRECATION")
        manifest.appendLine("package=$packageName version=${info.versionName} code=${info.versionCode}")
        manifest.appendLine("head unit=${Build.MANUFACTURER} ${Build.MODEL} build=${Build.DISPLAY} api=${Build.VERSION.SDK_INT}")
        manifest.appendPackage(context, packageName)
        val files = codeFiles(app.sourceDir, app.splitSourceDirs.orEmpty().toList())
        val temporary = File.createTempFile("head-unit-code", ".zip", context.cacheDir)
        return try {
            temporary.outputStream().use { zip(files, manifest, it) }
            temporary.readBytes()
        } finally {
            temporary.delete()
        }
    }

    /** [files] zipped as [zip] writes them; for tests. */
    internal fun zip(files: List<File>, manifest: StringBuilder, limit: Long = MAX_ARCHIVE_BYTES): ByteArray =
        ByteArrayOutputStream().also { zip(files, manifest, it, limit) }.toByteArray()

    /** [files] under their own paths, in order until [limit] bytes, and the manifest saying what was left out. */
    private fun zip(files: List<File>, manifest: StringBuilder, out: OutputStream, limit: Long = MAX_ARCHIVE_BYTES) {
        var total = 0L
        ZipOutputStream(out).use { zip ->
            zip.setLevel(Deflater.BEST_SPEED)
            for (file in files) {
                val size = file.length()
                when {
                    !file.canRead() -> manifest.appendLine("unreadable ${file.path}")
                    total + size > limit -> manifest.appendLine("left out ${file.path} $size bytes: over the size limit")
                    else -> {
                        zip.putNextEntry(ZipEntry(file.path.trimStart('/')))
                        file.inputStream().use { it.copyTo(zip) }
                        zip.closeEntry()
                        total += size
                        manifest.appendLine("added ${file.path} $size bytes")
                    }
                }
            }
            zip.putNextEntry(ZipEntry("manifest.txt"))
            zip.write(manifest.toString().toByteArray(Charsets.UTF_8))
            zip.closeEntry()
        }
    }

    /**
     * Compiled code first, then the APK and its splits. A system app's APK often holds no code on Android 9:
     * it sits in the oat folder next to the APK or, for an app compiled on the car, in the Dalvik cache.
     */
    internal fun codeFiles(apk: String, splits: List<String>, dalvikCache: File = File("/data/dalvik-cache")): List<File> {
        val base = File(apk)
        val folder = base.parentFile
        val listed = folder?.resolve("oat")?.walkTopDown()?.maxDepth(2)?.filter { it.isFile }?.sortedBy { it.path }?.toList().orEmpty()
        val named = ISAS.flatMap { isa ->
            listOf("odex", "vdex", "art").map { File(folder, "oat/$isa/${base.nameWithoutExtension}.$it") }
        }
        val cacheName = apk.trimStart('/').replace('/', '@')
        val cache = ISAS.flatMap { isa ->
            listOf("classes.dex", "classes.vdex", "classes.art").map { File(dalvikCache, "$isa/$cacheName@$it") }
        }
        return (listed + named + cache + base + splits.map(::File)).filter { it.isFile }.distinctBy { it.path }
    }

    private fun StringBuilder.appendPackage(context: Context, packageName: String) {
        val apk = runCatching { context.packageManager.getApplicationInfo(packageName, 0).sourceDir }.getOrNull()
        if (apk == null) {
            appendLine("$packageName: absent")
            return
        }
        appendLine("$packageName: apk=$apk classesDexInApk=${hasDex(apk)}")
        appendLine("  services=${GeelyWheelKeys.services(context, packageName)}")
        aidlInterfaces(context, packageName, apk).forEach { appendLine("  $it") }
    }

    private fun hasDex(apk: String): String = runCatching { ZipFile(apk).use { it.getEntry("classes.dex") != null }.toString() }
        .getOrElse { "unreadable" }

    /** The interface name of [component]'s binder, read once and unbound at once. */
    internal fun boundDescriptor(context: Context, component: ComponentName): String {
        if (Looper.myLooper() == Looper.getMainLooper()) return "skipped on the main thread"
        val latch = CountDownLatch(1)
        val result = AtomicReference("no connection within $BIND_WAIT_MILLIS ms")
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                result.set(runCatching { "descriptor=${service?.interfaceDescriptor} alive=${service?.isBinderAlive}" }
                    .getOrElse { "descriptor failed ${it.javaClass.simpleName}" })
                latch.countDown()
            }
            override fun onServiceDisconnected(name: ComponentName?) {}
        }
        val bound = runCatching { context.bindService(Intent().setComponent(component), connection, Context.BIND_AUTO_CREATE) }
            .getOrElse { return "bind failed ${it.javaClass.simpleName}" }
        if (!bound) return "bind refused"
        latch.await(BIND_WAIT_MILLIS, TimeUnit.MILLISECONDS)
        runCatching { context.unbindService(connection) }
        return result.get()
    }

    /** Each vendor AIDL interface in [packageName]: its descriptor, transaction codes and methods. */
    internal fun aidlInterfaces(context: Context, packageName: String, apk: String): List<String> {
        val loader = runCatching {
            context.createPackageContext(packageName, Context.CONTEXT_INCLUDE_CODE or Context.CONTEXT_IGNORE_SECURITY).classLoader
        }.getOrElse { return listOf("code not loadable: ${it.javaClass.simpleName}") }
        val names = classNames(apk, loader).getOrElse {
            return listOf("classes unreadable: ${it.javaClass.simpleName}: ${it.message?.take(120)}")
        }
        // Library copies (support, Google, Tencent) are dropped; the package's own interfaces always stay.
        val stubs = names.filter { name ->
            name.endsWith("\$Stub") && (name.startsWith("$packageName.") || IGNORED_PREFIXES.none(name::startsWith))
        }.sorted()
        if (stubs.isEmpty()) return listOf("no vendor AIDL stubs among ${names.size} classes")
        val lines = stubs.take(MAX_INTERFACES).flatMap { name ->
            runCatching { describe(Class.forName(name, false, loader)) }
                .getOrElse { listOf("$name: ${it.javaClass.simpleName}") }
        }
        return if (stubs.size > MAX_INTERFACES) lines + "${stubs.size - MAX_INTERFACES} more stubs not listed" else lines
    }

    /** The APK's class names; a system APK whose code was moved to an odex is read through its class loader. */
    @SuppressLint("DiscouragedPrivateApi")
    private fun classNames(apk: String, loader: ClassLoader): Result<List<String>> = runCatching {
        @Suppress("DEPRECATION")
        val dex = dalvik.system.DexFile(apk)
        try { dex.entries().toList() } finally { dex.close() }
    }.recoverCatching {
        val pathList = Class.forName("dalvik.system.BaseDexClassLoader").getDeclaredField("pathList")
            .apply { isAccessible = true }.get(loader)
        val elements = pathList.javaClass.getDeclaredField("dexElements").apply { isAccessible = true }.get(pathList) as Array<*>
        elements.flatMap { element ->
            val dexFile = element?.javaClass?.getDeclaredField("dexFile")?.apply { isAccessible = true }?.get(element)
            @Suppress("DEPRECATION")
            (dexFile as? dalvik.system.DexFile)?.entries()?.toList().orEmpty()
        }.ifEmpty { throw IllegalStateException("no dex in class loader") }
    }

    /** An AIDL Stub's interface: its descriptor, transaction codes in order and method signatures. */
    internal fun describe(stub: Class<*>): List<String> {
        val face = stub.declaringClass ?: stub.interfaces.firstOrNull { it != IInterface::class.java }
        // Older AIDL compilers put DESCRIPTOR in the Stub, newer ones in the interface.
        val descriptor = listOfNotNull(stub, face).firstNotNullOfOrNull { owner ->
            runCatching { owner.getDeclaredField("DESCRIPTOR").apply { isAccessible = true }.get(null) }.getOrNull()
        }
        val codes = stub.declaredFields
            .filter { it.name.startsWith("TRANSACTION_") && Modifier.isStatic(it.modifiers) }
            .mapNotNull { field -> runCatching { field.isAccessible = true; field.name.removePrefix("TRANSACTION_") to field.getInt(null) }.getOrNull() }
            .sortedBy { it.second }
        val methods = face?.declaredMethods.orEmpty().sortedBy { it.name }.map { method ->
            "${method.name}(${method.parameterTypes.joinToString(",") { it.name }}):${method.returnType.name}"
        }
        return listOf("aidl ${face?.name ?: stub.name} descriptor=$descriptor") +
            "    codes ${codes.joinToString(" ") { "${it.first}=${it.second}" }.ifEmpty { "none" }}" +
            methods.map { "    $it" }
    }
}
