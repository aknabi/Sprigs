// Optional repository check. Uses the root Playwright install like scripts/print-papers.cjs.
// Intercept requests in memory, including navigations. No listening socket or live relay.
import { chromium } from 'playwright'
import assert from 'node:assert/strict'
import { mkdirSync, readdirSync } from 'node:fs'
import { join } from 'node:path'

const build = join(import.meta.dirname, '../build/website')
const shots = join(import.meta.dirname, '../build/website-checks')
const origin = 'https://sprigs.test'
const browser = await chromium.launch({ executablePath: process.env.CHROMIUM })
try {
  mkdirSync(shots, { recursive: true })
  const errors = []
  const page = await browser.newPage({ hasTouch: true })
  page.setDefaultTimeout(5000)
  page.on('pageerror', err => errors.push(err.message))
  await page.route('**/*', route => {
    const url = new URL(route.request().url())
    if (url.origin !== origin) {
      errors.push(url.href)
      return route.abort()
    }
    const path = join(build, url.pathname, url.pathname.endsWith('/') ? 'index.html' : '')
    return route.fulfill({ path })
  })
  for (const name of ['', ...readdirSync(join(build, 'manuals'))]) {
    const path = name ? '/manuals/' + name + '/' : '/'
    await page.goto(origin + path)
    for (const width of [320, 390, 720, 768, 900, 1024, 1280, 1440, 1920]) {
      await page.setViewportSize({ width, height: 900 })
      await page.evaluate(() => document.fonts.ready)
      assert.ok(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth), path + ' overflows at ' + width)
      if (['', 'getting-started'].includes(name) && [320, 390, 768, 1024, 1440, 1920].includes(width)) {
        await page.screenshot({ path: join(shots, (name || 'overview') + '-' + width + '.png') })
      }
    }
  }
  await page.setViewportSize({ width: 1280, height: 900 })
  await page.goto(origin)
  await page.screenshot({ path: join(shots, 'desktop.png'), fullPage: true })
  for (const width of [1440, 1024, 390, 320]) {
    await page.setViewportSize({ width, height: 900 })
    const example = page.locator('#topics')
    const viewer = page.getByRole('dialog')
    await example.scrollIntoViewIfNeeded()
    await page.locator('.devices img').evaluateAll(images => Promise.all(images.map(image => {
      image.loading = 'eager'
      return image.decode()
    })))
    await page.locator('.features').screenshot({ path: join(shots, 'features-' + width + '.png') })
    if (width === 1440) {
      const { y, height } = await example.boundingBox()
      const top = y + await page.evaluate(() => scrollY)
      await page.screenshot({ path: join(shots, 'topics.png'), fullPage: true,
        clip: { x: 0, y: top - 48, width, height: height + 96 } })
    }
    for (const [name, slug, message] of [
      ['Main', 'main', 'first day'],
      ['Book swap', 'book-swap', 'Monday'],
      ['Weekend hike', 'weekend-hike', 'footbridge']
    ]) {
      await example.getByRole('button', { name, exact: true }).click()
      assert.equal(await example.locator('.topic-switch [data-topic][aria-pressed=true]').innerText(), name)
      assert.ok((await example.locator('[aria-live]').innerText()).includes(message))
      await example.getByRole('button', { name: 'Enlarge' }).click()
      const enlarged = viewer.locator('img')
      assert.equal(await enlarged.getAttribute('src'), 'https://sprigs.test/examples/' + slug + '.png')
      await enlarged.evaluate(image => image.decode())
      if (width === 390 && slug === 'weekend-hike') {
        await page.screenshot({ path: join(shots, 'enlarged.png') })
      }
      await page.keyboard.press('Escape')
      await viewer.waitFor({ state: 'hidden' })
    }
    // Click the labels at their positions in the original capture, independently
    // of the CSS buttons. A misaligned overlay should fail this check.
    async function pressScreen(screen, x, y) {
      const box = await screen.locator('.chat-screen img').boundingBox()
      const point = [box.x + x * box.width / 968, box.y + y * box.height / 550]
      if (width <= 390) await page.touchscreen.tap(...point)
      else await page.mouse.click(...point)
    }
    for (const screen of [example, viewer]) {
      if (screen === viewer) await pressScreen(example, 600, 220)
      for (const [name, slug, y] of [
        ['Main', 'main', 359], ['Book swap', 'book-swap', 403], ['Weekend hike', 'weekend-hike', 447]
      ]) {
        await pressScreen(screen, 90, y)
        assert.equal(await viewer.isVisible(), screen === viewer)
        assert.equal(await example.locator('.topic-switch [data-topic][aria-pressed=true]').innerText(), name)
        assert.equal(await screen.locator('.demo-contacts [data-topic][aria-pressed=true]').getAttribute('data-topic'), slug)
        assert.ok((await screen.locator('.chat-screen img').getAttribute('src')).endsWith('/' + slug + '.png'))
        if (screen === viewer) assert.equal(await viewer.locator('strong').innerText(), 'Maya and Nora · ' + name)
      }
      const list = screen.locator('.demo-contacts')
      const leo = list.locator('[data-person="Leo"]')
      const nora = list.locator('[data-person="Nora"]')
      async function checkChat(person, slug) {
        assert.equal(await list.locator('[data-contact][aria-pressed=true]').getAttribute('data-contact'), person)
        assert.equal(await example.locator('.topic-switch [data-topic][aria-pressed=true]').getAttribute('data-topic'), slug)
        assert.ok((await screen.locator('.chat-screen img').getAttribute('src')).endsWith('/' + slug + '.png'))
        await screen.locator('.chat-screen img').evaluate(image => image.decode())
      }
      // Collapse the selected contact, then switch without expanding either.
      await pressScreen(screen, 298, 298)
      assert.equal(await nora.locator('.topic-rows').isVisible(), false)
      await checkChat('Nora', 'weekend-hike')
      await pressScreen(screen, 105, 222)
      await checkChat('Leo', 'leo-main')
      assert.equal(await leo.locator('[aria-expanded]').getAttribute('aria-expanded'), 'false')
      await pressScreen(screen, 298, 222)
      await pressScreen(screen, 100, 327)
      await checkChat('Leo', 'rehearsal')
      assert.match(await example.locator('[aria-live]').innerText(), /keyboard/)
      await pressScreen(screen, 100, 371)
      await checkChat('Leo', 'set-list')
      if (screen === viewer) assert.equal(await viewer.locator('strong').innerText(), 'Maya and Leo · Set list')
      if (width === 1440 && screen === example) await example.screenshot({ path: join(shots, 'leo.png') })
      // Nora's row moves below Leo's topics. Opening it must leave his chat alone.
      await pressScreen(screen, 298, 430)
      assert.equal(await list.locator('[aria-expanded=true]').count(), 2)
      await checkChat('Leo', 'set-list')
      await nora.getByRole('button', { name: 'Open Weekend hike topic' }).click()
      await checkChat('Nora', 'weekend-hike')
      await leo.getByRole('button', { name: 'Topics for Leo Garcia' }).press('Space')
      assert.equal(await leo.locator('.topic-rows').isVisible(), false)
      assert.equal(await nora.locator('.topic-rows').isVisible(), true)
      await pressScreen(screen, 47, 298)
      await checkChat('Nora', 'main')
      await pressScreen(screen, 90, 447)
      await checkChat('Nora', 'weekend-hike')
    }
    await viewer.getByRole('button', { name: 'Open Book swap topic' }).press('Enter')
    await viewer.getByText('Close').click()
    assert.ok((await example.locator('.chat-screen img').getAttribute('src')).endsWith('/book-swap.png'))
    await example.getByRole('button', { name: 'Open Weekend hike topic' }).press('Space')
    assert.ok((await example.locator('[aria-live]').innerText()).includes('footbridge'))
    const shortcuts = example.locator('.topic-switch')
    await shortcuts.getByText('Leo Garcia').click()
    await shortcuts.getByText('Rehearsal').click()
    assert.match(await example.locator('[aria-live]').innerText(), /Studio B/)
    await example.getByRole('button', { name: 'Enlarge' }).click()
    assert.equal(await viewer.locator('[aria-expanded=true]').count(), 2)
    assert.equal(await viewer.locator('strong').innerText(), 'Maya and Leo · Rehearsal')
    await viewer.getByRole('button', { name: 'Topics for Leo Garcia' }).click()
    await viewer.getByText('Close').click()
    assert.equal(await example.getByRole('button', { name: 'Topics for Leo Garcia' }).getAttribute('aria-expanded'), 'false')
    await shortcuts.getByText('Nora Patel').click()
    await shortcuts.getByText('Weekend hike').click()
    // Both registration screenshots should open the viewer. Select each
    // example first, just as a visitor would.
    const registration = page.locator('#registration')
    const privacy = page.locator('#hidden-chats')
    for (const [label, panel] of [['Optional @handle', 'handle'], ['Display name', 'nickname']]) {
      const choice = registration.getByRole('button', { name: label, exact: true })
      if (width <= 390) await choice.tap()
      else await choice.press('Enter')
      assert.equal(await registration.locator('.sample-switch [aria-pressed=true]').innerText(), label)
      const shown = registration.locator('figure:visible')
      assert.equal(await shown.getAttribute('id'), panel)
      await shown.getByRole('link').click()
      const enlarged = viewer.locator('img')
      await enlarged.evaluate(image => image.decode())
      assert.equal(await enlarged.getAttribute('src'), await shown.locator('img').getAttribute('src'))
      await viewer.getByText('Close').click()
    }

    const phone = privacy.locator('.android')
    const visibleNames = () => phone.locator('.person:visible b').allTextContents()
    const press = async name => {
      const button = privacy.getByRole('button', { name, exact: typeof name === 'string' })
      if (width <= 390) await button.tap()
      else await button.click()
    }
    const screenshot = async state => {
      assert.ok(await phone.evaluate(el => el.scrollWidth <= el.clientWidth && el.scrollHeight <= el.clientHeight + 1))
      if (width === 1440 || width === 320) {
        await privacy.screenshot({ path: join(shots, state + '-' + width + '.png') })
      }
    }
    const openPin = async () => {
      await press(/Maya’s settings/)
      await press('Hidden chats')
      assert.equal(await phone.getByText('Unlock').isDisabled(), true)
    }
    assert.equal(await privacy.locator('input').count(), 0)
    await screenshot('ordinary')
    await press(/Nora Patel/)
    await press('Hide conversation')
    assert.deepEqual(await visibleNames(), ['Leo Garcia', 'Book club'])
    await openPin()
    await screenshot('keypad')
    for (const digit of '000000') await press(digit)
    await press('Unlock')
    assert.match(await phone.getByRole('status').innerText(), /Incorrect PIN/)
    await press('2')
    await press('Delete last digit')
    for (const digit of '135790') await press(digit)
    await press('Unlock')
    await screenshot('decoy')
    assert.deepEqual(await visibleNames(), [])
    assert.equal(await phone.getByText('No hidden chats').isVisible(), true)
    await press('Try another PIN')
    await press('1')
    await press('Clear')
    for (const digit of '246810') await press(digit)
    await press('Unlock')
    await screenshot('primary')
    assert.deepEqual(await visibleNames(), ['Nora Patel'])
    await press('Back')
    await openPin()
    await page.keyboard.type('246811')
    await page.keyboard.press('Backspace')
    await page.keyboard.press('0')
    await page.keyboard.press('Enter')
    assert.deepEqual(await visibleNames(), ['Nora Patel'])
    await press(/Nora Patel/)
    await press('Show in inbox')
    assert.deepEqual(await visibleNames(), ['Nora Patel', 'Leo Garcia', 'Book club'])
    await press(/Leo Garcia/)
    await press('Hide conversation')
    await openPin()
    await page.keyboard.type('246810')
    await page.keyboard.press('Enter')
    assert.deepEqual(await visibleNames(), ['Leo Garcia'])
    await press(/Leo Garcia/)
    // Simulate a backgrounded tab while a hidden contact's details are open.
    await page.evaluate(() => {
      Object.defineProperty(document, 'hidden', { value: true, configurable: true })
      document.dispatchEvent(new Event('visibilitychange'))
      delete document.hidden
    })
    assert.deepEqual(await visibleNames(), ['Nora Patel', 'Book club'])
    await press('Reset demo')
    assert.deepEqual(await visibleNames(), ['Nora Patel', 'Leo Garcia', 'Book club'])
    for (const link of await page.locator('.devices a:not(.samples a)').all()) {
      await link.click()
      await viewer.locator('img').evaluate(image => image.decode())
      await viewer.getByText('Close').click()
    }
  }
  await page.setViewportSize({ width: 390, height: 844 })
  await page.goto(origin)
  await page.screenshot({ path: join(shots, 'mobile.png'), fullPage: true })
  await page.getByRole('button', { name: 'Menu' }).click()
  await page.locator('header nav').getByText('User manuals').click()
  await page.locator('#manuals .guide').first().click()
  await page.getByRole('heading', { name: 'Your first conversation' }).waitFor()
  await page.getByRole('button', { name: 'In this guide' }).click()
  await page.locator('#sections').getByText('Join the same relay').click()
  assert.ok(page.url().endsWith('#join-the-same-relay'))
  await page.getByText('add Sprigs to your Home Screen', { exact: true }).click()
  assert.match(page.url(), /notifications\/#2-set-up-the-chat-app-on-your-phone$/)
  const download = page.waitForEvent('download')
  await page.getByText('Download PDF').click()
  assert.equal((await download).suggestedFilename(), 'WebPush.pdf')
  await page.locator('header .brand').click()
  await page.getByRole('link', { name: 'alpha', exact: true }).click()
  await page.locator('#alpha p').waitFor({ state: 'visible' })
  await page.locator('#alpha summary').click()
  await page.locator('#alpha p').waitFor({ state: 'hidden' })
  await page.locator('.notice a').click()
  await page.locator('#alpha p').waitFor({ state: 'visible' })
  for (const id of ['anonymity', 'app-lock', 'web-privacy']) {
    await page.locator('#privacy a[href="#' + id + '"]').click()
    await page.locator('#' + id + '[open]').waitFor()
  }
  await page.locator('.faq a[href="white-papers/"]').click()
  await page.locator('.start').click()
  await page.locator('article h1').waitFor()
  await page.locator('.word').click()
  await page.locator('.hero h1').waitFor()
  const video = page.locator('[data-video]')
  if (await video.count()) {
    const id = await video.getAttribute('data-video')
    assert.equal(await page.locator('iframe').count(), 0)
    const player = 'https://www.youtube-nocookie.com/embed/' + id + '?autoplay=1'
    await page.route(player, route => route.fulfill({ contentType: 'text/html', body: 'Test player' }))
    await Promise.all([page.waitForRequest(player), video.click()])
  }
  assert.deepEqual(errors, [])
  console.log('Home and manuals fit 320–1920px. Contacts, expandable topics, registration, hidden chats, enlarged screenshots, menu, quick start, deep link, PDF, FAQ and white paper checks passed.')
} finally {
  await browser.close()
}
