# OwlPlugX engineering plan

1. Isolate profile, preferences, crash state, caches, updates and logs. Build and run tests with an isolated user home.
2. Embed a local library in the Explore slot. Keep registries secondary. Exercise ordered import, retry, rollback, restart and recovery with 500+ synthetic rows.
3. Pair an MV3 client, exercise lost acknowledgements and offline delivery.
4. Separate feed from saves. Check public sources, throttling, invalid responses and manual fallback.
5. Exercise search, watch rules, installed links, rescan and backup integrity.
6. Preview selected Markdown on a synthetic vault, then test read-only manual retrieval through stdio.
7. Smoke-test packaged x64 client and browser with fresh profiles.

Registry sync deletes RemotePackage rows and requires bundles. Full scan deletes Plugin rows.
The library must own its IDs outside both tables and the image cache. Settings reset only clears the upstream index.
Keep all personal material outside Git. Never publish builds from inherited workflows.
