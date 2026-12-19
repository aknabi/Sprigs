"""Generate native display labels from the single common Kotlin name."""
from pathlib import Path
import re, json
root = Path(__file__).resolve().parents[1]
src = (root / "shared/src/commonMain/kotlin/messaging/Prototype.kt").read_text()
name = re.search(r'const val PRODUCT_NAME = "([^"]+)"',src).group(1)
if not re.fullmatch(r"[\w -]+",name):
    raise SystemExit("Use letters, numbers, spaces or hyphens in the display name")
(root / "androidApp/src/main/res/values/brand.xml").write_text(
    f'<resources><string name="product_name" translatable="false">{name}</string></resources>\n')
(root / "iosApp/Branding.xcconfig").write_text(f"PRODUCT_LABEL = {name}\n")
for page in ('index.html', 'admin.html'):
    path = root / 'relay/ui' / page
    html = re.sub(r'(<(?:div|b) class="brand">(?:<img [^>]+>)?)[^<]+', lambda m:m.group(1)+name, path.read_text())
    if page == 'admin.html':
        html = re.sub(r'(<meta name="apple-mobile-web-app-title" content=")[^"]+', lambda m:m.group(1)+name+' Admin', html)
    if page == 'index.html':
        html = re.sub(r'<title>[^<]+</title>', f'<title>{name}</title>', html)
    path.write_text(html)
passkeys = root / 'relay/console_passkey.go'
passkeys.write_text(re.sub(r'(RPDisplayName: ")[^"]+', lambda m:m.group(1)+name+' administration', passkeys.read_text()))
(root / 'relay/ui/mark.svg').write_bytes((root / 'web/mark.svg').read_bytes())

ui=root/'relay/ui'
manifest=ui/'manifest.webmanifest'
fields=json.loads(manifest.read_text())
fields['name']=fields['short_name']=name
manifest.write_text(json.dumps(fields,separators=(',',':'))+'\n')
(ui/'brand.js').write_text('export const product='+json.dumps(name)+'\n')
manifest=ui/'admin.webmanifest'
fields=json.loads(manifest.read_text())
fields['name']=fields['short_name']=name+' Admin'
manifest.write_text(json.dumps(fields,separators=(',',':'))+'\n')
