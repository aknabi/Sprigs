"""Generate native display labels from the single common Kotlin name."""
from pathlib import Path
import re
root = Path(__file__).resolve().parents[1]
src = (root / "shared/src/commonMain/kotlin/messaging/Prototype.kt").read_text()
name = re.search(r'const val PRODUCT_NAME = "([^"]+)"',src).group(1)
if not re.fullmatch(r"[\w -]+",name):
    raise SystemExit("Use letters, numbers, spaces or hyphens in the display name")
(root / "androidApp/src/main/res/values/brand.xml").write_text(
    f'<resources><string name="product_name" translatable="false">{name}</string></resources>\n')
(root / "iosApp/Branding.xcconfig").write_text(f"PRODUCT_LABEL = {name}\n")
