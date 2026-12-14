<div align="center">

**[Русский](#русский)** · **[English](#english)**

</div>

<a id="русский"></a>

<div style="display: flex; gap: 1rem;">
  <img src="fastlane/metadata/android/en-US/images/icon.png" alt="Значок приложения Metrolist" width="200" height="200" />
  <div>
      <h1>Metrolist RU Uncensored</h1>
  </div>
</div>

<br>
<br>

> [!WARNING]
> <details>
>   <summary>Использование Metrolist для доступа к YouTube Music может нарушать Условия использования YouTube.</summary>
>   <p>Вы используете Metrolist на свой страх и риск и несете полную ответственность за последствия. Участники проекта Metrolist не несут ответственности за ущерб, претензии или действия против вашего аккаунта. Нам не поступало сообщений о блокировках или ограничениях из-за использования Metrolist, но это не гарантирует безопасность вашего аккаунта.</p>
> </details>
>
> YouTube Music доступен не во всех регионах. Если сервис недоступен в вашем регионе, для использования приложения нужен [VPN или прокси в поддерживаемом регионе](https://one.one.one.one/). [Смена DNS](https://developers.cloudflare.com/1.1.1.1/setup/) помогает обойти некоторые блокировки.

<div align="center">

<h1><a id="metrolist-ru-uncensored"></a>Metrolist RU Uncensored</h1>

</div>

Неофициальная сборка Metrolist для Android с функцией «Русские песни без цензуры». Она устанавливается рядом с Metrolist и хранит собственные настройки, медиатеку и загрузки. Используется вариант FOSS без отчётов о сбоях и без встроенного обновления.

Скачать последнюю версию: [uncensored-14.1.0-4](https://github.com/tehcmanmax/Metrolist-RU-Uncensored/releases/tag/uncensored-14.1.0-4)

Добавить в Obtainium в один клик: откройте [эту ссылку на телефоне](https://apps.obtainium.imranr.dev/redirect?r=obtainium://add/https%3A%2F%2Fgithub.com%2Ftehcmanmax%2FMetrolist-RU-Uncensored) с установленным Obtainium. Приложение откроется со страницей добавления, и вы сможете сразу установить сборку.

### Новые функции

- Переключатель «Русские песни без цензуры» в разделе Настройки, Контент. Он включён по умолчанию
- Проверка пометки Explicit в YouTube Music. Если песня из библиотеки, плейлиста или загрузок потеряла пометку, приложение запрашивает её статус в YouTube Music и при необходимости получает официальный клип
- Правило 3 секунд: клип заменяет альбомный трек, только если их длительности отличаются не больше чем на 3 секунды. В остальных случаях играет альбомный трек
- Журнал событий: каждое решение о замене записывается с причиной и длительностями обоих треков
- Поиск русских метаданных для треков с латиницей в названии, например "Monetka" от LSP. Язык и регион приложения не меняются
- Собственные настройки, медиатека и загрузки, отдельные от Metrolist

### Установка

- Установите APK поверх предыдущей сборки
- Пакет приложения: `com.metrolist.music.tehcmanmax`. Будущие обновления ставьте из этого форка

### Настройка

- Откройте Настройки, затем Контент, и проверьте, что включён переключатель «Русские песни без цензуры»
- Для песни с кириллицей в названии или имени исполнителя приложение ищет официальный клип, длительность которого отличается от альбомного трека не больше чем на 3 секунды
- Если клип не загрузился, играет альбомный трек
- Скачанные файлы и кэш имеют приоритет. Если всё ещё слышна цензура, удалите загрузку или кэш трека и запустите его заново

### Ограничения

- Официальный клип может содержать заглушённые слова
- Приложение не меняет исходный альбомный трек и не редактирует аудио

<br>

<div align="center">
<h1><a id="скриншоты"></a>Как это работает: скриншоты</h1>

Сборка 4 на эмуляторе Android 16.

<table>
<tr>
<td align="center" width="25%"><img src="docs/screenshots/01-toggle-en.jpg" alt="Переключатель «Русские песни без цензуры» включён в разделе Настройки, Контент" width="100%" /></td>
<td align="center" width="25%"><img src="docs/screenshots/02-yak2-album-track.jpg" alt="«Як 2» Скриптонита с пометкой Explicit играет альбомный трек длиной 2:43" width="100%" /></td>
<td align="center" width="25%"><img src="docs/screenshots/03-monetka-player.jpg" alt="Играет «Monetka» от LSP" width="100%" /></td>
<td align="center" width="25%"><img src="docs/screenshots/04-monetka-log.jpg" alt="Журнал событий: для Monetka (k9VITdaYSOY) играет звук официального клипа unrs1wnz0r4" width="100%" /></td>
</tr>
<tr>
<td align="center">Переключатель включён по умолчанию</td>
<td align="center">«Як 2»: клип длиннее на 126 секунд, поэтому играет альбомный трек 2:43</td>
<td align="center">«Monetka»: клип и трек длятся по 201 секунде</td>
<td align="center">Журнал: очередь <code>k9VITdaYSOY</code>, звук из клипа <code>unrs1wnz0r4</code></td>
</tr>
</table>

</div>

<div align="center">
<h1>Возможности</h1>
</div>

- Воспроизведение YouTube Music с входом в аккаунт и без него
- Дизайн Material 3 Expressive
- Discord Rich Presence и скробблинг через Last.fm и ListenBrainz
- Без рекламы
- «Слушать вместе» для совместного прослушивания онлайн
- Трансляция на Google Cast, F-Cast и устройства SONOS, а также по DLNA (Android и компьютеры)
- Резервное копирование и импорт плейлистов из более чем 30 клиентов и 6 сервисов
- Распознавание музыки через Shazam
- Тексты песен с переводом и романизацией
- Переводы на более чем 15 языков
- Воспроизведение видео (Android и компьютеры)
- Фильтры контента: для контента, созданного ИИ, только для explicit-треков и только для безопасного контента (SFW)
- Canvas из Apple Music, Spotify и YouTube Music
- Стили проигрывателя, обложек, мини-плеера и фона
- Пользовательские шрифты и значки приложения

<br>

<div align="center">

<br>

> [!WARNING]
> <h2>Юридическое уведомление</h2>
> <p>Этот проект не связан с YouTube, Google LLC, MetroList MLS или их аффилированными лицами и дочерними компаниями, не финансируется, не авторизован и не поддерживается ими.</p>
>
> <p>Все торговые марки, знаки обслуживания и права интеллектуальной собственности, упомянутые в этом проекте, принадлежат их законным владельцам.</p>

<br/>

</div>

---

<a id="english"></a>

<div style="display: flex; gap: 1rem;">
  <img src="fastlane/metadata/android/en-US/images/icon.png" alt="Metrolist app icon" width="200" height="200" />
  <div>
      <h1>Metrolist RU Uncensored</h1>
  </div>
</div>

<br>
<br>

> [!WARNING]
> <details>
>   <summary>The use of Metrolist to access YouTube Music may violate YouTube's Terms of Service.</summary>
>   <p>You use Metrolist at your own risk. You are solely responsible for any consequences. Metrolist's contributors are not liable for damages, claims or actions against your account. We have received no reports of bans or restrictions for using Metrolist, but that does not guarantee your account's safety.</p>
> </details>
>
> YouTube Music is region-restricted. If the service is unavailable in your region, you need a [VPN or proxy in a supported region](https://one.one.one.one/) to use the app. [Changing your DNS](https://developers.cloudflare.com/1.1.1.1/setup/) can bypass some blocks.

<div align="center">

<h1><a id="metrolist-ru-uncensored-en"></a>Metrolist RU Uncensored</h1>

</div>

An unofficial Android build of Metrolist with the "Uncensored Russian songs" feature. It installs alongside Metrolist and keeps its own settings, library and downloads. It uses the FOSS release variant, which omits crash reporting and the in-app updater.

Download the latest release: [uncensored-14.1.0-4](https://github.com/tehcmanmax/Metrolist-RU-Uncensored/releases/tag/uncensored-14.1.0-4)

Add to Obtainium in one tap: open [this link on your phone](https://apps.obtainium.imranr.dev/redirect?r=obtainium://add/https%3A%2F%2Fgithub.com%2Ftehcmanmax%2FMetrolist-RU-Uncensored) with Obtainium installed. The app opens on the Add App page, and you can install the build from there.

### New features

- An "Uncensored Russian songs" toggle in Settings, then Content. It is on by default
- An explicit badge check with YouTube Music. When a song from the library, a playlist or downloads has lost its explicit flag, the app asks YouTube Music for its status and loads the official video if it is explicit
- The 3-second rule: the music video replaces the album track only when both lengths differ by no more than 3 seconds. Otherwise the album track plays
- An event log: every swap decision is written with its reason and the lengths of both tracks
- Russian metadata lookup for tracks with Latin letters in the title, for example "Monetka" by LSP. The app language and region stay unchanged
- Its own settings, library and downloads, separate from Metrolist

### Installation

- Install the APK over the previous build
- Package name: `com.metrolist.music.tehcmanmax`. Install future updates from this fork

### Setup

- Open Settings, then Content, and check that "Uncensored Russian songs" is on
- For a song with Cyrillic in the title or artist name, the app looks for an official music video whose length is within 3 seconds of the album track
- If the video fails to load, the album track plays
- Existing downloads and cached audio take priority. If you still hear the muted version, remove the download or cached audio for that track and play it again

### Limitations

- The official video can still contain muted words
- The app does not change the original album track or edit the audio

<br>

<div align="center">
<h1><a id="android-screenshots"></a>How it works: screenshots</h1>

Build 4 on an Android 16 emulator.

<table>
<tr>
<td align="center" width="25%"><img src="docs/screenshots/01-toggle-en.jpg" alt="The Uncensored Russian songs toggle is on in Settings, Content" width="100%" /></td>
<td align="center" width="25%"><img src="docs/screenshots/02-yak2-album-track.jpg" alt="Як 2 by Скриптонит with the Explicit badge plays the 2:43 album track" width="100%" /></td>
<td align="center" width="25%"><img src="docs/screenshots/03-monetka-player.jpg" alt="Monetka by LSP is playing" width="100%" /></td>
<td align="center" width="25%"><img src="docs/screenshots/04-monetka-log.jpg" alt="Event log: Monetka (k9VITdaYSOY) plays the audio of the official video unrs1wnz0r4" width="100%" /></td>
</tr>
<tr>
<td align="center">The toggle is on by default</td>
<td align="center">"Як 2": the video is 126 seconds longer, so the 2:43 album track plays</td>
<td align="center">"Monetka": the video and the track are both 201 seconds long</td>
<td align="center">Event log: queue song <code>k9VITdaYSOY</code>, audio from video <code>unrs1wnz0r4</code></td>
</tr>
</table>

</div>

<div align="center">
<h1>Features</h1>
</div>

- YouTube Music playback with or without signing in
- Material 3 Expressive design
- Discord Rich Presence and scrobbling through Last.fm and ListenBrainz
- No ads
- Listen Together for shared playback online
- Casting to Google Cast, F-Cast and SONOS devices, and over DLNA (Android and desktop)
- Backup and playlist imports from 30+ clients and 6 services
- Music recognition through Shazam
- Lyrics with translation and romanization
- Translations in over 15 languages
- Video playback (Android and desktop)
- Content filters for AI-generated content, explicit-only playback and SFW-only playback
- Canvas from Apple Music, Spotify and YouTube Music
- Player, thumbnail, miniplayer and background styles
- Custom fonts and app icons

<br>

<div align="center">

<br>

> [!WARNING]
> <h2>Legal disclaimer</h2>
> <p>This project is not affiliated with, funded, authorized or endorsed by YouTube, Google LLC, MetroList MLS, or their affiliates and subsidiaries.</p>
>
> <p>All trademarks, service marks, and intellectual property rights referenced in this project belong to their respective owners.</p>

<br/>

</div>
