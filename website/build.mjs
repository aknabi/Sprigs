import { copyFileSync, mkdirSync, readFileSync, readdirSync, rmSync, writeFileSync } from 'node:fs'
import { dirname, join, relative, resolve } from 'node:path'
import { Marked } from 'marked'

const root = resolve(import.meta.dirname, '..')
const output = join(root, 'build/website')
const repo = 'https://github.com/aknabi/Sprigs/blob/main/'
const read = file => readFileSync(join(root, file), 'utf8')
const layout = read('website/layout.html')
const { donateUrl, videos } = JSON.parse(read('website/config.json'))
const escape = text => text.replaceAll('&', '&amp;').replaceAll('"', '&quot;').replaceAll('<', '&lt;').replaceAll('>', '&gt;')

const guides = [
  { slug: 'getting-started', source: 'website/getting-started.md', title: 'Your first conversation', summary: 'Join a relay, invite a friend and start a topic.' },
  { slug: 'using-sprigs', source: 'docs/CONNECTED.md', title: 'Using Sprigs', summary: 'Manage chats, share files and connect across relays.' },
  { slug: 'notifications', source: 'docs/WEB-PUSH.md', title: 'Home Screen and notifications', summary: 'Install the web app and turn on alerts.', pdf: 'WebPush' },
  { slug: 'android', source: 'docs/USER-GUIDE.md', title: 'Android and offline demos', summary: 'Try the Android test build or explore the sample inbox.' },
  { slug: 'groups', source: 'docs/FOUNDATION.md', title: 'Testing encrypted groups', summary: 'Chat while the owner is offline and learn about recovery limits.', pdf: 'Foundation' },
  { slug: 'approval', source: 'docs/APPROVAL.md', title: 'Device approval', summary: 'Request access or approve a new device.', pdf: 'Approval' },
  { slug: 'hosting', source: 'deploy/DEPLOY.md', title: 'Host your own relay', summary: 'Set up Docker, invite people and back up your relay.', pdf: 'Deployment' },
  { slug: 'administration', source: 'docs/ADMINISTRATION.md', title: 'Relay administration', summary: 'Manage your relay from an iPhone with passkeys.', pdf: 'Administration' },
  { slug: 'deutsch', source: 'docs/BENUTZERHANDBUCH.md', title: 'Sprigs ausprobieren', summary: 'Anleitung für Browser, Mobilgeräte und eigene Relays.', lang: 'de' }
]

if (donateUrl && new URL(donateUrl).protocol !== 'https:') throw Error('Use an HTTPS donation link')
for (const [slug, video] of Object.entries(videos)) {
  if (slug !== 'overview' && !guides.some(guide => guide.slug === slug)) throw Error('Unknown video page: ' + slug)
  if (!video.title?.trim() || !/^[\w-]{11}$/.test(video.id)) throw Error('Expected title and YouTube ID for ' + slug)
}

function player(slug) {
  const video = videos[slug]
  if (!video) return ''
  return `<div class="wrap video"><a class="button" data-video="${video.id}" rel="noreferrer"
    href="https://www.youtube.com/watch?v=${video.id}">${escape(video.title)} (YouTube)</a></div>`
}

function write(file, html) {
  mkdirSync(dirname(join(output, file)), { recursive: true })
  writeFileSync(join(output, file), html)
}

function copy(source, target) {
  mkdirSync(dirname(join(output, target)), { recursive: true })
  copyFileSync(join(root, source), join(output, target))
}

function page(file, title, description, content, lang = 'en') {
  const home = file === 'index.html'
  const prefix = home ? './' : '../../'
  const values = {
    lang, root: prefix, home: home ? '' : prefix,
    title: escape(title), description: escape(description), content,
    overview: home ? 'aria-current="page"' : '',
    manuals: home ? '' : 'aria-current="location"',
    donate: donateUrl ? `<a class="donate" rel="noreferrer" href="${escape(donateUrl)}">Donate</a>` : ''
  }
  write(file, layout.replace(/{{(\w+)}}/g, (_, key) => values[key]).replace(/^[ \t]+$/gm, ''))
}

