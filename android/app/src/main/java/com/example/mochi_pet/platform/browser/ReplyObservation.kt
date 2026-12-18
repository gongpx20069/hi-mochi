package com.example.mochi_pet.platform.browser

import com.example.mochi_pet.core.browser.BrowserMode
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonPrimitive

@Serializable
data class ReplyTarget(
    val url: String,
    val mode: BrowserMode,
    val peer: String = "",
    val sent: String = "",
    val layout: String = "",
    val rule: PageRule? = null,
    val baseline: Map<String, PageMark> = emptyMap(),
) {
    override fun toString() = "ReplyTarget(<redacted>)"
}

// Only inspect a visible inbox preview or an explicitly directed conversation.
// No background click, focus, scroll, or model-provided selector is allowed.
internal fun replyScript(peer: String, sent: String, layout: String) = """
    (() => {
      const peer = ${JsonPrimitive(peer)}, sent = ${JsonPrimitive(sent)}, layout = ${JsonPrimitive(layout)};
      const result = (state, layout = '', preview = '') => JSON.stringify({state, layout, preview});
      const text = e => (e.innerText || '').trim().replace(/\s+/g, ' ');
      const visible = e => {
        const r = e.getBoundingClientRect(), s = getComputedStyle(e);
        return r.width && r.height && r.bottom > 0 && r.right > 0 && r.top < innerHeight &&
          r.left < innerWidth && s.visibility === 'visible' && s.opacity !== '0';
      };
      const nodes = document.querySelectorAll('body *');
      if (!document.body || nodes.length > 12000) return result('unavailable');
      const labels = Array.from(nodes).filter(e => !e.childElementCount &&
        e.textContent.trim().replace(/\s+/g, ' ') === peer && visible(e));
      const rows = new Set();
      for (const label of labels) {
        for (let row = label.parentElement, i = 0; row && i < 10; row = row.parentElement, i++) {
          const r = row.getBoundingClientRect();
          if (r.height > 150 || r.width > innerWidth * .95 && r.height > 115) break;
          if (r.height < 32 || r.width < 80) continue;
          if (row.matches('li,[role=listitem],[role=option],a[href],[data-conversation-id]') ||
              /conversation|session.item|chat.item|contact.item|im.item/i.test(row.className) ||
              (row.parentElement?.children.length > 1 && row.className &&
               Array.from(row.parentElement.children).some(s => s !== row && s.className === row.className))) {
            if (!row.closest('[role=log],[data-message-id],header,h1,h2,h3') &&
                !row.querySelector('textarea,input,[contenteditable=true]')) rows.add(row);
            break;
          }
        }
      }
      if (layout !== 'thread' && rows.size > 1) return result('ambiguous');
      if (layout !== 'thread' && rows.size === 1) {
        const row = [...rows][0];
        const parts = Array.from(row.querySelectorAll('*')).filter(e => e instanceof HTMLElement && visible(e));
        const unread = parts.some(e => /unread|badge|未读/i.test(
          e.className + ' ' + (e.getAttribute('aria-label') || '')) && /^[1-9]\d*\+?$/.test(text(e)));
        const identity = row.dataset.conversationId || row.dataset.chatId || '';
        const leaves = parts.filter(e => !e.childElementCount && text(e) && text(e) !== peer);
        if (leaves.length > 32) return result('unavailable');
        const key = e => {
          const base = 'inbox:' + JSON.stringify([identity, e.tagName, e.className, e.parentElement.className]);
          const peers = leaves.filter(other => other.tagName === e.tagName && other.className === e.className &&
            other.parentElement.className === e.parentElement.className);
          if (peers.length === 1) return base;
          // A timestamp can share the preview's markup. Require a distinct style and stable order.
          if (peers.length > 4 || peers.some(other => other.parentElement !== e.parentElement)) return null;
          const styles = peers.map(other => {
            const s = getComputedStyle(other);
            return s.fontSize + ':' + s.textOverflow;
          });
          const index = peers.indexOf(e);
          if (styles.filter(style => style === styles[index]).length !== 1) return null;
          return base + ':' + JSON.stringify([index, styles]);
        };
        const preview = leaves.filter(e => layout ? key(e) === layout : text(e) === sent);
        if (preview.length === 1) {
          const e = preview[0], value = text(e), field = key(e);
          if (value === sent && !unread && field && field.length <= 256) return result('waiting', field);
          if (layout && unread && value !== sent && value.length <= 1000 &&
              !leaves.some(other => text(other) === sent) &&
              !/^(我[:：]|you:|me:)/i.test(value)) return result('reply', layout, value);
        }
      }
      if (layout && layout !== 'thread') return result('unavailable');
      const headers = labels.filter(e => e.closest('header,h1,h2,h3,[role=heading],[data-chat-title]'));
      const logs = Array.from(document.querySelectorAll('[role=log],[data-conversation]')).filter(visible);
      if (headers.length !== 1 || logs.length !== 1) return result('unavailable');
      const messages = Array.from(logs[0].querySelectorAll('[data-direction],[data-message-direction]'));
      const direction = e => e.dataset.direction || e.dataset.messageDirection;
      const body = e => text(e.querySelector('[data-message-text]') || e);
      const anchors = messages.filter(e => direction(e) === 'outgoing' && body(e) === sent);
      if (anchors.length !== 1 || !visible(anchors[0])) return result('unavailable');
      const after = messages.slice(messages.indexOf(anchors[0]) + 1);
      if (!after.length) return result('waiting', 'thread');
      if (layout === 'thread' && after.every(e => visible(e) && direction(e) === 'incoming' && body(e) &&
          (!e.dataset.sender || e.dataset.sender === peer))) {
        return result('reply', layout, after.map(body).join('\n').slice(0, 1000));
      }
      return result('unavailable');
    })()
""".trimIndent()
