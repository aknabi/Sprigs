# Sprigs information website

The website explains Sprigs and publishes manuals, illustrated white papers and links to the [source](https://github.com/aknabi/Sprigs). It has no accounts, analytics, relay storage or build-time dependency on a running relay. The pilot inbox stays at [relay.sprigs.net/ui/](https://relay.sprigs.net/ui/).

## Build and check

Run from the repository root with Node.js 22.19 or later and npm.

```sh
npm --prefix website ci --ignore-scripts
npm --prefix website run build
npm --prefix website test
python3 -m http.server 3000 --bind 127.0.0.1 --directory build/website
```

Open [the local site](http://127.0.0.1:3000/). The generator replaces only `build/website/` on each build. Publish the contents of that folder, including its subdirectories. Keep the rest of the checkout private to the build. Do not copy the repository root, `build/`, relay configuration, deployment packages or the offline demo into a web root.

The tests check local links, heading anchors, GitHub source paths, credits, PDF files and optional features. For layout and navigation checks, install the repository's existing Playwright dependency with `npm ci --ignore-scripts` at the root and run `node website/check-layout.mjs` with Chromium available. Set `CHROMIUM` to an installed executable if needed. The test intercepts all requests locally and writes previews to `build/website-checks/`.

## Publish to sprigs.net

The static Worker `sprigs-website` serves [sprigs.net](https://sprigs.net/) and [www.sprigs.net](https://www.sprigs.net/). Its custom domains are managed in Cloudflare. The relay has its own hostname and deployment. The GitHub checks still run for documentation changes. A push limited to the website and manuals skips the relay deployment.

To connect or restore [Workers Builds](https://developers.cloudflare.com/workers/ci-cd/builds/), select the existing Worker under **Workers & Pages → Settings → Builds**. Authorize the Cloudflare GitHub app for `aknabi/Sprigs` and use these settings.

| Setting | Value |
| --- | --- |
| Production branch | `main` |
| Build other branches | Off |
| Root directory | Repository root |
| Build variables | `NODE_VERSION=24`, `SKIP_DEPENDENCY_INSTALL=1` |
| Build command | `npm --prefix website ci --include=dev --ignore-scripts && npm --prefix website run check` |
| Deploy command | `npm --prefix website run deploy` |
| Build watch paths (include) | `website/*`, `docs/*`, `deploy/DEPLOY.md` |

The docs path includes the manual sources, screenshots, PDFs and white paper collection. The build regenerates the site and checks all pages before deploying. A failed build leaves the current site live. Use the Cloudflare-managed build token and keep credentials out of Git.

Run `npm --prefix website run deploy -- --dry-run` after a successful local build to inspect the upload without publishing. For a release, check the deployed commit in **Builds** and open the homepage, an English manual, the German manual and a PDF. If needed, use **Deployments** to roll back to the last good version, then revert the offending change on `main`.

## Edit content

- Edit `index.html` for the landing page and `getting-started.md` for the first conversation. Edit the existing Markdown files under `docs/` and `deploy/` for the other manuals. The guide list in `build.mjs` assigns each one a stable URL, title and optional PDF. Refresh the corresponding PDF when a source changes.
- The contact and topic switcher uses six captures of the connected web inbox at 968 × 550 CSS pixels and double pixel density. The two safety-code screens use the same test pair at 390 × 735. Refresh `examples/` with fictional profiles on a disposable local relay. Capture the matching safety codes before accepting, then capture each selected topic for both contacts. The interactive list in `index.html` covers the scrolling portion of the inbox sidebar. Keep its names, previews and times consistent with the captures. Android delivery settings come from `docs/screens/independent-services.png`.
- The registration examples use 390 × 648 web captures at double density on an open test relay. Capture a fictional nickname before continuing, then open Settings → My handle. The Android inbox illustration uses two preset six-digit sample PINs from the page. The keypad only tracks matching examples in memory. Keep the codes fictional and never request, store or transmit personal PINs.
- Follow the [paper publishing instructions](../scripts/whitepapers/README.md) to update the collection. This build reuses the generated library and points its wordmark back to the home page.
- Edit `config.json` and rebuild to enable the features below. The defaults omit both. Use public values only. Anything in a built page is visible to visitors.

### Donations

Set `donateUrl` to the full HTTPS address for the project's hosted donation page. The header will show **Donate**. The payment provider handles the transaction. No payment keys, card data or payment scripts belong here. Future server-side integrations such as verified webhooks can use an independent [Pages Function](https://developers.cloudflare.com/pages/functions/) or Worker with its own secrets.

### Overview and tutorial videos

The current player supports YouTube. Under `videos`, use `overview` for the home page or the slug in a manual URL, such as `getting-started`. Each entry takes a descriptive `title` and the eleven-character YouTube `id`. Use a title such as “Watch the Sprigs overview” and upload captions with the video. Keep the written instructions available.

Only a local link appears initially. Selecting it loads a privacy-enhanced YouTube player, which sends the visitor's request and the site origin to YouTube. Without JavaScript the link opens the video on YouTube. The website does not load external thumbnails or player scripts on page load.

## Attribution

The software uses [Apache 2.0](../LICENSE). Text and artwork are credited to Sprigs contributors under [CC BY 4.0](../LICENSES/CC-BY-4.0.txt). The guides are formatted for the web. The valley illustration was generated for this website and encoded as WebP. The GitHub mark identifies the source host. The site uses the project's local fonts and an unmodified italic face from `@fontsource-variable/newsreader@5.3.1` (`files/newsreader-latin-wght-italic.woff2`). The collection includes both SIL Open Font Licenses and the project's notices. [Marked](https://github.com/markedjs/marked) is an MIT-licensed build dependency.
