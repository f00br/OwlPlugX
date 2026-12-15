# OwlPlugX stdio

Create an isolated Python 3.13 environment, run `python -m pip install -r agent/requirements.txt` and `python agent/test_stdio.py`. Use the absolute interpreter and script paths in the client configuration. Restart the client in a new session.

```toml
[mcp_servers.owlplugx]
command = "/absolute/path/to/venv/bin/python"
args = ["-X", "utf8", "/absolute/path/to/agent/server.py"]
```

The default is read-only for the catalogue. The server reads the last committed snapshot in ~/.owlplugx/library, also when the desktop is closed. It writes a derived local text cache under index. It never opens H2. Set OWLPLUGX_LIBRARY for a test copy. Keep the private config outside the clone.

* search, installed_components, get_card and notes expose bounded snapshots. Installed status refers to an indexed component. Run a fresh scan in Plugins to recheck.
* manual_search and manual_fragment only read files previously attached from My Library. The reference includes SHA-256, version status and PDF page or section. A missing hit does not establish absence of a feature. OCR is not provided. Use trusted documents. The cache contains readable document text.
* OWLPLUGX_PACK may point to a private JSON array with id, title, note, project and origin. These are historical notes, never an installed inventory. Omit the variable to disconnect.
* A separate client with OWLPLUGX_CURATOR=1 also exposes propose_save. This writes a pending item in inbox. Use the desktop data tab to review and import it, and the import journal for rollback. The tool cannot install software or change existing records directly.

Synthetic end-to-end test uses a fictitious compressor and a two-page PDF. It tests a matching version, a mismatch, a missing document, the read-only tool list and the curator queue. No live session is required.
