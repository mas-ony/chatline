package app.chatline

import android.annotation.SuppressLint
import android.app.Application
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.MutableContextWrapper
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.inputmethod.InputMethodManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.WebMessageCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import org.json.JSONObject

const val WHATSAPP = "https://web.whatsapp.com"
private const val RETRY = 10_000L

class ChatlineApp : Application() {
    val notifier by lazy { Notifier(this) }
    val page by lazy { Page(this) }
}

/** WhatsApp Web, loaded once for the whole app: the activity shows it, and [ConnectionService] keeps it running while no activity does. */
class Page(private val app: ChatlineApp) {
    /** Menus and dialogs of the page need the open activity, but the page outlives it. */
    private val context = MutableContextWrapper(app)
    private val main = Handler(Looper.getMainLooper())
    private val script = app.assets.open("page.js").bufferedReader().use { it.readText() }
    private val notifier = app.notifier
    private val downloads = Downloads(app, notifier)

    /** Whether somebody is looking. Without this, WhatsApp would show the user as online and mark new messages as read. */
    var visible = false
        set(value) {
            field = value
            if (value) web.onResume() else web.onPause()
        }

    var web = load()
        private set

    /** Waits for the files that the user is choosing. Android may close the activity behind the gallery in the meantime. */
    var picked: ValueCallback<Array<Uri>>? = null

    var screen: MainActivity? = null
        set(activity) {
            field?.frame?.removeView(web)
            field = activity
            context.baseContext = activity ?: app
            web.webChromeClient = activity?.chrome ?: WebChromeClient()
            activity?.frame?.addView(web)
            web.requestFocus()
        }

    /** Closes what is open in the page, or tells that nothing was. */
    fun back(nothing: () -> Unit) = web.evaluateJavascript("chatline.back()") { if (it != "true") nothing() }

    /** What a tap on the page's own notification does: it opens the chat. */
    fun open(tag: String) = web.evaluateJavascript("chatline.open(${JSONObject.quote(tag)})", null)

    fun reload() = web.loadUrl(WHATSAPP)

    @SuppressLint("SetJavaScriptEnabled")
    private fun load() = WebView(context).apply {
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        // A voice message starts when it has been downloaded, which can be too long after the tap.
        settings.mediaPlaybackRequiresUserGesture = false
        // WhatsApp turns phone browsers away. This is what Chrome on Android sends for "Desktop site".
        settings.userAgentString = settings.userAgentString
            .replace(Regex("""\(Linux; Android [^)]*\)"""), "(X11; Linux x86_64)").replace("Version/4.0 ", "").replace("Mobile ", "")
        webViewClient = Client()
        if (!visible) onPause()
        if (supported) {
            WebViewCompat.addWebMessageListener(this, "chatline", setOf(WHATSAPP)) { _, message, _, top, reply -> if (top) receive(message, reply) }
            WebViewCompat.addDocumentStartJavaScript(this, script, setOf(WHATSAPP))
            loadUrl(WHATSAPP)
        }
    }

    private fun receive(message: WebMessageCompat, reply: JavaScriptReplyProxy) {
        val done = { ok: Boolean -> main.post { reply.postMessage(if (ok) "ok" else "failed") }; Unit }
        if (message.type == WebMessageCompat.TYPE_ARRAY_BUFFER) return downloads.add(message.arrayBuffer, done)
        val data = JSONObject(message.data.orEmpty())
        when (data.getString("type")) {
            "notify" -> notifier.message(data.getString("tag"), data.getString("title"), data.getString("body"), data.optString("picture"), data.getBoolean("again"))
            "linked" -> notifier.linked(data.getBoolean("linked"), visible)
            "close" -> notifier.close(data.getString("tag"))
            "file" -> downloads.begin(data.getString("name"), data.getString("mime"), done)
            "saved" -> downloads.end(done)
            "hide keyboard" -> app.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(web.windowToken, 0)
        }
    }

    private inner class Client : WebViewClient() {
        /** Only WhatsApp's page opens in here; every other address belongs in the browser. */
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val url = request.url
            if (!request.isForMainFrame || url.scheme == "https" && url.host == Uri.parse(WHATSAPP).host) return false
            if (url.scheme in listOf("http", "https", "mailto", "tel")) {
                try {
                    app.startActivity(Intent(Intent.ACTION_VIEW, url).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } catch (_: ActivityNotFoundException) {
                    Toast.makeText(app, R.string.no_app, Toast.LENGTH_LONG).show()
                }
            }
            return true
        }

        /** After a restart the phone often has no network yet, and nobody is there to try again. */
        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
            if (request.isForMainFrame) retry(view)
        }

        override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
            if (request.isForMainFrame && response.statusCode >= 500) retry(view)
        }

        private fun retry(view: WebView) = main.postDelayed({ if (view === web) reload() }, RETRY)

        /** Android took the page's memory, or the page crashed. Without an answer here the whole app would end. */
        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            main.postDelayed({
                val activity = screen
                screen = null
                view.destroy()
                web = load()
                screen = activity
            }, if (visible) 0 else RETRY)
            return true
        }
    }

    companion object {
        val supported get() = listOf(WebViewFeature.WEB_MESSAGE_LISTENER, WebViewFeature.WEB_MESSAGE_ARRAY_BUFFER, WebViewFeature.DOCUMENT_START_SCRIPT)
            .all(WebViewFeature::isFeatureSupported)
    }
}
