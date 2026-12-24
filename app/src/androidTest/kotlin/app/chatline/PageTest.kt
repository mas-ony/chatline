package app.chatline

import android.Manifest.permission.POST_NOTIFICATIONS
import android.app.Notification
import android.app.NotificationManager
import android.content.ContentUris
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.MediaStore.Downloads
import android.view.KeyEvent
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit.SECONDS

/** An empty page under WhatsApp's address does what WhatsApp's page does with notifications, files and keys. No account is needed. */
@RunWith(AndroidJUnit4::class)
class PageTest {
    @get:Rule
    val allowed: GrantPermissionRule = if (Build.VERSION.SDK_INT >= 33) GrantPermissionRule.grant(POST_NOTIFICATIONS) else GrantPermissionRule.grant()

    private val app = ApplicationProvider.getApplicationContext<ChatlineApp>()
    private val phone = InstrumentationRegistry.getInstrumentation()
    private lateinit var activity: ActivityScenario<MainActivity>

    @Before
    fun open() {
        // Otherwise Android's question about the battery covers the app.
        phone.uiAutomation.executeShellCommand("cmd deviceidle whitelist +${app.packageName}").close()
        activity = ActivityScenario.launch(MainActivity::class.java)
        phone.runOnMainSync { app.page.web.loadDataWithBaseURL("$WHATSAPP/", "<title>test</title><body>", "text/html", "utf-8", null) }
        eventually("the test page") { title() == "test" && js("typeof chatline?.back") == "\"function\"" }
    }

    @After
    fun close() = activity.close()

    @Test
    fun aMessageBecomesANotificationThatOpensItsChat() {
        val manager = app.getSystemService(NotificationManager::class.java)
        fun shown() = manager.activeNotifications.find { it.tag == "1@c.us" }?.notification
        js("chat = new Notification('Ann', { body: 'Hello', tag: '1@c.us' }); chat.addEventListener('click', () => document.title = 'opened')")
        eventually("a notification") { shown() != null }
        assertEquals("Ann", shown()!!.extras.getString(Notification.EXTRA_TITLE))
        assertEquals("Hello", shown()!!.extras.getString(Notification.EXTRA_TEXT))

        activity.moveToState(Lifecycle.State.CREATED)
        shown()!!.contentIntent.send()
        eventually("the open chat") { title() == "opened" && activity.state == Lifecycle.State.RESUMED }

        js("chat.close()")
        eventually("no notification") { shown() == null }
    }

    @Test
    fun aSavedFileArrivesWholeAndUnderASafeName() {
        val content = ByteArray(2_500_000) { (it % 251).toByte() }
        js(
            """
            link = Object.assign(document.createElement('a'), { download: '../../page-test.bin' })
            link.href = URL.createObjectURL(new Blob([new Uint8Array(${content.size}).map((_, i) => i % 251)], { type: 'application/x-test' }))
            document.body.append(link)
            link.click()
            setTimeout(() => URL.revokeObjectURL(link.href), 100)
            """,
        )
        fun saved() = app.contentResolver.query(Downloads.EXTERNAL_CONTENT_URI, arrayOf(Downloads._ID), "${Downloads.DISPLAY_NAME} = 'page-test.bin'", null, null)!!
            .use { if (it.moveToFirst()) ContentUris.withAppendedId(Downloads.EXTERNAL_CONTENT_URI, it.getLong(0)) else null }
        eventually("the file") { saved() != null }
        val file = saved()!!
        try {
            assertArrayEquals(content, app.contentResolver.openInputStream(file)!!.use { it.readBytes() })
        } finally {
            app.contentResolver.delete(file, null, null)
        }
    }

    @Test
    fun backClosesWhatIsOpenAndThenTheApp() {
        js("addEventListener('keydown', key => { if (key.keyCode === 27 && document.title === 'menu') { key.preventDefault(); document.title = 'closed' } }); document.title = 'menu'")
        phone.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        eventually("the closed menu") { title() == "closed" }
        assertEquals(Lifecycle.State.RESUMED, activity.state)
        phone.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        eventually("the closed app") { activity.state == Lifecycle.State.CREATED }
    }

