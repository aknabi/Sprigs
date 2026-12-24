const menu = document.querySelector('.menu')
const header = menu.closest('header')

function toggleMenu(open) {
  menu.setAttribute('aria-expanded', open)
  header.classList.toggle('open', open)
  if (open) header.querySelector('nav a').focus()
}

menu.hidden = false
menu.addEventListener('click', () => toggleMenu(menu.getAttribute('aria-expanded') !== 'true'))
document.addEventListener('click', event => {
  if (!menu.contains(event.target)) toggleMenu(false)
})
document.addEventListener('keydown', event => {
  if (event.key === 'Escape' && header.classList.contains('open')) {
    toggleMenu(false)
    menu.focus()
  }
})

const contents = document.querySelector('.contents')
if (contents) {
  contents.hidden = false
  contents.addEventListener('click', () => {
    contents.setAttribute('aria-expanded', contents.getAttribute('aria-expanded') !== 'true')
  })
  document.querySelector('#sections').addEventListener('click', () => {
    contents.setAttribute('aria-expanded', 'false')
  })
}

function showSection() {
  const section = document.getElementById(location.hash.slice(1))
  if (section?.matches('details')) section.open = true
  const onHome = header.querySelector('a[href="#overview"]')
  if (!onHome) return
  const current = section?.closest('section[id]')?.id || 'overview'
  for (const link of header.querySelectorAll('nav a')) {
    if (link.hash === '#' + current) link.setAttribute('aria-current', 'location')
    else link.removeAttribute('aria-current')
  }
}
window.addEventListener('hashchange', showSection)
// A second visit to the same fragment doesn't fire hashchange.
for (const link of document.querySelectorAll('a[href^="#"]')) {
  const section = document.getElementById(link.hash.slice(1))
  if (section?.matches('details')) link.addEventListener('click', () => { section.open = true })
}
showSection()

// The external player only connects after an explicit click.
for (const link of document.querySelectorAll('[data-video]')) {
  link.addEventListener('click', event => {
    if (event.metaKey || event.ctrlKey || event.shiftKey || event.altKey) return
    event.preventDefault()
    const frame = document.createElement('iframe')
    frame.title = link.textContent
    frame.src = 'https://www.youtube-nocookie.com/embed/' + link.dataset.video + '?autoplay=1'
    frame.allow = 'autoplay; fullscreen; picture-in-picture'
    frame.referrerPolicy = 'strict-origin-when-cross-origin'
    link.replaceWith(frame)
    frame.focus()
  })
}

// Switch between fictional registration examples.
for (const group of document.querySelectorAll('.sample-switch')) {
  group.hidden = false
  group.addEventListener('click', event => {
    const choice = event.target.closest('button')
    if (!choice) return
    for (const button of group.children) {
      button.setAttribute('aria-pressed', button === choice)
      document.getElementById(button.getAttribute('aria-controls')).hidden = button !== choice
    }
  })
}

