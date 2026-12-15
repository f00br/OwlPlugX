# OwlPlugX 0.2 · My Library

Launch Start.cmd in the portable folder. Keep the application and extension folders together. Use a single running application per library. Older previews cannot read the new fields, so retain a pre-upgrade archive if you need to roll back.

## Save a find

* **New find** accepts a name, optional public URL, note and category. A name alone makes a local entry.
* **Paste links** or **Ctrl+V** opens a review. Select the entries you want and choose **Save selected**. Import history preserves order and duplicates. An import batch does not limit future browsing.
* In Vivaldi, click the owl, press **Alt+Shift+O** if assigned, or right-click a link and choose **Save to OwlPlugX**. A saved URL keeps its fragment. Saving an article again can supply a missing image without creating a second card. Check the browser queue if the app was closed.
* To set up a new browser, open its extensions manager and load the unpacked extension folder. Go to **My Library → Data → Create pairing code**. Paste the copied code into the extension and choose **Connect**. Creating a code invalidates the previous pairing. **Import Open Tabs** asks for temporary access and opens a separate selection screen.

## Organize and revisit

**Library** returns to all finds. Choose a category in the sidebar or the category menu in narrow windows. **Audio first** groups audio categories above Software and Other. Use **Newest first** for strict arrival order or **Artwork first** to see cards with images first. Search with Ctrl+F. The waveform toggle enables local bilingual sound and task matching. The ellipsis menu saves searches and can favorite the selected rows.

The category selector in the inspector saves immediately. Choose **Custom…** to add your own category or **Use auto** to recalculate it. Automatic matching uses title, URL path, product metadata and description. Installed component types can provide a stronger signal. Treat these labels as suggestions. FM1 refers to the literal device name only.

Use **Save notes** after editing the title, tags, project or notes. Draft text is kept during navigation in the current session. **Watch** and the star save immediately. The **Watchlist** tab has its own view. **Watching** removes a find from that view while keeping it in Library. Expand **Watch settings** to choose update rules. Local-only records are never polled.

## Artwork

The source is the saved page or its visible image captured during an explicit browser save. The reader checks lazy article images, structured product metadata and social preview fields. Images may be served from a separate CDN referenced by that page. No image search or product-name lookup runs. Category waveforms are local placeholders.

**Change cover → Image URL → Use image link** accepts a direct, public image URL. **Choose file** accepts a local file. Supported formats are JPEG, PNG, WebP and GIF up to 3 MB and 8 megapixels. Images must be at least 48 pixels on each side, with an aspect ratio no wider or taller than 6 to 1. Artwork is cached locally as a small thumbnail. A manual override is independent of the original. **Use page artwork** removes the override and returns to the cached page image or requests it again.

Temporary network errors retry while OwlPlugX is open. Delays start at 15 minutes and increase to 1 hour, 4 hours, 12 hours and 24 hours. The reader also respects host pauses. Other eligible hosts can continue. A permanent 404 stays visible without automated retries. **Data** offers queue controls, **Find missing covers**, a toggle for new public links and **Retry errors**. Repeated failures can require a manual retry.

Use **Data → Save ZIP** for an archive including both cover layers, metadata and attached manuals. A browser pairing is local to the device.