    @Test
    fun inTheBackgroundNobodyIsLookingAndWhatsAppsToneIsSilent() {
        js("addEventListener('blur', () => left = true); tone = new Audio('https://static.whatsapp.net/none.mp3'); play = () => tone.play().catch(error => document.title = error.message); play()")
        eventually("an attempt to play") { title() != "test" }
        assertNotEquals("In the background", title())

        activity.moveToState(Lifecycle.State.CREATED)
        eventually("a page that nobody looks at") { js("document.hidden && !document.hasFocus() && left") == "true" }
        js("play()")
        eventually("the refused tone") { title() == "In the background" }

        // Closing a hidden activity would take 45 seconds.
        activity.moveToState(Lifecycle.State.RESUMED)
        eventually("a page that somebody looks at") { js("!document.hidden && document.hasFocus()") == "true" }
    }

    @Test
    fun whoeverComesBackToTheQrCodeGetsANewOne() {
        js("document.body.innerHTML = '<div data-testid=link-device-qr-code></div>'; old = true")
        activity.moveToState(Lifecycle.State.CREATED)
        eventually("a page that nobody looks at") { js("document.hidden") == "true" }
        assertEquals("true", js("old"))
        activity.moveToState(Lifecycle.State.RESUMED)
        eventually("a page without the old code") { js("typeof old") == "\"undefined\"" }
    }

    @Test
    fun aRebuiltScreenDoesNotOpenTheChatAgain() {
        js("clicks = 0; new Notification('Ann', { tag: '1@c.us' }).addEventListener('click', () => clicks++)")
        activity.close()
        activity = ActivityScenario.launch(Intent(app, MainActivity::class.java).setData(Uri.fromParts("chat", "1@c.us", null)))
        eventually("the open chat") { js("clicks") == "1" }
        activity.recreate()
        assertEquals("1", js("clicks"))
        app.notifier.close("1@c.us")
    }

    @Test
    fun aLostLinkIsAnnounced() {
        val manager = app.getSystemService(NotificationManager::class.java)
        fun title(tag: String?) = manager.activeNotifications.find { it.tag == tag }?.notification?.extras?.getString(Notification.EXTRA_TITLE)
        js("document.body.innerHTML = '<div id=side></div>'")
        eventually("the linked state") { title(null) == app.getString(R.string.connected) }
        activity.moveToState(Lifecycle.State.CREATED)
        js("document.body.innerHTML = '<div data-testid=link-device-qr-code></div>'")
        eventually("the alert") { title("linked") == app.getString(R.string.not_linked) }
        assertEquals(app.getString(R.string.not_linked), title(null))
        app.notifier.close("linked")
        activity.moveToState(Lifecycle.State.RESUMED)
    }

    /** The layout depends on names inside WhatsApp's page, which can change any day. */
    @Test
    fun whatsAppsLoginPageFitsANarrowScreen() {
        phone.runOnMainSync {
            val web = app.page.web
            web.layoutParams = web.layoutParams.apply { width = (320 * web.resources.displayMetrics.density).toInt() }
            app.page.reload()
        }
        try {
            eventually("WhatsApp's login page", seconds = 40) { js("!!document.querySelector('[data-testid=link-device-qr-code] canvas')") == "true" }
            assertEquals("320", js("innerWidth"))
            // What is wholly to the left of the screen is there for screen readers.
            val outside = "[...document.querySelectorAll('body *')].filter(e => e.checkVisibility()).filter(e => { const { left, right, width } = e.getBoundingClientRect(); return width && right > 0 && (left < -1 || right > innerWidth + 1) }).map(e => e.outerHTML.slice(0, 80)).join()"
            assertEquals("\"\"", js(outside))
        } finally {
            phone.runOnMainSync { app.page.web.layoutParams = app.page.web.layoutParams.apply { width = -1 } }
        }
    }

    @Test
    fun aCrashedPageIsLoadedAgain() {
        val crashed = app.page.web
        phone.runOnMainSync { crashed.loadUrl("chrome://crash") }
        eventually("another page") { app.page.web !== crashed && js("location.host") == "\"web.whatsapp.com\"" }
    }

    private fun title() = js("document.title").trim('"')

    private fun js(code: String): String {
        val answer = CompletableFuture<String>()
        phone.runOnMainSync { app.page.web.evaluateJavascript(code, answer::complete) }
        return answer.get(10, SECONDS)
    }

    private fun eventually(what: String, seconds: Int = 10, happened: () -> Boolean) {
        repeat(seconds * 5) { if (happened()) return else Thread.sleep(200) }
        throw AssertionError("$what did not come")
    }
}