// The demo starts with both sample PINs configured. Nothing is persisted.
const inboxDemo = document.querySelector('#inbox-demo')
if (inboxDemo) {
  const phone = inboxDemo.querySelector('.android')
  const title = phone.querySelector('.screen-title')
  const people = [...phone.querySelectorAll('.person')]
  const hidden = new Set()
  const codes = [...phone.querySelectorAll('.codes b')].map(code => code.textContent)
  const unlock = phone.querySelector('[data-action="unlock"]')
  const status = phone.querySelector('.pin-status')
  let panel, access, selected
  // Track only which sample codes still match at each step, never a typed PIN.
  const matches = [codes]

  function show(view, heading, hint, caption) {
    panel = view
    const home = view === 'list' && access === 'regular'
    for (const part of phone.querySelectorAll('[data-panel]')) part.hidden = part.dataset.panel !== view
    phone.querySelector('.app-name img').hidden = !home
    phone.querySelector('[data-action="settings"]').hidden = !home
    phone.querySelector('[data-action="back"]').hidden = home
    phone.querySelector('.phone-hint').textContent = hint
    inboxDemo.querySelector('figcaption').textContent = caption
    title.textContent = heading
    if (!inboxDemo.hidden && !document.hidden) title.focus({ preventScroll: true })
  }

  function list(mode) {
    matches.length = 1
    access = mode
    const regular = mode === 'regular'
    for (const person of people) {
      const visible = regular ? !hidden.has(person) : mode === 'primary' && hidden.has(person)
      person.hidden = !visible
    }
    const empty = phone.querySelector('.empty')
    empty.hidden = people.some(person => !person.hidden)
    empty.textContent = regular ? 'No conversations' : 'No hidden chats'
    for (const part of phone.querySelectorAll('.search, .filters')) part.hidden = !empty.hidden
    phone.querySelector('[data-panel="list"] [data-action="pin"]').hidden = regular
    if (regular) {
      show('list', 'Sprigs', hidden.size ? 'Tap MC, then Hidden chats.' : 'Tap Nora Patel to get started.',
        hidden.size ? 'Hidden chats stay out of the regular inbox, searches and unread counts. They’re silent by default.' :
          'Choose a conversation and tap Hide conversation. Maya has already set up two sample PINs for this demo.')
    } else {
      show('list', 'Hidden chats', empty.hidden ? 'Tap a name to show it in the inbox again.' : '',
        mode === 'decoy' ? 'The decoy PIN opens an empty view. Try the primary PIN to see the conversations you hid.' :
          'The primary PIN opens the hidden inbox. Leaving this view locks it again.')
    }
  }

  function details(person) {
    selected = person
    const profile = phone.querySelector('[data-panel="details"]')
    profile.querySelector('i').textContent = person.querySelector('i').textContent
    profile.querySelector('b').textContent = person.querySelector('b').textContent
    profile.querySelector('small').textContent = person.querySelector('small').textContent
    const hiding = access === 'regular'
    profile.querySelector('button').textContent = hiding ? 'Hide conversation' : 'Show in inbox'
    show('details', 'Details', hiding ? 'This hides all topics on this phone.' : 'All topics will return to the inbox.',
      'Hiding a conversation on Maya’s phone leaves the other participants’ copies intact.')
  }

  function updatePin(error = false) {
    const count = matches.length - 1
    phone.querySelector('.dots').textContent = '●'.repeat(count) + '○'.repeat(6 - count)
    status.textContent = error ? 'Incorrect PIN. Try again.' : count + ' of 6 digits'
    unlock.disabled = count !== 6
  }

  function enter(digit) {
    const index = matches.length - 1
    if (index >= 6) return
    matches.push(matches[index].filter(code => code[index] === digit))
    updatePin()
  }

  function act(action) {
    switch (action) {
      case 'reset':
        hidden.clear()
        list('regular')
        break
      case 'back':
        list(panel === 'details' ? access : 'regular')
        break
      case 'settings':
        show('settings', 'Settings', 'Tap Hidden chats to enter a sample PIN.',
          'In the Android app, open your initials and choose Hidden chats.')
        break
      case 'move':
        if (hidden.has(selected)) hidden.delete(selected)
        else hidden.add(selected)
        list('regular')
        break
      case 'pin':
        matches.length = 1
        updatePin()
        show('pin', 'Hidden chats', '', 'Enter one of the sample PINs on the keypad, then tap Unlock. Never use your own PIN.')
        break
      case 'clear':
        matches.length = 1
        updatePin()
        break
      case 'erase':
        if (matches.length > 1) matches.pop()
        updatePin()
        break
      case 'unlock': {
        if (unlock.disabled) return
        const code = matches.at(-1)[0]
        matches.length = 1
        updatePin(!code)
        if (code) list(code === codes[0] ? 'primary' : 'decoy')
        else title.focus({ preventScroll: true })
        break
      }
    }
  }

  inboxDemo.addEventListener('click', event => {
    const button = event.target.closest('button')
    if (!button) return
    if (button.matches('.person')) details(button)
    else if (button.dataset.action) act(button.dataset.action)
    else if (panel === 'pin') enter(button.textContent)
  })
  phone.addEventListener('keydown', event => {
    if (event.ctrlKey || event.altKey || event.metaKey) return
    if (event.key === 'Escape') act('back')
    else if (panel !== 'pin') return
    else if (/^[0-9]$/.test(event.key)) {
      title.focus({ preventScroll: true })
      enter(event.key)
    }
    else if (event.key === 'Backspace') act('erase')
    else if (event.key === 'Enter' && event.target === title) act('unlock')
    else return
    event.preventDefault()
  })
  document.addEventListener('visibilitychange', () => {
    if (document.hidden && (access !== 'regular' || panel === 'pin')) list('regular')
  })
  list('regular')
  inboxDemo.hidden = false
}

