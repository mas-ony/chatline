package app.chatline

import android.Manifest.permission.CAMERA
import android.Manifest.permission.POST_NOTIFICATIONS
import android.Manifest.permission.RECORD_AUDIO
import android.annotation.SuppressLint
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.Gravity
import android.webkit.PermissionRequest
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import android.window.OnBackInvokedDispatcher

private const val NOTIFICATIONS = 1
private const val RECORD = 2
private const val FILES = 3

class MainActivity : Activity() {
    private val page get() = (application as ChatlineApp).page
    private var recording: PermissionRequest? = null

    val frame by lazy { FrameLayout(this).apply { fitsSystemWindows = true } }

    val chrome = object : WebChromeClient() {
        override fun onShowFileChooser(view: WebView, callback: ValueCallback<Array<Uri>>, params: FileChooserParams): Boolean {
            page.picked?.onReceiveValue(null)
            page.picked = callback
            val types = params.acceptTypes.filter { '/' in it }.toTypedArray()
            val choose = Intent(Intent.ACTION_GET_CONTENT).addCategory(Intent.CATEGORY_OPENABLE).setType(types.singleOrNull() ?: "*/*")
                .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, params.mode == FileChooserParams.MODE_OPEN_MULTIPLE)
            if (types.size > 1) choose.putExtra(Intent.EXTRA_MIME_TYPES, types)
            try {
                startActivityForResult(choose, FILES)
            } catch (_: ActivityNotFoundException) {
                Toast.makeText(this@MainActivity, R.string.no_app, Toast.LENGTH_LONG).show()
                pick(emptyArray())
            }
            return true
        }

        override fun onPermissionRequest(request: PermissionRequest) {
            val missing = request.resources.mapNotNull(::permission).filter { checkSelfPermission(it) != PERMISSION_GRANTED }
            if (missing.isEmpty()) return answer(request)
            recording?.deny()
            recording = request
            requestPermissions(missing.toTypedArray(), RECORD)
        }

        override fun onPermissionRequestCanceled(request: PermissionRequest) {
            if (recording === request) recording = null
        }
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        setContentView(frame)
        if (!Page.supported) {
            frame.addView(TextView(this).apply { setText(R.string.old_webview); textSize = 18f; gravity = Gravity.CENTER; setPadding(64, 64, 64, 64) })
            return
        }
        page.screen = this
        if (Build.VERSION.SDK_INT >= 33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, ::back)
            requestPermissions(arrayOf(POST_NOTIFICATIONS), NOTIFICATIONS)
        } else {
            askForBackground()
        }
        if (state == null) openChat(intent) // Android keeps the intent when it builds the activity again.
    }

    override fun onStart() {
        super.onStart()
        if (!Page.supported) return
        page.visible = true
        ConnectionService.start(this)
    }

    override fun onStop() {
        if (Page.supported) page.visible = false
        super.onStop()
    }

    override fun onDestroy() {
        // A new activity may have taken the page over already.
        if (Page.supported && page.screen === this) page.screen = null
        super.onDestroy()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        openChat(intent)
    }

    @SuppressLint("GestureBackNavigation") // Newer versions of Android use the callback above.
    @Deprecated("Deprecated in Java")
    override fun onBackPressed() = back()

    private fun back() = page.back { moveTaskToBack(true) }

    private fun openChat(intent: Intent) {
        intent.data?.schemeSpecificPart?.let(page::open)
    }

    override fun onActivityResult(request: Int, result: Int, data: Intent?) {
        super.onActivityResult(request, result, data)
        if (request != FILES) return
        val many = data?.clipData?.let { clip -> List(clip.itemCount) { clip.getItemAt(it).uri } }
        pick((many ?: listOfNotNull(data?.data)).toTypedArray())
    }

    private fun pick(files: Array<Uri>) {
        page.picked?.onReceiveValue(files)
        page.picked = null
    }

    override fun onRequestPermissionsResult(request: Int, permissions: Array<String>, results: IntArray) {
        super.onRequestPermissionsResult(request, permissions, results)
        when (request) {
            NOTIFICATIONS -> askForBackground()
            RECORD -> recording?.let(::answer).also { recording = null }
        }
    }

    private fun permission(resource: String) = when (resource) {
        PermissionRequest.RESOURCE_AUDIO_CAPTURE -> RECORD_AUDIO
        PermissionRequest.RESOURCE_VIDEO_CAPTURE -> CAMERA
        else -> null
    }

    /** Gives WhatsApp's page, and no other, what the user has allowed the app. */
    private fun answer(request: PermissionRequest) {
        val allowed = request.resources.filter { resource -> permission(resource)?.let { checkSelfPermission(it) == PERMISSION_GRANTED } == true }
        if (allowed.isEmpty() || request.origin.toString().removeSuffix("/") != WHATSAPP) request.deny() else request.grant(allowed.toTypedArray())
    }

    /** Asks once. Without it, Android cuts the connection some time after the screen went dark. */
    @SuppressLint("BatteryLife") // Messages come over the page's own connection; there is no push service to wake the app.
    private fun askForBackground() {
        val asked = getPreferences(MODE_PRIVATE)
        if (asked.getBoolean("background", false) || getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)) return
        asked.edit().putBoolean("background", true).apply()
        try {
            startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.fromParts("package", packageName, null)))
        } catch (_: ActivityNotFoundException) {
            // Some phones leave this question out.
        }
    }
}
