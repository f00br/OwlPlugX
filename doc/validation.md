# OwlPlugX preview qualification

Windows x64, 2026-12-15. The desktop fork tracks OwlPlug 2.1.1 (master 9e24ea1ff8d14db6892c1e31d68d19bbaa952086). The upstream copyright and GPLv3 license apply. No release publishing is needed.

## Rebuild on Windows

Use a fresh directory with JDK 27 x64, Maven 3.9.11, Git, PowerShell 7, Python 3.13 and 7-Zip. Set JAVA_HOME and add its bin folder and Maven to PATH. Download the unmodified [OwlPlug 2.1.1 Windows x64 MSI](https://github.com/DropSnorz/OwlPlug/releases/tag/2.1.1) alongside the clone. Do not run it.

```powershell
git clone --branch personal/library https://github.com/f00br/OwlPlugX.git
Set-Location OwlPlugX
$env:JAVA_TOOL_OPTIONS="-Dowlplugx.profile=validation"
$target=Join-Path (Split-Path $PWD -Parent) "OwlPlugX-test"
./build/portable.ps1 -Msi ../OwlPlug-2.1.1-win-x64.msi -Destination $target
python build/extension.py $target
mvn.cmd -B -ntp test "-Dowlplugx.fx=true"
node --test extension/test/*.test.mjs
mvn.cmd -B -ntp -pl owlplug-client checkstyle:check "-Dcheckstyle.config.location=$PWD/checkstyle.xml"
python -m venv ../agent-env
../agent-env/Scripts/python.exe -m pip install -r agent/requirements.txt
../agent-env/Scripts/python.exe agent/test_stdio.py
```

For validation set user.home to a separate temporary folder in JAVA_TOOL_OPTIONS before launching, alongside a distinct owlplugx.profile. Use a new shell without overrides for normal use. The portable layout includes its runtime and does not require MSI installation. The script verifies the MSI and both native resources before packaging. The DLL is JUCE host 1.7.0 and the external scanner is 0.5.0. No native compilation or changes to upstream JUCE, vst2sdk or vst3sdk submodules were required. The desktop uses JavaFX 27, AtlantaFX 3.0.0, Spring Boot 4.1.1, Hibernate 7.4.5.Final and H2 2.4.240.

## Journal 0.2 verification

The JavaFX-enabled reactor ran 184 tests. 178 passed, six inherited file-system tests were skipped and none failed. Checkstyle passed. Seven extension tests passed with Node. The packaged Java runtime decoded a WebP fixture and wrote a JPEG thumbnail through the Spring Boot class loader.

The new JavaFX checks exercise grid and list, category filtering, empty Watchlist, returning from Feed, adding and removing a watch, manual recategorization and reopening. Tests include 500-entry import and a separate 800-pixel-wide layout. Synthetic network tests cover lazy article images, HTML metadata, label preservation, failure and retry after restart, 429/503 delays, independent hosts, explicit cover precedence and recovery. An image URL and local-file override both use the thumbnail decoder.

In Windows, verified navigation and the Change cover dialog in the packaged app. The extension was installed in Vivaldi, paired through its masked options field and confirmed a fresh connection after switching desktop builds. This verifies pairing. The physical hotkey, optional tabs access and live social collection were not exercised in this round. The source returned intermittent HTTP 503 during artwork checks. A per-card waveform is a fallback, never evidence of a successful image download.

## Earlier preview results and limits

* Baseline Maven build passed. The inherited Checkstyle 2.17 plugin rejected LineLength in the root configuration. Explicit 3.6.0 check passed. The generated H2 temporary table used a reserved column name during first startup. Renaming the Java property while preserving the SQL column eliminated the error in a fresh profile.
* Maven reactor with JavaFX tests enabled reported 160 passed and six skipped. The upstream native test is only a placeholder. Separate smoke tests used the scanner and two isolated DISTRHO 3 Band EQ fixtures, VST2 and VST3. Two full PluginScanTask passes found both active components. SourceSyncTask with a local test registry, cache clear, settings reset and reopen left a synthetic library byte-identical. No production collection was scanned.
* Ordered 507-row test covers Cyrillic paths, invalid and empty lines, anchors, duplicate and tracking variations, a sensitive URL, restart from the durable staging boundary, replay, undo and archive restoration. Response tests cover 403, 404, 429 and 503. This was a simulated process interruption. No OS network setting was changed. ZIP restoration verifies the snapshot and each attached document by SHA-256.
* Windows package in a temporary profile accepted 500 synthetic links via JavaFX and showed 500 after restart without fetching the pages. Checked the desktop at forced JavaFX scale factors 1 and 1.5. The subsequent package at 1.25 displayed item 501 with an anchored comment and selected text sent by the extension. These were spot checks. Physical multi-monitor DPI changes remain untested.
* Vivaldi 8.3.4191.57 with a temporary profile loaded the unpacked MV3 extension. Tested queue persistence across a browser restart, delivery to the desktop and the ack. Test credentials were provisioned in the temporary profile. A repeated request with the same UUID was also tested over HTTP. Manual pairing clicks, the shortcut, optional tabs permission and collection from live social sites still need interactive verification.
* The optional Markdown importer was tested on synthetic data, including front matter, tags, wiki text and an out-of-bounds attachment reference. It preserves author text and selected metadata, does not copy referenced files and does not implement a complete YAML parser.
* See [source checks](sources.md). Delivery via feeds is distinct from manual collection. Grouping across different URLs requires user confirmation. No automatic matching by similar product names, inferred licenses or inferred Kontakt installations. Price/version history requires structured, consistent listing data. No live price transition, OAuth access, social credentials, device firmware change, large multilingual neural model or confirmed DAW project-use link was tested.
* Six read tools through the official Python MCP SDK read committed snapshots while the GUI was open and closed. A separate opt-in tool stages proposals for desktop review. Verified synthetic PDF page 2, version match, mismatch and missing manual. Local cards from an optional pack are notes, separate from verified installation and documentation. Existing agent settings are not modified.

## Three reproducible checks

1. Save an example forum URL ending in #post-3 and a selected phrase. Restart, open the card and check the anchor. Save the next release, select both and use the product section to link or separate them.
2. Enter “granular voice pad” as a title. Search for “превратить голос в гранулярный пэд” with the sound search toggle. The explanation lists three matching topics. Scores use a small bilingual topic vocabulary weighted by collection frequency.
3. Run agent/test_stdio.py. Search the installed synthetic compressors for “detector filter”. The test locates Sense EQ on the second page of the matching fixture, flags an older manual and reports the missing one. These are fictional parameters.
