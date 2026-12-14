<div style="display: flex; gap: 1rem;">
  <img src="fastlane/metadata/android/en-US/images/icon.png" alt="Metrolist RU Uncensored app icon" width="200" height="200" />
  <div>
      <h1>Metrolist RU Uncensored</h1>
      <h3>Форк <a href="https://github.com/MetrolistGroup/Metrolist">Metrolist</a> для воспроизведения русских песен без цензуры в YouTube Music</h3>
      <div style="display: flex; gap: 1rem;">
        <a href="https://github.com/tehcmanmax/Metrolist-RU-Uncensored/releases"><img src="https://img.shields.io/github/v/release/tehcmanmax/Metrolist-RU-Uncensored?style=for-the-badge&labelColor=0d1117" alt="Latest release" /></a>
        <a href="https://github.com/tehcmanmax/Metrolist-RU-Uncensored/blob/uncensored-android/LICENSE"><img src="https://img.shields.io/github/license/tehcmanmax/Metrolist-RU-Uncensored?style=for-the-badge&labelColor=0d1117" alt="License" /></a>
        <a href="https://github.com/tehcmanmax/Metrolist-RU-Uncensored/releases"><img src="https://img.shields.io/github/downloads/tehcmanmax/Metrolist-RU-Uncensored/total?style=for-the-badge&labelColor=0d1117" alt="Downloads" /></a>
      </div>
  </div>
</div>

<br>

## Проблема

Лейблы заглушают или вырезают нецензурные и чувствительные слова в стриминговых версиях русских песен в YouTube Music из-за российских требований цензуры. При этом официальный музыкальный клип на YouTube часто сохраняет оригинальную запись без цензуры, даже когда альбомный трек в YouTube Music уже зацензурен. Официальный Metrolist по умолчанию включает альбомный трек, поэтому слушатели всё равно слышат версию с заглушёнными словами.

## Что делает Metrolist RU Uncensored

