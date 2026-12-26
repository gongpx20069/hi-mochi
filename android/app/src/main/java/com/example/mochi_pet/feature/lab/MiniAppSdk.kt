package com.example.mochi_pet.feature.lab

import android.webkit.WebView
import androidx.webkit.WebMessageCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.example.mochi_pet.core.lab.MiniAppStore
import com.example.mochi_pet.core.lab.validPath
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

internal fun WebView.installMiniAppSdk(origin: String, appId: String, revision: String, store: MiniAppStore, scope: CoroutineScope) {
    if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
        if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
            val serial = Dispatchers.IO.limitedParallelism(1)
            var pending = 0
            WebViewCompat.addWebMessageListener(this, "mochiPort", setOf(origin)) { _, message, source, main, reply ->
                if (!main || source.toString().removeSuffix("/") != origin || message.type != WebMessageCompat.TYPE_STRING) {
                    return@addWebMessageListener
                }
                val text = message.data ?: return@addWebMessageListener
                val id = text.take(11).substringBefore('\n')
                if (id.length !in 1..10 || !id.all { it in '0'..'9' }) return@addWebMessageListener
                if (pending >= 16 || text.length > 134_000) {
                    reply.postMessage(id)
                    return@addWebMessageListener
                }
                pending++
                scope.launch {
                    try {
                        val result = withContext(serial) {
                            runCatching {
                                val (op, name, value) = parseMiniAppCall(text.substringAfter('\n'))
                                when (op) {
                                    "get" -> store.readState(appId, name)
                                    "read" -> store.readData(appId, name)
                                    else -> {
                                        store.writeState(appId, name, value, revision)
                                        null
                                    }
                                } ?: "null"
                            }.getOrNull()?.takeIf { it.length <= 256 * 1024 }
                        }
                        reply.postMessage(if (result == null) id else "$id\n$result")
                    } finally {
                        pending--
                    }
                }
            }
            WebViewCompat.addDocumentStartJavaScript(this, MINI_APP_SDK, setOf(origin))
            return
        }
    }
    error("WebView update required")
}

internal fun parseMiniAppCall(payload: String): List<String> {
    val fields = Json.decodeFromString<List<String>>(payload)
    require(fields.size == 3)
    val (op, name, value) = fields
    when (op) {
        "read" -> require(name.length <= 512 && validPath("data/$name"))
        "get", "set" -> require(name.length in 1..128 && name.none(Char::isISOControl))
        else -> error("Unknown Mini App operation")
    }
    require(if (op == "set") value.toByteArray().size in 1..65536 else value.isEmpty())
    return fields
}

internal val MINI_APP_SDK = """
    (() => {
      // WebRTC can open sockets outside WebView's resource interception.
      for (const name of ['RTCPeerConnection', 'webkitRTCPeerConnection', 'RTCIceGatherer'])
        Object.defineProperty(window, name, {value: undefined, writable: false, configurable: false});
      if (window !== top) return;
      let failed = false, seq = 0;
      addEventListener('error', () => failed = true, true);
      addEventListener('unhandledrejection', () => failed = true);
      const port = window.mochiPort, pending = new Map(), listeners = new Set();
      port.onmessage = ({data}) => {
        const id = data.split('\n', 1)[0], done = pending.get(id);
        if (done) done(data.slice(id.length + 1));
      };
      const call = (op, name, value = '') => new Promise((resolve, reject) => {
        if (typeof name !== 'string' || pending.size >= 16) throw Error('Invalid or busy Mini App request');
        const id = String(++seq);
        const timer = setTimeout(() => pending.get(id)(''), 10000);
        pending.set(id, result => {
          clearTimeout(timer);
          pending.delete(id);
          try { resolve(JSON.parse(result)); } catch (_) { reject(Error('Mini App request failed')); }
        });
        port.postMessage(id + '\n' + JSON.stringify([op, name, value]));
      });
      window.mochi = {
        storage: {
          get: key => call('get', key),
          set: async (key, value) => call('set', key, JSON.stringify(value))
        },
        data: {read: path => call('read', path)},
        theme: {current: () => matchMedia('(prefers-color-scheme: dark)').matches ? 'dark' : 'light'},
        onDataChanged(fn) {
          if (typeof fn !== 'function' || listeners.size >= 16) throw Error('Invalid Mini App listener');
          listeners.add(fn);
          return () => listeners.delete(fn);
        }
      };
      Object.defineProperty(window, 'mochiRefresh', {value: () => {
        for (const fn of [...listeners]) Promise.resolve().then(fn);
      }});
      Object.defineProperty(window, 'mochiLoaded', {value: () => {
        if (failed || !document.body || document.readyState !== 'complete') return false;
        if (pending.size) return null;
        return !!(document.body.innerText.trim() || document.body.querySelector('canvas,svg,img,input,button,textarea,video'));
      }});
    })();
""".trimIndent()
