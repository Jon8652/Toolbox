package dev.toolbox

import android.Manifest
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ToolboxSmokeTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test
    fun launchesWithRealBindingsAndNavigatesBetweenToolAndCatalog() {
        compose.onNodeWithText("Toolbox").assertIsDisplayed()
        compose.onNodeWithText("Merge PDFs").performClick()
        compose.onNodeWithText("Choose PDFs").assertIsDisplayed()
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("Save merged PDF…"))
        compose.onNodeWithText("Save merged PDF…").assertIsNotEnabled()
        compose.onNodeWithText("Tools").performClick()
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("Security & privacy"))
        compose.onNodeWithText("Security & privacy").performClick()
        val entries = dev.toolbox.core.catalog.ToolCatalog.groups.single { it.id == "security" }.tools
        org.junit.Assert.assertEquals(listOf("Password generator", "App lock", "Secure notes", "Clipboard clearing",
            "No ads or tracking", "Local-only processing"), entries.map { it.title })
        for (title in listOf("No ads or tracking", "Local-only processing")) {
            compose.onNode(hasScrollAction()).performScrollToNode(hasText(title))
            compose.onNodeWithText(title).performClick()
            compose.onNode(hasScrollAction()).performScrollToNode(hasText(title))
            compose.onNodeWithText(title).assertIsDisplayed()
            if (title == "No ads or tracking") {
                compose.onNode(hasScrollAction()).performScrollToNode(hasText("Security tools"))
                compose.onNodeWithText("Security tools").performClick()
            }
        }
    }

    @Suppress("DEPRECATION")
    @Test
    fun installedApplicationDeclaresMicrophoneWithoutNetworkBroadStorageOrCameraPermissions() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val permissions = context.packageManager.getPackageInfo(
            context.packageName, PackageManager.GET_PERMISSIONS,
        ).requestedPermissions.orEmpty().toSet()
        val forbidden = setOf(
            Manifest.permission.INTERNET, Manifest.permission.ACCESS_NETWORK_STATE,
            "android.permission.QUERY_ALL_PACKAGES", "android.permission.PACKAGE_USAGE_STATS",
            "android.permission.REQUEST_INSTALL_PACKAGES", "android.permission.REQUEST_DELETE_PACKAGES",
            Manifest.permission.MANAGE_EXTERNAL_STORAGE, Manifest.permission.READ_EXTERNAL_STORAGE,
            Manifest.permission.WRITE_EXTERNAL_STORAGE, Manifest.permission.READ_MEDIA_IMAGES,
            Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_AUDIO,
            Manifest.permission.CAMERA, "com.google.android.gms.permission.AD_ID",
            "android.permission.ACCESS_ADSERVICES_AD_ID", "android.permission.ACCESS_ADSERVICES_ATTRIBUTION",
            "android.permission.ACCESS_ADSERVICES_TOPICS", "com.google.android.finsky.permission.BIND_GET_INSTALL_REFERRER_SERVICE",
        )
        val unexpected = permissions.intersect(forbidden)
        assertTrue("Unexpected installed permissions: $unexpected", unexpected.isEmpty())
        assertTrue("App data must stay out of Android backup", context.applicationInfo.flags and ApplicationInfo.FLAG_ALLOW_BACKUP == 0)
        assertTrue(Manifest.permission.RECORD_AUDIO in permissions)
        assertTrue(Manifest.permission.FOREGROUND_SERVICE_MICROPHONE in permissions)
    }
}
