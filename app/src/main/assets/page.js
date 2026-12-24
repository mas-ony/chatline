// Runs before WhatsApp's own scripts. It adds what the page expects from a browser and Android's WebView does not have
// (notifications, saving files), and fits the page to a phone. It changes no script, message or request of WhatsApp.
(() => {
  const app = window.chatline
  if (!app || window !== top) return
  const send = message => app.postMessage(JSON.stringify(message))

  // ---------- Notifications ----------

  const shown = new Map()
  let queue = Promise.resolve()

  // Android cannot read the page's own pictures, so the picture goes along.
  const picture = async url => {
    try {
      const blob = await (await fetch(url, { signal: AbortSignal.timeout(2000) })).blob()
      const reader = new FileReader()
      await new Promise((done, failed) => Object.assign(reader, { onload: done, onerror: failed }).readAsDataURL(blob))
      return reader.result.slice(reader.result.indexOf(',') + 1)
    } catch {
      return ''
    }
  }

  window.Notification = class Notification extends EventTarget {
    static permission = 'granted'

    static requestPermission(done) {
      done?.('granted')
      return Promise.resolve('granted')
    }

    constructor(title, { body = '', tag, icon, renotify = true } = {}) {
      super()
      this.tag = tag || crypto.randomUUID()
      shown.set(this.tag, this)
      queue = queue.then(async () => send({ type: 'notify', tag: this.tag, title: `${title}`, body: `${body}`, picture: icon ? await picture(icon) : '', again: renotify }))
    }

    set onclick(open) {
      this.addEventListener('click', open)
    }

    close() {
      if (shown.get(this.tag) !== this) return
      shown.delete(this.tag)
      queue = queue.then(() => send({ type: 'close', tag: this.tag }))
      this.dispatchEvent(new Event('close'))
    }
  }

  app.open = tag => shown.get(tag)?.dispatchEvent(new Event('click'))

  // In the background Android leaves the page its focus. WhatsApp takes that for somebody looking: it announces nothing,
  // shows the user as online and marks new messages as read.
  const hasFocus = document.hasFocus
  document.hasFocus = () => !document.hidden && hasFocus.call(document)
  document.addEventListener('visibilitychange', () => dispatchEvent(new Event(document.hidden ? 'blur' : 'focus')))

  // In the background, Android's notification makes the sound: it obeys the phone's silent mode, WhatsApp's own tone does not.
  const play = HTMLMediaElement.prototype.play
  HTMLMediaElement.prototype.play = function () {
    if (document.hidden && this.src.startsWith('https://static.whatsapp.net/')) return Promise.reject(new DOMException('In the background', 'NotAllowedError'))
    return play.call(this)
  }

  // ---------- Login ----------

  // A QR code is valid for 20 to 60 seconds, and WhatsApp renews it with a clock that stands still while the phone sleeps.
  // So whoever comes back to the code gets a new one.
  document.addEventListener('visibilitychange', () => {
    if (!document.hidden && document.querySelector('[data-testid=link-device-qr-code]')) location.reload()
  })

  // WhatsApp can end the link at any time, and then shows the QR code again. While it is loading, neither of the two is there.
  let linked
  setInterval(() => {
    const now = document.getElementById('side') ? true : document.querySelector('[data-testid=link-device-qr-code]') ? false : linked
    if (now !== linked) send({ type: 'linked', linked: linked = now })
  }, 5000)

  // ---------- Saving files ----------

  const PART = 1024 * 1024
  let saving = Promise.resolve()

  const ask = message => new Promise((done, failed) => {
    app.onmessage = ({ data }) => data === 'ok' ? done() : failed(new Error(data))
    app.postMessage(message)
  })

  // WhatsApp saves a file by clicking a link that it takes back a moment later, so the file is read at once.
  addEventListener('click', event => {
    const link = event.target.closest?.('a[download]')
    if (!link || !/^(blob|data):/.test(link.href)) return
    event.preventDefault()
    const file = fetch(link.href).then(answer => answer.blob())
    const name = link.download
    saving = saving.then(async () => {
      const blob = await file
      await ask(JSON.stringify({ type: 'file', name, mime: blob.type }))
      for (let at = 0; at < blob.size; at += PART) await ask(await blob.slice(at, at + PART).arrayBuffer())
      await ask(JSON.stringify({ type: 'saved' }))
    }).catch(error => console.warn('Not saved:', error))
  }, true)

  // ---------- Layout ----------

  // WhatsApp needs a window of 748 pixels: a list with the open chat beside it. On a phone the chat covers the list instead,
  // and what belongs to the chat covers the chat. That is how WhatsApp's own app for Windows does it in a narrow window.
  const phone = new CSSStyleSheet()
  phone.replaceSync(`
    /* A long press on a message opens WhatsApp's menu for it. It does not when it selects a word. */
    @media (hover: none) { [data-testid=msg-container] * { user-select: none !important } }
    .two, .three { min-height: 0 !important }
    @media (max-width: 747px) {
      /* The login page: its frame and its card. WhatsApp's class names stand for one declaration each, so they stay the same. */
      .xp9ttsr { min-width: 0 !important; padding-inline: 14px !important; overflow-x: hidden !important }
      .xbl0rts { min-width: 0 !important; width: auto !important; box-sizing: border-box !important; padding-inline: 16px !important }
      :where(.xp9ttsr div) { max-width: 100% }
      /* The eight boxes with the code for "Log in with phone number". */
      [data-testid=link-with-phone-number-code-cells] > div > * { flex-shrink: 1 !important; min-width: 0 !important; margin-inline: 2px !important }
      [role=dialog] { min-width: 0 !important }
      /* The media overview: with a title beside them, its tabs are under its buttons. */
      [data-testid=media-hub-modal] [data-testid=popup-contents] > :first-child > :first-child { display: none }
      /* The emoji panel is centred on its button, which is near the edge. */
      #expressions-panel-container [role=application] { left: 0 !important }
      .two, .three {
        min-width: 0 !important;
        > :has(> #side), [data-testid=drawer-left] { flex-basis: calc(100% - var(--navbar-width)) !important; max-width: none !important }
        > :has(> #main), [data-testid=drawer-middle], &.three > [data-testid=drawer-right] {
          position: absolute !important; inset: 0 !important; z-index: 300 !important; width: auto !important; max-width: none !important; border: 0 !important
        }
        [data-testid=drawer-middle], > [data-testid=drawer-fullscreen] { z-index: 310 !important }
        /* Beside a list, WhatsApp fills the empty place with a picture. */
        [data-testid=drawer-middle]:has([data-testid=intro-panel], [data-testid=empty-state-drawer]) { display: none }
        &:has(> * > #main) { > header, > :has(> #side), [data-testid=drawer-left] { visibility: hidden } }
      }
    }`)
  document.adoptedStyleSheets = [phone]

  // Dialogs, menus and panels have fixed widths. None of them may be wider than the screen.
  const fit = rules => {
    for (const rule of rules) {
      if (rule.cssRules) fit(rule.cssRules)
      for (const property of ['width', 'min-width']) {
        const size = rule.style?.getPropertyValue(property) ?? ''
        if (/^\d+px$/.test(size) && parseInt(size) > 300) rule.style.setProperty(property, `min(${size}, 100vw)`)
      }
    }
  }
  document.addEventListener('load', ({ target }) => { if (target.sheet) fit(target.sheet.cssRules) }, true)

  // ---------- Keyboard ----------

  // WhatsApp puts the cursor into a text field whenever something opens. Here that would cover half of the screen each time,
  // so the keyboard only comes for a tap on the field, or on a button that is there for typing.
  const FIELDS = 'input, textarea, [contenteditable=true]'
  let near = []
  let typing = false
  let tapped = 0
  addEventListener('pointerdown', ({ target, x, y, timeStamp }) => {
    tapped = timeStamp
    typing = /ic-(reply|edit|search)$/.test(target.closest?.('button')?.querySelector('title')?.textContent)
    near = [...document.querySelectorAll(FIELDS)].filter(field => {
      const { left, right, top, bottom } = field.getBoundingClientRect()
      return x > left - 48 && x < right + 48 && y > top - 16 && y < bottom + 16
    })
    if (near.includes(document.activeElement)) document.activeElement.inputMode = ''
  }, true)
  addEventListener('focusin', ({ target }) => {
    if (!target.matches(FIELDS) || !['', 'none'].includes(target.inputMode)) return
    target.inputMode = typing || near.includes(target) ? '' : 'none'
    if (target.inputMode) send({ type: 'hide keyboard' }) // It stays open when the cursor comes from another field.
  }, true)
  // After "Reply", the closing menu gives the cursor back to the message, twice.
  addEventListener('focusout', ({ target, relatedTarget, timeStamp }) => {
    if (typing && timeStamp < tapped + 1000 && target.matches(FIELDS) && relatedTarget?.closest('[data-testid^=conv-msg-]')) setTimeout(() => target.focus())
  }, true)

  // When the keyboard comes or goes, the messages at the bottom of the screen stay there.
  const messages = () => document.querySelector('[data-testid=conversation-panel-messages]')
  let read = {}
  addEventListener('scroll', ({ target }) => {
    if (target === messages()) read = { target, below: target.scrollHeight - target.scrollTop - target.clientHeight }
  }, true)
  addEventListener('resize', () => {
    const list = messages()
    if (list) list.scrollTop = list.scrollHeight - list.clientHeight - (read.target === list ? read.below : 0)
  })

  // ---------- Back ----------

  // Escape is WhatsApp's own key for closing things. It marks the key as used for menus, dialogs and side panels, but not for a chat.
  app.back = () => {
    const chat = document.getElementById('main')
    const search = document.querySelector('#side input')
    const text = search?.value
    const escape = new KeyboardEvent('keydown', { key: 'Escape', code: 'Escape', keyCode: 27, which: 27, bubbles: true, cancelable: true })
    ;(document.activeElement ?? document.body).dispatchEvent(escape)
    if (escape.defaultPrevented || chat) return true
    // Some panels do not know the key, so their own button is next. From another section, such as Status, back leads to the chats.
    const button = [...document.querySelectorAll('[data-testid^=drawer-] header button')]
      .find(button => button.checkVisibility() && /^ic-(arrow-back|close)$/.test(button.querySelector('title')?.textContent))
      ?? document.querySelector('[data-navbar-item-index="0"][data-navbar-item-selected=false]')
    if (button) button.click()
    else if (text) search.dispatchEvent(escape)
    return !!(button || text)
  }
})()
