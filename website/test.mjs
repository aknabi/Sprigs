import test from 'node:test'
import assert from 'node:assert/strict'
import { existsSync, readFileSync, readdirSync } from 'node:fs'
import { join } from 'node:path'

const output = join(import.meta.dirname, '../build/website')
const read = file => readFileSync(join(output, file), 'utf8')
const files = readdirSync(output, { recursive: true }).map(name => name.replaceAll('\\', '/'))
const pages = files.filter(path => path.endsWith('.html'))
const origin = 'https://sprigs.test/'

test('all manuals, local assets, fragments and GitHub source paths resolve', () => {
  const failures = []
  assert.ok(pages.includes('index.html'))
  for (const page of pages) {
    const html = read(page)
    assert.doesNotMatch(html, /{{\w+}}|\{width=[\d.]+in\}/)
    const ids = [...html.matchAll(/\bid="([^"]+)"/g)].map(match => match[1])
    assert.equal(new Set(ids).size, ids.length, 'Duplicate ID in ' + page)
    for (const [, href] of html.matchAll(/(?:href|src)="([^"]*)"/g)) {
      const url = new URL(href, origin + page)
      const github = url.href.match(/^https:\/\/github.com\/aknabi\/Sprigs\/(?:blob|tree)\/main\/([^#]+)/)
      if (github && !existsSync(join(import.meta.dirname, '..', github[1]))) failures.push([page, href])
      if (url.origin + '/' !== origin) continue
      const file = url.pathname.slice(1) + (url.pathname.endsWith('/') ? 'index.html' : '')
      if (!files.includes(file) || (url.hash && !read(file).includes('id="' + decodeURIComponent(url.hash.slice(1)) + '"'))) {
        failures.push([page, href])
      }
    }
  }
  assert.deepEqual(failures, [])
  for (const page of pages.filter(page => page.startsWith('manuals/'))) {
    assert.ok(read('index.html').includes('href="' + page.slice(0, -10) + '"'), 'Missing guide ' + page)
  }
  for (const [, file] of read('style.css').matchAll(/url\(([^)]+)\)/g)) assert.ok(files.includes(file), file)
})

test('the English homepage leads with the English manual and offers German separately', () => {
  const block = read('index.html').split('id="manuals"')[1].split('class="guides"')[0]
  const links = [...block.matchAll(/hreflang="(.*?)" href="(.*?)">([^<]+)<\/a>/g)]
  assert.deepEqual(links.map(match => match.slice(1)), [
    ['en', 'manuals/using-sprigs/', 'English user manual'],
    ['de', 'manuals/deutsch/', 'German user manual']
  ])
  for (const [, lang, path] of links) assert.ok(read(path + 'index.html').includes('<html lang="' + lang + '"'))
})

test('download links contain PDFs and the site includes offline credits', () => {
  for (const file of files.filter(path => path.endsWith('.pdf'))) {
    const bytes = readFileSync(join(output, file))
    assert.equal(bytes.subarray(0, 5).toString(), '%PDF-', file)
    assert.ok(bytes.subarray(-128).includes('%%EOF'), file)
  }
  assert.match(read('white-papers/papers/assets/credits.txt'), /Sprigs contributors/)
})

test('only configured donations and click-to-play videos appear', () => {
  const config = JSON.parse(readFileSync(join(import.meta.dirname, 'config.json'), 'utf8'))
  for (const page of pages) {
    const html = read(page)
    assert.doesNotMatch(html, /<(?:iframe|script|img|link)\b[^>]*(?:src|href)="https?:/i)
    if (page.startsWith('white-papers/')) continue
    const slug = page.split('/')[1] || 'overview'
    const id = config.videos[slug]?.id
    assert.equal(html.match(/data-video="([^"]+)"/)?.[1], id)
    assert.equal(html.includes('class="donate"'), !!config.donateUrl)
  }
})
