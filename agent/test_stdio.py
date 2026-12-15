"""Launch the actual stdio process with a temporary synthetic library."""

import asyncio
import hashlib
import json
import os
from pathlib import Path
import sys
from tempfile import TemporaryDirectory
from mcp import ClientSession, StdioServerParameters
from mcp.client.stdio import stdio_client
from pypdf import PdfWriter
from pypdf.generic import DictionaryObject, NameObject, DecodedStreamObject
import io


def fixture(root):
    pdf = PdfWriter()
    pdf.add_blank_page(300, 300)
    page = pdf.add_blank_page(300, 300)
    font = DictionaryObject(
        {
            NameObject("/Type"): NameObject("/Font"),
            NameObject("/Subtype"): NameObject("/Type1"),
            NameObject("/BaseFont"): NameObject("/Helvetica"),
        }
    )
    page[NameObject("/Resources")] = DictionaryObject(
        {NameObject("/Font"): DictionaryObject({NameObject("/F1"): font})}
    )
    stream = DecodedStreamObject()
    stream.set_data(b"BT /F1 12 Tf 10 250 Td (Detector filter - Sense EQ) Tj ET")
    page[NameObject("/Contents")] = stream
    out = io.BytesIO()
    pdf.write(out)
    raw = out.getvalue()
    digest = hashlib.sha256(raw).hexdigest()
    (root / "documents").mkdir()
    (root / "documents" / digest).write_bytes(raw)
    cards = {}
    for key, version in [("current", "1.0"), ("older", "0.9"), ("missing", "")]:
        cards[key] = {
            "id": key,
            "title": "Synthetic Compressor",
            "installed": "VST3 1.0",
            "facts": {"component:demo": "1.0"},
            "manuals": [
                {
                    "sha256": digest,
                    "file": "example.pdf",
                    "language": "en",
                    "source": "Example Audio",
                    "version": version,
                }
            ]
            if version
            else [],
        }
    (root / "library.json").write_text(json.dumps({"schema": 2, "cards": cards}))


async def exercise(root, curator=False):
    params = StdioServerParameters(
        command=sys.executable,
        args=[str(Path(__file__).with_name("server.py"))],
        env={
            **os.environ,
            "OWLPLUGX_LIBRARY": str(root),
            "OWLPLUGX_CURATOR": str(int(curator)),
            "OWLPLUGX_PACK": "",
        },
    )
    async with stdio_client(params) as (read, write):
        async with ClientSession(read, write) as client:
            await client.initialize()
            names = {t.name for t in (await client.list_tools()).tools}
            assert ("propose_save" in names) == curator

            async def call(name, **kwargs):
                r = await client.call_tool(name, kwargs)
                assert not r.isError, r
                return r.structuredContent

            if curator:
                job = await call(
                    "propose_save", url="https://example.org/audio", tags="voice"
                )
                assert (root / "inbox" / (job["id"] + ".json")).exists()
                return
            assert (await call("installed_components", query="compressor"))[
                "count"
            ] == 3
            found = await call(
                "manual_search", query="detector filter", installed_only=True
            )
            assert [h["version_status"] for h in found["hits"]] == ["match", "mismatch"]
            assert found["issues"] == [{"id": "missing", "status": "missing_manual"}]
            match = found["hits"][0]
            assert match["locator"] == "p. 2"
            fragment = await call(
                "manual_fragment",
                card_id="current",
                manual=match["manual"],
                section=match["section"],
            )
            assert "Sense EQ" in fragment["excerpt"]
            print("PASS", fragment, found["issues"])


if __name__ == "__main__":
    with TemporaryDirectory() as d:
        root = Path(d)
        fixture(root)
        asyncio.run(exercise(root))
        asyncio.run(exercise(root, True))
