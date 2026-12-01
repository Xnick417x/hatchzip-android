import javax.inject.Inject
import org.gradle.api.DefaultTask
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.process.ExecOperations

// Builds `libhatchzip_android.so` for each ABI with cargo-ndk, into `outputDir/<abi>/`, which is added to the app as native libraries. The engine is always built optimised: an unoptimised zstd or LZMA decoder is too slow to use even while developing.
@CacheableTask
abstract class CargoNdkTask @Inject constructor(
    private val exec: ExecOperations,
) : DefaultTask() {
    // The Rust workspace, where `Cargo.toml` is.
    @get:Internal
    abstract val workspace: DirectoryProperty

    // Everything the build reads, so an unchanged engine is not rebuilt.
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sources: ConfigurableFileCollection

    @get:Input
    abstract val abis: ListProperty<String>

    @get:Input
    abstract val minSdk: Property<Int>

    @get:Input
    abstract val rar: Property<Boolean>

    @get:Internal
    abstract val ndkDirectory: DirectoryProperty

    // A new NDK builds different code, so it rebuilds the engine.
    @get:Input
    abstract val ndkVersion: Property<String>

    // Part of the cache key, so an engine built before symbols were kept is never reused from the build cache.
    @get:Input
    val keepsSymbols: Boolean = true

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun build() {
        val out = outputDir.get().asFile
        out.deleteRecursively()
        out.mkdirs()
        val args = mutableListOf("ndk")
        abis.get().forEach { args += listOf("-t", it) }
        args += listOf("-P", minSdk.get().toString(), "-o", out.absolutePath)
        args += listOf("build", "--release", "-p", "hatchzip-android")
        if (rar.get()) {
            args += listOf("--features", "rar")
        }
        logger.lifecycle("cargo ${args.joinToString(" ")}")
        exec.exec {
            workingDir = workspace.get().asFile
            executable = "cargo"
            args(args)
            environment("ANDROID_NDK_HOME", ndkDirectory.get().asFile.absolutePath)
            environment("ANDROID_NDK_ROOT", ndkDirectory.get().asFile.absolutePath)
            // The workspace's release profile strips symbols, which suits the desktop builds. Android keeps them so Gradle can pack them into the App Bundle for Play's crash reports, then strips the libraries it ships itself.
            environment("CARGO_PROFILE_RELEASE_STRIP", (!keepsSymbols).toString())
        }
        // cargo-ndk copies every .so in the target folder, which can include a dependency's own cdylib from an earlier build. Only the engine ships; its C++ runtime, for RAR, is linked into it (crates/android/build.rs).
        val wanted = setOf("libhatchzip_android.so")
        out.walkTopDown().filter { it.isFile && it.name !in wanted }.forEach { it.delete() }
        abis.get().forEach { abi ->
            check(java.io.File(out, "$abi/libhatchzip_android.so").isFile) { "cargo-ndk built no engine for $abi" }
        }
    }
}