// Render only the selected public guides. Keep links between them local.
// Point other project references at GitHub instead of publishing the checkout.
function reference(source, href) {
  if (href.startsWith('#') || /^https?:\/\//.test(href)) return href
  const [path, fragment] = href.split('#')
  const target = relative(root, resolve(root, dirname(source), path)).replaceAll('\\', '/')
  const hash = fragment ? '#' + fragment : ''
  const guide = guides.find(item => item.source === target)
  if (guide) return '../' + guide.slug + '/' + hash
  if (/^docs\/screens\/[\w-]+\.png$/.test(target)) {
    const file = target.slice('docs/'.length)
    copy(target, file)
    return '../../' + file
  }
  if (target.startsWith('docs/papers/')) return '../../white-papers/' + target.slice(5) + hash
  return repo + target + hash
}

function manual(guide) {
  const { source, slug, title, summary, pdf, lang } = guide
  const german = lang === 'de'
  const contents = []
  const markdown = new Marked({
    walkTokens(token) {
      if (token.type === 'link' || token.type === 'image') token.href = reference(source, token.href)
    },
    renderer: {
      heading({ text, tokens, depth }) {
        if (depth === 1) return ''
        const id = (depth > 2 ? 'section-' : '') + text.toLowerCase().replace(/[^\p{L}\p{N}]+/gu, '-').replace(/-$/, '')
        if (depth === 2) contents.push(`<a href="#${id}">${escape(text)}</a>`)
        return `<h${depth} id="${id}">${this.parser.parseInline(tokens)}</h${depth}>`
      },
      image({ href, text }) {
        return `<a href="${escape(href)}"><img loading="lazy" src="${escape(href)}" alt="${escape(text)}"></a>`
      },
      html({ text }) { return escape(text) }
    }
  })
  const body = markdown.parse(read(source).replace(/\{width=[\d.]+in\}/g, ''))
  const toc = german ? 'Inhalt' : 'In this guide'
  if (pdf) copy('docs/' + pdf + '.pdf', 'manuals/' + slug + '/' + pdf + '.pdf')
  page('manuals/' + slug + '/index.html', title + ' · Sprigs', summary, `
    <div class="wrap reader">
      <aside>
        <a class="text-link" href="../../#manuals">${german ? 'Alle Handbücher' : 'All manuals'}</a>
        <button class="contents" hidden aria-expanded="false" aria-controls="sections">${toc}</button>
        <nav id="sections" aria-label="${toc}">${contents.join('')}</nav>
      </aside>
      <article>
        <p class="label">${german ? 'Benutzerhandbuch · Alpha' : 'User manual · Alpha'}</p>
        <h1>${escape(title)}</h1>
        <div class="tools">
          ${pdf ? `<a href="${pdf}.pdf" download>Download PDF</a>` : ''}
          ${source.startsWith('website/') ? '' : `<a href="${repo + source}">${german ? 'Quelle auf GitHub' : 'Source on GitHub'}</a>`}
        </div>
        ${player(slug)}
        ${body}
        <a class="text-link" href="../../#manuals">${german ? 'Alle Handbücher' : 'All manuals'}</a>
      </article>
    </div>`, lang)
}

// Reuse the standalone collection, keeping its diagrams, calculators, PDFs and
// licenses together. Only the wordmark changes destination in this edition.
function papers(folder = 'docs/papers') {
  for (const entry of readdirSync(join(root, folder), { withFileTypes: true })) {
    const path = folder + '/' + entry.name
    if (entry.isDirectory()) papers(path)
    else if (entry.isFile() && /\.(css|js|pdf|svg|txt|woff2|html)$/.test(path)) {
      const file = 'white-papers/' + path.slice(5)
      if (path.endsWith('.html')) paperPage(path, file, '../../')
      else copy(path, file)
    }
  }
}

function paperPage(source, file, home) {
  write(file, read(source).replace(/class="word" href="[^"]+"/, `class="word" href="${home}"`))
}

rmSync(output, { recursive: true, force: true })
for (const name of ['main', 'book-swap', 'weekend-hike', 'leo-main', 'rehearsal', 'set-list', 'maya', 'nora', 'signup', 'handle']) {
  copy('website/examples/' + name + '.png', 'examples/' + name + '.png')
}
copy('docs/screens/independent-services.png', 'screens/independent-services.png')
for (const file of ['style.css', 'site.js', 'valley.webp', 'newsreader-italic.woff2', 'privacy.svg', 'relay.svg', 'topics.svg', 'key.svg', 'hidden.svg']) {
  copy('website/' + file, file)
}
paperPage('docs/index.html', 'white-papers/index.html', '../')
papers()
for (const guide of guides) manual(guide)
const rows = guides.filter(guide => !guide.lang).map(({ slug, title, summary }) => `
  <a class="guide" href="manuals/${slug}/">
    <strong>${escape(title)}</strong>
    <span>${escape(summary)}</span>
  </a>`).join('')
page('index.html', 'Sprigs · Private messaging, organized by topic', 'Open-source, end-to-end encrypted messaging with separate topics for every person and group. Read the manuals, try Sprigs or run your own relay.',
  read('website/index.html').replace('<!-- manuals -->', rows).replace('<!-- overview video -->', player('overview')))
console.log('Built build/website with', guides.length, 'manuals')
