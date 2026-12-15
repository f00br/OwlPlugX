# Проверка источников 15 декабря 2026

Ручной запуск сетевого клиента OwlPlugX с чистыми запросами. Число означает извлечённые заголовки со ссылками, максимум 40 за запрос. Проверены публичные страницы. Доступность зависит от сети и может меняться. Своя подписка создаётся только через «Источники». При ошибке доступен ручной сбор на открытой странице через расширение.

| Источник | Адрес или канал | Результат |
|---|---|---|
| AudioZ | https://audioz.download/rss.xml | Главная объявляет RSS, 40 публикаций. Стандартный HTML-селектор на главной дал 0. Используйте RSS. |
| AudioSEX | https://audiosex.pro/forums/-/index.rss | 20 тем. Отдельно 20 в /forums/mixing-and-mastering.60/index.rss. Страницы постов сохраняются с якорем. |
| KVR | https://www.kvraudio.com/news-feed.php | Каталог каналов. В /rss/ каналы kvr_news_top.rss, kvr_latestindb.rss и kvr_kvr-marketplace-offers.rss дали 27, 40, 40. Обзоры и отдельные форумы не проверены. |
| Bedroom Producers Blog | https://bedroomproducersblog.com/feed/ | 16, главная 403 |
| Synth Anatomy | https://synthanatomy.com/feed/ | 10, объявлен также /feed |
| Gearnews | https://www.gearnews.com/feed/ | 9, обнаружен на главной |
| CDM | https://cdm.link/feed/ | 10, обнаружен на главной |
| Synthtopia | https://www.synthtopia.com/feed/ | 15, обнаружен на главной |
| Plugin Boutique | https://www.pluginboutique.com/ | Главная и /feed/ дали 0. Ручной режим, требуется адаптер. |
| ADSR | https://www.adsrsounds.com/feed/ | 10 статей. Цены магазина не подтверждены. |
| Разработчик | https://www.ableton.com/en/blog/feeds/latest/ | 14, обнаружен на странице блога |
| GitHub | https://github.com/DropSnorz/OwlPlug/releases.atom | 10 релизов, поддержан ввод owner/repo |
| YouTube | https://www.youtube.com/ | Канал и Atom заблокированы проверкой DNS в тестовой сети. Сохранение прямых ссылок доступно. |
| X и Instagram | https://x.com/ и https://www.instagram.com/ | Публичные страницы профиля без распознанных публикаций. Сохранение ссылок или совместимая лента. Адаптеры [X](https://docs.x.com/x-api/users/get-posts) и [Instagram Business Discovery](https://developers.facebook.com/docs/graph-api/reference/shadow-ig-user) проверены на искусственных JSON-ответах. DPAPI проверен с тестовым значением. Живой запрос с ключом не выполнялся. |

Для дополнительной HTML-страницы укажите CSS-селектор ссылок и нажмите «Проверить». Для сложного источника добавьте преобразование адреса в Discovery.address, нормализацию в PublicPages.articles и тест с синтетическим ответом. Используйте общий транспорт. Не передавайте cookies, привилегии или ссылки установки. При отказе не очищайте историю.
