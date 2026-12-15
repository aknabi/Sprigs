# Publishing the Sprigs white papers

The public site consists of `docs/index.html` and the complete `docs/papers/` directory. Serve them under the same prefix. No build process, analytics, external assets or backend are needed at runtime. Keep the font licenses, contributor notice and source references with the site. The two calculators run locally in the browser.

## Editorial workflow

Edit the numbered UTF-8 text files here. A blank line separates each of four blocks. The first block has one line each for title, implementation status, summary, introduction, diagram caption and takeaway. The second contains a heading, two paragraphs, a table with vertical bars between columns and a closing paragraph. The third has a heading, introduction, three labeled steps with vertical bars, and limitations. The last contains one link and label per line. Local sources are copied as plain text under `refs/`. Include only public repository material. Change the corresponding drawing in `art.py`. Shared CSS and browser behavior live under `docs/papers/assets/`.

Run from the root with Python 3, Node, Chromium and the installed development dependencies.

```sh
python3 scripts/whitepapers/build.py
python3 scripts/licenses.py
node scripts/print-papers.cjs
```

Set CHROMIUM to the local browser executable if needed. The print script uses an isolated browser and intercepts the requests to load the local publication. It checks widths, calculator examples and print height, then writes three-page PDFs under `docs/papers/pdf/`. Inspect the screenshots under `build/papers/` and review the PDFs before committing. Update the counts, dates and version text in the templates if the collection changes. Commit source, generated pages, references and PDFs together.

The final section includes all remaining entries after the first three groups. Keep each article to three printed pages.

The original prose and illustrations are © 2026 Sprigs contributors under CC BY 4.0. Scripts are Apache-2.0. See [licensing](../../LICENSING.md) for attribution and other rights.