const demo = document.querySelector('.topic-demo')
if (demo) {
  const phone = demo.querySelector('.chat-screen a')
  const viewer = document.querySelector('.viewer')
  const pane = viewer.querySelector('[role=region]')
  const title = viewer.querySelector('strong')
  const features = demo.closest('.features')
  const contacts = demo.querySelector('.demo-contacts')
  const shortcuts = demo.querySelector('.topic-switch')
  const detail = demo.querySelector('.example-detail')
  const labels = {
    'main': 'In Main, Nora asks how Maya’s first day went. Maya tells her about the café by the park.',
    'book-swap': 'In Book swap, Nora offers to return a mystery on Monday. Maya has another book ready.',
    'weekend-hike': detail.textContent,
    'leo-main': 'In Main, Leo asks about the concert. Maya loved the encore and just caught the last train.',
    'rehearsal': 'In Rehearsal, Maya and Leo arrange to bring the keyboard to Studio B at six.',
    'set-list': 'In Set list, Maya and Leo decide to open with their new song and finish with an acoustic cover.'
  }

  // Offer the same choices at full size for smaller screens.
  for (const group of contacts.children) {
    const person = group.dataset.person
    const name = document.createElement('button')
    name.type = 'button'
    name.dataset.contact = person
    name.textContent = group.querySelector('b').textContent
    shortcuts.querySelector('.people').append(name)
    const rows = group.querySelector('.topic-rows').cloneNode(true)
    rows.dataset.person = person
    shortcuts.append(rows)
    for (const row of group.querySelectorAll('[data-topic]')) {
      row.setAttribute('aria-label', 'Open ' + row.textContent + ' topic')
    }
  }
  contacts.hidden = shortcuts.hidden = false

  let conversationTitle
  function select(row) {
    const person = row.closest('[data-person]').dataset.person
    const topic = row.dataset.topic
    for (const group of shortcuts.querySelectorAll('[data-person]')) {
      group.hidden = group.dataset.person !== person
    }
    for (const item of features.querySelectorAll('[data-contact]')) {
      item.setAttribute('aria-pressed', item.dataset.contact === person)
    }
    for (const item of features.querySelectorAll('[data-topic]')) {
      item.setAttribute('aria-pressed', item.dataset.topic === topic)
    }
    conversationTitle = 'Maya and ' + person + ' · ' + row.textContent
    phone.href = 'examples/' + topic + '.png'
    for (const image of features.querySelectorAll('.chat-screen img')) {
      image.src = phone.href
      image.alt = conversationTitle + '. ' + labels[topic]
    }
    detail.textContent = labels[topic]
    if (viewer.open) title.textContent = conversationTitle
  }
  select(contacts.querySelector('[data-topic="weekend-hike"]'))

  // Opening a list leaves both the current thread and other lists alone.
  function showTopics(person, open) {
    for (const group of features.querySelectorAll('.demo-contacts [data-person="' + person + '"]')) {
      group.querySelector('[aria-expanded]').setAttribute('aria-expanded', open)
      group.querySelector('.topic-rows').hidden = !open
      if (open) {
        const list = group.parentElement
        list.scrollTop = group.offsetTop - list.firstElementChild.offsetTop
      }
    }
  }

  features.addEventListener('click', event => {
    const button = event.target.closest('.demo-contacts button, .topic-switch button')
    if (!button) return
    if (button.hasAttribute('aria-expanded')) {
      showTopics(button.closest('[data-person]').dataset.person, button.getAttribute('aria-expanded') !== 'true')
    } else if (button.dataset.contact) {
      // Neither sample contact has drafts or unread messages, so Main is preferred.
      select(contacts.querySelector('[data-person="' + button.dataset.contact + '"] [data-topic]'))
    } else {
      if (shortcuts.contains(button)) showTopics(button.closest('[data-person]').dataset.person, true)
      select(button)
    }
  })

  const enlarge = demo.querySelector('.enlarge')
  enlarge.hidden = false
  enlarge.addEventListener('click', () => phone.click())
  for (const link of [phone, ...document.querySelectorAll('a.device')]) {
    link.addEventListener('click', event => {
      if (event.ctrlKey || event.metaKey || event.shiftKey || event.altKey || !viewer.showModal) return
      event.preventDefault()
      const image = link.querySelector('img').cloneNode()
      image.loading = 'eager'
      viewer.classList.toggle('wide', link === phone)
      if (link === phone) {
        const screen = document.createElement('div')
        screen.className = 'chat-screen'
        const enlarged = contacts.cloneNode(true)
        enlarged.addEventListener('scroll', () => {
          if (viewer.open) copyScroll(enlarged, contacts)
        })
        screen.append(image, enlarged)
        pane.replaceChildren(screen)
        title.textContent = conversationTitle
      } else {
        pane.replaceChildren(image)
        title.textContent = link.getAttribute('aria-label').replace('Enlarge ', '')
      }
      viewer.showModal()
      pane.scrollTo(0, 0)
      if (link === phone) copyScroll(contacts, pane.querySelector('.demo-contacts'))
    })
  }
  // Both lists can be open at once, making the sidebar scrollable.
  function copyScroll(from, to) {
    to.scrollTop = from.scrollTop * to.clientHeight / from.clientHeight
  }
  viewer.addEventListener('close', () => {
    pane.replaceChildren()
  })
  viewer.addEventListener('click', event => {
    if (event.target === viewer) viewer.close()
  })
}
