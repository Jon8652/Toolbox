package dev.toolbox

import android.content.ContentValues
import android.content.Context
import android.os.Environment
import android.provider.MediaStore
import android.view.WindowManager
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import dev.toolbox.feature.security.LockMethod
import dev.toolbox.security.AppLockStore
import dev.toolbox.security.LockBiometrics
import dev.toolbox.security.LockDenied
import java.security.KeyStore
import java.util.UUID
import java.util.regex.Pattern
import org.junit.After
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AppLockWorkflowTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val device get() = UiDevice.getInstance(instrumentation)
    private val prefs get() = context.getSharedPreferences("toolbox-app-lock", Context.MODE_PRIVATE)
    private val page = SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollToIndex)
    private var ownsFixture = false
    private val pin = "718296"

    @Before fun reserveFixture() {
        assumeTrue("This test requires a profile without an existing Toolbox lock", !prefs.contains("credential"))
        ownsFixture = true
    }

    @After fun releaseFixture() {
        if (!ownsFixture) return
        val store = AppLockStore(context)
        store.config()?.biometric?.let { KeyStore.getInstance("AndroidKeyStore").apply { load(null); deleteEntry(it) } }
        prefs.edit().clear().commit()
        KeyStore.getInstance("AndroidKeyStore").apply { load(null); deleteEntry("Toolbox-app-lock-pepper-v1") }
    }

    private fun item(label: String) {
        compose.onNode(page).performScrollToNode(hasText(label))
        compose.onNodeWithText(label).performClick()
    }

    private fun waitText(label: String) = compose.waitUntil(30_000) {
        compose.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty()
    }

    private fun number(value: String) {
        value.forEach { digit -> compose.onNodeWithText(digit.toString()).performClick() }
    }

    private fun openSettings() { item("Security & privacy"); item("App lock") }
    private fun setPin() {
        openSettings(); item("Set up app lock"); item("Use PIN")
        number(pin); item("Continue"); number(pin); item("Save app lock")
        waitText("Toolbox is locked")
    }

    private fun unlock() { number(pin); compose.onNodeWithText("Unlock").performClick(); waitText("Lock now") }

    @Test fun pinGateSurvivesBackgroundAndRequiresCurrentCredentialToDisable() {
        setPin()
        assertFalse(requireNotNull(prefs.getString("credential", null)).contains(pin))
        compose.onNodeWithText("Tools").assertDoesNotExist()
        assertTrue(compose.activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0)
        number("000000"); compose.onNodeWithText("Unlock").performClick(); waitText("Credential did not match.")
        unlock()
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        waitText("Toolbox is locked")
        unlock()
        item("Turn off app lock"); number("000000"); item("Confirm turn off"); waitText("Credential did not match.")
        assertNotNull(AppLockStore(context).config())
        number(pin); item("Confirm turn off"); waitText("Set up app lock")
        assertNull(AppLockStore(context).config())
    }

    private fun dots(value: String) {
        for (node in value) compose.onNodeWithContentDescription("Pattern dot $node").performClick()
    }

    @Test fun patternMidpointsAuthenticateAndCredentialCanBeReplaced() {
        openSettings(); item("Set up app lock"); item("Use pattern")
        compose.onNodeWithTag("app-pattern-pad").performTouchInput {
            down(percentOffset(.1667f, .1667f))
            moveTo(percentOffset(.8333f, .1667f), 140)
            moveTo(percentOffset(.1667f, .8333f), 140)
            up()
        }
        item("Continue"); dots("12357"); item("Save app lock"); waitText("Toolbox is locked")
        dots("137"); compose.onNodeWithText("Unlock").performClick(); waitText("Lock now")
        item("Change app lock"); dots("137"); item("Continue")
        item("Use PIN"); number(pin); item("Continue"); number(pin); item("Save app lock")
        waitText("Toolbox is locked")
        compose.onNodeWithContentDescription("Pattern dot 1").assertDoesNotExist()
        unlock()
    }

    @Test fun cooldownSurvivesStoreRecreationAndProtectsSettingsChanges() {
        val store = AppLockStore(context)
        store.save(null, charArrayOf(), LockMethod.PIN, pin.toCharArray(), false)
        val id = requireNotNull(store.config()).id
        repeat(5) { assertThrows(LockDenied::class.java) { store.verify(id, "000000".toCharArray()) } }
        val reopened = AppLockStore(context)
        assertTrue(reopened.remainingDelay() in 1..30_000)
        assertThrows(LockDenied::class.java) { reopened.disable(id, pin.toCharArray()) }
        assertThrows(LockDenied::class.java) { reopened.save(id, pin.toCharArray(), LockMethod.PATTERN, "1856".toCharArray(), false) }
        assertEquals(id, reopened.config()?.id)
    }

    @Test @SdkSuppress(minSdkVersion = 29)
    fun systemPickerResultWaitsForUnlockAndReturnsToTheTool() {
        val name = "locked-picker-${UUID.randomUUID()}.csv"
        val resolver = context.contentResolver
        val document = requireNotNull(resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name); put(MediaStore.MediaColumns.MIME_TYPE, "text/csv")
            put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/")
        }))
        try {
            resolver.openOutputStream(document)!!.bufferedWriter().use { it.write("name\na\n") }
            setPin(); unlock(); compose.onNodeWithText("Tools").performClick()
            item("All conversion tools"); item("Convert structured data"); item("Choose files…")
            selectFromDownloads(device, name)
            waitText("Toolbox is locked")
            compose.onNodeWithText(name).assertDoesNotExist()
            number(pin); compose.onNodeWithText("Unlock").performClick()
            compose.waitUntil(20_000) { runCatching { compose.onNode(page).performScrollToNode(hasText(name)) }.isSuccess }
            compose.onNodeWithText(name).assertIsDisplayed()
        } finally { resolver.delete(document, null, null) }
    }

    @Test @SdkSuppress(minSdkVersion = 28)
    fun biometricPromptCancellationAndCredentialFallback() {
        openSettings(); item("Set up app lock")
        if (!LockBiometrics.available(context)) {
            compose.onNodeWithText("Biometric unlock requires an enrolled, supported biometric in Android settings.").assertExists()
            return
        }
        compose.onNode(isToggleable()).performClick()
        item("Use PIN"); number(pin); item("Continue"); number(pin); item("Save app lock"); waitText("Toolbox is locked")
        compose.onNodeWithText("Unlock with biometrics").performClick()
        val fallback = By.text(Pattern.compile("Use app credential", Pattern.CASE_INSENSITIVE))
        requireNotNull(device.wait(Until.findObject(fallback), 15_000)).click()
        waitText("Use your app credential or try biometrics again.")
        compose.onNodeWithText("Toolbox is locked").assertExists()
        if (InstrumentationRegistry.getArguments().getString("touchBiometric") == "true") {
            compose.onNodeWithText("Unlock with biometrics").performClick()
            requireNotNull(device.wait(Until.findObject(fallback), 15_000))
            android.util.Log.i("ToolboxLockFixture", "Ready for enrolled emulator fingerprint")
            waitText("Lock now"); item("Lock now")
        }
        unlock()
    }
}
