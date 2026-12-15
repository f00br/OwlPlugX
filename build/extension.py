"""Build an unpacked extension and byte-reproducible ZIP from an allowlist."""

import json
from pathlib import Path
import sys
import zipfile

src = Path(__file__).resolve().parent.parent / "extension"
out = Path(sys.argv[1]).resolve()
dest = out / "extension"
dest.mkdir(parents=True, exist_ok=False)
assert json.loads((src / "manifest.json").read_bytes())["manifest_version"] == 3
with zipfile.ZipFile(out / "OwlPlugX-extension.zip", "x") as package:
    for name in ["manifest.json", "options.html", "options.js", "worker.js"]:
        data = (src / name).read_bytes().replace(b"\r\n", b"\n")
        (dest / name).write_bytes(data)
        info = zipfile.ZipInfo(name, (2026, 1, 1, 0, 0, 0))
        info.create_system = 3
        package.writestr(info, data)
