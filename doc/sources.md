# Public source checks · 15 December 2026

The reader requested public pages without account cookies. Counts are parsed titles with links, capped at 40 per request. Availability varies. Add subscriptions in **Sources**. When a feed is unavailable, the browser extension can collect visible posts from the open page for review.

| Source | Channel | Observed result |
|---|---|---|
| AudioZ | https://audioz.download/rss.xml | The homepage advertised RSS. The reader found 40 posts. The default homepage HTML selector gave zero. The journal can retrieve WebP images from lazy-loaded article markup. Intermittent 503 responses pause that host. |
| AudioSEX | https://audiosex.pro/forums/-/index.rss | 20 threads. A mixing and mastering forum feed also returned 20. Post anchors survive capture. |
| KVR | https://www.kvraudio.com/news-feed.php | The kvr_news_top.rss, kvr_latestindb.rss and kvr_kvr-marketplace-offers.rss channels under /rss/ yielded 27, 40 and 40. Reviews and individual forums were not tested. |
| Bedroom Producers Blog | https://bedroomproducersblog.com/feed/ | 16 entries. Homepage returned 403. |
| Synth Anatomy | https://synthanatomy.com/feed/ | 10 entries. /feed was also advertised. |
| Gearnews | https://www.gearnews.com/feed/ | 9 entries, discovered on homepage. |
| CDM | https://cdm.link/feed/ | 10 entries, discovered on homepage. |
| Synthtopia | https://www.synthtopia.com/feed/ | 15 entries, discovered on homepage. |
| Plugin Boutique | https://www.pluginboutique.com/ | Homepage and /feed/ yielded zero. Manual collection available. |
| ADSR | https://www.adsrsounds.com/feed/ | 10 articles. Store pricing unverified. |
| Developer | https://www.ableton.com/en/blog/feeds/latest/ | 14 entries, discovered on homepage. |
| GitHub | https://github.com/DropSnorz/OwlPlug/releases.atom | 10 releases. The field accepts owner/repo. |
| YouTube | https://www.youtube.com/ | DNS validation blocked the tested channel and Atom requests. Direct link saving works. |
| X and Instagram | Public profiles | No recognized posts from profile HTML. Save a link or add a compatible feed. [X](https://docs.x.com/x-api/users/get-posts) and [Instagram Business Discovery](https://developers.facebook.com/docs/graph-api/reference/shadow-ig-user) adapters were tested with synthetic JSON. DPAPI used a test value. Live API queries with credentials remain untested. |

For additional HTML pages, provide an article link CSS selector and preview the results. Extend Discovery.address and PublicPages.articles with synthetic fixtures for complex sources. Keep the public transport checks, historical records and manual capture option.
