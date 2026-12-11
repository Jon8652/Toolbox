package dev.toolbox.feature.devtools

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import dev.toolbox.core.processing.ApkSource
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

typealias ExtractableApp = ApkSource

class AndroidApkExtractor(context: Context) {
    private val packages = context.packageManager
    private val ownPackage = context.packageName

    @Suppress("DEPRECATION")
    private fun launcherPackages(packageName: String? = null): Set<String> {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(packageName)
        return packages.queryIntentActivities(intent, 0)
            .mapNotNull { it.activityInfo?.takeIf { activity -> activity.exported }?.packageName }
            .toSet()
    }

    @Suppress("DEPRECATION")
    private fun installed(packageName: String): InstalledApks? {
        return try {
            val info = packages.getPackageInfo(packageName, 0)
            val app = info.applicationInfo ?: return null
            val path = app.sourceDir ?: return null
            val splitPaths = app.splitSourceDirs.orEmpty().toList()
            val splitNames = app.splitNames.orEmpty().toList()
            // Forward-locked installs expose a resource-only file. Export only a complete public APK set.
            if (app.publicSourceDir != path || app.splitPublicSourceDirs.orEmpty().toList() != splitPaths ||
                splitNames.size != splitPaths.size) return null
            val label = app.loadLabel(packages).toString().filter {
                !it.isISOControl() && Character.getType(it) != Character.FORMAT.toInt()
            }.trim().take(160).ifEmpty { packageName }
            val version = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()
            InstalledApks(ApkSource(packageName, label, version, info.lastUpdateTime, splitNames),
                listOf(File(path)) + splitPaths.map(::File))
        } catch (_: PackageManager.NameNotFoundException) {
            null
        } catch (_: SecurityException) {
            null
        }
    }

    suspend fun apps(): List<ExtractableApp> = withContext(Dispatchers.IO) {
        (launcherPackages() + ownPackage).mapNotNull { packageName ->
            currentCoroutineContext().ensureActive()
            installed(packageName)?.source
        }.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER, ExtractableApp::label).thenBy { it.packageName })
    }

    suspend fun extract(app: ExtractableApp, output: File, onProgress: suspend (Int) -> Unit) =
        withContext(Dispatchers.IO) {
            exportInstalledApk(app, output, resolve = {
                if (app.packageName == ownPackage || app.packageName in launcherPackages(app.packageName)) {
                    installed(app.packageName)
                } else null
            }, onProgress)
        }
}