Metrolist RU Uncensored является форком [Metrolist](https://github.com/MetrolistGroup/Metrolist). Он добавляет настройку **Русские песни без цензуры** в разделе **Настройки**, затем **Контент**, включённую по умолчанию и переведённую на все языки приложения.

Когда эта настройка включена и вы запускаете трек с пометкой Explicit в режиме аудио, приложение само ищет официальный клип без цензуры:

1. Оно определяет русские песни по кириллице в названии трека или имени исполнителя.
2. Если YouTube Music транслитерирует и название, и исполнителя латиницей, как в случае с "Monetka" от "LSP", приложение запрашивает русские метаданные этого трека в изолированном запросе с ограничением в 2 секунды и кэширует результат на время сессии. Язык интерфейса и регион контента при этом не меняются.
3. Для найденной русской песни приложение ищет её официальный клип в YouTube Music и проверяет, что длительность клипа отличается от альбомного трека не более чем на 3 секунды. Эта проверка отсеивает концертные записи, ремиксы и клипы с длинными вступлениями.
4. Если подходящий официальный клип найден, приложение воспроизводит аудиодорожку клипа вместо зацензуренного альбомного трека. Если поиск не успевает завершиться или поток клипа не воспроизводится, приложение возвращается к альбомному треку.

## Отличия от оригинального Metrolist

- Добавляет переключатель **Русские песни без цензуры** в разделе **Настройки**, затем **Контент**, включённый по умолчанию.
- При включении или выключении этой настройки автоматически удаляет старый кэш только для русских треков с пометкой Explicit и загружает их заново в соответствии с выбранным режимом, с цензурой или без цензуры.
- Устанавливается на Android рядом с официальным Metrolist с идентификатором пакета `com.metrolist.music.tehcmanmax`, со своими настройками, медиатекой и загрузками.
- Использует вариант сборки FOSS для Android без отправки отчётов о сбоях и без встроенного обновления.
- Сохраняет плеер, тексты песен, медиатеку, трансляцию и дизайн Material 3 из оригинального Metrolist.

## Текущие ограничения

- **Новые альбомы, изначально вышедшие с цензурой.** Приложение не может убрать цензуру с новых релизов альбомов и синглов, которые лейблы изначально выпускают с цензурой и в YouTube Music, и на YouTube. Приложение опирается на уже существующий официальный клип без цензуры на YouTube с длительностью в пределах 3 секунд от альбомного трека, поэтому без такой незацензуренной загрузки исправить трек невозможно.
- **Клипы с заглушёнными словами.** В некоторых официальных музыкальных клипах слова также заглушены или вырезаны, и тогда в потоке клипа цензура сохранится.
- **Офлайн-загрузки.** Уже скачанные офлайн треки имеют приоритет над потоком без цензуры, пока вы не удалите или не перекачаете их.
- **Ограничения по региону.** Доступность YouTube Music по-прежнему зависит от вашего региона, VPN или прокси.

## Установка на Android

1. Скачайте последний APK со страницы [GitHub Releases](https://github.com/tehcmanmax/Metrolist-RU-Uncensored/releases/latest).
2. Установите APK на Android 7 или новее. Новые выпуски устанавливаются поверх предыдущих сборок Metrolist RU Uncensored.
3. Настройка **Русские песни без цензуры** включена по умолчанию. Изменить её можно в разделе **Настройки**, затем **Контент**. При переключении приложение обновляет кэш только для русских треков с пометкой Explicit.

---

## The problem

Record labels mute or cut profanity and sensitive words in streaming releases of Russian songs on YouTube Music to comply with Russian censorship laws. The official music video on YouTube often keeps the original unmuted recording, even when the album track on YouTube Music is censored. Official Metrolist plays the album track by default, so listeners still hear the muted version.

## What Metrolist RU Uncensored does

Metrolist RU Uncensored is a fork of [Metrolist](https://github.com/MetrolistGroup/Metrolist). It adds an **Uncensored Russian songs** toggle in **Settings**, then **Content**, enabled by default and translated into every language the app bundles.

When the toggle is on and you play an explicit song in audio mode, the app checks for an uncensored official video automatically:

1. It detects Russian songs from Cyrillic characters in the track title or artist name.
2. If YouTube Music transliterates both the title and the artist into Latin letters, as with "Monetka" by "LSP", the app queries the track's Russian metadata in an isolated request with a 2-second timeout and caches the result for the session. Your app language and content region do not change.
3. For a Russian song, the app looks up its official music video on YouTube Music and checks that the video duration is within 3 seconds of the album track. That check skips live performances, remixes, and videos with long intros.
4. If a matching official video exists, the app streams the video's audio instead of the censored album track. If the lookup times out or the video stream fails, playback falls back to the album track.

## How this fork differs from upstream Metrolist

- Adds the **Uncensored Russian songs** toggle in **Settings**, then **Content**, enabled by default.
- Switching the toggle on or off removes stale cached audio only for explicit Russian songs and reloads those cached tracks to match your preference, uncensored or censored.
- Installs alongside official Metrolist on Android under package ID `com.metrolist.music.tehcmanmax`, with its own settings, library, and downloads.
- Ships the FOSS Android release variant, which omits crash reporting and the in-app updater.
- Keeps the upstream Metrolist player, lyrics, library, casting, and Material 3 design.

## Current limitations

- **New album releases censored by default.** The app cannot fix newly released Russian albums or singles that labels publish already censored across YouTube Music and YouTube. The app relies on an existing uncensored official music video on YouTube within 3 seconds of the album track, so it has no uncensored audio source when the release itself is censored everywhere or lacks an official video.
- **Official videos with muted words.** Some official music videos also have muted or edited words.
- **Offline downloads.** Previously saved offline downloads take priority over the uncensored stream until you remove or re-download them.
- **Region restrictions.** YouTube Music availability still depends on your region, VPN, or proxy.

## Install Metrolist RU Uncensored on Android

1. Download the latest APK from [GitHub Releases](https://github.com/tehcmanmax/Metrolist-RU-Uncensored/releases/latest).
2. Install the APK on Android 7 or newer. New releases install over earlier Metrolist RU Uncensored builds.
3. **Uncensored Russian songs** is on by default. You can toggle it in **Settings**, then **Content**, and the app refreshes cached audio for explicit Russian songs to match your choice.

<br>

> [!WARNING]
> <details>
>   <summary>The use of Metrolist RU Uncensored to access YouTube Music may violate YouTube's Terms of Service.</summary>
>   <p>You use Metrolist RU Uncensored at your own risk. You are solely responsible for any consequences. Contributors are not liable for damages, claims, or actions against your account. There are no reported bans or restrictions for using Metrolist, but that does not guarantee your account's safety.</p>
> </details>
>
> YouTube Music is region-restricted. If the service is unavailable in your region, you need a [VPN or proxy in a supported region](https://one.one.one.one/) to use the app. [Changing your DNS](https://developers.cloudflare.com/1.1.1.1/setup/) can bypass some blocks.

---

<div align="center">

<h1><a id="screenshots"></a>Android screenshots</h1>

<img src="fastlane/metadata/android/en-US/images/phoneScreenshots/android-1.png" alt="Android home screen" width="30%" />
<img src="fastlane/metadata/android/en-US/images/phoneScreenshots/android-2.png" alt="Android library screen" width="30%" />
<img src="fastlane/metadata/android/en-US/images/phoneScreenshots/android-3.png" alt="Android recognize music screen" width="30%" />
<img src="fastlane/metadata/android/en-US/images/phoneScreenshots/android-4.png" alt="Android Listen Together screen" width="30%" />
<img src="fastlane/metadata/android/en-US/images/phoneScreenshots/android-5.png" alt="Android player screen" width="30%" />
<img src="fastlane/metadata/android/en-US/images/phoneScreenshots/android-6.png" alt="Android lyrics screen" width="30%" />

</div>

<div align="center">

<h1><a id="desktop-screenshots"></a>Desktop screenshots</h1>

<img src="fastlane/metadata/android/en-US/images/Screenshots/desktop-1.png" alt="Home screen" width="30%" />
<img src="fastlane/metadata/android/en-US/images/Screenshots/desktop-2.png" alt="Library screen" width="30%" />
<img src="fastlane/metadata/android/en-US/images/Screenshots/desktop-3.png" alt="Player screen" width="30%" />

</div>

<div align="center">

<h1><a id="ios-screenshots"></a>iOS screenshots</h1>

<img src="fastlane/metadata/android/en-US/images/phoneScreenshots/ios/ios-1.png" alt="iOS home screen" width="30%" />
<img src="fastlane/metadata/android/en-US/images/phoneScreenshots/ios/ios-2.png" alt="iOS library screen" width="30%" />
<img src="fastlane/metadata/android/en-US/images/phoneScreenshots/ios/ios-3.png" alt="iOS Listen Together screen" width="30%" />
<img src="fastlane/metadata/android/en-US/images/phoneScreenshots/ios/ios-4.png" alt="iOS player screen" width="30%" />
<img src="fastlane/metadata/android/en-US/images/phoneScreenshots/ios/ios-5.png" alt="iOS artist screen" width="30%" />
<img src="fastlane/metadata/android/en-US/images/phoneScreenshots/ios/ios-6.png" alt="iOS account menu" width="30%" />

</div>

<div align="center">
<h1>Features</h1>
</div>

- Uncensored audio for explicit Russian songs using official YouTube Music video audio, enabled by default
- YouTube Music playback with or without signing in
- Android 7+, iOS 15+, Windows 10+, macOS 15+, and Linux codebase support
- Material 3 Expressive design
- Discord Rich Presence and scrobbling through Last.fm and ListenBrainz
- No ads
- Listen Together for shared playback online
- Casting to Google Cast, F-Cast, and SONOS devices, and over DLNA on Android and desktop
- Backup and playlist imports from 30+ clients and 6 services
- Music recognition through Shazam
- Lyrics with translation and romanization
- Translations in 57 bundled languages
- Video playback on Android and desktop
- Content filters for AI-generated content, explicit-only playback, and SFW-only playback
- Canvas from Apple Music, Spotify, and YouTube Music
- Player, thumbnail, miniplayer, and background styles
- Custom fonts and app icons

> [!TIP]
> <p>See the upstream <a href="https://metrolist.cc/#faq">Metrolist FAQ</a> for general app questions.</p>

<br>

<div align="center">

<h1><a id="download-now"></a>Download</h1>

<h3>Metrolist RU Uncensored for Android</h3>
<p><sub>Android 7+ · FOSS build · installs alongside official Metrolist</sub></p>
<p>
  <a href="https://github.com/tehcmanmax/Metrolist-RU-Uncensored/releases/latest"><img alt="Download the latest Metrolist RU Uncensored Android APK" src="assets/badges/platform/android-stable.svg"></a>
</p>

<h3>Upstream Metrolist releases</h3>
<p><sub>Prebuilt iOS, Windows, macOS, and Linux binaries are published by upstream <a href="https://github.com/MetrolistGroup/Metrolist/releases">MetrolistGroup/Metrolist</a> without the uncensored Russian songs patch.</sub></p>

</div>

<br>

<div align="center">

<h1><a id="support-the-project"></a>Support upstream Metrolist</h1>

<p>Metrolist RU Uncensored is built on <a href="https://github.com/MetrolistGroup/Metrolist">Metrolist</a>, which is free and open-source software. Donations below support upstream Metrolist developers.</p>

<p>
  <a href="https://github.com/sponsors/nyxiereal">
    <img src="https://img.shields.io/badge/Sponsor-nyxiereal-ea4aaa?style=for-the-badge&logo=githubsponsors&logoColor=white" alt="Sponsor nyxiereal" />
  </a>
  <a href="https://www.buymeacoffee.com/mostafaalagamy">
    <img src="https://img.shields.io/badge/Buy%20Me%20a%20Coffee-mostafaalagamy-FFDD00?style=for-the-badge&logo=buymeacoffee&logoColor=black" alt="Buy Me a Coffee" />
  </a>
  <a href="https://github.com/sponsors/l6t9">
    <img src="https://img.shields.io/badge/Sponsor-l6t9-ea4aaa?style=for-the-badge&logo=githubsponsors&logoColor=white" alt="Sponsor l6t9" />
  </a>
  <a href="https://github.com/sponsors/adrielggmotion">
    <img src="https://img.shields.io/badge/Sponsor-adrielggmotion-ea4aaa?style=for-the-badge&logo=githubsponsors&logoColor=white" alt="Sponsor adrielggmotion" />
  </a>
</p>

<details>
  <summary>Donate Monero to Mo Agamy</summary>
  <p>
    <img src="assets/XMR.png" alt="Monero QR code" width="150" />
  </p>

44XjSELSWcgJTZiCKzjpCQWyXhokrH9RqH3rpp35FkSKi57T25hniHWHQNhLeXyFn3DDYqufmfRB1iEtENerZpJc7xJCcqt

</details>
</div>

<br>

<div align="center">

<h1>Special thanks</h1>

<p>Metrolist RU Uncensored builds on <a href="https://github.com/MetrolistGroup/Metrolist">Metrolist</a> and uses these upstream projects and services.</p>

<table>
  <thead>
    <tr>
      <th align="center">Project</th>
      <th align="center">Contribution</th>
    </tr>
  </thead>
  <tbody>
    <tr>
      <td align="center"><a href="https://github.com/MetrolistGroup/Metrolist">Metrolist</a></td>
      <td>Upstream YouTube Music client</td>
    </tr>
    <tr>
      <td align="center"><a href="https://github.com/aleksey-saenko/MusicRecognizer">MusicRecognizer</a></td>
      <td>Music recognition through the Shazam API</td>
    </tr>
    <tr>
      <td align="center"><a href="https://github.com/MetrolistGroup/innertubex">InnerTubeX</a></td>
      <td>YouTube streaming engine, developed with help from <a href="https://github.com/ZemerTeam/">ZemerTeam</a></td>
    </tr>
    <tr>
      <td align="center">Lyprio</td>
      <td>Lyrics provider</td>
    </tr>
    <tr>
      <td align="center"><a href="https://github.com/MetrolistGroup/metroserver">metroserver</a></td>
      <td>Listen Together real-time synchronization backend</td>
    </tr>
  </tbody>
</table>
</div>

<br>

<div align="center">
<h1>Upstream community</h1>
<div style="display: flex; gap: 0.5rem; justify-content: center; align-items: center;">
  <a href="https://dsc.gg/metrolist"><img src="https://img.shields.io/badge/Discord-5865F2?style=for-the-badge&logo=discord&logoColor=white" alt="Discord" height="32" /></a>
  <a href="https://t.me/metrolistapp"><img src="https://img.shields.io/badge/Telegram-2CA5E0?style=for-the-badge&logo=telegram&logoColor=white" alt="Telegram" height="32" /></a>
</div>
</div>

<br>

> [!WARNING]
> <h2>Legal disclaimer</h2>
> <p>This project is not affiliated with, funded, authorized, or endorsed by YouTube, Google LLC, MetroList MLS, or their affiliates and subsidiaries.</p>
>
> <p>All trademarks, service marks, and intellectual property rights referenced in this project belong to their respective owners.</p>

<br/>

<div align="center">

**Fork maintained by [tehcmanmax](https://github.com/tehcmanmax), based on [Metrolist](https://github.com/MetrolistGroup/Metrolist) under GPL-3.0**

</div>
